package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.ParkManager
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.dmx.DmxColour
import uk.me.cormack.lighting7.fixture.dmx.DmxWhiteMixColour
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.show.Fixtures

/**
 * Transmits composed layer state (Layer 2 → Layer 4 → Layer 5 fallback) to the DMX
 * controllers — the publish half of the FX engine, extracted from [FxEngine] (sweep item E1).
 *
 * Two publish shapes share the machinery: [publishCascadeForKeys] repaints a caller-supplied
 * key set (programmer writes/clears, blind toggles), and [publishCueLayerToControllers]
 * walks the before/after diff of a Layer 4 republish. Both skip keys a running effect covers
 * (the tick pass paints those) and fully-parked targets (park wins at transmit regardless).
 */
class CascadePublisher internal constructor(
    private val fixtures: Fixtures,
    private val layerResolver: LayerResolver,
    /** Layer 1 park query — see [FxEngine]'s constructor doc for the semantics. */
    private val parkManager: ParkManager?,
    /**
     * The (fixtureKey, attribute) pairs running effects cover, cached by the engine on
     * its effect-list epoch — see `FxEngine.coveredByRunningFx`.
     */
    private val coveredByRunningFx: () -> Set<Pair<String, String>>,
    private val throttle: FxLogThrottle,
) {
    // The Layer 4 publish lock (the engine's old `cueAssignmentsLock`). Serialises every
    // composed-state publish: [CueAssignmentLayer]'s "mutate map + republish flat snapshot"
    // steps must be atomic against each other, and a cascade publish must not race a
    // concurrent Layer 4 republish or fade-weight update reading the same `cueLayerState`.
    // Tick-loop reads go through [LayerResolver.fallbackFor]'s `@Volatile` snapshot and stay
    // lock-free.
    @PublishedApi internal val lock = Any()

    /**
     * Run [block] under the Layer 4 publish lock. Reentrant (a plain monitor). Inline so the
     * ~62 fps crossfade tick's `updateFadeWeights` doesn't allocate a lambda (and `Ref` boxes
     * for its captured accumulators) per frame.
     */
    internal inline fun <T> locked(block: () -> T): T = synchronized(lock, block)

    /**
     * Transmit the composed cascade fallback (cue layer → programmer → baseline) for each
     * affected (fixtureKey, attribute) key. Same publish machinery as
     * [publishCueLayerToControllers], scoped to a caller-supplied key set rather than the
     * full Layer 4 diff.
     *
     * Skips keys a currently-running effect covers and fully-parked targets. The
     * effect-covered skip stays valid with the programmer above effects because the tick's
     * reset pass is programmer-aware: it repaints suppressed keys with programmer values
     * within one frame (≤20 ms) — the consequence is that writes/clears on effect-covered
     * keys settle on the next tick and do **not** fade.
     *
     * Takes the publish lock itself, so it doesn't race a concurrent Layer 4 republish or
     * fade-weight update reading the same `cueLayerState`.
     *
     * [fadeMs] > 0 drives the per-channel [uk.me.cormack.lighting7.dmx.TickerState] ramp
     * for the uncovered keys this publish writes; [perKeyFadeMs] overrides it for the keys
     * it names.
     */
    internal fun publishCascadeForKeys(
        keys: Set<CueAssignmentResolver.Key>,
        fadeMs: Long = 0,
        perKeyFadeMs: Map<CueAssignmentResolver.Key, Long> = emptyMap(),
    ): Unit = locked {
        if (keys.isEmpty()) return@locked

        val coveredByFx = coveredByRunningFx()

        if (coveredByFx.isNotEmpty() &&
            keys.all { (it.targetKey to it.attribute) in coveredByFx }) {
            return@locked
        }

        val transaction = ControllerTransaction(fixtures.controllers)
        val fixturesWithTx = fixtures.withTransaction(transaction)
        var wrote = false

        for (key in keys) {
            if ((key.targetKey to key.attribute) in coveredByFx) continue

            val fixture = try {
                fixturesWithTx.untypedGroupableFixture(key.targetKey)
            } catch (e: Exception) {
                throttle.log("cascade-missing-${key.targetKey}", e) {
                    "FX engine: cascade publish could not find fixture '${key.targetKey}'"
                }
                continue
            }

            val target = inferTargetForAttribute(fixture, key) ?: continue
            if (allChannelsParked(target, fixture)) continue

            try {
                val fallback = layerResolver.fallbackFor(target, fixture, key.targetKey)
                target.resetToFallback(fixture, fallback, perKeyFadeMs[key] ?: fadeMs)
                wrote = true
                republishStrobeOver(key.attribute, fixture, key.targetKey)
            } catch (e: Exception) {
                throttle.log("cascade-publish-${key.targetKey}.${key.attribute}", e) {
                    "FX engine: failed to publish cascade for ${key.targetKey}.${key.attribute}"
                }
            }
        }

        if (wrote) transaction.apply()
    }

    /**
     * Transmit the composed Layer 2 → Layer 4 → Layer 5 fallback for every property whose
     * cue-layer state changed. Without this, cues that contribute only property assignments
     * (no effects) never paint the stage — the tick loop early-returns when no effects are
     * running, and the effect-reset pass is the only other site that writes the composed
     * cascade onto controllers.
     *
     * Walks the union of (fixtureKey, attribute) keys from the before and after cue-layer
     * snapshots' indexes, without materialising a union key set — crossfade ticks run this
     * per frame. Skips keys a currently-running effect covers (the effect tick will paint
     * them; the set comes from [coveredByRunningFx], cached until the effect list or
     * fixture register moves) and fully-parked targets (park wins at transmit regardless).
     * Otherwise opens a single [ControllerTransaction] and writes the resolved fallback via
     * [FxTarget.resetToFallback] — same mechanism the tick loops' reset pass uses.
     *
     * Release semantics: when a key is in [before] but not [after],
     * [LayerResolver.fallbackFor] naturally falls through to the programmer (Layer 2, sticky
     * direct writes included) then Layer 5 (baseline), so the channel releases to whatever's
     * underneath rather than to zero.
     *
     * Callers hold the publish lock (via [locked]). The controller write is in-memory
     * buffering on the transaction; the actual transmit-side work is quick enough that
     * running it under the lock is fine — mirrors the pattern in the `updateChannel` handler
     * which also writes through to the controller synchronously.
     *
     * @param honourRowFades whether the winning rows' own `fadeDurationMs` may ramp this
     *   publish — see `CueAssignmentLayer.republishAssignments` for who may pass true.
     * @param restage one fade for every key this publish moves, released keys included, in place
     *   of the rows' own: *Update stage* taking a live cue to its new cook over the cue's fade
     *   ([CueAssignmentLayer.restageAssignments]), and Move in dark moving or releasing a head over
     *   its move time ([CueAssignmentLayer.setContributorAssignments]). Null for every other publish.
     */
    internal fun publishCueLayerToControllers(
        before: LayerResolver.CueLayerSnapshot,
        after: LayerResolver.CueLayerSnapshot,
        honourRowFades: Boolean,
        restage: TransmitFade? = null,
    ) {
        val beforeIndex = before.index
        val afterIndex = after.index
        if (beforeIndex.isEmpty() && afterIndex.isEmpty()) return

        val coveredByFx = coveredByRunningFx()
        // Empty for every cue whose rows asked for no fade, which is the common case — so the
        // compound-key allocation `publishKey` otherwise avoids is skipped entirely rather than
        // done and discarded.
        val rowFades = if (honourRowFades) after.fadeDurations else emptyMap()

        val transaction = ControllerTransaction(fixtures.controllers)
        val fixturesWithTx = fixtures.withTransaction(transaction)
        var wrote = false

        fun publishKey(
            fixtureKey: String,
            attribute: String,
            beforeValue: CueAssignmentResolver.AttributeValue?,
            afterValue: CueAssignmentResolver.AttributeValue?,
        ) {
            // Skip keys whose composed Layer 4 value didn't actually change. Crossfade ticks
            // call republish at ~60 fps; mid-fade the eased weight often quantises to the
            // same UByte for several ticks in a row, and any cue not involved in the fade
            // keeps a constant composed value the whole way through. Equality is a cheap
            // data-class check.
            if (beforeValue == afterValue) return
            if ((fixtureKey to attribute) in coveredByFx) return

            val typeSource = afterValue ?: beforeValue ?: return
            val target = resolveTargetForCueLayerKey(fixtureKey, attribute, typeSource)

            try {
                val fixture = fixturesWithTx.untypedGroupableFixture(fixtureKey)
                if (allChannelsParked(target, fixture)) return
                val fallback = layerResolver.fallbackFor(target, fixture, fixtureKey)
                // A released key (`afterValue == null`) snaps: its fade belonged to the row that
                // has just stopped contributing, and what it releases *to* is whatever sits
                // underneath — not something that row gets to time. A restage times the whole
                // cue, released keys with the rest.
                val fadeMs = when {
                    restage != null -> restage.durationMs
                    rowFades.isEmpty() || afterValue == null -> 0L
                    else -> rowFades[CueAssignmentResolver.Key.fixture(fixtureKey, attribute)] ?: 0L
                }
                target.resetToFallback(fixture, fallback, fadeMs, restage?.curve ?: EasingCurve.LINEAR)
                wrote = true
                republishStrobeOver(attribute, fixture, fixtureKey)
            } catch (e: Exception) {
                throttle.log("layer4-publish-$fixtureKey.$attribute", e) {
                    "FX engine: failed to publish Layer 4 for $fixtureKey.$attribute"
                }
            }
        }

        for ((fixtureKey, afterAttributes) in afterIndex) {
            val beforeAttributes = beforeIndex[fixtureKey]
            for ((attribute, afterValue) in afterAttributes) {
                publishKey(fixtureKey, attribute, beforeAttributes?.get(attribute), afterValue)
            }
        }
        // Keys present before but released in this publish. `position` shares its channels with the
        // head's own pan and tilt keys, so a release of either is followed by whichever still stand.
        var repointed: LinkedHashSet<String>? = null
        for ((fixtureKey, beforeAttributes) in beforeIndex) {
            val afterAttributes = afterIndex[fixtureKey]
            for ((attribute, beforeValue) in beforeAttributes) {
                if (afterAttributes?.containsKey(attribute) != true) {
                    publishKey(fixtureKey, attribute, beforeValue, null)
                    if (!afterAttributes.isNullOrEmpty() && attribute in positionAttributes(fixtureKey)) {
                        (repointed ?: LinkedHashSet<String>().also { repointed = it }) += fixtureKey
                    }
                }
            }
        }
        for (fixtureKey in repointed.orEmpty()) {
            val afterAttributes = afterIndex[fixtureKey] ?: continue
            for (attribute in positionAttributes(fixtureKey)) {
                publishKey(fixtureKey, attribute, null, afterAttributes[attribute])
            }
        }

        if (wrote) transaction.apply()
    }

    /** Put back the strobe standing on [attribute]'s own channel, which a write of [attribute] has just covered. */
    private fun republishStrobeOver(attribute: String, fixture: GroupableFixture, fixtureKey: String) {
        val strobe = layerResolver.strobeOver(attribute, fixture, fixtureKey) ?: return
        strobe.resetToFallback(fixture, layerResolver.fallbackFor(strobe, fixture, fixtureKey))
    }

    /** The attributes that write [fixtureKey]'s pan and tilt channels, `position` first; empty where it has no position. */
    private fun positionAttributes(fixtureKey: String): Set<String> {
        val fixture = runCatching { fixtures.untypedGroupableFixture(fixtureKey) }.getOrNull() as? WithPosition ?: return emptySet()
        return FixtureAttributeCatalogue.of(fixture::class).all
            .filter { it.category.family() == AttributeFamily.POSITION }
            .mapTo(linkedSetOf("position")) { it.name }
    }

    /**
     * Infer the [FxTarget] kind for a cascade publish from the backing DMX property type on
     * [fixture]. Mirrors the type-dispatch that [resolveTargetForCueLayerKey] does from a
     * [CueAssignmentResolver.AttributeValue], but resolves the backing value by name via
     * [AttributeChannelWriter.resolveAttribute] instead — the clear path doesn't have a value
     * in hand. Handles [FixtureElement][uk.me.cormack.lighting7.fixture.group.FixtureElement]s
     * as well as whole fixtures.
     *
     * Returns null when the property can't be resolved; caller should skip that key.
     */
    internal fun inferTargetForAttribute(
        fixture: GroupableFixture,
        key: CueAssignmentResolver.Key,
    ): FxTarget? {
        if (key.attribute.equals("position", ignoreCase = true)) {
            if (fixture !is WithPosition) return null
            return PositionTarget(FxTargetRef.fixture(key.targetKey), key.attribute)
        }
        val resolved = AttributeChannelWriter.resolveAttribute(fixture, key.attribute) ?: return null
        return when (resolved.value) {
            is DmxColour, is DmxWhiteMixColour -> ColourTarget(FxTargetRef.fixture(key.targetKey), key.attribute)
            is DmxFixtureSetting<*> -> SettingTarget(key.targetKey, key.attribute)
            is DmxSlider -> SliderTarget(key.targetKey, key.attribute)
            else -> null
        }
    }

    /**
     * Construct the [FxTarget] for a Layer 4 key, deriving target kind from [typeSource].
     * Takes the key's two strings rather than a [CueAssignmentResolver.Key] so the ~62 fps
     * crossfade publish path doesn't materialise a compound key per changed entry.
     */
    private fun resolveTargetForCueLayerKey(
        fixtureKey: String,
        attribute: String,
        typeSource: CueAssignmentResolver.AttributeValue,
    ): FxTarget = when (typeSource) {
        is CueAssignmentResolver.AttributeValue.Slider ->
            SliderTarget(fixtureKey, attribute)
        is CueAssignmentResolver.AttributeValue.Colour ->
            ColourTarget(FxTargetRef.fixture(fixtureKey), attribute)
        is CueAssignmentResolver.AttributeValue.Position ->
            PositionTarget(FxTargetRef.fixture(fixtureKey), attribute)
        is CueAssignmentResolver.AttributeValue.Setting ->
            SettingTarget(fixtureKey, attribute)
    }

    /**
     * The (fixture, property) key a raw write to (universe, channel) belongs to, or null when
     * no property backs the channel. An element key on a multi-head fixture whose channels live
     * on its heads — the channel-mapping register only knows the parent, so the old walk of the
     * parent's own properties answered null for every head channel, and Record, Clear, Blind
     * and provenance all treated the head as an address nothing covers.
     *
     * Read from [AttributeChannelWriter.channelKeyIndex], built once per
     * [Fixtures.structureVersion] and shared with the channel-mapping frame's per-address keys —
     * one walk, so the DMX sheet and the desk cannot disagree about which properties an address
     * has, and [ProvenanceService.compute] (which asks once per sideband slot) pays a map lookup.
     * [AttributeChannelWriter.coveringKeysByChannel] states which key wins where several drive one
     * address.
     */
    fun resolveChannelCoveringKey(universe: Int, channel: Int): CueAssignmentResolver.Key? =
        AttributeChannelWriter.channelKeyIndex(fixtures).coveringKeys[universe to channel]

    /**
     * Every (target, property) key whose channels include (universe, channel) — the address's
     * whole list, of which [resolveChannelCoveringKey] is the one a raw write is filed under. A pan
     * channel is both `pan` and `position`; an effect painting the second still paints the channel
     * a raw write filed under the first, which is what provenance needs to know (fixture-fx-sheets
     * plan W4). Same index, same one walk.
     */
    fun resolveChannelAttributeKeys(universe: Int, channel: Int): List<CueAssignmentResolver.Key> =
        AttributeChannelWriter.channelKeyIndex(fixtures).attributeKeys[universe to channel] ?: emptyList()

    /** The parked value of (universe, channel), or null when it is not parked or nothing parks. */
    internal fun parkedValue(universe: Int, channel: Int): UByte? =
        parkManager?.getParkedValue(universe, channel)

    /**
     * Is every DMX channel backing [target] on [fixture] parked?
     *
     * When true, the caller can skip publish/reset work entirely because [ArtNetController]
     * will overwrite the value at transmit time with the parked value regardless. Partial
     * parking (rare) is treated as "not all parked" — the channels that aren't parked still
     * need their publish path to run.
     */
    internal fun allChannelsParked(
        target: FxTarget,
        fixture: GroupableFixture,
    ): Boolean {
        val pm = parkManager ?: return false
        return target.isAttributeFullyParked(fixture, pm)
    }

    /**
     * Is a programmer or cue write of [target]'s property on [fixture] masked by park — is every
     * channel it reaches parked? [allChannelsParked] but for `position`, whose write reaches pan
     * and tilt ([AttributeChannelWriter.channelsFor]) and not the fine channels a position FX, and
     * so [allChannelsParked], also counts.
     */
    internal fun writeMaskedByPark(
        target: FxTarget,
        fixture: GroupableFixture,
    ): Boolean {
        if (target !is PositionTarget) return allChannelsParked(target, fixture)
        if (parkManager == null) return false
        val channels = AttributeChannelWriter.channelsFor(fixture, target.attribute)
        return channels.isNotEmpty() && channels.all { parkedValue(it.universe.universe, it.channel) != null }
    }
}

/** One transmit-time ramp: how long every key it covers takes to arrive, and its shape. */
internal data class TransmitFade(val durationMs: Long, val curve: EasingCurve)
