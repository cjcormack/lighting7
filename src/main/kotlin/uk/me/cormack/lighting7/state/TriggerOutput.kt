package uk.me.cormack.lighting7.state

import uk.me.cormack.lighting7.dmx.ParkSource
import uk.me.cormack.lighting7.fixture.FixtureTriggers
import uk.me.cormack.lighting7.fixture.ResolvedTrigger
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.FixturesChangeListener
import java.util.concurrent.ConcurrentHashMap

/**
 * Who owns every one-shot trigger channel and every master (arm) channel on the patched rig, and what
 * each is putting out (stage-view plan session 9, D15). One per show.
 *
 * **The desk owns these channels outright.** Nothing composes them — a trigger is not a property —
 * and nothing below may raise one: a direct channel write, a stale value carried across a reload, a
 * script poking the buffer. So this holds every one of them at a value of its own, **above
 * composition and under park**, through the controllers' [ParkSource] (`dmx/LayeredParkSource.kt`).
 *
 * Every channel sits idle except while a fire runs, which `EffectsService` times as a tube's [Phase]:
 * the tube's channel is high in every phase (it selects the tube), and its master is high while any
 * tube sharing it is [Phase.FIRING] (the master is what fires the selected tubes, as the Twin Shot's
 * manual has it).
 *
 * A park still wins — the operator's hand on the channel is the one thing above this — which is why
 * a park at or above the fire threshold is refused on these channels (`ParkSocket`, `park_channel`).
 *
 * The per-universe view the transmit loop reads is rebuilt on every change, never per frame: it is a
 * handful of channels, and the loop reads it 40 times a second per universe.
 */
class TriggerOutput(private val fixtures: Fixtures) : ParkSource, FixturesChangeListener {

    /** One channel this owns: the trigger it belongs to, and whether it is that trigger's master (arm) channel. */
    data class Owned(val fixtureKey: String, val fixtureName: String, val trigger: ResolvedTrigger, val arm: Boolean)

    /** Where a tube is in its fire. Absent from [phases]: idle. */
    enum class Phase {
        /** The tube's channel is high; its master is not raised for it yet. */
        SELECTED,

        /** The tube's channel and its master are high: the fire. */
        FIRING,

        /** The master is no longer held for it; its channel drops a moment after. */
        RELEASING,
    }

    private val lock = Any()

    /** (fixture key, trigger name) of every tube in a fire. */
    private val phases = ConcurrentHashMap<Pair<String, String>, Phase>()

    @Volatile
    private var views: Map<Int, Map<Int, UByte>> = emptyMap()

    @Volatile
    private var owned: Map<Long, Owned> = emptyMap()

    init {
        rebuild()
    }

    // ─── ParkSource ──────────────────────────────────────────────────────────────────────────

    override fun getParkedValue(universe: Int, channel: Int): UByte? = views[universe]?.get(channel)

    /** Held, never parked: a trigger channel is not the operator's park. */
    override fun isParked(universe: Int, channel: Int): Boolean = false

    override fun universeView(universe: Int): Map<Int, UByte>? = views[universe]

    // ─── What the effects service drives ─────────────────────────────────────────────────────

    /**
     * Raise the channels of [tubes] (fixture key, trigger) in one rebuild, so they reach the wire in the
     * same frame. Returns those this show has and that are not already in a fire; the rest are left alone.
     */
    fun select(tubes: Collection<Pair<String, String>>): Set<Pair<String, String>> {
        synchronized(lock) {
            val present = owned.values.filter { !it.arm }.mapTo(HashSet()) { it.fixtureKey to it.trigger.name }
            val selected = tubes.filterTo(LinkedHashSet()) { it in present && !phases.containsKey(it) }
            if (selected.isEmpty()) return selected
            selected.forEach { phases[it] = Phase.SELECTED }
            rebuild()
            return selected
        }
    }

    /**
     * Raise the masters of [tubes], which fires them. A tube still releasing on one of those masters
     * is dropped in the same frame, so a master never rises again under a tube whose fire has ended.
     */
    fun open(tubes: Collection<Pair<String, String>>) {
        synchronized(lock) {
            val opening = tubes.filter { phases[it] == Phase.SELECTED }
            if (opening.isEmpty()) return
            val masters = opening.mapNotNullTo(HashSet()) { masterOf(it) }
            phases.entries.removeIf { (tube, phase) -> phase == Phase.RELEASING && masterOf(tube) in masters }
            opening.forEach { phases[it] = Phase.FIRING }
            rebuild()
        }
    }

    /** Stop holding the masters for [tubes]; a master another tube is firing on stays high. */
    fun release(tubes: Collection<Pair<String, String>>) {
        synchronized(lock) {
            val releasing = tubes.filter { phases[it] == Phase.SELECTED || phases[it] == Phase.FIRING }
            if (releasing.isEmpty()) return
            releasing.forEach { phases[it] = Phase.RELEASING }
            rebuild()
        }
    }

    /** Drop the channels of [tubes]: the end of their fire. */
    fun end(tubes: Collection<Pair<String, String>>) {
        synchronized(lock) {
            if (phases.keys.removeAll(tubes.toSet())) rebuild()
        }
    }

    /** Drop every fire in flight — a disarm is a stop. */
    fun endAll() {
        synchronized(lock) {
            if (phases.isEmpty()) return
            phases.clear()
            rebuild()
        }
    }

    /** Whether [trigger] on [fixtureKey] is in a fire: selected and not yet back to idle. */
    fun isFiring(fixtureKey: String, trigger: String): Boolean = phases.containsKey(fixtureKey to trigger)

    private fun masterOf(tube: Pair<String, String>): Long? =
        owned.values.firstOrNull { !it.arm && it.fixtureKey == tube.first && it.trigger.name == tube.second }
            ?.let { key(it.trigger.universe, it.trigger.armChannelNo) }

    /** Which trigger owns this channel, if any — what a raw channel write and a park are checked against. */
    fun ownerOf(universe: Int, channel: Int): Owned? = owned[key(universe, channel)]

    /**
     * Whether a park of [value] on this channel may reach the wire — the output layer's half of
     * [parkRefusal], read per channel at transmit time ([uk.me.cormack.lighting7.dmx.LayeredParkSource]).
     * A live park write is refused before it is stored; this catches the parks that never met that
     * check: rows stored while the Twin Shot's channels were sliders, a sync import, a clone, or a
     * cannon patched onto channels already parked.
     */
    fun admitsPark(universe: Int, channel: Int, value: UByte): Boolean =
        value < FixtureTriggers.FIRE_THRESHOLD || ownerOf(universe, channel) == null

    /**
     * Why a park of [value] on this channel is refused, or null. A park beats the trigger output, so a
     * park at or above the fire threshold on a trigger channel holds the tube selected, and on a
     * master holds every tube's fire open: either way half a fire the desk cannot drop. Below the
     * threshold it is a lock-out that holds the channel idle, which is the one park worth having here,
     * so it stays allowed.
     */
    fun parkRefusal(universe: Int, channel: Int, value: UByte): String? {
        val owner = ownerOf(universe, channel) ?: return null
        if (value < FixtureTriggers.FIRE_THRESHOLD) return null
        val what = if (owner.arm) "the master of '${owner.fixtureName}'s triggers" else "'${owner.trigger.spec.description}' on '${owner.fixtureName}', a one-shot trigger"
        return "Universe $universe channel $channel is $what: a park at $value would hold it live. " +
            "Park it below ${FixtureTriggers.FIRE_THRESHOLD} to lock it out, or fire it from the cannon's panel."
    }

    /** Every trigger on the rig, by fixture key — the cannon panels and a cue event's lookup. */
    fun triggersOf(fixtureKey: String): List<ResolvedTrigger> =
        owned.values.filter { it.fixtureKey == fixtureKey && !it.arm }.map { it.trigger }.distinctBy { it.name }

    /** Every trigger on the rig, in fixture-key then trigger order — what *fire all loaded* walks. */
    fun allTriggers(): List<Owned> =
        owned.values.filter { !it.arm }.distinctBy { it.fixtureKey to it.trigger.name }
            .sortedWith(compareBy({ it.fixtureKey }, { it.trigger.name }))

    // ─── Rebuild ─────────────────────────────────────────────────────────────────────────────

    override fun fixturesChanged() = rebuild()

    private fun rebuild() {
        synchronized(lock) {
            val nextViews = HashMap<Int, HashMap<Int, UByte>>()
            val nextOwned = HashMap<Long, Owned>()
            val resolved = fixtures.fixtures.flatMap { fixture -> FixtureTriggers.of(fixture).map { fixture to it } }
            val mastersHigh = resolved.filter { (fixture, t) -> phases[fixture.key to t.name] == Phase.FIRING }
                .mapTo(HashSet()) { (_, t) -> key(t.universe, t.armChannelNo) }
            for ((fixture, t) in resolved) {
                val channels = nextViews.getOrPut(t.universe) { HashMap() }
                val selected = phases.containsKey(fixture.key to t.name)
                channels[t.channelNo] = if (selected) FixtureTriggers.FIRE_LEVEL else FixtureTriggers.IDLE_LEVEL
                channels[t.armChannelNo] =
                    if (key(t.universe, t.armChannelNo) in mastersHigh) FixtureTriggers.FIRE_LEVEL else FixtureTriggers.IDLE_LEVEL
                nextOwned[key(t.universe, t.channelNo)] = Owned(fixture.key, fixture.fixtureName, t, arm = false)
                nextOwned.putIfAbsent(key(t.universe, t.armChannelNo), Owned(fixture.key, fixture.fixtureName, t, arm = true))
            }
            // A fire whose fixture went (a repatch mid-fire) has nothing left to end.
            phases.keys.removeIf { (k, name) -> nextOwned.values.none { it.fixtureKey == k && it.trigger.name == name } }
            owned = nextOwned
            views = nextViews
        }
    }

    private fun key(universe: Int, channel: Int): Long = (universe.toLong() shl 32) or channel.toLong()
}
