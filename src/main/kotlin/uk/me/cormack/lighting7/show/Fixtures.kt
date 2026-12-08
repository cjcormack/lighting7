package uk.me.cormack.lighting7.show

import uk.me.cormack.lighting7.fixture.locate.UnitLocate
import uk.me.cormack.lighting7.fixture.media.FittedMedia
import uk.me.cormack.lighting7.dmx.*
import uk.me.cormack.lighting7.fixture.DmxFixture
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.group.FixtureGroup
import uk.me.cormack.lighting7.fixture.group.GroupBuilder
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.CueRunState
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Every member defaults to a no-op so an implementer overrides only the events it cares about.
 * Without that, each new signal (most recently [scriptListChanged] / [fxDefinitionListChanged],
 * sweep item B5) forces a matching empty override at every existing implementer regardless of
 * whether it's relevant there — a maintenance tax flagged in the B3-B5 sweep review.
 */
interface FixturesChangeListener {
    fun channelsChanged(universe: Universe, changes: Map<Int, UByte>) {}
    fun controllersChanged() {}
    fun fixturesChanged() {}
    /**
     * A load seeded [keys]' channels at their rest (`DbFixtureLoader`), with nothing composed over
     * them: the show republishes them through the cascade so a cue or the programmer holding one wins.
     */
    fun restingChannelsSeeded(keys: Set<CueAssignmentResolver.Key>) {}
    /**
     * A Look was created, renamed or deleted. Collapses what used to be two separate signals
     * (`presetListChanged` and the named palette banks' list frame) now that FX presets and those
     * banks are one entity. A Look's *contents* changing goes through `republishForLookEdit`
     * instead, which invalidates the one Look directly rather than dropping every expansion.
     */
    fun lookListChanged() {}

    /**
     * A template was created, renamed or deleted.
     *
     * A separate signal from [lookListChanged] rather than one "library changed" event, because the
     * two have different consequences: a Look list change invalidates every *expansion* in
     * `LookRegistry` (a Look's group rows are flattened against the patch), while a template list
     * change invalidates only the template cache, which holds nothing patch-shaped. Folding them
     * would make each edit drop the other's cache for no reason.
     *
     * A template's *contents* changing goes through `republishForPaletteEdit` instead, which
     * invalidates the one template directly.
     */
    fun paletteListChanged() {}

    /**
     * A template was **pressed** — applied from any of the four doors — and now carries
     * [lastPressedAt] (ISO-8601).
     *
     * Separate from [paletteListChanged] because the two cost different things: that one is a CRUD
     * signal whose client bridge drops the template, cue and cue-list caches, and a press happens
     * at busking rate. This one carries the whole of what moved, so a client patches rather than
     * refetches — the same argument [cuesRecomposed] makes for being keyed.
     *
     * Not fired for a toggle *off*: a release is not a press. See `PalettePressLog`.
     */
    fun palettePressed(paletteId: Int, lastPressedAt: String) {}

    /**
     * A Look or template contents edit changed what [cueIds] compose to.
     *
     * The *contents* counterpart to [lookListChanged] / [paletteListChanged], and deliberately
     * keyed rather than a bare signal: a retune moves a handful of cues, so naming them lets a
     * client refresh exactly those reads instead of dropping every cue cache — which is the storm
     * the two list signals refuse to be fired for.
     *
     * The ids are **every cue layering the edited record**, not only the live ones
     * `republishForSourceEdit` rebuilt. `GET /cues/{id}/cooked` composes on read, so a dark cue's
     * composed values go stale from the same edit that moves a live one; a client with that cue
     * expanded needs the same refresh.
     */
    fun cuesRecomposed(cueIds: List<Int>) {}
    fun speedMasterListChanged() {}
    fun cueListChanged() {}
    fun cueStackListChanged() {}
    fun cueSlotListChanged() {}

    /**
     * The busk layout of [pageIds] changed: a page was created, renamed, deleted or reordered, its
     * layout written, or a record delete took pads off it. Keyed like [cuesRecomposed] rather than
     * a bare signal because a gesture in edit mode saves the whole page it touched and nothing else.
     */
    fun buskLayoutChanged(pageIds: List<Int>) {}

    /**
     * The busk **rig** changed: a whole-document write, or a group or patch delete that took tiles
     * off it. Payload-free — there is one rig per project (busk-further plan D1), so there is no id
     * to key on; the client re-reads the one document. Not to be confused with [buskLayoutChanged],
     * which names *pages*.
     */
    fun buskRigChanged() {}
    fun patchListChanged() {}
    fun riggingListChanged() {}
    fun stageRegionListChanged() {}
    /** A scene element was created, edited or deleted — through REST or `set_scene`. */
    fun stageElementListChanged() {}
    /** A saved viewpoint was created, edited or deleted. */
    fun stageViewpointListChanged() {}
    /** A script was created, renamed, edited or deleted. */
    fun scriptListChanged() {}
    /** An FX definition (user-created effect) was created, edited or deleted. */
    fun fxDefinitionListChanged() {}
    fun showChanged(projectId: Int, activeStackId: Int?, activeStackName: String?) {}
    /** A cue stack's live cue, armed next, or fade progress changed. */
    fun cueRunStateChanged(runState: CueRunState) {}
    /** A cue's holds changed (`fx/CueHolds.kt`) — taken, let go or restamped. The frame is `cueHolds.state`. */
    fun cueHoldsChanged() {}
    fun promptBookChanged() {}
    /**
     * A project's own row changed — its name, description or stage bounding box. Keyed by
     * [projectId] because the REST edit can name any project, not only the current one.
     */
    fun projectDetailsChanged(projectId: Int) {}
    /** A run of [projectId]'s was written, changed or deleted (show-time plan §3); any project's, as above. */
    fun showRunsChanged(projectId: Int) {}
}

/**
 * @param mockOutput `dmx.mock`: every Art-Net universe [DbFixtureLoader] builds sends nothing to the
 *   network, while still fading and reporting its channels as a live one does.
 */
class Fixtures(val mockOutput: Boolean = false) {
    private val registerLock = ReentrantReadWriteLock()

    /**
     * Bumped whenever the fixture / group / controller register is rebuilt, so callers can
     * cache anything derived from it and re-derive lazily on a mismatch. `FxEngine`'s
     * per-effect target expansion is the one consumer; the idiom mirrors
     * [uk.me.cormack.lighting7.fx.FxEngine] binding itself to
     * [uk.me.cormack.lighting7.fx.SpeedMasterBank.version].
     *
     * A version rather than a [FixturesChangeListener] on purpose. [register] fires its
     * listeners *outside* the write lock, so an evict-on-signal cache has a window where a
     * reader sees the new register and the old cached value; and `changeListeners` is iterated
     * without a lock (copy-on-write, so safely, but not atomically with the register). Bumping here,
     * inside the write lock, has neither problem, and needs no re-attach when a project switch
     * replaces the whole `Show`.
     *
     * **Read this before the register lookups it stamps, never after.** In that order the only
     * race is stamping a *stale* version onto an expansion built from the new register, which
     * self-heals on the next read. The reverse — a new version stamped onto an old expansion —
     * cannot happen, because the bump is published only after the mutation completes, and the
     * register is unreachable while the writer holds the lock.
     *
     * Atomic rather than a `@Volatile var` with `++`, because [patchListChanged] bumps it
     * without taking the lock: two concurrent patch edits doing a read-modify-write can lose an
     * update *and* momentarily move the version backwards, which would turn a stale expansion
     * into a valid-looking one.
     */
    private val structureVersionCounter = java.util.concurrent.atomic.AtomicLong(0L)
    val structureVersion: Long get() = structureVersionCounter.get()
    private val controllerRegister: MutableMap<String, DmxController> = mutableMapOf()
    private val controllerChannelChangeListeners: MutableMap<String, ChannelChangeListener> = mutableMapOf()

    private val fixtureRegister: MutableMap<String, Fixture> = mutableMapOf()
    private val groupRegister: MutableMap<String, FixtureGroup<*>> = mutableMapOf()

    /**
     * Patch fields not consumed during fixture instantiation but needed by REST consumers,
     * cached here so [Fixture.details] can return them without re-querying the DB.
     */
    data class FixturePatchMetadata(
        val gelCode: String?,
        /** The patch's `infrastructure` flag — see `DaoFixturePatches.infrastructure`. */
        val infrastructure: Boolean = false,
        /** The patch's own fitted media (`DaoFixturePatches.media`): what the template resolver's
         *  wheel snap reads the unit's colours from. A placement's is not here — its DMX is the
         *  patch's, so a snap can answer for one unit only, and the patch is the fixture's own. */
        val media: FittedMedia? = null,
        /** The patch's stored locate (`DaoFixturePatches.locate`, through a show's Focus override):
         *  the pan and tilt Locate points each unit at. Empty is none. */
        val locate: List<UnitLocate> = emptyList(),
    )
    private val patchMetadataRegister: MutableMap<String, FixturePatchMetadata> = mutableMapOf()

    // Channel-to-fixture mapping: "universe:channel" -> ChannelMapping
    data class ChannelMapping(
        val fixtureKey: String,
        val fixtureName: String,
        val description: String
    )
    private val channelMappings: MutableMap<String, ChannelMapping> = mutableMapOf()

    private fun channelMappingKey(universe: Universe, channel: Int) = "${universe.universe}:$channel"

    /**
     * Copy-on-write, because it is iterated outside [registerLock] (see [structureVersion]) while a
     * project switch's collector registers the services on it from another thread: a plain list threw
     * `ConcurrentModificationException` out of the next switch's `register` when two switches came close
     * together. Registration is rare and iteration constant, which is the trade copy-on-write makes.
     */
    private val changeListeners: MutableList<FixturesChangeListener> = java.util.concurrent.CopyOnWriteArrayList()

    class FixturesWithTransaction(@PublishedApi internal val baseFixtures: Fixtures, val transaction: ControllerTransaction) {
        val controllers: List<DmxController> get () = baseFixtures.controllers
        val fixtures: List<Fixture> get() = baseFixtures.fixtures.map { wrappedFixture(it) }

        var customChangedChannels: Map<Universe, Map<Int, UByte>>? = null

        // Per-transaction fixture wrapper cache. Without this, an FX tick that touches 168
        // fixtures ends up allocating a fresh wrapped fixture per lookup — each wrap clones
        // 10+ DMX property objects. Cached per key within the lifetime of this transaction.
        // Not thread-safe: callers must hold `baseFixtures.registerLock` for the outer lookup,
        // and a given `FixturesWithTransaction` is scoped to a single FX tick coroutine.
        private val wrappedFixtureCache = HashMap<String, Fixture>()
        private val wrappedElementCache = HashMap<String, GroupableFixture>()

        private fun wrappedFixture(fixture: Fixture): Fixture =
            wrappedFixtureCache.getOrPut(fixture.key) { fixture.withTransaction(transaction) }

        fun controller(universe: Universe): DmxController = baseFixtures.controller(universe)

        /** [Fixtures.fittedMediaFor], read off the register this transaction wraps. */
        fun fittedMediaFor(fixtureKey: String): FittedMedia? = baseFixtures.fittedMediaFor(fixtureKey)

        fun untypedFixture(key: String): Fixture = baseFixtures.registerLock.read {
            val base = baseFixtures.fixtureRegister[key] ?: error("Fixture '$key' not found")
            wrappedFixture(base)
        }

        /**
         * Look up a fixture or fixture element by key.
         *
         * First checks the fixture register for a direct match. If not found,
         * attempts to resolve the key as a fixture element by finding a parent
         * fixture whose key is a prefix, checking if it implements [MultiElementFixture],
         * and returning the matching element.
         *
         * @param key The fixture key or element key (e.g. "quad-mover-1.head-0")
         * @return The fixture or element, bound to this transaction
         * @throws IllegalStateException if no matching fixture or element is found
         */
        fun untypedGroupableFixture(key: String): GroupableFixture = baseFixtures.registerLock.read {
            val base = baseFixtures.fixtureRegister[key]
            if (base != null) return@read wrappedFixture(base)

            wrappedElementCache.getOrPut(key) {
                val element = baseFixtures.resolveElement(key)
                    ?: error("Fixture or element '$key' not found")
                element.withTransaction(transaction)
            }
        }

        inline fun <reified T: Fixture> fixture(key: String): T {
            return untypedFixture(key) as T
        }

        /**
         * Get all registered typed fixture groups.
         */
        val groups: List<FixtureGroup<*>> get() = baseFixtures.groups.map { it.withTransaction(transaction) }

        /**
         * Get a typed fixture group by name (untyped version).
         */
        fun untypedGroup(name: String): FixtureGroup<*> = baseFixtures.untypedGroup(name).withTransaction(transaction)

        /**
         * Get a typed fixture group by name.
         */
        inline fun <reified T : Fixture> group(name: String): FixtureGroup<T> = baseFixtures.group<T>(name).withTransaction(transaction)
    }

    fun withTransaction(transaction: ControllerTransaction): FixturesWithTransaction = FixturesWithTransaction(this, transaction)

    val controllers: List<DmxController> get () = registerLock.read {
        controllerRegister.values.toList()
    }
    val fixtures: List<Fixture> get() = registerLock.read {
        fixtureRegister.values.toList()
    }

    private fun Universe.controllerKey(): String {
        return "$subnet:$universe"
    }

    fun controller(universe: Universe): DmxController = registerLock.read {
        val controllerKey = universe.controllerKey()
        checkNotNull(controllerRegister[controllerKey]) { "Controller '$controllerKey' not found" }
    }

    /**
     * Stop every registered controller's transmission loop, releasing its thread and socket.
     *
     * For teardown paths that do *not* go through `register(removeUnused = true)` — notably
     * `Show.close()`, which `State.shutdown()` calls directly. Project switch already closes
     * controllers via the register path; [ArtNetController.close] is idempotent, so the
     * overlap is harmless. The register is left populated: this ends transmission, it does
     * not unpatch the rig.
     */
    fun closeControllers() = registerLock.read {
        controllerRegister.values.forEach { controller ->
            if (controller is ArtNetController) runCatching { controller.close() }
        }
    }

    /**
     * Controller for [universe], or `null` if none is registered. For callers that can
     * legitimately run against a universe the current patch no longer covers — e.g. a
     * parked-channel row left behind by a patch edit — where a missing controller is a
     * no-op rather than a programming error.
     */
    fun controllerOrNull(universe: Universe): DmxController? = registerLock.read {
        controllerRegister[universe.controllerKey()]
    }

    fun untypedFixture(key: String): Fixture = registerLock.read {
        checkNotNull(fixtureRegister[key]) { "Fixture '$key' not found" }
    }

    /** The fixture keyed [key], or null where none is patched. */
    fun fixtureOrNull(key: String): Fixture? = registerLock.read { fixtureRegister[key] }

    /**
     * Look up a fixture or fixture element by key.
     *
     * First checks the fixture register for a direct match. If not found,
     * attempts to resolve the key as a fixture element by finding a parent
     * fixture whose key is a prefix, checking if it implements [MultiElementFixture],
     * and returning the matching element.
     *
     * @param key The fixture key or element key (e.g. "quad-mover-1.head-0")
     * @return The fixture or element
     * @throws IllegalStateException if no matching fixture or element is found
     */
    fun untypedGroupableFixture(key: String): GroupableFixture = registerLock.read {
        // First, try direct fixture lookup
        fixtureRegister[key]?.let { return@read it }

        // Try to resolve as an element key
        resolveElement(key) ?: error("Fixture or element '$key' not found")
    }

    /**
     * Resolve an element key to its [GroupableFixture] by searching parent fixtures.
     *
     * Element keys follow the convention "parent-key.suffix" where the suffix
     * identifies the element within the parent (e.g. "head-0", "element-1").
     *
     * Must be called within a read lock on [registerLock].
     *
     * @param elementKey The element key to resolve
     * @return The matching element, or null if not found
     */
    internal fun resolveElement(elementKey: String): GroupableFixture? {
        // Find a parent fixture whose key is a prefix of the element key
        val dotIndex = elementKey.lastIndexOf('.')
        if (dotIndex <= 0) return null

        val parentKey = elementKey.substring(0, dotIndex)
        val parent = fixtureRegister[parentKey] ?: return null

        if (parent !is MultiElementFixture<*>) return null

        // Search elements for a matching key
        return parent.elements.firstOrNull { element ->
            element.elementKey == elementKey
        }
    }

    inline fun <reified T: Fixture> fixture(key: String): T {
        return untypedFixture(key) as T
    }

    /**
     * Get all registered typed fixture groups.
     */
    val groups: List<FixtureGroup<*>> get() = registerLock.read {
        groupRegister.values.toList()
    }

    /**
     * Get channel-to-fixture mappings organized by universe.
     * Returns Map<universe, Map<channel, ChannelMapping>>
     */
    fun getChannelMappings(): Map<Int, Map<Int, ChannelMapping>> = registerLock.read {
        channelMappingsByUniverse()
    }

    /**
     * The fixture list and the channel mappings from **one** read of the register, stamped
     * with the [structureVersion] they were read at — for a caller that joins the two, as the
     * channel-mapping frame does (every address's `attributes` comes from walking the fixtures,
     * then lands on that address's mapping). Two separate reads could straddle a [register]
     * and pair one register's keys with the other's mappings.
     *
     * The version is read under the lock, which is safe in either order: [register] bumps it
     * inside the write lock, after the mutation, so no reader can see the two disagree.
     */
    fun channelMappingSnapshot(): ChannelMappingSnapshot = registerLock.read {
        ChannelMappingSnapshot(structureVersion, fixtureRegister.values.toList(), channelMappingsByUniverse())
    }

    /** What [channelMappingSnapshot] read, and the [structureVersion] it was read at. */
    data class ChannelMappingSnapshot(
        val version: Long,
        val fixtures: List<Fixture>,
        val mappings: Map<Int, Map<Int, ChannelMapping>>,
    )

    /** Callers must hold [registerLock]. */
    private fun channelMappingsByUniverse(): Map<Int, Map<Int, ChannelMapping>> =
        channelMappings.entries
            .groupBy { it.key.split(":")[0].toInt() }
            .mapValues { (_, entries) ->
                entries.associate { it.key.split(":")[1].toInt() to it.value }
            }

    /**
     * Get a typed fixture group by name (untyped version).
     */
    fun untypedGroup(name: String): FixtureGroup<*> = registerLock.read {
        checkNotNull(groupRegister[name]) { "Fixture group '$name' not found" }
    }

    /**
     * Get a typed fixture group by name.
     *
     * @throws IllegalStateException if the group doesn't exist or doesn't match the type
     */
    inline fun <reified T : Fixture> group(name: String): FixtureGroup<T> {
        val group = untypedGroup(name)
        return group.requireCapable()
    }

    /**
     * Get the names of all groups that contain a fixture with the given key.
     */
    fun groupsForFixture(fixtureKey: String): List<String> = registerLock.read {
        groupRegister.values
            .filter { group -> group.allMembers.any { member -> member.key == fixtureKey } }
            .map { it.name }
    }

    fun patchMetadataFor(fixtureKey: String): FixturePatchMetadata? = registerLock.read {
        patchMetadataRegister[fixtureKey]
    }

    /**
     * The fitted media of the patch keyed [fixtureKey] — what [PaletteResolver][uk.me.cormack.lighting7.fx.PaletteResolver]
     * and Locate resolve a loadable setting's options through. Null for nothing fitted, a cell
     * key, a Hue fixture or an unknown key: every option its stock.
     */
    fun fittedMediaFor(fixtureKey: String): FittedMedia? = patchMetadataFor(fixtureKey)?.media

    /**
     * The stored locate of the patch keyed [fixtureKey] (venue-visit plan D6) — what
     * [LocateValueResolver][uk.me.cormack.lighting7.fx.LocateValueResolver] points each unit at. Empty
     * for none, a cell key (ask with its parent's), a Hue fixture or an unknown key.
     */
    fun storedLocateFor(fixtureKey: String): List<UnitLocate> = patchMetadataFor(fixtureKey)?.locate.orEmpty()

    /**
     * Whether the fixture keyed [fixtureKey] is patched as infrastructure. False for a key with no
     * patch metadata (a Hue fixture, an element key, an unknown key) — infrastructure is a property
     * of a patched head, never of one of its cells.
     */
    fun isInfrastructure(fixtureKey: String): Boolean = patchMetadataFor(fixtureKey)?.infrastructure == true

    /**
     * The fixtures an operator is offered: every registered fixture but an infrastructure one, in
     * register order. One read lock for the whole pass, where filtering [fixtures] through
     * [isInfrastructure] would take one per fixture.
     */
    val operatorFixtures: List<Fixture> get() = registerLock.read {
        fixtureRegister.values.filterNot { patchMetadataRegister[it.key]?.infrastructure == true }
    }

    /** Every infrastructure fixture's key, under one read lock — for a caller that partitions a list. */
    fun infrastructureKeys(): Set<String> = registerLock.read {
        patchMetadataRegister.filterValues { it.infrastructure }.keys.toSet()
    }

    /**
     * Tell listeners the fixture list's *contents* changed without the register changing — a patch
     * flag `GET /fixtures` carries (`infrastructure`) was flipped on the metadata-only path. The
     * same `fixturesChanged` a rebuild ends with, so every window refetches its list, without
     * tearing down and recreating every controller to get it. No [structureVersion] bump: nothing a
     * target expands to has moved.
     */
    fun announceFixturesChanged() {
        changeListeners.forEach { it.fixturesChanged() }
    }

    fun restingChannelsSeeded(keys: Set<CueAssignmentResolver.Key>) {
        if (keys.isNotEmpty()) changeListeners.forEach { it.restingChannelsSeeded(keys) }
    }

    /** Used by the metadata-only PUT fast path to refresh the cache without a fixtures rebuild. */
    fun setPatchMetadata(fixtureKey: String, metadata: FixturePatchMetadata): Unit = registerLock.write {
        patchMetadataRegister[fixtureKey] = metadata
    }

    fun lookListChanged() {
        changeListeners.forEach {
            it.lookListChanged()
        }
    }

    fun paletteListChanged() {
        changeListeners.forEach {
            it.paletteListChanged()
        }
    }

    fun palettePressed(paletteId: Int, lastPressedAt: String) {
        changeListeners.forEach {
            it.palettePressed(paletteId, lastPressedAt)
        }
    }

    fun cuesRecomposed(cueIds: List<Int>) {
        changeListeners.forEach {
            it.cuesRecomposed(cueIds)
        }
    }

    fun cueListChanged() {
        changeListeners.forEach {
            it.cueListChanged()
        }
    }

    fun cueStackListChanged() {
        changeListeners.forEach {
            it.cueStackListChanged()
        }
    }

    fun cueSlotListChanged() {
        changeListeners.forEach {
            it.cueSlotListChanged()
        }
    }

    fun buskLayoutChanged(pageIds: List<Int>) {
        changeListeners.forEach {
            it.buskLayoutChanged(pageIds)
        }
    }

    fun buskRigChanged() {
        changeListeners.forEach {
            it.buskRigChanged()
        }
    }

    fun patchListChanged() {
        // Strictly redundant — every patch, group or universe edit that can change what a
        // target expands to also runs `DbFixtureLoader.loadFixtures` → [register], which bumps.
        // Kept because it costs one re-derivation per effect and removes the need to keep
        // proving that redundancy holds. It does mean a metadata-only edit, or an edit to a
        // project that isn't current, drops the expansions for nothing.
        //
        // No lock: nothing here mutates the register, and taking the write lock would stall
        // every FX tick's fixture lookup for the duration of a REST call.
        structureVersionCounter.incrementAndGet()
        changeListeners.forEach {
            it.patchListChanged()
        }
    }

    fun riggingListChanged() {
        changeListeners.forEach {
            it.riggingListChanged()
        }
    }

    fun stageRegionListChanged() {
        changeListeners.forEach {
            it.stageRegionListChanged()
        }
    }

    fun stageElementListChanged() {
        changeListeners.forEach {
            it.stageElementListChanged()
        }
    }

    fun stageViewpointListChanged() {
        changeListeners.forEach {
            it.stageViewpointListChanged()
        }
    }

    fun speedMasterListChanged() {
        changeListeners.forEach {
            it.speedMasterListChanged()
        }
    }

    fun scriptListChanged() {
        changeListeners.forEach {
            it.scriptListChanged()
        }
    }

    fun fxDefinitionListChanged() {
        changeListeners.forEach {
            it.fxDefinitionListChanged()
        }
    }

    fun showChanged(projectId: Int, activeStackId: Int?, activeStackName: String?) {
        changeListeners.forEach {
            it.showChanged(projectId, activeStackId, activeStackName)
        }
    }

    fun cueRunStateChanged(runState: CueRunState) {
        changeListeners.forEach {
            it.cueRunStateChanged(runState)
        }
    }

    fun cueHoldsChanged() {
        changeListeners.forEach { it.cueHoldsChanged() }
    }

    fun promptBookChanged() {
        changeListeners.forEach {
            it.promptBookChanged()
        }
    }

    fun projectDetailsChanged(projectId: Int) {
        changeListeners.forEach {
            it.projectDetailsChanged(projectId)
        }
    }

    fun showRunsChanged(projectId: Int) {
        changeListeners.forEach { it.showRunsChanged(projectId) }
    }

    interface FixtureRegisterer {
        fun addController(controller: DmxController): DmxController
        fun <T: Fixture> addFixture(fixture: T): T

        /**
         * Register a typed fixture group.
         */
        fun <T : GroupableFixture> addGroup(group: FixtureGroup<T>): FixtureGroup<T>

        /**
         * Create and register a typed fixture group using a DSL builder.
         */
        fun <T : GroupableFixture> createGroup(name: String, block: GroupBuilder<T>.() -> Unit): FixtureGroup<T>

        fun setPatchMetadata(fixtureKey: String, metadata: FixturePatchMetadata)
    }

    /** One [register] at a time, end to end: its close-and-wait runs outside [registerLock]. */
    private val registerSerial = Any()

    fun register(removeUnused: Boolean = true, block: FixtureRegisterer.() -> Unit) {
        synchronized(registerSerial) { registerSerially(removeUnused, block) }
        // Outside [registerSerial]: a listener is free to do anything, including reach another
        // thread that is itself waiting to register.
        changeListeners.forEach {
            it.controllersChanged()
            it.fixturesChanged()
        }
    }

    private fun registerSerially(removeUnused: Boolean, block: FixtureRegisterer.() -> Unit) {
        val registerer: FixtureRegisterer = object : FixtureRegisterer {
            override fun addController(controller: DmxController): DmxController {
                val controllerKey = controller.universe.controllerKey()

                val listener = channelChangeHandlerForController(controller)
                controllerChannelChangeListeners[controllerKey] = listener

                when (controller) {
                    is ArtNetController -> controller.registerListener(listener)
                    is MockDmxController -> {} // Mock doesn't need listeners
                    is AsyncTestDmxController -> {} // Test fake doesn't need listeners
                }

                controllerRegister[controllerKey] = controller

                return controller
            }

            override fun <T : Fixture> addFixture(fixture: T): T {
                fixtureRegister[fixture.key] = fixture

                // Build channel-to-fixture mapping for DMX fixtures
                if (fixture is DmxFixture) {
                    fixture.channelDescriptions().forEach { (channel, description) ->
                        channelMappings[channelMappingKey(fixture.universe, channel)] = ChannelMapping(
                            fixtureKey = fixture.key,
                            fixtureName = fixture.fixtureName,
                            description = description
                        )
                    }
                }

                return fixture
            }

            override fun <T : GroupableFixture> addGroup(group: FixtureGroup<T>): FixtureGroup<T> {
                groupRegister[group.name] = group
                return group
            }

            override fun <T : GroupableFixture> createGroup(name: String, block: GroupBuilder<T>.() -> Unit): FixtureGroup<T> {
                val group = GroupBuilder<T>(name).apply(block).build()
                return addGroup(group)
            }

            override fun setPatchMetadata(fixtureKey: String, metadata: FixturePatchMetadata) {
                patchMetadataRegister[fixtureKey] = metadata
            }
        }

        if (removeUnused) {
            // Stop every outgoing transmitter, releasing its thread and socket: a controller dropped
            // from the register but left running keeps its own transport open and, output being a
            // continuous stream, keeps broadcasting its stale buffer to the very universe its
            // replacement is about to take over — one more fighting transmitter per rebuild, and a
            // rebuild happens on every patch edit. Mock and test controllers have nothing to stop.
            //
            // And wait for each one's last frame *before* [block] can build the replacements, which
            // start streaming the moment they are constructed: otherwise an old controller's final
            // frame (sent from its own thread as the cancel lands) can follow its successor's first,
            // putting the old buffer back on the rig for a frame. The wait is outside the lock because
            // that final frame calls the channel listener, which takes the read lock — which is why
            // [registerSerial] keeps a second `register` from slipping in between.
            val outgoing = registerLock.write {
                controllerRegister.mapNotNull { (controllerKey, controller) ->
                    (controller as? ArtNetController)?.also {
                        controllerChannelChangeListeners[controllerKey]?.let(it::unregisterListener)
                        it.close()
                    }
                }
            }
            outgoing.forEach { it.awaitClosed() }
        }

        registerLock.write {
            if (removeUnused) {
                controllerRegister.clear()
                fixtureRegister.clear()
                groupRegister.clear()
                channelMappings.clear()
                patchMetadataRegister.clear()
            }

            block(registerer)

            // Inside the write lock and *after* the mutation — see [structureVersion]. Bumping
            // first would let a reader take the new version, then build against the old
            // register, and stamp the stale result as current.
            structureVersionCounter.incrementAndGet()
        }
    }

    private fun channelChangeHandlerForController(controller: DmxController): ChannelChangeListener {
        return object : ChannelChangeListener {
            override fun channelsChanged(changes: Map<Int, UByte>) {
                registerLock.read {
                    changeListeners.forEach {
                        it.channelsChanged(controller.universe, changes)
                    }
                }
            }
        }
    }

    fun registerListener(listener: FixturesChangeListener): Unit = registerLock.write {
        if (!changeListeners.contains(listener)) {
            changeListeners += listener
        }
    }

    fun unregisterListener(listener: FixturesChangeListener): Unit = registerLock.write {
        changeListeners.remove(listener)
    }
}
