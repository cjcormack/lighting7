package uk.me.cormack.lighting7.state

import uk.me.cormack.lighting7.telemetry.reportingExceptionHandler
import uk.me.cormack.lighting7.telemetry.LiveSentryContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fixture.FixtureTriggers
import uk.me.cormack.lighting7.models.DaoEffectCartridges
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.RigScope
import uk.me.cormack.lighting7.models.nowUtc
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.show.Show
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicLong

private val logger = LoggerFactory.getLogger("EffectsService")

/**
 * The desk's one-shot effects (stage-view plan session 9, D15, D16; pyro plan): the **arm**, every
 * **fire**, which **tubes** hold a cartridge, and the cue events a GO schedules.
 *
 * - **Arming is desk-wide and lapses.** One arm for every window, every surface and every cannon,
 *   held for [DEFAULT_ARM] unless the arm asks for longer, and dropped early on a disarm, a project
 *   switch or any stack stop. It is runtime only: a restart comes up disarmed. The arm is the desk's
 *   gate, not a channel: armed or not, every cannon channel sits idle outside a fire.
 * - **A fire selects, then fires** (the Twin Shot manual's order), timed here by [FireTiming] and
 *   written above composition through the show's [TriggerOutput]: the tube's channel goes high, its
 *   master follows [FireTiming.selectLead] later, the two stay high for [FireTiming.minimumFire] — or
 *   longer, while a held fire is held, up to [FireTiming.maxHold] — then the master drops and the
 *   tube's channel [FireTiming.releaseLag] after it. A tube fired while another on its cannon holds
 *   the master joins that fire, and the master stays up until the later fire ends. It needs the arm
 *   and a cartridge in the tube; an empty tube warns and sends nothing. A fire never clears the
 *   cartridge: it stamps the tube's last fired time, and the tube fires again once its fire has
 *   ended: a fire inside it is refused, as one channel cannot rise twice.
 * - **Fire all loaded** selects every tube with a cartridge in one frame and raises their masters
 *   together [FireTiming.selectLead] later, under one arm check; with none loaded it sends nothing
 *   and says so once.
 * - **A held fire** (the panel's hold-to-fire button) answers a hold id, and stays open until
 *   [release] names it, never shorter than [FireTiming.minimumFire] nor longer than
 *   [FireTiming.maxHold]. A disarm, a lapse, a switch or going blind ends it at once.
 * - **Rehearsal.** While the programmer is blind, or when the caller asks (a window whose vis source
 *   is the programmer), a fire is *rehearsed*: it is announced to every window — so the confetti
 *   still flies in every Stage view — and nothing reaches the wire, no arm or cartridge is needed and
 *   nothing is recorded. That is how a cue event is plotted before the night.
 * - **Cue events fire on GO into their cue only**, each at its offset; unarmed at GO they are
 *   skipped and announced, never queued. An event armed at GO whose arm has dropped by its offset
 *   — a disarm, a lapse, a switch, even if armed again since — is skipped too: the arm it was
 *   scheduled under is the one it needs. Extending a held arm is not a drop.
 *
 * **Nothing here blocks a GO or runs inside a caller's transaction** (the pool is one SQLite
 * connection). The GO hook only schedules; a fire touches memory and the trigger output, and the
 * cartridges are written by [worker], one thread, off every caller's path, in the order memory changed.
 * They are read into memory when a show starts.
 *
 * Published as `effects.armed` ([armed], a `StateFlow`, so the subscription is the connect snapshot),
 * `effects.fired` ([fired]) and `effects.skipped` ([skipped]) — `plugins/EffectsSocket.kt`.
 */
class EffectsService(private val state: State) {

    /** The arm and the tubes holding a cartridge, as `effects.armed` carries them. */
    data class ArmState(
        /** Wall clock, millis, when the arm lapses; null when disarmed. */
        val armedUntilMs: Long? = null,
        /** The programmer is blind: every fire is rehearsed. */
        val rehearsal: Boolean = false,
        val tubes: List<Cartridge> = emptyList(),
        val projectId: Int? = null,
    ) {
        val armed: Boolean get() = armedUntilMs != null
    }

    /** A tube with a cartridge in it, and when it last fired for real, if it has. */
    data class Cartridge(val fixtureKey: String, val trigger: String, val lastFiredAt: Instant?)

    /** Who asked for a fire. */
    enum class Source { CUE, PANEL, SURFACE }

    /** A fire that happened — for real or rehearsed. */
    data class Fired(
        val fixtureKey: String,
        val fixtureName: String,
        val trigger: String,
        val label: String,
        val at: Instant,
        val rehearsed: Boolean,
        val source: Source,
        val cueId: Int? = null,
    )

    /** Fires that did not happen, announced so the operator knows. */
    data class Skipped(
        val reason: SkipReason,
        val message: String,
        val tubes: List<Pair<String, String>>,
        val source: Source,
        val cueId: Int? = null,
        val cueLabel: String? = null,
    )

    enum class SkipReason { UNARMED, NO_CARTRIDGE, STILL_FIRING, ARM_DROPPED, UNKNOWN_TRIGGER, VENUE_HOLD }

    /** What a request to fire one tube came to. */
    sealed interface FireOutcome {
        /** [holdId] names a held fire for [release]; null for a fire that ends by itself, and a rehearsal. */
        data class Done(val fired: Fired, val holdId: Long? = null) : FireOutcome
        data object Unarmed : FireOutcome
        /** The tube holds no cartridge: nothing is sent. */
        data object NoCartridge : FireOutcome
        /** The tube is still in its last fire, which one channel cannot repeat: nothing is sent or stamped. */
        data object StillFiring : FireOutcome
        data class Unknown(val message: String) : FireOutcome
        /** The show is behind its venue on output ([VenueHoldService]): nothing is sent. */
        data class Held(val message: String) : FireOutcome
    }

    /** What *fire all loaded* came to. */
    sealed interface FireLoadedOutcome {
        /**
         * Every tube that fired (or, rehearsed, every tube on the rig); a tube still in its last fire is
         * announced and left out. [holdId] as for one tube.
         */
        data class Done(val fired: List<Fired>, val holdId: Long? = null) : FireLoadedOutcome
        data object Unarmed : FireLoadedOutcome
        /** No tube on the rig holds a cartridge (rehearsed, no tube at all): nothing is sent, and the skip is announced once. */
        data object NoCartridge : FireLoadedOutcome
        /** Every loaded tube is still in its last fire: nothing is sent, stamped or announced. */
        data object StillFiring : FireLoadedOutcome
        /** No show is running, or its cartridges are not read yet (fail closed). */
        data class NotReady(val message: String) : FireLoadedOutcome
        data class Held(val message: String) : FireLoadedOutcome
    }

    /** What switching a cartridge on or off came to. */
    sealed interface CartridgeOutcome {
        data class Done(val state: ArmState) : CartridgeOutcome
        data class Unknown(val message: String) : CartridgeOutcome
        /** No show is running, so it has no cartridges to read or change. */
        data object NotRunning : CartridgeOutcome
        /** The show's stored cartridges are not read yet: a change now could be undone by the read. */
        data object NotRead : CartridgeOutcome
    }

    /**
     * One event as a GO hands it over: which tube, or with [fixtureKey] and [trigger] both null all
     * loaded tubes, and when after GO. All loaded tubes leaves out [except], the tubes the cue's own
     * single-tube events name, so each tube fires once per cue.
     */
    data class CueEventFire(
        val fixtureKey: String?,
        val trigger: String?,
        val offsetMs: Long,
        val except: Set<Pair<String, String>> = emptySet(),
    ) {
        val isAllLoaded: Boolean get() = fixtureKey == null && trigger == null

        /** The tube as a skip names it; all loaded tubes names none. */
        val tubes: List<Pair<String, String>> get() = if (fixtureKey == null || trigger == null) emptyList() else listOf(fixtureKey to trigger)

        companion object {
            fun allLoaded(offsetMs: Long, except: Set<Pair<String, String>> = emptySet()) = CueEventFire(null, null, offsetMs, except)

            /** A cue's stored events, all loaded tubes given the tubes the others name. */
            fun ofCue(events: List<CueEventFire>): List<CueEventFire> {
                val named = events.flatMap { it.tubes }.toSet()
                return events.map { if (it.isAllLoaded) it.copy(except = named) else it }
            }
        }
    }

    private val lock = Any()

    /** Serialises [toggleArm], so two toggles cannot both arm. */
    private val toggleLock = Any()
    private val _armed = MutableStateFlow(ArmState())
    val armed: StateFlow<ArmState> = _armed.asStateFlow()

    /** Room for fire all loaded's burst, one per tube, on any rig a desk drives. */
    private val _fired = MutableSharedFlow<Fired>(extraBufferCapacity = 1024)
    val fired: SharedFlow<Fired> = _fired.asSharedFlow()

    private val _skipped = MutableSharedFlow<Skipped>(extraBufferCapacity = 64)
    val skipped: SharedFlow<Skipped> = _skipped.asSharedFlow()

    @Volatile
    private var show: Show? = null

    /** The show's lifetime: fires, the lapse and pending events all die with it on a switch. */
    private var scope = newScope()
    private var lapseJob: Job? = null

    /**
     * Bumped when an arm **begins** (disarmed → armed) and on every disarm, so an event can tell
     * whether the arm it was scheduled under still holds. Extending a held arm leaves it alone.
     */
    @Volatile
    private var armEpoch = 0L

    /** Bumped on every arm, extension included: a lapse job disarms only if no arm has come since it. */
    private var lapseGeneration = 0L

    /** A tube's cartridge: present in [cartridges] while the tube holds one. */
    private data class Fitted(val lastFiredAt: Instant?)

    /** The tubes holding a cartridge, by (patch uuid, trigger). */
    private val cartridges = ConcurrentHashMap<Pair<UUID, String>, Fitted>()

    /**
     * Tubes switched on or off since the show attached, under [lock]. Memory is the truth for these and
     * the worker writes it in order, so a stored row read before that write lands never overrides it.
     */
    private val switched = HashSet<Pair<UUID, String>>()

    /** Each tube's latest fire, by (fixture key, trigger): only the latest fire's timer moves it on. */
    private val fireGenerations = ConcurrentHashMap<Pair<String, String>, Long>()

    /** Held fires awaiting their [release], by hold id. */
    private val holds = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()
    private val holdIds = AtomicLong()

    /** How a fire is timed; tests shorten it. */
    @Volatile
    internal var timing: FireTiming = FireTiming.DEFAULT

    /** Patch key → uuid for the current project, so a fire by key reaches its uuid-keyed cartridges. */
    @Volatile
    private var patchUuids: Map<String, UUID> = emptyMap()

    /** The show's stored cartridges have been read; until then no real fire is allowed (fail closed). */
    @Volatile
    private var cartridgesRead = false

    private val listener = object : FixturesChangeListener {
        override fun fixturesChanged() = refreshPatches()
        override fun patchListChanged() = refreshPatches()
    }

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "effects-tubes").apply { isDaemon = true }
    }

    // ─── Lifecycle ───────────────────────────────────────────────────────────────────────────

    /**
     * Follow [next], disarmed: called at start and on every project switch. The old show's fires,
     * lapse and pending events go with it, and its cartridges are read afresh.
     */
    fun attach(next: Show) {
        val previous: Show?
        synchronized(lock) {
            previous = show
            scope.cancel()
            scope = newScope()
            lapseJob = null
            armEpoch++
            show = next
            cartridges.clear()
            switched.clear()
            patchUuids = emptyMap()
            cartridgesRead = false
        }
        previous?.fixtures?.unregisterListener(listener)
        previous?.triggerOutput?.endAll()
        endHolds()
        next.fixtures.registerListener(listener)
        publish()
        submit { loadTubes(next) }
    }

    fun close() {
        synchronized(lock) {
            scope.cancel()
            show?.fixtures?.unregisterListener(listener)
            show = null
        }
        worker.shutdownNow()
    }

    // ─── The arm ─────────────────────────────────────────────────────────────────────────────

    /**
     * Arm the desk for [seconds] (default [DEFAULT_ARM]); re-arming restarts the clock. A show behind
     * its venue on output refuses it (`VENUE_HOLD`, [VenueHoldService]): held, or running against an
     * older pin with the hall's cannons reserved idle, no fire could do what it says.
     */
    fun arm(seconds: Long? = null): ArmState {
        state.venueHold.refuseEffectsIfHeld()
        val length = Duration.ofSeconds((seconds ?: DEFAULT_ARM.seconds).coerceIn(MIN_ARM.seconds, MAX_ARM.seconds))
        show ?: return _armed.value
        synchronized(lock) {
            if (!_armed.value.armed) armEpoch++
            lapseJob?.cancel()
            val generation = ++lapseGeneration
            val until = System.currentTimeMillis() + length.toMillis()
            // Cancellation is cooperative, so a job already past its delay may still run: it
            // disarms only if no arm has come since it was scheduled.
            lapseJob = scope.launch {
                delay(length.toMillis())
                disarm("lapsed", lapseGeneration = generation)
            }
            _armed.value = _armed.value.copy(armedUntilMs = until)
        }
        logger.info("Desk armed for {} s", length.seconds)
        publish()
        return _armed.value
    }

    /**
     * Drop the arm, if held. [why] is for the log: a disarm, a lapse, a stack stop, a switch.
     * [lapseGeneration] is the lapse job's: a stale one, outrun by a later arm, does nothing.
     */
    fun disarm(why: String, lapseGeneration: Long? = null): ArmState {
        val wasArmed: Boolean
        synchronized(lock) {
            if (lapseGeneration != null && lapseGeneration != this.lapseGeneration) return _armed.value
            wasArmed = _armed.value.armed
            armEpoch++
            lapseJob?.cancel()
            lapseJob = null
            _armed.value = _armed.value.copy(armedUntilMs = null)
        }
        show?.triggerOutput?.endAll()
        endHolds()
        if (wasArmed) logger.info("Desk disarmed ({})", why)
        publish()
        return _armed.value
    }

    /**
     * Arm when disarmed, disarm when armed, one toggle at a time so two racing toggles cannot both arm.
     * Returns true for an arm, false for a disarm, and null for an arm that did not take (no show).
     * Throws as [arm] does under a venue hold.
     */
    fun toggleArm(why: String): Boolean? = synchronized(toggleLock) {
        if (_armed.value.armed) {
            disarm(why)
            false
        } else {
            if (arm().armed) true else null
        }
    }

    /** `CueStackManager.deactivateStack`: any stack stopping drops the arm. */
    fun onStackStopped(stackId: Int) {
        if (_armed.value.armed) disarm("stack $stackId stopped")
    }

    /** The programmer went blind or came back: fires rehearse or not, and going blind ends every real fire in flight. */
    fun onBlindChanged() {
        val current = show ?: return
        // Under the lock a fire selects in, so a fire racing the turn-on is either ended here or sees Blind.
        synchronized(lock) {
            if (blind(current)) {
                current.triggerOutput.endAll()
                endHolds()
            }
        }
        publish()
    }

    private fun blind(show: Show): Boolean = show.programmerStore.blind

    // ─── Firing ──────────────────────────────────────────────────────────────────────────────

    /**
     * Fire one tube now. [rehearse] asks for a rehearsal whatever the desk's state — a window whose
     * vis source is the programmer; a blind programmer rehearses every fire anyway. [hold] keeps a real
     * fire open until [release] names the hold id it answers.
     */
    fun fire(fixtureKey: String, trigger: String, source: Source, rehearse: Boolean = false, cueId: Int? = null, hold: Boolean = false): FireOutcome {
        val current = show ?: return FireOutcome.Unknown("The show is not running")
        val rehearsal = rehearse || blind(current)
        // First: a show behind its venue on output fires nothing, and saying so names the reason that matters.
        if (!rehearsal) state.venueHold.effectsRefusal()?.let { return FireOutcome.Held(it) }
        val resolved = current.triggerOutput.triggersOf(fixtureKey).firstOrNull {
            it.name.equals(trigger, ignoreCase = true) || it.spec.label.equals(trigger, ignoreCase = true)
        } ?: return FireOutcome.Unknown(unknownTrigger(current, fixtureKey, trigger))
        val fixtureName = runCatching { current.fixtures.untypedFixture(fixtureKey).fixtureName }.getOrDefault(fixtureKey)
        val at = nowUtc()
        if (!rehearsal) {
            if (!_armed.value.armed) return FireOutcome.Unarmed
            // A tube whose cartridge the desk has not read fails closed rather than guessing: the
            // show's stored cartridges are read at start, and a cannon patched since is looked up here.
            if (!cartridgesRead) return FireOutcome.Unknown("The desk is still reading the cannons' cartridges — try again in a moment")
            val uuid = patchUuids[fixtureKey] ?: lookUpPatch(current, fixtureKey)
                ?: return FireOutcome.Unknown("'$fixtureKey' is not a patched fixture in this project")
            // The check, the selection and the stamp are one step under the lock, and the write is
            // queued in it, so the worker writes in the order memory changed.
            val tube = fixtureKey to resolved.name
            val started = synchronized(lock) {
                if (!_armed.value.armed) return FireOutcome.Unarmed
                // Gone blind since the check above: rehearsed. [onBlindChanged] ends fires under this lock.
                if (blind(current)) return@synchronized null
                val cartridge = cartridges[uuid to resolved.name] ?: return FireOutcome.NoCartridge
                if (current.triggerOutput.isFiring(fixtureKey, resolved.name)) return FireOutcome.StillFiring
                if (current.triggerOutput.select(listOf(tube)).isEmpty()) return FireOutcome.Unknown(unknownTrigger(current, fixtureKey, trigger))
                stampLocked(uuid, fixtureKey, resolved.name, cartridge, at) to newHold(hold)
            }
            if (started != null) {
                val (generation, holdId) = started
                runFire(current, listOf(tube to generation), holdId)
                logger.info("Fired '{}' on '{}' ({}{})", resolved.name, fixtureKey, source, if (holdId != null) ", held" else "")
                publish()
                val fired = Fired(fixtureKey, fixtureName, resolved.name, resolved.spec.label, at, false, source, cueId)
                _fired.tryEmit(fired)
                return FireOutcome.Done(fired, holdId)
            }
        }
        logger.info("Rehearsed '{}' on '{}' ({})", resolved.name, fixtureKey, source)
        val fired = Fired(fixtureKey, fixtureName, resolved.name, resolved.spec.label, at, true, source, cueId)
        _fired.tryEmit(fired)
        return FireOutcome.Done(fired)
    }

    /**
     * Fire every tube holding a cartridge, under one arm check: selected in one frame, their masters
     * raised together [FireTiming.selectLead] later, their fire ended together. [hold] as for one
     * tube. Rehearsed (blind, or [rehearse]) it draws every tube on the rig and records nothing. With
     * nothing to fire it sends nothing and announces `NO_CARTRIDGE` once. Tubes in [except] are left
     * out; when they were all it had, it sends and announces nothing.
     */
    fun fireLoaded(
        source: Source,
        rehearse: Boolean = false,
        cueId: Int? = null,
        cueLabel: String? = null,
        except: Set<Pair<String, String>> = emptySet(),
        hold: Boolean = false,
    ): FireLoadedOutcome {
        val current = show ?: return FireLoadedOutcome.NotReady("The show is not running")
        val rehearsal = rehearse || blind(current)
        if (!rehearsal) state.venueHold.effectsRefusal()?.let { return FireLoadedOutcome.Held(it) }
        val at = nowUtc()
        val patched = current.triggerOutput.allTriggers()
        val triggers = patched.filter { (it.fixtureKey to it.trigger.name) !in except }
        fun rehearseAll(): FireLoadedOutcome {
            if (patched.isEmpty()) {
                announce(SkipReason.NO_CARTRIDGE, cuePrefix(cueLabel) + "No tube is patched: rehearsing fire all loaded drew nothing", emptyList(), source, cueId, cueLabel)
                return FireLoadedOutcome.NoCartridge
            }
            val fired = triggers.map { Fired(it.fixtureKey, it.fixtureName, it.trigger.name, it.trigger.spec.label, at, true, source, cueId) }
            logger.info("Rehearsed all {} tube(s) ({})", fired.size, source)
            emitAll(fired)
            return FireLoadedOutcome.Done(fired)
        }
        if (rehearsal) return rehearseAll()
        if (!_armed.value.armed) return FireLoadedOutcome.Unarmed
        if (!cartridgesRead) return FireLoadedOutcome.NotReady("The desk is still reading the cannons' cartridges — try again in a moment")
        // A cannon patched since the read, which the worker's refresh has not reached yet, is looked up
        // as a single fire looks it up, so its cartridges are neither missed nor guessed.
        patched.map { it.fixtureKey }.distinct().filter { it !in patchUuids }.forEach { lookUpPatch(current, it) }
        val stillFiring = mutableListOf<Pair<String, String>>()
        var holdId: Long? = null
        val firing = synchronized(lock) {
            if (!_armed.value.armed) return FireLoadedOutcome.Unarmed
            // Gone blind since the check above: rehearsed, as for one tube.
            if (blind(current)) return@synchronized null
            val allLoaded = patched.mapNotNull { owned ->
                val uuid = patchUuids[owned.fixtureKey] ?: return@mapNotNull null
                cartridges[uuid to owned.trigger.name]?.let { Triple(owned, uuid, it) }
            }
            val loaded = allLoaded.filter { (owned) -> (owned.fixtureKey to owned.trigger.name) !in except }
            if (loaded.isEmpty() && allLoaded.isNotEmpty()) return FireLoadedOutcome.Done(emptyList())
            if (loaded.isEmpty()) {
                announce(SkipReason.NO_CARTRIDGE, cuePrefix(cueLabel) + "No tube holds a cartridge: fire all loaded sent nothing", emptyList(), source, cueId, cueLabel)
                return FireLoadedOutcome.NoCartridge
            }
            val ready = loaded.filter { (owned) ->
                val busy = current.triggerOutput.isFiring(owned.fixtureKey, owned.trigger.name)
                if (busy) stillFiring += owned.fixtureKey to owned.trigger.name
                !busy
            }
            // Every loaded tube is mid-fire: refused as a single fire inside its last is, unannounced.
            if (ready.isEmpty()) return FireLoadedOutcome.StillFiring
            val started = current.triggerOutput.select(ready.map { (owned) -> owned.fixtureKey to owned.trigger.name })
            val stamped = ready.filter { (owned) -> (owned.fixtureKey to owned.trigger.name) in started }.map { (owned, uuid, cartridge) ->
                owned to stampLocked(uuid, owned.fixtureKey, owned.trigger.name, cartridge, at)
            }
            if (stamped.isNotEmpty()) holdId = newHold(hold)
            stamped
        } ?: return rehearseAll()
        if (firing.isEmpty()) {
            announce(SkipReason.NO_CARTRIDGE, cuePrefix(cueLabel) + "The loaded tubes left the rig before they could fire: fire all loaded sent nothing", emptyList(), source, cueId, cueLabel)
            return FireLoadedOutcome.NoCartridge
        }
        if (stillFiring.isNotEmpty()) {
            announce(
                SkipReason.STILL_FIRING,
                cuePrefix(cueLabel) + "${stillFiring.joinToString { (k, t) -> "'$k' $t" }} ${if (stillFiring.size == 1) "was" else "were"} still firing: nothing more was sent there",
                stillFiring, source, cueId, cueLabel,
            )
        }
        runFire(current, firing.map { (o, generation) -> (o.fixtureKey to o.trigger.name) to generation }, holdId)
        logger.info("Fired all loaded: {} ({}{})", firing.joinToString { (o) -> "'${o.trigger.name}' on '${o.fixtureKey}'" }, source, if (holdId != null) ", held" else "")
        publish()
        val fired = firing.map { (o) -> Fired(o.fixtureKey, o.fixtureName, o.trigger.name, o.trigger.spec.label, at, false, source, cueId) }
        emitAll(fired)
        return FireLoadedOutcome.Done(fired, holdId)
    }

    /**
     * End the held fire [holdId] answered: at once if it has been open for [FireTiming.minimumFire],
     * otherwise when it has. False for a hold that has already ended — released, capped or stopped.
     */
    fun release(holdId: Long): Boolean = holds.remove(holdId)?.complete(Unit) ?: false

    private fun emitAll(fired: List<Fired>) {
        val dropped = fired.count { !_fired.tryEmit(it) }
        if (dropped > 0) logger.warn("{} of {} fire announcement(s) dropped: a window is not keeping up", dropped, fired.size)
    }

    /** Stamp a tube whose fire has started and queue the write, under [lock]; returns the fire's generation. */
    private fun stampLocked(uuid: UUID, fixtureKey: String, trigger: String, cartridge: Fitted, at: Instant): Long {
        // Two fires racing to the lock keep the later time, whichever reaches it first.
        val stamp = cartridge.lastFiredAt?.let { maxOf(it, at) } ?: at
        cartridges[uuid to trigger] = Fitted(lastFiredAt = stamp)
        submit { writeFired(uuid, trigger, stamp) }
        // A disarm ends a fire early, so a fire after it must not be moved on by the old timer.
        return fireGenerations.merge(fixtureKey to trigger, 1L, Long::plus)!!
    }

    /** A hold id registered for [release], under [lock]; null when [hold] is false. */
    private fun newHold(hold: Boolean): Long? {
        if (!hold) return null
        val id = holdIds.incrementAndGet()
        holds[id] = CompletableDeferred()
        return id
    }

    /** Let every held fire's timer run out: the fires themselves were just ended. */
    private fun endHolds() {
        holds.keys.toList().forEach { id -> holds.remove(id)?.complete(Unit) }
    }

    /**
     * Time the fire of [tubes], already selected, each with its generation: raise their masters, hold,
     * release, then drop their channels. Each step touches only the tubes whose latest fire is still
     * this one, so a disarm, or a later fire after one, is never undone by this timer.
     */
    private fun runFire(current: Show, tubes: List<Pair<Pair<String, String>, Long>>, holdId: Long?) {
        val t = timing
        val held = holdId?.let { holds[it] }
        fun live() = tubes.filter { (tube, generation) -> fireGenerations[tube] == generation }.map { it.first }
        scope.launch {
            delay(t.selectLead.toMillis())
            current.triggerOutput.open(live())
            delay(t.minimumFire.toMillis())
            if (held != null) {
                withTimeoutOrNull((t.maxHold - t.minimumFire).toMillis().coerceAtLeast(0)) { held.await() }
                holds.remove(holdId)
            }
            current.triggerOutput.release(live())
            delay(t.releaseLag.toMillis())
            current.triggerOutput.end(live())
        }
    }

    /** A MIDI `FireTrigger`: needs the arm, like every fire, and announces its refusal since no one is looking at a reply. */
    fun fireFromSurface(fixtureKey: String, trigger: String) {
        when (val outcome = fire(fixtureKey, trigger, Source.SURFACE)) {
            is FireOutcome.Done -> Unit
            FireOutcome.Unarmed -> announce(SkipReason.UNARMED, "Not armed: the surface's fire on '$fixtureKey' did nothing", listOf(fixtureKey to trigger), Source.SURFACE)
            FireOutcome.NoCartridge -> announce(SkipReason.NO_CARTRIDGE, "'$fixtureKey' $trigger holds no cartridge: the surface's fire did nothing", listOf(fixtureKey to trigger), Source.SURFACE)
            FireOutcome.StillFiring -> announce(SkipReason.STILL_FIRING, "'$fixtureKey' $trigger was still firing: the surface's fire did nothing", listOf(fixtureKey to trigger), Source.SURFACE)
            is FireOutcome.Unknown -> announce(SkipReason.UNKNOWN_TRIGGER, outcome.message, listOf(fixtureKey to trigger), Source.SURFACE)
            is FireOutcome.Held -> announce(SkipReason.VENUE_HOLD, outcome.message, listOf(fixtureKey to trigger), Source.SURFACE)
        }
    }

    /**
     * Switch the cartridge in one tube — or, with [trigger] null, every tube of [fixtureKey] — on or off.
     * On writes a cartridge with no fired time where the tube had none, and leaves a tube that has one
     * as it is; off empties it. Refused until the show's stored cartridges are read, which would otherwise put
     * back a cartridge just switched off.
     */
    fun setCartridge(fixtureKey: String, trigger: String?, fitted: Boolean): CartridgeOutcome {
        val current = show ?: return CartridgeOutcome.NotRunning
        if (!cartridgesRead) return CartridgeOutcome.NotRead
        val triggers = current.triggerOutput.triggersOf(fixtureKey)
        if (triggers.isEmpty()) return CartridgeOutcome.Unknown(unknownTrigger(current, fixtureKey, trigger.orEmpty()))
        val names = triggers
            .filter { trigger == null || it.name.equals(trigger, ignoreCase = true) || it.spec.label.equals(trigger, ignoreCase = true) }
            .map { it.name }
        if (names.isEmpty()) return CartridgeOutcome.Unknown(unknownTrigger(current, fixtureKey, trigger.orEmpty()))
        val uuid = patchUuids[fixtureKey] ?: lookUpPatch(current, fixtureKey)
            ?: return CartridgeOutcome.Unknown("'$fixtureKey' is not a patched fixture in this project")
        val changed = synchronized(lock) {
            val changed = names.filter { (cartridges[uuid to it] != null) != fitted }
            if (changed.isNotEmpty()) {
                changed.forEach {
                    switched += uuid to it
                    if (fitted) cartridges[uuid to it] = Fitted(lastFiredAt = null) else cartridges.remove(uuid to it)
                }
                submit { writeCartridges(uuid, changed, fitted) }
            }
            changed
        }
        if (changed.isNotEmpty()) {
            logger.info("Cartridge {} in {} on '{}'", if (fitted) "fitted" else "removed", changed.joinToString(), fixtureKey)
            publish()
        }
        return CartridgeOutcome.Done(_armed.value)
    }

    // ─── Cue events ──────────────────────────────────────────────────────────────────────────

    /**
     * [cueId] came on: schedule its [events]. Returns at once — it runs on the first hold of every
     * cue (`CueHolds.acquire`, cue model plan D15), a stack GO's or a loose press's, and must neither
     * block nor fail them.
     *
     * Rehearsal and the arm are judged **now**: blind at GO rehearses them all; unarmed at GO skips
     * them all with one announcement, and arming a moment later does not bring them back.
     */
    fun onCueGo(cueId: Int, cueLabel: String, events: List<CueEventFire>) {
        if (events.isEmpty()) return
        val current = show ?: return
        val rehearsal = blind(current)
        if (!rehearsal && !_armed.value.armed) {
            logger.warn("Cue {} went unarmed: skipped {} event(s)", cueLabel, events.size)
            announce(
                SkipReason.UNARMED,
                "Not armed: $cueLabel's ${events.size} event${if (events.size == 1) "" else "s"} skipped",
                events.flatMap { it.tubes }, Source.CUE, cueId, cueLabel,
            )
            return
        }
        val epoch = armEpoch
        val jobScope = synchronized(lock) { scope }
        for (event in events.sortedBy { it.offsetMs }) {
            jobScope.launch {
                if (event.offsetMs > 0) delay(event.offsetMs)
                fireEvent(cueId, cueLabel, event, rehearsal, epoch)
            }
        }
    }

    private fun fireEvent(cueId: Int, cueLabel: String, event: CueEventFire, rehearsal: Boolean, epoch: Long) {
        if (event.isAllLoaded) return fireAllLoadedEvent(cueId, cueLabel, event.except, rehearsal, epoch)
        if (event.fixtureKey == null || event.trigger == null) {
            logger.warn("Cue {}: an event names half a tube ('{}' {}); skipped", cueLabel, event.fixtureKey, event.trigger)
            announce(SkipReason.UNKNOWN_TRIGGER, "$cueLabel: an event names half a tube — nothing sent", emptyList(), Source.CUE, cueId, cueLabel)
            return
        }
        if (!rehearsal && (armEpoch != epoch || !_armed.value.armed)) {
            logger.warn("Cue {}: the arm dropped before '{}' {} fired; skipped", cueLabel, event.fixtureKey, event.trigger)
            announce(SkipReason.ARM_DROPPED, "The arm dropped before $cueLabel's event on '${event.fixtureKey}' fired", listOf(event.fixtureKey to event.trigger), Source.CUE, cueId, cueLabel)
            return
        }
        when (val outcome = fire(event.fixtureKey, event.trigger, Source.CUE, rehearse = rehearsal, cueId = cueId)) {
            is FireOutcome.Done -> Unit
            // The arm can only have lapsed in the instant between the check above and the fire.
            FireOutcome.Unarmed -> announce(SkipReason.ARM_DROPPED, "The arm dropped before $cueLabel's event on '${event.fixtureKey}' fired", listOf(event.fixtureKey to event.trigger), Source.CUE, cueId, cueLabel)
            FireOutcome.NoCartridge -> {
                logger.warn("Cue {}: '{}' {} holds no cartridge; skipped", cueLabel, event.fixtureKey, event.trigger)
                announce(SkipReason.NO_CARTRIDGE, "$cueLabel: '${event.fixtureKey}' ${event.trigger} holds no cartridge — nothing sent", listOf(event.fixtureKey to event.trigger), Source.CUE, cueId, cueLabel)
            }
            FireOutcome.StillFiring -> {
                logger.warn("Cue {}: '{}' {} was still firing; skipped", cueLabel, event.fixtureKey, event.trigger)
                announce(SkipReason.STILL_FIRING, "$cueLabel: '${event.fixtureKey}' ${event.trigger} was still firing — nothing sent", listOf(event.fixtureKey to event.trigger), Source.CUE, cueId, cueLabel)
            }
            is FireOutcome.Unknown -> {
                logger.warn("Cue {}: {}", cueLabel, outcome.message)
                announce(SkipReason.UNKNOWN_TRIGGER, "$cueLabel: ${outcome.message}", listOf(event.fixtureKey to event.trigger), Source.CUE, cueId, cueLabel)
            }
            is FireOutcome.Held -> {
                logger.warn("Cue {}: {}", cueLabel, outcome.message)
                announce(SkipReason.VENUE_HOLD, "$cueLabel: ${outcome.message}", listOf(event.fixtureKey to event.trigger), Source.CUE, cueId, cueLabel)
            }
        }
    }

    /** A cue's all loaded tubes event, under the same epoch check as a tube's; [fireLoaded] announces what it sent nothing for. */
    private fun fireAllLoadedEvent(cueId: Int, cueLabel: String, except: Set<Pair<String, String>>, rehearsal: Boolean, epoch: Long) {
        val dropped = "The arm dropped before $cueLabel's all loaded tubes event fired"
        if (!rehearsal && (armEpoch != epoch || !_armed.value.armed)) {
            logger.warn("Cue {}: the arm dropped before all loaded tubes fired; skipped", cueLabel)
            announce(SkipReason.ARM_DROPPED, dropped, emptyList(), Source.CUE, cueId, cueLabel)
            return
        }
        when (val outcome = fireLoaded(Source.CUE, rehearse = rehearsal, cueId = cueId, cueLabel = cueLabel, except = except)) {
            is FireLoadedOutcome.Done, FireLoadedOutcome.NoCartridge -> Unit
            FireLoadedOutcome.Unarmed -> announce(SkipReason.ARM_DROPPED, dropped, emptyList(), Source.CUE, cueId, cueLabel)
            FireLoadedOutcome.StillFiring -> {
                logger.warn("Cue {}: every loaded tube was still firing; skipped", cueLabel)
                announce(SkipReason.STILL_FIRING, "$cueLabel: every loaded tube was still firing — nothing sent", emptyList(), Source.CUE, cueId, cueLabel)
            }
            is FireLoadedOutcome.NotReady -> {
                logger.warn("Cue {}: {}", cueLabel, outcome.message)
                announce(SkipReason.UNKNOWN_TRIGGER, "$cueLabel: ${outcome.message}", emptyList(), Source.CUE, cueId, cueLabel)
            }
            is FireLoadedOutcome.Held -> {
                logger.warn("Cue {}: {}", cueLabel, outcome.message)
                announce(SkipReason.VENUE_HOLD, "$cueLabel: ${outcome.message}", emptyList(), Source.CUE, cueId, cueLabel)
            }
        }
    }

    /** A surface's press that came to nothing, announced as a surface fire's skip is: no one reads its answer. */
    fun announceSurfaceRefusal(reason: SkipReason, message: String) = announce(reason, message, emptyList(), Source.SURFACE)

    private fun cuePrefix(cueLabel: String?): String = cueLabel?.let { "$it: " }.orEmpty()

    private fun announce(reason: SkipReason, message: String, tubes: List<Pair<String, String>>, source: Source, cueId: Int? = null, cueLabel: String? = null) {
        _skipped.tryEmit(Skipped(reason, message, tubes, source, cueId, cueLabel))
    }

    private fun unknownTrigger(show: Show, fixtureKey: String, trigger: String): String {
        val triggers = show.triggerOutput.triggersOf(fixtureKey)
        return if (triggers.isEmpty()) "'$fixtureKey' has no one-shot trigger"
        else "'$fixtureKey' has no trigger '$trigger' (it has ${triggers.joinToString { "${it.name} (${it.spec.label})" }})"
    }

    // ─── Publishing ──────────────────────────────────────────────────────────────────────────

    /** Snapshot and store under one lock, so a slower publish can never put back an older tube list. */
    private fun publish() {
        synchronized(lock) {
            val current = show
            val byUuid = patchUuids.entries.associate { (k, v) -> v to k }
            val tubes = cartridges.entries.mapNotNull { (key, cartridge) ->
                val fixtureKey = byUuid[key.first] ?: return@mapNotNull null
                Cartridge(fixtureKey, key.second, cartridge.lastFiredAt)
            }.sortedWith(compareBy({ it.fixtureKey }, { it.trigger }))
            _armed.value = _armed.value.copy(
                rehearsal = current?.let { blind(it) } ?: false,
                tubes = tubes,
                projectId = current?.project?.id?.value,
            )
        }
    }

    // ─── Cartridges (the worker) ─────────────────────────────────────────────────────────────

    private fun refreshPatches() {
        val current = show ?: return
        submit {
            val uuids = readPatchUuids(current)
            synchronized(lock) { if (show === current) patchUuids = uuids }
            publish()
        }
    }

    private fun loadTubes(target: Show) {
        val uuids = readPatchUuids(target)
        val rows = transaction(state.database) {
            DaoEffectCartridges.selectAll().where { DaoEffectCartridges.patchUuid inList uuids.values.toList() }.map(::storedRow)
        }
        synchronized(lock) {
            if (show !== target) return
            patchUuids = uuids
            adoptStored(rows)
            cartridgesRead = true
        }
        publish()
    }

    /**
     * A cannon patched since the show's cartridges were read, which the worker's refresh has not
     * reached yet: its uuid and any cartridges it has, read now so a fire neither waits nor guesses.
     * Off every transaction — a fire never runs inside one.
     */
    private fun lookUpPatch(target: Show, fixtureKey: String): UUID? {
        val (uuid, rows) = transaction(state.database) {
            val uuid = RigScope.of(target.project).patches(DaoFixturePatches.key eq fixtureKey)
                .firstOrNull()?.uuid ?: return@transaction null to emptyList()
            uuid to DaoEffectCartridges.selectAll().where { DaoEffectCartridges.patchUuid eq uuid }.map(::storedRow)
        }
        if (uuid == null) return null
        synchronized(lock) {
            if (show !== target) return null
            adoptStored(rows)
            patchUuids = patchUuids + (fixtureKey to uuid)
        }
        return uuid
    }

    /** A stored cartridge row as read, before [adoptStored] decides whether memory takes it. */
    internal data class StoredRow(val patchUuid: UUID, val trigger: String, val lastFiredAt: Instant?)

    private fun storedRow(row: ResultRow) =
        StoredRow(row[DaoEffectCartridges.patchUuid], row[DaoEffectCartridges.trigger], row[DaoEffectCartridges.lastFiredAt])

    /**
     * Take stored rows into memory, under [lock], for tubes memory does not hold: a tube already holding
     * a cartridge keeps its own fired time, and a tube [switched] since the show attached keeps what the
     * switch made it, as the row may predate the write that switch queued.
     */
    internal fun adoptStored(rows: List<StoredRow>) {
        synchronized(lock) {
            rows.forEach { row ->
                val key = row.patchUuid to row.trigger
                if (key !in switched) cartridges.putIfAbsent(key, Fitted(row.lastFiredAt))
            }
        }
    }

    private fun readPatchUuids(target: Show): Map<String, UUID> = transaction(state.database) {
        RigScope.of(target.project).patches()
            .filter { FixtureTriggers.reservedNamesForTypeKey(it.fixtureTypeKey).isNotEmpty() }
            .associate { it.key to it.uuid }
    }

    /** A fire's stamp. Updates only: a fire never fits a cartridge, and one switched off since stays off. */
    private fun writeFired(uuid: UUID, trigger: String, at: Instant) {
        transaction(state.database) {
            DaoEffectCartridges.update({ (DaoEffectCartridges.patchUuid eq uuid) and (DaoEffectCartridges.trigger eq trigger) }) {
                it[lastFiredAt] = at
            }
        }
    }

    private fun writeCartridges(uuid: UUID, triggers: List<String>, fitted: Boolean) {
        transaction(state.database) {
            DaoEffectCartridges.deleteWhere { (DaoEffectCartridges.patchUuid eq uuid) and (DaoEffectCartridges.trigger inList triggers) }
            if (fitted) {
                triggers.forEach { name ->
                    DaoEffectCartridges.insert {
                        it[patchUuid] = uuid
                        it[DaoEffectCartridges.trigger] = name
                    }
                }
            }
        }
    }

    /** Queue [work] on the tube worker; never throws into the caller, as a fire must not fail on a write. */
    private fun submit(work: () -> Unit) {
        try {
            worker.execute {
                try {
                    work()
                } catch (e: Exception) {
                    logger.error("Cartridge write failed; the desk keeps the change in memory", e)
                }
            }
        } catch (_: RejectedExecutionException) {
            // Shutting down: the write is lost with the process, which is what a restart means anyway.
        }
    }

    private fun newScope() =
        CoroutineScope(SupervisorJob() + Dispatchers.Default + LiveSentryContext() + reportingExceptionHandler(EffectsService::class.java))

    /**
     * How a fire is timed. [selectLead] puts several Art-Net frames (40 a second) of the selection on
     * the wire before the master rises, and [releaseLag] the same after it drops, so a dropped frame
     * cannot reorder the two.
     */
    data class FireTiming(
        val selectLead: Duration,
        val minimumFire: Duration,
        val releaseLag: Duration,
        val maxHold: Duration,
    ) {
        companion object {
            val DEFAULT = FireTiming(
                selectLead = Duration.ofMillis(100),
                minimumFire = Duration.ofSeconds(2),
                releaseLag = Duration.ofMillis(100),
                maxHold = Duration.ofSeconds(10),
            )
        }
    }

    companion object {
        /** How long an arm holds unless asked for longer: the record's 60 s. */
        val DEFAULT_ARM: Duration = Duration.ofSeconds(60)
        val MIN_ARM: Duration = Duration.ofSeconds(5)
        val MAX_ARM: Duration = Duration.ofMinutes(10)
    }
}
