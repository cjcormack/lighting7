package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import uk.me.cormack.lighting7.models.SpeedMasterSource
import uk.me.cormack.lighting7.state.ProgrammerTempo
import java.util.UUID
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * A tap lands the beat (beat-timing D1–D4), on virtual time: the clocks' timer runs on a test
 * dispatcher and reads the scheduler's clock, so every tick lands at a time the test chose.
 *
 * At 120 BPM a tick is 20.83 ms and tick `n` falls due at `n × 20.83` ms; the beat boundaries are
 * ticks 1, 25, 49 …, at 20.8, 520.8, 1020.8 ms.
 */
// The test dispatcher and scheduler are the coroutines-test API's own, marked experimental there.
@OptIn(ExperimentalCoroutinesApi::class)
class TapAlignTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val scope = CoroutineScope(dispatcher + Job())

    private fun clock() = MasterClock(nowSource = { scheduler.currentTime }, timerContext = dispatcher)

    private val u1 = UUID.randomUUID()
    private val u2 = UUID.randomUUID()

    private val bank = SpeedMasterBank(clock(), newClock = ::clock)

    /** Every tick of master 1, as (tick number, time). */
    private val ticks = ArrayList<Pair<Long, Long>>()

    /** Every beat event, by master index, as (beat number, time). */
    private val beats = HashMap<Int, MutableList<Pair<Long, Long>>>()

    private fun record() {
        val leader = bank.master1()
        val onTick = leader.onTick
        leader.onTick = {
            ticks += leader.currentTick.tickNumber to scheduler.currentTime
            onTick?.invoke()
        }
        bank.masterStates().forEach { state ->
            val clock = bank.clockFor(bank.slotFor(state.uuid))
            val onBeat = clock.onBeat
            clock.onBeat = { beat ->
                beats.getOrPut(state.index) { ArrayList() } += beat.beatNumber to scheduler.currentTime
                onBeat?.invoke(beat)
            }
        }
    }

    private fun startAt120(follower: Boolean = false, tapSync: Boolean = true) {
        bank.load(
            listOfNotNull(
                SpeedMasterSnapshot(u1, 1, "Master 1", 120.0, SpeedMasterSource.MANUAL, tapSync = tapSync),
                SpeedMasterSnapshot(u2, 2, "Half", 60.0, SpeedMasterSource.MANUAL, followNum = 1, followDen = 2)
                    .takeIf { follower },
            )
        )
        record()
        bank.start(scope)
        scheduler.runCurrent()
    }

    /** Run the timer to [ms] on the virtual clock. */
    private fun runTo(ms: Long) {
        scheduler.advanceTimeBy(ms - scheduler.currentTime)
        scheduler.runCurrent()
    }

    private fun tapAt(ms: Long) {
        runTo(ms)
        bank.tap(null)
        scheduler.runCurrent()
    }

    private fun tickNow() = bank.master1().currentTick.tickNumber

    private fun timeOfTick(n: Long) = ticks.first { it.first == n }.second

    private fun assertWithinATick(expectedMs: Double, actualMs: Long, what: String) {
        assertTrue(abs(actualMs - expectedMs) <= 60_000.0 / (120.0 * 24), "$what at $actualMs ms, expected $expectedMs")
    }

    private fun assertCountsUpByOne() {
        ticks.zipWithNext().forEach { (a, b) ->
            assertEquals(a.first + 1, b.first, "the count goes up one tick at a time, never back or over a tick")
        }
    }

    @AfterTest
    fun stop() {
        bank.stop()
        scope.cancel()
    }

    @Test
    fun `a single tap behind the beat catches up to it on the tap`() {
        startAt120()
        tapAt(400)
        assertEquals(25L, tickNow(), "the boundary at 520.8 ms is caught up to at once")
        assertEquals(400L, timeOfTick(25))
        assertEquals(1L to 400L, beats.getValue(1).last(), "the beat event fires on the tap")
        runTo(1_000)
        assertWithinATick(400.0 + 500.0, timeOfTick(49), "the next beat")
        runTo(2_000)
        assertWithinATick(400.0 + 1_500.0, timeOfTick(97), "a later beat")
        assertCountsUpByOne()
    }

    @Test
    fun `a single tap ahead of the beat waits for it`() {
        startAt120()
        tapAt(600)
        assertEquals(28L, tickNow())
        runTo(675)
        assertEquals(28L, tickNow(), "the ticks left in the beat are spread over the beat after the tap")
        runTo(1_200)
        assertWithinATick(600.0 + 500.0, timeOfTick(49), "the next beat")
        assertWithinATick(600.0 + 4 * 500.0 / 24, timeOfTick(29), "the first tick after the tap")
        assertCountsUpByOne()
    }

    @Test
    fun `two taps set the tempo and land the beat on the second`() {
        startAt120()
        tapAt(1_000)
        tapAt(1_400)
        assertEquals(150.0, bank.master1().bpm.value)
        runTo(3_000)
        val boundaries = ticks.filter { (n, _) -> (n - 1) % 24 == 0L && n > 0 }.map { it.second }
        val after = boundaries.filter { it >= 1_400 }
        assertWithinATick(1_400.0, after[0], "the tap's beat")
        assertWithinATick(1_400.0 + 400.0, after[1], "the beat after it, at 150 BPM")
        assertWithinATick(1_400.0 + 1_200.0, after[3], "three beats on")
        assertCountsUpByOne()
    }

    @Test
    fun `a tempo-only master's taps set the tempo and keep the beat where it was`() {
        startAt120(tapSync = false)
        tapAt(400)
        assertEquals(19L, tickNow(), "a single tap moves nothing")
        tapAt(800)
        assertEquals(150.0, bank.master1().bpm.value, "two set the tempo")
        assertEquals(38L, tickNow(), "and the count runs on from where it was")
        runTo(2_000)
        assertCountsUpByOne()
    }

    @Test
    fun `taps at any point in the beat never repeat a step or count a cycle twice`() {
        startAt120()
        var at = 300L
        repeat(40) { i ->
            at += 230 + (i * 37) % 260
            tapAt(at)
        }
        runTo(at + 1_000)
        assertCountsUpByOne()

        // A four-colour Cut chase over four beats: its step and its completed cycles, tick by tick.
        val ticksPerCycle = FxPhase.beatCycleTicks(4.0)
        val shape = ticks.map { (n, _) ->
            val elapsed = FxPhase.freeElapsed(n)
            (elapsed % ticksPerCycle * 4 / ticksPerCycle).toInt() to elapsed / ticksPerCycle
        }
        shape.zipWithNext().forEach { (a, b) ->
            assertTrue(b.first == a.first || b.first == (a.first + 1) % 4, "step $a then $b")
            assertTrue(b.second - a.second in 0..1, "cycles $a then $b")
        }
    }

    @Test
    fun `a half follower still beats on every second leader beat after a tap`() {
        startAt120(follower = true)
        tapAt(400)
        tapAt(1_310)
        tapAt(1_790)
        runTo(5_000)
        val leader = beats.getValue(1).toMap()
        val follower = beats.getValue(2)
        assertTrue(follower.size >= 4, "the follower beats: $follower")
        follower.forEach { (_, time) ->
            val leaderBeat = leader.entries.single { it.value == time }.key
            assertEquals(0L, leaderBeat % 2, "a follower beat at $time ms lands on leader beat $leaderBeat")
        }
        val evenLeaderBeats = leader.keys.count { it % 2 == 0L }
        assertEquals(evenLeaderBeats, follower.size, "and on every one of them")
    }

    @Test
    fun `a programmer tap lands the beat, and in Blind moves nothing`() {
        var blind = true
        val tempo = ProgrammerTempo(bankOf = { bank }, isBlind = { blind })
        startAt120()
        tempo.attach(1)

        runTo(400)
        tempo.tap(u1)
        scheduler.runCurrent()
        assertEquals(19L, tickNow(), "a Blind tap leaves the clock where it was")
        runTo(1_400)
        tempo.tap(u1)
        scheduler.runCurrent()
        assertEquals(120.0, bank.master1().bpm.value, "its tempo waits too")

        blind = false
        tempo.onBlindChanged()
        assertEquals(60.0, bank.master1().bpm.value, "leaving Blind lands the tempo")
        val countAtLanding = tickNow()
        scheduler.runCurrent()
        assertEquals(countAtLanding, tickNow(), "and only the tempo")

        var at = 5_000L
        runTo(at)
        while ((tickNow() - 1) % 24 < 14) runTo(++at)
        tempo.tap(u1)
        scheduler.runCurrent()
        assertEquals(0L, (tickNow() - 1) % 24, "outside Blind a tap behind the beat catches up to it")
        assertEquals(at, timeOfTick(tickNow()))
        assertEquals(60.0, bank.master1().bpm.value, "a lone tap keeps the held tempo")
    }

    /** Every beat [SpeedMasterBank.beats] streams, collected on the test dispatcher. */
    private fun streamedBeats(): List<SpeedMasterBank.Beat> {
        val streamed = ArrayList<SpeedMasterBank.Beat>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { bank.beats.collect { streamed += it } }
        return streamed
    }

    @Test
    fun `a tap's beat carries a new alignment for the master and its follower, caught up or waited for`() {
        startAt120(follower = true)
        val streamed = streamedBeats()
        runTo(1_100)
        val before = streamed.last { it.index == 1 }.alignment
        assertEquals(before, streamed.last { it.index == 2 }.alignment)

        tapAt(1_400)
        val caughtUp = streamed.last { it.index == 1 }
        assertEquals(1_400L, caughtUp.timestampMs, "the caught-up beat is streamed on the tap")
        assertNotEquals(before, caughtUp.alignment, "stamped before its own beat event")
        runTo(2_500)
        assertEquals(caughtUp.alignment, streamed.last { it.index == 2 }.alignment, "a follower beat carries its leader's")

        runTo(3_560)
        val waited = streamed.filter { it.index == 1 }.size
        tapAt(3_560)
        runTo(4_100)
        val next = streamed.filter { it.index == 1 }[waited]
        assertWithinATick(3_560.0 + 500.0, next.timestampMs, "a waited-for beat, a lone tap past the tap window")
        assertNotEquals(caughtUp.alignment, next.alignment, "and it too carries the new alignment")
    }

    @Test
    fun `a programmer tap outside Blind stamps a new alignment`() {
        val tempo = ProgrammerTempo(bankOf = { bank }, isBlind = { false })
        startAt120()
        tempo.attach(1)
        val streamed = streamedBeats()
        runTo(1_100)
        val before = streamed.last().alignment
        runTo(1_400)
        tempo.tap(u1)
        scheduler.runCurrent()
        assertEquals(1_400L, streamed.last().timestampMs)
        assertNotEquals(before, streamed.last().alignment)
    }

    @Test
    fun `a programmer tap on a tempo-only master keeps the beat`() {
        val tempo = ProgrammerTempo(bankOf = { bank }, isBlind = { false })
        startAt120(tapSync = false)
        tempo.attach(1)
        runTo(400)
        tempo.tap(u1)
        scheduler.runCurrent()
        assertEquals(19L, tickNow(), "the count runs on from where it was")
        runTo(1_000)
        assertCountsUpByOne()
    }

    @Test
    fun `a catch-up stops when the clock is handed to a leader mid-way`() {
        val clock = clock()
        val seen = ArrayList<Long>()
        clock.onTick = {
            seen += clock.currentTick.tickNumber
            if (clock.currentTick.tickNumber == 21L && !clock.driven) clock.adoptDriven(snap = true)
        }
        clock.start(scope)
        runTo(400)
        assertEquals(19L, seen.last())
        clock.alignBeat(400)
        scheduler.runCurrent()
        runTo(2_000)
        assertEquals(21L, seen.last(), "no tick after the hand-over: $seen")
    }

    @Test
    fun `a second tap after a tempo change places itself at the new tick interval`() {
        val clock = clock()
        clock.setBpm(300.0)
        clock.start(scope)
        runTo(150)
        clock.setBpm(20.0)
        clock.alignBeat(150)
        scheduler.runCurrent()
        assertEquals(25L, clock.currentTick.tickNumber, "the first tap catches up to its boundary")
        runTo(260)
        clock.alignBeat(260)
        scheduler.runCurrent()
        assertEquals(25L, clock.currentTick.tickNumber, "110 ms into a 125 ms tick is just past the boundary, not past half a beat")
    }
}
