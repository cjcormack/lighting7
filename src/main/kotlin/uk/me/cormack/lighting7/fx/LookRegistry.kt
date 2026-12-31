package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.state.DbLane
import uk.me.cormack.lighting7.models.timingOf
import uk.me.cormack.lighting7.models.Timing
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookFxEntity
import uk.me.cormack.lighting7.models.DaoLookFx
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoLookRows
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import uk.me.cormack.lighting7.models.AssignmentHealth
import uk.me.cormack.lighting7.show.takesAttribute

/**
 * One stored Look row. Always bound: a Look row names its own fixture or group, and the deferred
 * half of the entity is [uk.me.cormack.lighting7.models.DaoPalettes] (sweep item B6). A row
 * whose stored target does not resolve never becomes a `LookRowEntry` — see [loadLookSnapshot].
 */
data class LookRowEntry(
    val target: TargetRef,
    val attribute: String,
    val value: String,
    val fadeDurationMs: Long? = null,
    val elementKey: String? = null,
    /**
     * A group row's palette reference resolved per member — member key → (the property it lands
     * on, its literal) — in place of [value], which then still says the reference. Null for every
     * other row. The row keeps its group target, so it composes as a group row in its place.
     */
    val byHead: Map<String, Pair<String, String>>? = null,
    /** The palette a resolved reference row came from (palette-references plan D16), else null. */
    val reference: UUID? = null,
) {
    /** What this row puts on [headKey]: its member's resolution, or its own attribute and value. */
    fun forHead(headKey: String): Pair<String, String>? = byHead?.get(headKey) ?: (attribute to value).takeIf { byHead == null }
}

/**
 * One stored effect — a **Look's or a palette's** — as the composer reads it, without where it runs.
 *
 * A palette's one effect is this alone: it is generic (fx-templates plan D3), so the cook runs it
 * on each target of the layer pressing it. A Look's always names its own target, so it arrives as
 * an [FxEntry]. What the cook hands on is this and a target, whichever it came from.
 *
 * **Carries no source identity, deliberately, and must not grow one.**
 * [uk.me.cormack.lighting7.fx.ProgrammerLayerFxKey] freezes a hash over the whole effect so that
 * editing an effect produces a *different* key and the stale instance retracts. A `sourceUuid`
 * field here would make every key change on the first recook after an upgrade, retracting and
 * respawning every programmer-layer effect on the desk. Where an effect came from lives on
 * [FxInstance.source] instead.
 */
data class StoredFx(
    val fxType: String,
    val family: String,
    val attribute: String?,
    val cycle: Double,
    val blendMode: String,
    val order: String,
    val phaseOffset: Double,
    val elementMode: String?,
    val elementFilter: String?,
    val timing: Timing?,
    val parameters: Map<String, String>,
    val speedMasterUuid: UUID?,
    val rateSpeedMasterUuid: UUID?,
    /** A beat effect's Own tempo (fx-speed plan D3); see [uk.me.cormack.lighting7.models.LookFxSpec.ownBpm]. */
    val ownBpm: Double? = null,
    /** Amount (effects plan D2); see [uk.me.cormack.lighting7.models.LookFxSpec.amount]. */
    val amount: Double = 1.0,
    /** Direction (D5) by name; see [uk.me.cormack.lighting7.models.LookFxSpec.direction]. */
    val direction: String = "FORWARD",
    /** Runs (D9); see [uk.me.cormack.lighting7.models.LookFxSpec.runs]. */
    val runs: Int? = null,
    /** The spread's shape (effects plan D4) — see [uk.me.cormack.lighting7.models.LookFxSpec.spread]. */
    val spread: Double = 1.0,
    val wings: Int = 1,
    val segments: Int = 1,
    val parts: Int = 0,
    val spreadUnit: String? = null,
    val cycleUnit: String? = null,
    /** Where it starts (moving-head-fx plan D13); see [uk.me.cormack.lighting7.models.LookFxSpec.start]. */
    val start: String? = null,
    /**
     * The stored row's uuid — a Look effect's or a palette effect's — or null for one built from no
     * row: what a GO matches a continuing effect on (effects plan P4, [FxInstance.layerFxUuid]).
     * Not source identity in the sense above: [ProgrammerLayerFxKey.of] leaves it out.
     */
    val uuid: UUID? = null,
)

/**
 * One stored Look effect: [effect] on [target], a fixture, a group or a selection (effects plan D3).
 * A Look effect always names its own target (absolute-looks plan D2); a stored one that names none,
 * or names one the desk cannot parse, never becomes an `FxEntry` — see [loadLookSnapshot].
 */
data class FxEntry(
    val target: FxTargetsRef,
    val effect: StoredFx,
)

/** A Look's identity and contents, read out of the DB and held immutably. */
data class LookSnapshot(
    val lookId: Int,
    val lookUuid: UUID,
    val name: String,
    /** Rows in `sortOrder`. */
    val rows: List<LookRowEntry>,
    /** Effects in `sortOrder`. */
    val effects: List<FxEntry>,
)

/**
 * A snapshot flattened for per-target lookup: `targetKey → canonicalAttributeName → literal`.
 *
 * An element row lives under its **element key**, beside its parent's entry — a cell is a target of
 * its own, and every reader resolves a key through `Fixtures.untypedGroupableFixture`. Group rows
 * are expanded to their members first, then fixture rows overwrite, which is the same
 * fixture-beats-group specificity [CueAssignmentResolver.applySpecificity] applies, resolved once
 * here instead of per read.
 *
 * This is what served `ref:{uuid}` resolution before the grammar retired in session 4 — the
 * palettes → Looks migration had preserved each palette's uuid onto its Look so an existing
 * reference kept resolving through here unchanged in the meantime.
 */
class ExpandedLook(
    val snapshot: LookSnapshot,
    val byFixture: Map<String, Map<String, String>>,
    /** Which of [byFixture]'s literals a palette reference resolved to, by the same keys: Include loads them back as references. */
    val referenceBy: Map<String, Map<String, UUID>> = emptyMap(),
) {
    /**
     * [attribute] is canonicalised here rather than trusted from the caller. Both sides of the
     * lookup have to agree, and a silent miss on `colour` vs `rgbColour` is indistinguishable from
     * "this Look doesn't cover the fixture" — so the cheap normalisation (this is a human-rate
     * path, not the tick loop) buys an API that can't be held wrong.
     */
    fun literalFor(fixtureKey: String, attribute: String): String? =
        byFixture[fixtureKey]?.get(canonicalAttributeName(attribute))
}

/**
 * Caches Looks in the form the composer and the reference resolver read, keyed by uuid.
 *
 * Replaces `LookRegistry` and keeps its concurrency design verbatim, because that design was
 * bought with a specific bug. Reads happen on cue apply and on programmer writes — human-rate, not
 * per tick — but they happen per row, so flattening on every read would mean re-expanding a group
 * for every member of it. The cache is filled on miss and dropped wholesale when the inputs change.
 *
 * **Two invalidation triggers, both required:**
 * - [invalidate] after a Look's contents change, so the republish that follows resolves the new
 *   values.
 * - [invalidateAll] when the patch or group membership changes, because a group row's expansion
 *   names member *fixtures*. Without it a Look silently keeps resolving against the old
 *   membership — the failure mode is a fixture added to a group not picking up the Look, which
 *   looks like a Look bug and isn't.
 *
 * [version] increments on every invalidation — twice, once either side of the eviction; see its
 * own KDoc for why both are load-bearing. [PaletteRegistry] is the same idiom one step
 * further on: it versions per template uuid ([PaletteRegistry.versionFor]), because a running
 * effect's colour cache watches its *own* references rather than the whole registry. A Look has no
 * such consumer — an expansion is read at cook, not per tick — so one counter is enough here.
 *
 * Misses are deliberately *not* cached: a dangling reference costs one small query per apply, and
 * caching the absence would need a third invalidation trigger to ever recover.
 */
class LookRegistry(
    private val fixtures: () -> Fixtures,
    private val loader: (UUID) -> LookSnapshot?,
    /** How a row's palette reference resolves per head; null drops reference rows. */
    private val references: () -> PaletteReferences? = { null },
) {
    private val logger = LoggerFactory.getLogger(LookRegistry::class.java)
    private val cache = ConcurrentHashMap<UUID, ExpandedLook>()

    /**
     * Bumped **twice** per invalidation — once on each side of the eviction — and atomic.
     *
     * The pre-eviction bump is [expanded]'s in-flight-load guard; see its KDoc for the
     * permanently-stale-cache race that ordering closes.
     *
     * The post-eviction bump exists for the other direction, and for a different consumer:
     * `CueTriggerManager.TimedFireCook` stamps a memoised cook with this counter. Between the first
     * bump and the eviction this registry reports the **new** version while still serving the
     * **pre-edit** expansion, so a cook landing in that window would be stamped with a version it
     * then keeps matching — a recurring timed layer would republish pre-edit rows over the
     * operator's save, permanently. Bumping again once the eviction has completed makes the
     * settled version strictly greater than any version observable while stale content was still
     * reachable, which is exactly what a stamp needs.
     *
     * `AtomicLong` rather than a `@Volatile var` with `++`, for the reason
     * [uk.me.cormack.lighting7.show.Fixtures.structureVersion] gives: two concurrent invalidations
     * doing a read-modify-write can lose an update *and* momentarily move the counter backwards,
     * which is precisely how a stamped cache revalidates against content that has changed.
     */
    private val versionCounter = java.util.concurrent.atomic.AtomicLong(0L)
    val version: Long get() = versionCounter.get()

    /**
     * The flattened Look, filling the cache on a miss.
     *
     * **The version re-check is not belt-and-braces — without it a stale expansion can be cached
     * permanently.** An invalidation that lands while a load is in flight has nothing to remove
     * (the cache entry doesn't exist yet), so the racing load would insert its pre-edit snapshot
     * *after* the invalidation and every subsequent read would serve it until some unrelated
     * invalidation happened to occur. Concretely: a cue GO resolving a layer on one thread while
     * the operator saves an edit to that Look on another, after which the rig keeps showing the old
     * colour even though the save reported success.
     *
     * [invalidate] bumps [version] *before* evicting, so a bump we fail to observe here implies the
     * eviction is still to come and will drop whatever we cached.
     */
    fun expanded(lookUuid: UUID): ExpandedLook? {
        cache[lookUuid]?.let { return it }
        // Bounded rather than unbounded: invalidations are human-rate, so this settles on the first
        // pass in practice, and a defective loader can't spin here forever.
        repeat(MAX_FILL_ATTEMPTS) {
            val versionBefore = version
            val snapshot = loader(lookUuid) ?: return null
            val expanded = expand(snapshot, fixtures(), references())
            if (version == versionBefore) {
                // putIfAbsent rather than put: a concurrent filler may have won, and handing back
                // one shared instance keeps every reader on the same map identity.
                return cache.putIfAbsent(lookUuid, expanded) ?: expanded
            }
            // Raced an invalidation: this build may predate the edit. Prefer a peer's fresh entry
            // if one landed, else load again.
            cache[lookUuid]?.let { return it }
        }
        // Persistently contended — serve a fresh build without caching it rather than risk pinning
        // a stale one.
        val snapshot = loader(lookUuid) ?: return null
        return expand(snapshot, fixtures(), references())
    }

    fun snapshot(lookUuid: UUID): LookSnapshot? = expanded(lookUuid)?.snapshot

    /** [stored] flattened as the cache would hold it, without caching it: a Look as a write would leave it. */
    fun expandedOf(stored: LookSnapshot): ExpandedLook = expand(stored, fixtures(), references())

    /** The literal this Look holds for one fixture and property, or null when uncovered. */
    fun literalFor(lookUuid: UUID, fixtureKey: String, attribute: String): String? =
        expanded(lookUuid)?.literalFor(fixtureKey, attribute)

    fun invalidate(lookUuid: UUID) {
        // Bump, evict, bump. Neither bump is redundant and they are not interchangeable — see
        // [version]: the first is [expanded]'s in-flight-load guard, the second is what stops a
        // stamp taken over the still-visible pre-edit entry from surviving the eviction.
        versionCounter.incrementAndGet()
        cache.remove(lookUuid)
        versionCounter.incrementAndGet()
    }

    fun invalidateAll() {
        versionCounter.incrementAndGet()
        if (cache.isNotEmpty()) {
            cache.clear()
            logger.debug("look cache cleared")
        }
        versionCounter.incrementAndGet()
    }

    companion object {
        /** Fill attempts before giving up on caching and just serving a fresh build. */
        private const val MAX_FILL_ATTEMPTS = 3

        /**
         * Flatten a snapshot's rows against the live patch. Group rows first, then fixture rows,
         * so a fixture row wins. A literal group row lands on the members with its attribute. Unknown and empty groups contribute nothing — a Look that outlived
         * a group simply drops those members' rows, with no [AssignmentHealth] diagnosis: a Look
         * row cannot hold a reference, so there is nothing left to report as unresolved.
         *
         * An **element row** is keyed by its element key, beside — not under — its parent: the map
         * is `targetKey → rows`, and a cell is a target of its own (busk-further plan, session 1).
         * `Fixtures.untypedGroupableFixture` resolves it for every reader of [ExpandedLook.byFixture].
         */
        internal fun expand(snapshot: LookSnapshot, fixtures: Fixtures, references: PaletteReferences? = null): ExpandedLook {
            val resolved = resolveReferenceRows(snapshot, fixtures, references)
            val byFixture = HashMap<String, MutableMap<String, String>>()
            val referenceBy = HashMap<String, MutableMap<String, UUID>>()

            fun put(fixtureKey: String, attribute: String, value: String, reference: UUID?) {
                val canonical = canonicalAttributeName(attribute)
                byFixture.getOrPut(fixtureKey) { HashMap() }[canonical] = value
                if (reference != null) referenceBy.getOrPut(fixtureKey) { HashMap() }[canonical] = reference
                else referenceBy[fixtureKey]?.remove(canonical)
            }

            for (entry in resolved.rows) {
                if (entry.elementKey != null) continue
                val group = entry.target as? TargetRef.Group ?: continue
                val members = runCatching { fixtures.untypedGroup(group.key) }.getOrNull()
                    ?.fixtures
                    ?.filterIsInstance<Fixture>()
                    ?: continue
                for (member in members.landing(entry)) {
                    entry.forHead(member.key)?.let { (attribute, value) -> put(member.key, attribute, value, entry.reference) }
                }
            }
            for (entry in resolved.rows) {
                val key = entry.elementKey ?: (entry.target as? TargetRef.Fixture ?: continue).key
                put(key, entry.attribute, entry.value, entry.reference)
            }

            return ExpandedLook(resolved, byFixture, referenceBy)
        }

        /**
         * The members [entry], a group row, lands on: for a literal those with its attribute, or every
         * member where none has it, so Include still reports the row. A reference answers per member.
         */
        private fun List<Fixture>.landing(entry: LookRowEntry): List<Fixture> =
            if (entry.byHead != null) this else filter { it.takesAttribute(entry.attribute) }.ifEmpty { this }

        /**
         * [snapshot] with each palette-reference row resolved per head (palette-references plan D2),
         * so the cook, Include and *Apply as values* read literals: a fixture or element row becomes
         * the literal under the property it lands on, and a group row keeps its group target and
         * carries each member's resolution ([LookRowEntry.byHead]), so it composes in its place as a
         * group row and a member's own row still beats it. A head the reference resolves nothing on
         * takes nothing.
         */
        private fun resolveReferenceRows(snapshot: LookSnapshot, fixtures: Fixtures, references: PaletteReferences?): LookSnapshot {
            if (snapshot.rows.none { PaletteReferences.isReference(it.value) }) return snapshot
            val out = ArrayList<LookRowEntry>(snapshot.rows.size)
            val referenced = snapshot.rows.mapNotNull { r ->
                PaletteReferences.uuidOf(r.value)?.let { ((r.elementKey ?: r.target.key) to canonicalAttributeName(r.attribute)) to it }
            }.toMap()
            for (row in snapshot.rows) {
                val paletteUuid = PaletteReferences.uuidOf(row.value)
                if (paletteUuid == null) {
                    if (!PaletteReferences.isReference(row.value)) out += row
                    continue
                }
                if (references == null) continue
                fun PaletteReferences.Resolved.landedOn(head: GroupableFixture) =
                    landed(PaletteReferences.fineReferenced(head, paletteUuid) { referenced[(row.elementKey ?: row.target.key) to it] })
                fun resolvedOn(head: GroupableFixture): Pair<String, String>? =
                    references.resolve(head, row.attribute, paletteUuid).let { r -> r.landedOn(head)?.let { r.attribute to it.serialize() } }
                when (val target = row.target) {
                    is TargetRef.Fixture -> {
                        val head = runCatching { fixtures.untypedGroupableFixture(row.elementKey ?: target.key) }.getOrNull() ?: continue
                        // A parent that takes nothing of the palette lands it on its cells, each an element row.
                        for ((landed, resolved) in references.resolveFanned(head, row.attribute, paletteUuid)) {
                            val literal = resolved.landedOn(landed)?.serialize() ?: continue
                            val elementKey = if (landed === head) row.elementKey else landed.targetKey
                            out += row.copy(attribute = resolved.attribute, value = literal, elementKey = elementKey, reference = paletteUuid)
                        }
                    }
                    is TargetRef.Group -> {
                        val members = runCatching { fixtures.untypedGroup(target.key).fixtures }.getOrNull()
                            ?.filterIsInstance<Fixture>().orEmpty()
                        val byHead = members.mapNotNull { member -> resolvedOn(member)?.let { member.key to it } }.toMap()
                        if (byHead.isNotEmpty()) out += row.copy(byHead = byHead, reference = paletteUuid)
                    }
                }
            }
            return snapshot.copy(rows = out)
        }
    }
}

/**
 * Read one Look, its rows and its effects into a [LookSnapshot]. Opens its own transaction, so it
 * must **not** be called from inside `FxEngine`'s `cueAssignmentsLock`.
 */
internal fun loadLookSnapshot(database: Database, lookUuid: UUID): LookSnapshot? = DbLane.showRead {
    transaction(database) { DaoLook.find { DaoLooks.uuid eq lookUuid }.firstOrNull()?.readSnapshot() }
}

/**
 * This Look as stored now, its rows and effects read afresh so a write earlier in the same
 * transaction is in it. Must be called inside a transaction.
 */
internal fun DaoLook.readSnapshot(): LookSnapshot = LookSnapshot(
    lookId = id.value,
    lookUuid = uuid,
    name = name,
    rows = DaoLookRow.find { DaoLookRows.look eq id }
        .orderBy(DaoLookRows.sortOrder to SortOrder.ASC)
        .mapNotNull { row ->
            // A Look row is always bound, so a row whose discriminator names no known arm
            // is dropped, as loadPaletteSnapshot did. That covers DEFERRED_TARGET_TYPE:
            // it is not a TargetRef arm, so a deferred row written by an older database
            // falls out here rather than reaching the composer with nothing to apply to.
            val target = TargetRef.ofOrNull(row.targetType, row.targetKey) ?: return@mapNotNull null
            LookRowEntry(
                target = target,
                attribute = row.attribute,
                value = row.value,
                fadeDurationMs = row.fadeDuration?.toMillis(),
                elementKey = row.elementKey,
            )
        },
    // The order a press spawns them, so the order they apply.
    effects = DaoLookFxEntity.find { DaoLookFx.look eq id }
        .orderBy(DaoLookFx.sortOrder to SortOrder.ASC, DaoLookFx.id to SortOrder.ASC)
        .mapNotNull { effect ->
            if (effect.targetType == DEFERRED_TARGET_TYPE) {
                snapshotLogger.warn(
                    "Look '{}': effect {} ({}) names no target of its own; dropping it",
                    name, effect.uuid, effect.fxType,
                )
            }
            effect.toFxEntry()
        },
)

private val snapshotLogger = LoggerFactory.getLogger("loadLookSnapshot")

/**
 * A stored Look effect as the registry holds it, or null for one that names no target the desk can
 * parse — [DEFERRED_TARGET_TYPE], which an older database wrote, among them — so it is skipped
 * rather than run on nothing. Must be called inside a transaction.
 */
internal fun DaoLookFxEntity.toFxEntry(): FxEntry? {
    val target = FxTargetsRef.ofOrNull(targetType, targetKey) ?: return null
    return FxEntry(target, toStoredFx())
}

/** This row's settings, without its target. Must be called inside a transaction. */
private fun DaoLookFxEntity.toStoredFx(): StoredFx =
    StoredFx(
        fxType = fxType,
        family = family,
        attribute = attribute,
        cycle = cycle,
        blendMode = blendMode,
        order = order,
        phaseOffset = phaseOffset,
        elementMode = elementMode,
        elementFilter = elementFilter,
        timing = timingOf(timing),
        parameters = parameters,
        speedMasterUuid = speedMasterUuid,
        rateSpeedMasterUuid = rateSpeedMasterUuid,
        ownBpm = ownBpm,
        amount = amount,
        direction = direction,
        runs = runs,
        spread = spread,
        wings = wings,
        segments = segments,
        parts = parts,
        spreadUnit = spreadUnit,
        cycleUnit = cycleUnit,
        start = start,
        uuid = uuid,
    )

/**
 * A stored effect as the generic effect spec the instance factories consume.
 *
 * [uk.me.cormack.lighting7.models.LookFxSpec] already serves as that shared vehicle rather
 * than as anything preset-specific — a cue's ad-hoc effect is converted *into* it before spawning
 * too — so bridging here keeps `createFxInstance` and `resolveTargetForCue` untouched.
 *
 * Carries no target, which is the caller's business: a Look effect's is its own, and a palette's
 * comes from the layer pressing it.
 */
internal fun StoredFx.toFxSpec() = uk.me.cormack.lighting7.models.LookFxSpec(
    fxType = fxType,
    family = family,
    attribute = attribute,
    cycle = cycle,
    blendMode = blendMode,
    order = order,
    phaseOffset = phaseOffset,
    elementMode = elementMode,
    elementFilter = elementFilter,
    timing = timing,
    parameters = parameters,
    speedMasterUuid = speedMasterUuid?.toString(),
    rateSpeedMasterUuid = rateSpeedMasterUuid?.toString(),
    ownBpm = ownBpm,
    amount = amount,
    direction = direction,
    runs = runs,
    spread = spread,
    wings = wings,
    segments = segments,
    parts = parts,
    spreadUnit = spreadUnit,
    cycleUnit = cycleUnit,
    start = start,
)
