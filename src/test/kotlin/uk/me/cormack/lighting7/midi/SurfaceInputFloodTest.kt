package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.AssignmentHealth
import uk.me.cormack.lighting7.models.BindingTakeoverPolicy
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.testsupport.RecordedCall
import uk.me.cormack.lighting7.testsupport.RecordingSurfaceActions
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a surface keeps of a flood played while a GO holds its input up, from the bytes a device sends
 * to what its bindings are asked to do.
 */
class SurfaceInputFloodTest {
    private val projectId = 42
    private val deviceTypeKey = "x-touch-compact-standard"
    private val stack = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val otherStack = UUID.fromString("66666666-7777-8888-9999-000000000000")
    private val hex1 = Subject.Fixture("hex-1")
    private val hex2 = Subject.Fixture("hex-2")
    private val wash = Subject.Fixture("wash-1")

    /** The wire: what the device sends, straight to the controller's input thread. */
    private class Wire : MidiInputSource {
        private lateinit var listener: (ByteArray, Int, Int) -> Unit
        override fun setListener(listener: (ByteArray, Int, Int) -> Unit) { this.listener = listener }
        override fun close() {}
        fun send(vararg bytes: Int) = listener(ByteArray(bytes.size) { bytes[it].toByte() }, 0, bytes.size)
        fun cc(cc: Int, value: Int) = send(0xB0, cc, value)
        fun press(note: Int) = send(0x90, note, 127)
        fun layer(program: Int) = send(0xC0, program)
        fun release(note: Int) = send(0x80, note, 0)
    }

    /** A GO that waits to be let through. */
    private class HeldGo : RecordingSurfaceActions() {
        val going = CountDownLatch(1)
        val through = CountDownLatch(1)
        override fun cueStackGo(stack: UUID): ActionOutcome {
            going.countDown()
            through.await(20, TimeUnit.SECONDS)
            return super.cueStackGo(stack)
        }
    }

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val wire = Wire()
    private val actions = HeldGo()
    private lateinit var router: SurfaceInputRouter
    private lateinit var publisher: SurfaceFeedbackPublisher

    @Before
    fun attach() {
        val handle = MidiDeviceHandle(
            displayKey = "x-touch-compact",
            displayName = "X-Touch Compact",
            inputPort = MidiDevicePort("in-1", "X-Touch Compact", "Behringer", PortDirection.INPUT),
            outputPort = null,
        )
        val controller = KtMidiController(handle, sendTarget = null, inputSource = wire, transmitIntervalMs = 1_000L, parentScope = scope)
        val matcher = DeviceMatcher(MidiDeviceRegistry(FakeMidiAccess(), pollIntervalMs = 60_000L, autoOpen = false))
        runBlocking { matcher.handle(MidiDeviceRegistry.DeviceEvent.Connected(handle)) }
        val bindings = ControlSurfaceBindingService(FakeDatabase.instance)
        bindings.seedCacheForTest(
            projectId,
            listOf(
                binding(1, "btn-1", Binding(Does.Go, Subject.Record(RecordKind.STACK, stack))),
                binding(2, "btn-2", Binding(Does.Flash("dimmer"), wash)),
                binding(3, "fader-1", Binding(Does.Level("dimmer"), hex1)),
                binding(4, "fader-2", Binding(Does.Level("dimmer"), hex2)),
                binding(5, "enc-1", Binding(Does.Level("dimmer"), wash)),
                binding(6, "fader-1", Binding(Does.Level("dimmer"), hex2), bank = "layer-b"),
                binding(7, "btn-3", Binding(Does.Go, Subject.Record(RecordKind.STACK, otherStack))),
            ),
        )
        val fixtures = Fixtures()
        publisher = SurfaceFeedbackPublisher(
            deviceMatcher = matcher,
            controllerLookup = { controller },
            bindingService = bindings,
            bankState = ActiveBankState(),
            encoderBankState = EncoderBankState(),
            holds = SurfaceHolds(),
            projectIdProvider = { projectId },
            fixturesProvider = { fixtures },
            globalScalerStateProvider = { GlobalScalerState(fixtures) },
        )
        router = SurfaceInputRouter(
            deviceMatcher = matcher,
            controllerLookup = { controller },
            bindingService = bindings,
            bankState = ActiveBankState(),
            encoderBankState = EncoderBankState(),
            holds = SurfaceHolds(),
            projectIdProvider = { projectId },
            actions = actions,
            feedbackHooks = publisher,
        )
        router.start(scope)
        // The device's collector is up once a press reaches its binding.
        await("the surface listens") { wire.press(FLASH); wire.release(FLASH); actions.calls.size >= 2 }
        settle()
        actions.calls.clear()
    }

    @After
    fun detach() {
        actions.through.countDown()
        router.stop()
        scope.cancel()
    }

    private fun binding(id: Int, controlId: String, bound: Binding, bank: String? = null) = ControlSurfaceBindingService.ResolvedBinding(
        id = id,
        projectId = projectId,
        deviceTypeKey = deviceTypeKey,
        controlId = controlId,
        bank = bank,
        binding = bound,
        takeoverPolicy = BindingTakeoverPolicy.IMMEDIATE,
        sortOrder = 0,
        health = AssignmentHealth.Ok,
        part = ControlPart.MAIN,
    )

    private fun await(what: String, until: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!until()) {
            assertTrue(System.nanoTime() < deadline, "$what: ${actions.calls.toList()}")
            Thread.sleep(5)
        }
    }

    /** Until what the bindings were asked to do has stopped growing. */
    private fun settle() {
        var before = -1
        while (before != actions.calls.size) {
            before = actions.calls.size
            Thread.sleep(100)
        }
    }

    /** [sent] while a GO holds the surface up; answers every call from the GO on. */
    private fun behindAGo(sent: () -> Unit): List<RecordedCall> {
        wire.press(GO)
        assertTrue(actions.going.await(5, TimeUnit.SECONDS), "the GO is under way")
        sent()
        actions.through.countDown()
        settle()
        return actions.calls.toList()
    }

    private fun level(on: Subject, value: Int) = RecordedCall.WriteLevel(on, "dimmer", value.toUByte())

    @Test
    fun `a flash let go before a flood of turns is let go`() {
        wire.press(FLASH)
        await("the flash is on") { actions.calls.isNotEmpty() }
        val calls = behindAGo {
            wire.release(FLASH)
            repeat(400) { wire.cc(ENCODER, it % 128) }
        }
        assertTrue(RecordedCall.FlashRelease(wash, "dimmer") in calls, "the flash is still on")
    }

    @Test
    fun `a flood of fader moves with a press and a release inside it loses neither, and lands where the fader ended`() {
        val calls = behindAGo {
            wire.cc(TOUCH + 1, 127)
            repeat(1_000) { wire.cc(FADER_1, it % 128) }
            wire.press(FLASH)
            repeat(1_000) { wire.cc(FADER_1, it % 100) }
            wire.release(FLASH)
            repeat(1_000) { wire.cc(FADER_1, it % 128) }
            wire.cc(FADER_1, 77)
        }
        assertEquals(
            listOf(
                RecordedCall.CueStackGo(stack),
                level(hex1, 999 % 128),
                RecordedCall.FlashPress(wash, "dimmer", 100),
                level(hex1, 99),
                RecordedCall.FlashRelease(wash, "dimmer"),
                level(hex1, 77),
            ),
            calls,
        )
    }

    @Test
    fun `two faders moved together land once each, where each ended`() {
        val calls = behindAGo {
            wire.cc(TOUCH + 1, 127)
            wire.cc(TOUCH + 2, 127)
            for (v in 1..100) { wire.cc(FADER_1, v); wire.cc(FADER_2, 127 - v) }
        }
        assertEquals(listOf(RecordedCall.CueStackGo(stack), level(hex1, 100), level(hex2, 27)), calls)
    }

    @Test
    fun `a fast turn of an encoder is taken whole`() {
        val turn = (0..120 step 8).toList()
        val calls = behindAGo { turn.forEach { wire.cc(ENCODER, it) } }
        assertEquals(listOf<RecordedCall>(RecordedCall.CueStackGo(stack)) + turn.map { level(wash, it) }, calls)
    }

    @Test
    fun `a fader, a flash, a bank change and another stack's GO behind a GO each act in the order made`() {
        val calls = behindAGo {
            wire.cc(FADER_1, 40)
            wire.press(FLASH)
            wire.layer(1)
            wire.cc(FADER_1, 50)
            wire.press(OTHER_GO)
            wire.release(FLASH)
        }
        assertEquals(
            listOf(
                RecordedCall.CueStackGo(stack),
                level(hex1, 40),
                RecordedCall.FlashPress(wash, "dimmer", 100),
                level(hex2, 50),
                RecordedCall.CueStackGo(otherStack),
                RecordedCall.FlashRelease(wash, "dimmer"),
            ),
            calls,
        )
    }

    @Test
    fun `a held fader's moves around a project change behind a GO are each judged, none merged into a jump`() {
        val calls = behindAGo {
            wire.cc(TOUCH + 1, 127)
            for (v in 1..30) wire.cc(FADER_1, v)
            publisher.onProjectChanged()
            for (v in 31..60) wire.cc(FADER_1, v)
        }
        assertEquals(listOf<RecordedCall>(RecordedCall.CueStackGo(stack)) + (1..60).map { level(hex1, it) }, calls)
    }

    @Test
    fun `a fader moved before a GO lands before it, and after it after it`() {
        val calls = behindAGo {
            wire.cc(TOUCH + 1, 127)
            wire.cc(FADER_1, 10)
            wire.press(GO)
            wire.cc(FADER_1, 20)
        }
        assertEquals(listOf(RecordedCall.CueStackGo(stack), level(hex1, 10), RecordedCall.CueStackGo(stack), level(hex1, 20)), calls)
    }

    private companion object {
        const val GO = 16
        const val FLASH = 17
        const val OTHER_GO = 18
        const val FADER_1 = 1
        const val FADER_2 = 2
        const val TOUCH = 100
        const val ENCODER = 10
    }
}
