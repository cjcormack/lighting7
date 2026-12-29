package uk.me.cormack.lighting7.midi

import io.ktor.server.config.MapApplicationConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import uk.me.cormack.lighting7.models.BindingTakeoverPolicy
import uk.me.cormack.lighting7.models.AssignmentHealth
import uk.me.cormack.lighting7.perf.MidiLatencyTracker
import uk.me.cormack.lighting7.testsupport.RecordedCall
import uk.me.cormack.lighting7.testsupport.RecordingSurfaceActions
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LoopbackMidiAccessSourceTest {
    private val typeKey = "x-touch-compact-standard"
    private val stack = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val house = Subject.Fixture("house-1")

    @Test
    fun `a desk without the switch has no pretend surface`() {
        assertNull(LoopbackMidiAccessSource.forConfig(testAppConfig()))
    }

    @Test
    fun `with the switch, a press and a fader reach the show's bindings, and the desk's answer comes back`() {
        val source = assertNotNull(LoopbackMidiAccessSource.forConfig(MapApplicationConfig(LoopbackMidiAccessSource.CONFIG_KEY to "0")))
        val registry = MidiDeviceRegistry(source, pollIntervalMs = 60_000L)
        val matcher = DeviceMatcher(registry)
        val bindingService = ControlSurfaceBindingService(FakeDatabase.instance)
        bindingService.seedCacheForTest(
            PROJECT,
            listOf(
                binding(1, "btn-1", Binding(Does.Go, Subject.Record(RecordKind.STACK, stack))),
                binding(2, "fader-1", Binding(Does.Level("dimmer"), house)),
            ),
        )
        val actions = RecordingSurfaceActions()
        val router = SurfaceInputRouter(
            deviceMatcher = matcher,
            controllerLookup = registry::controllerFor,
            bindingService = bindingService,
            bankState = ActiveBankState(),
            encoderBankState = EncoderBankState(),
            holds = SurfaceHolds(),
            projectIdProvider = { PROJECT },
            actions = actions,
            latencyTracker = MidiLatencyTracker(),
        )
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { harness ->
            try {
                matcher.start(scope)
                router.start(scope)
                registry.start(scope)
                runBlocking {
                    withTimeout(10_000) { while (matcher.attached.value.values.none { it.typeKey == typeKey }) delay(10) }
                    val handle = matcher.attached.value.keys.single()
                    withTimeout(10_000) { while (registry.controllerFor(handle) == null) delay(10) }

                    send(harness, source.port, byteArrayOf(0x90.toByte(), 16, 127))
                    send(harness, source.port, byteArrayOf(0xB0.toByte(), 1, 100))
                    withTimeout(10_000) { while (actions.calls.size < 2) delay(10) }
                    assertEquals(
                        listOf(RecordedCall.CueStackGo(stack), RecordedCall.WriteLevel(house, "dimmer", 100u)),
                        actions.calls.toList(),
                    )

                    val feedback = byteArrayOf(0x90.toByte(), 16, 127)
                    registry.controllerFor(handle)!!.sendFeedback(MidiFeedbackMessage.NoteOnFeedback(0, 16, 127u))
                    assertContentEquals(feedback, receive(harness))
                }
            } finally {
                router.stop()
                matcher.stop()
                registry.close()
                scope.cancel()
            }
        }
    }

    private fun send(socket: DatagramSocket, port: Int, bytes: ByteArray) {
        socket.send(DatagramPacket(bytes, bytes.size, InetAddress.getLoopbackAddress(), port))
    }

    private fun receive(socket: DatagramSocket): ByteArray? {
        socket.soTimeout = 5_000
        val buffer = ByteArray(64)
        val packet = DatagramPacket(buffer, buffer.size)
        return try {
            socket.receive(packet)
            buffer.copyOf(packet.length)
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    private fun binding(id: Int, controlId: String, bound: Binding) = ControlSurfaceBindingService.ResolvedBinding(
        id = id,
        projectId = PROJECT,
        deviceTypeKey = typeKey,
        controlId = controlId,
        bank = null,
        binding = bound,
        takeoverPolicy = BindingTakeoverPolicy.IMMEDIATE,
        sortOrder = 0,
        health = AssignmentHealth.Ok,
        part = ControlPart.MAIN,
    )

    private companion object {
        const val PROJECT = 42
    }
}
