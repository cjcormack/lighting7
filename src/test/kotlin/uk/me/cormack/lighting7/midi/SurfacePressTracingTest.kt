package uk.me.cormack.lighting7.midi

import io.sentry.SpanStatus
import io.sentry.protocol.SentryTransaction
import uk.me.cormack.lighting7.models.AssignmentHealth
import uk.me.cormack.lighting7.models.BindingTakeoverPolicy
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.perf.MidiLatencyStage
import uk.me.cormack.lighting7.perf.MidiLatencyTracker
import uk.me.cormack.lighting7.perf.PressClock
import uk.me.cormack.lighting7.telemetry.CueDoor
import uk.me.cormack.lighting7.telemetry.TraceSampling
import uk.me.cormack.lighting7.telemetry.Tracing
import uk.me.cormack.lighting7.testsupport.RecordingSurfaceActions
import uk.me.cormack.lighting7.testsupport.withTestSentry
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A surface press or release is a `surface.input` transaction, under a budget a fader sweep cannot
 * spend, and names nothing of the show; a press is timed to its cue and after it, and its writer
 * connections counted.
 */
class SurfacePressTracingTest {
    private val projectId = 42
    private val deviceTypeKey = "x-touch-compact-standard"
    private val stack = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val hex1 = Subject.Fixture("hex-1")

    private val go = MidiInputEvent.NoteOn(0, note = 16, velocity = 127u)
    private val goReleased = MidiInputEvent.NoteOff(0, note = 16, velocity = 0u)
    private fun faderMove(value: Int) = MidiInputEvent.ControlChange(0, cc = 1, value = value.toUByte())

    /** A GO as the desk makes one: a `cue.go` that takes the writer twice, applies its cue, and has all that follows it run. */
    private class GoingActions : RecordingSurfaceActions() {
        override fun cueStackGo(stack: UUID): ActionOutcome {
            Tracing.transaction(TraceSampling.OP_CUE_GO, "cue.go") { span ->
                span?.setTag(CueDoor.TAG, CueDoor.of(uk.me.cormack.lighting7.history.WriteOrigin.current()))
                PressClock.writerTaken()
                PressClock.writerTaken()
            }
            PressClock.cueApplied()?.invoke()
            return super.cueStackGo(stack)
        }
    }

    private fun router(
        actions: RecordingSurfaceActions = GoingActions(),
        tracker: MidiLatencyTracker = MidiLatencyTracker(),
        metrics: DeskMetrics = DeskMetrics(),
    ): SurfaceInputRouter {
        val bindingService = ControlSurfaceBindingService(FakeDatabase.instance)
        bindingService.seedCacheForTest(
            projectId,
            listOf(
                binding(1, "btn-1", Binding(Does.Go, Subject.Record(RecordKind.STACK, stack))),
                binding(2, "fader-1", Binding(Does.Level("dimmer"), hex1)),
            ),
        )
        return SurfaceInputRouter(
            deviceMatcher = DeviceMatcher(MidiDeviceRegistry(FakeMidiAccess(), pollIntervalMs = 60_000L, autoOpen = false)),
            controllerLookup = { null },
            bindingService = bindingService,
            bankState = ActiveBankState(),
            encoderBankState = EncoderBankState(),
            holds = SurfaceHolds(),
            projectIdProvider = { projectId },
            actions = actions,
            latencyTracker = tracker,
            metrics = metrics,
        )
    }

    private fun binding(id: Int, controlId: String, bound: Binding) = ControlSurfaceBindingService.ResolvedBinding(
        id = id,
        projectId = projectId,
        deviceTypeKey = deviceTypeKey,
        controlId = controlId,
        bank = null,
        binding = bound,
        takeoverPolicy = BindingTakeoverPolicy.IMMEDIATE,
        sortOrder = 0,
        health = AssignmentHealth.Ok,
        part = ControlPart.MAIN,
    )

    private fun SentryTransaction.data(key: String): Any? = contexts.trace?.data?.get(key)

    @Test
    fun `a press is a transaction with its spans and its GO inside, a release one of its own, a fader none`() {
        val r = router()
        val transactions = withTestSentry { captured ->
            r.offerInputForTest(deviceTypeKey, go)
            r.offerInputForTest(deviceTypeKey, goReleased)
            r.offerInputForTest(deviceTypeKey, faderMove(100))
            captured.transactions.toList()
        }
        assertEquals(listOf(SurfaceInputRouter.PRESS_TRANSACTION, SurfaceInputRouter.RELEASE_TRANSACTION), transactions.map { it.transaction })
        assertTrue(transactions.all { it.contexts.trace?.operation == TraceSampling.OP_SURFACE_INPUT })
        val press = transactions[0]
        assertEquals("go", press.getTag(SurfaceInputRouter.FUNCTION_TAG))
        assertEquals("done", press.getTag(SurfaceInputRouter.OUTCOME_TAG))
        assertEquals(deviceTypeKey, press.getTag(SurfaceInputRouter.DEVICE_TAG))
        assertEquals(SpanStatus.OK, press.contexts.trace?.status)
        assertEquals(listOf("surface.resolve", "surface.dispatch", "cue.go"), press.spans.map { it.op })
        assertEquals("surface", press.spans.single { it.op == "cue.go" }.tags.get(CueDoor.TAG))
        assertEquals(2, press.data("surface.writer_takes"))
        assertNotNull(press.data("surface.to_cue_ms"))
        assertEquals(listOf("surface.dispatch"), transactions[1].spans.map { it.op })
        assertNull(transactions[1].data("surface.to_cue_ms"))
    }

    @Test
    fun `a GO whose press is sampled out stands alone and still says it came from a surface`() {
        val r = router()
        val transactions = withTestSentry { captured ->
            repeat(SurfaceInputRouter.TRACE_BUDGET_PER_SECOND) { r.offerInputForTest(deviceTypeKey, goReleased) }
            r.offerInputForTest(deviceTypeKey, go)
            captured.transactions.toList()
        }
        val alone = transactions.single { it.contexts.trace?.operation == TraceSampling.OP_CUE_GO }
        assertEquals("surface", alone.getTag(CueDoor.TAG))
    }

    @Test
    fun `a fader sweep spends none of the budget, and a burst of presses is held to it`() {
        val r = router()
        val transactions = withTestSentry { captured ->
            repeat(500) { r.offerInputForTest(deviceTypeKey, faderMove(it % 128)) }
            r.offerInputForTest(deviceTypeKey, goReleased)
            val afterSweep = captured.transactions.size
            repeat(SurfaceInputRouter.TRACE_BUDGET_PER_SECOND * 4) { r.offerInputForTest(deviceTypeKey, goReleased) }
            assertEquals(1, afterSweep, "the sweep traced nothing, and the release after it was traced")
            captured.transactions.toList()
        }
        assertTrue(transactions.none { it.transaction?.contains("fader") == true })
        assertTrue(transactions.size <= SurfaceInputRouter.TRACE_BUDGET_PER_SECOND * 2, "${transactions.size} traced")
    }

    @Test
    fun `a trace names nothing of the show`() {
        val r = router()
        val transactions = withTestSentry { captured ->
            r.offerInputForTest(deviceTypeKey, go)
            r.offerInputForTest(deviceTypeKey, goReleased)
            captured.transactions.toList()
        }
        val text = transactions.flatMap { tx ->
            listOfNotNull(tx.transaction) + tx.tags.orEmpty().values + tx.contexts.trace?.data.orEmpty().values.map(Any?::toString) +
                tx.spans.flatMap { listOfNotNull(it.description) + it.tags.orEmpty().values + it.data.orEmpty().values.map(Any?::toString) }
        }
        assertTrue(text.isNotEmpty())
        assertTrue(text.none { stack.toString() in it || "hex-1" in it || "btn-1" in it }, text.toString())
    }

    @Test
    fun `a press is timed to its cue and after it and its writer connections counted, a release and a fader are not`() {
        val tracker = MidiLatencyTracker()
        val metrics = DeskMetrics()
        val r = router(tracker = tracker, metrics = metrics)
        r.offerInputForTest(deviceTypeKey, go)
        r.offerInputForTest(deviceTypeKey, goReleased)
        r.offerInputForTest(deviceTypeKey, faderMove(64))

        assertEquals(1, tracker.bucket(MidiLatencyStage.INGRESS_BUTTON).count)
        assertEquals(1, tracker.bucket(MidiLatencyStage.INGRESS_BUTTON_TO_CUE).count)
        assertEquals(1, tracker.bucket(MidiLatencyStage.INGRESS_BUTTON_AFTER_CUE).count)
        assertEquals(1, tracker.bucket(MidiLatencyStage.INGRESS_CONTINUOUS).count)
        assertEquals(1L, metrics.surfacePresses.get())
        assertEquals(2L, metrics.surfacePressWriterTakes.get())
        assertEquals(listOf(2.0), metrics.pressWriterTakes.drain())
    }

    /** A GO that takes the writer once and then throws, as one does while the show is switching. */
    private class ThrowingActions : RecordingSurfaceActions() {
        override fun cueStackGo(stack: UUID): ActionOutcome {
            PressClock.writerTaken()
            throw IllegalStateException("show switching")
        }
    }

    @Test
    fun `a press whose GO throws ends failed, and is still timed and counted`() {
        val tracker = MidiLatencyTracker()
        val metrics = DeskMetrics()
        val r = router(actions = ThrowingActions(), tracker = tracker, metrics = metrics)
        val transactions = withTestSentry { captured ->
            r.offerInputForTest(deviceTypeKey, go)
            captured.transactions.toList()
        }
        val press = transactions.single()
        assertEquals("go", press.getTag(SurfaceInputRouter.FUNCTION_TAG))
        assertEquals("failed", press.getTag(SurfaceInputRouter.OUTCOME_TAG))
        assertEquals(SpanStatus.INTERNAL_ERROR, press.contexts.trace?.status)
        assertEquals(1, tracker.bucket(MidiLatencyStage.INGRESS_BUTTON).count)
        assertEquals(1L, metrics.surfacePresses.get())
        assertEquals(1L, metrics.surfacePressWriterTakes.get())
    }

    @Test
    fun `a press that applies no cue is timed whole and not split`() {
        val tracker = MidiLatencyTracker()
        val metrics = DeskMetrics()
        router(actions = RecordingSurfaceActions(), tracker = tracker, metrics = metrics).offerInputForTest(deviceTypeKey, go)
        assertEquals(1, tracker.bucket(MidiLatencyStage.INGRESS_BUTTON).count)
        assertEquals(0, tracker.bucket(MidiLatencyStage.INGRESS_BUTTON_TO_CUE).count)
        assertEquals(0, tracker.bucket(MidiLatencyStage.INGRESS_BUTTON_AFTER_CUE).count)
        assertEquals(listOf(0.0), metrics.pressWriterTakes.drain())
    }
}
