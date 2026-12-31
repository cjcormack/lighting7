package uk.me.cormack.lighting7.fx

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Test
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fx.group.SpreadOrder
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LookFxDto
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.plugins.ProgrammerClearTargetInMessage
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.routes.CreateLookRequest
import uk.me.cormack.lighting7.routes.LookDetails
import uk.me.cormack.lighting7.routes.ToggleLookRequest
import uk.me.cormack.lighting7.routes.clearProgrammerCompletely
import uk.me.cormack.lighting7.testsupport.FxTestSupport
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.PULSE_WAVE
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Fading by size (effects plan session 4, §3.5, D1, D13): an effect's envelope follows its cue's holds
 * over the GO's fade, a continuing effect runs on (P4), a cue brought back on mid-fade keeps its
 * instances, and the programmer's press, release, Clear and Blind move the envelope over the
 * programmer fade.
 *
 * Nothing here waits out a fade: an envelope is a ramp on the clock ([FxEnvelope]), so each test
 * reads the ramp a gesture set and asks it the level at a chosen instant, and sweeps the engine's
 * retirement at a chosen instant ([FxEngine.retireFinishedLeaving]).
 *
 * The rig: hex-1 and hex-2, and effect-only Looks — *Pulse* and *Sine* — one per head, each a
 * dimmer effect on its head; a Look lands whole, so a cue puts one head's effect on through that
 * head's Look.
 */
class FxFadeTest : RouteIntegrationTest() {

    /** A fade's loop ends only when its clock reaches the fade's end, and closing the show does not stop it. */
    @After
    fun endEveryFade() {
        manager.crossfadeClock = { System.currentTimeMillis() + 3_600_000 }
    }

    private val manager get() = state.show.cueStackManager
    private val holds get() = manager.holds
    private val engine get() = state.show.fxEngine

    /** One Look per head, each its effect on that head alone. */
    private class PerHead(private val byHead: Map<String, LookDetails>) {
        operator fun get(head: String): LookDetails = byHead.getValue(head)
    }

    private data class Looks(val pulse: PerHead, val sine: PerHead)

    /** A Look with a dimmer effect on each of [heads], and a dimmer row of its own on [rowOn] when named. */
    private suspend fun HttpClient.look(
        name: String,
        parameters: Map<String, String>,
        heads: List<String>,
        rowOn: String? = null,
        runs: Int? = null,
        start: String? = null,
    ): LookDetails =
        post("/api/rest/projects/$projectId/looks") {
            contentType(ContentType.Application.Json)
            setBody(
                CreateLookRequest(
                    name = name,
                    rows = rowOn?.let { listOf(LookRowDto("fixture", it, "dimmer", "120")) }.orEmpty(),
                    fx = heads.mapIndexed { i, head ->
                        LookFxDto(
                            targetType = "fixture", targetKey = head,
                            fxType = "Wave", family = "intensity", attribute = "dimmer",
                            cycle = 1.0, blendMode = "OVERRIDE", order = "NORMAL",
                            parameters = parameters, runs = runs, start = start, sortOrder = i,
                        )
                    },
                ),
            )
        }.body()

    /**
     * The rig and the two Looks. Also stops the engine's own 50 Hz sweep of leaving instances, so a
     * test retires them only at the instants it names.
     */
    private suspend fun HttpClient.seedLooks(): Looks {
        state.show.fxEngine.sweepsLeaving = false
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 21)
        return Looks(perHead("Pulse", PULSE_WAVE), perHead("Sine", emptyMap()))
    }

    private suspend fun HttpClient.perHead(name: String, parameters: Map<String, String>): PerHead =
        PerHead(listOf("hex-1", "hex-2").associateWith { look("$name $it", parameters, listOf(it)) })

    /** A cue layering each of [layers], with [fadeMs]. */
    private fun cue(name: String, fadeMs: Long?, vararg layers: LookDetails): Int = transaction(state.database) {
        val cue = DaoCue.new {
            project = DaoProject.findById(projectId)!!
            this.name = name
            fadeDuration = fadeMs?.let { Duration.ofMillis(it) }
        }
        layers.forEachIndexed { i, look ->
            DaoCueLayer.new {
                this.cue = cue
                this.look = DaoLook[look.id]
                targets = emptyList()
                sortOrder = i
            }
        }
        cue.id.value
    }

    /** A stack of [cues] in order; answers the stack and its entries. */
    private fun stack(name: String, sort: Int, vararg cues: Int): Pair<Int, List<Int>> = transaction(state.database) {
        val stack = DaoCueStack.new {
            project = DaoProject.findById(projectId)!!
            this.name = name; loop = false
            type = CueStackType.STACK.name; sortOrder = sort
        }
        stack.id.value to cues.mapIndexed { i, cueId ->
            DaoCueStackEntry.new {
                this.stack = stack; this.cue = DaoCue[cueId]; ordinal = i + 1.0; cueNumber = "${i + 1}"
            }.id.value
        }
    }

    private fun fxOf(cueId: Int) = engine.getActiveFx().filter { it.cueId == cueId }

    private fun one(cueId: Int): FxInstance = fxOf(cueId).single()

    private fun bandFx() = engine.getActiveFx().filter { FxEngine.isProgrammerFxPriority(it.priority) }

    /** [instance]'s envelope at [ms] after its ramp began. */
    private fun levelAfter(instance: FxInstance, ms: Long): Double = instance.envelope.let { it.at(it.startMs + ms) }

    /** Held at full, with no fade running and not leaving. */
    private fun assertFull(instance: FxInstance, message: String = "at full") {
        val envelope = instance.envelope
        assertTrue(envelope.isConstant && envelope.to == 1.0 && !envelope.leaving, "$message: $envelope")
    }

    private fun assertNear(expected: Double, actual: Double, message: String) =
        assertTrue(kotlin.math.abs(expected - actual) < 1e-6, "$message: expected $expected, was $actual")

    // ─── A cue's GO ──────────────────────────────────────────────────────────────────────────

    @Test
    fun `a GO over 3 s shrinks the outgoing effect and grows the incoming one, both running throughout`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 3000, looks.sine["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)

        manager.activateEntry(state, s, entries[0])
        val outgoing = one(q1)
        assertFull(outgoing, "a first GO snaps")

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        val incoming = one(q2)
        assertSame(outgoing, one(q1), "the outgoing instance is still in the engine")
        assertTrue(outgoing.leaving)
        assertEquals(3000, outgoing.envelope.durationMs)
        assertNear(1.0, levelAfter(outgoing, 0), "outgoing starts at full")
        assertNear(0.5, levelAfter(outgoing, 1500), "outgoing halfway")
        assertNear(0.0, levelAfter(outgoing, 3000), "outgoing ends at nothing")
        assertFalse(incoming.leaving)
        assertNear(0.0, levelAfter(incoming, 0), "incoming starts at nothing")
        assertNear(0.5, levelAfter(incoming, 1500), "incoming halfway")
        assertNear(1.0, levelAfter(incoming, 3000), "incoming ends at full")
        assertTrue(outgoing.isRunning && incoming.isRunning, "both run throughout")

        val start = outgoing.envelope.startMs
        assertEquals(0, engine.retireFinishedLeaving(start + 2999), "nothing goes before the fade ends")
        assertEquals(1, engine.retireFinishedLeaving(start + 3000), "the outgoing goes at 0")
        assertTrue(fxOf(q1).isEmpty())
        assertSame(incoming, one(q2))
    }

    @Test
    fun `a first GO over 3 s fades its rows and effects in from nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.seedLooks()
        val look = client.look("Pulse and row", PULSE_WAVE, listOf("hex-1"), rowOn = "hex-2")
        val q1 = cue("Q1", 3000, look)
        val (s, entries) = stack("S", 0, q1)

        manager.activateEntry(state, s, entries[0])

        val arriving = one(q1)
        assertEquals(3000, arriving.envelope.durationMs)
        assertNear(0.0, levelAfter(arriving, 0), "the effect starts at nothing")
        assertNear(0.5, levelAfter(arriving, 1500), "halfway")
        assertNear(1.0, levelAfter(arriving, 3000), "and ends at full")
        assertTrue(engine.cueLayer.hasAssignments(q1))
        val early = engine.cueLayer.fadeWeightOf(q1)
        assertTrue(early < 0.2, "the rows start near 0, at $early")
        runBlocking { delay(300) }
        val later = engine.cueLayer.fadeWeightOf(q1)
        assertTrue(later > early && later < 0.5, "and rise with the fade, at $later")
        assertNotNull(manager.runState.runStateFor(state, s).fadeElapsedMs, "a fade is running")
    }

    @Test
    fun `a first GO with no fade or a 0 s fade snaps`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.seedLooks()
        val look = client.look("Pulse and row", PULSE_WAVE, listOf("hex-1"), rowOn = "hex-2")
        for ((i, fadeMs) in listOf(null, 0L).withIndex()) {
            val q = cue("Q$i", fadeMs, look)
            val (s, entries) = stack("S$i", i, q)

            manager.activateEntry(state, s, entries[0])

            assertFull(one(q), "fade $fadeMs: the effect is at full")
            assertEquals(1.0, engine.cueLayer.fadeWeightOf(q), "fade $fadeMs: the rows are at full")
            assertEquals(null, manager.runState.runStateFor(state, s).fadeElapsedMs, "fade $fadeMs: no fade to report")
            manager.deactivateStack(s, state)
        }
    }

    @Test
    fun `a GO mid-release takes back an effect the released cue shares, growing it from where it stands`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 1000, looks.pulse["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        transaction(state.database) { DaoCueStack[s].releaseTime = Duration.ofMillis(2000) }
        manager.activateEntry(state, s, entries[0])
        val shared = one(q1)
        manager.stopStack(state, s)
        assertTrue(shared.leaving)

        manager.activateEntry(state, s, entries[1])

        assertTrue(fxOf(q1).isEmpty(), "no second instance")
        assertSame(shared, one(q2))
        assertFalse(shared.leaving)
        assertEquals(1000, shared.envelope.durationMs)
        assertNear(1.0, levelAfter(shared, 1000), "back to full over Q2's fade")
    }

    @Test
    fun `a continuing Look effect keeps its instance, id and phase`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 3000, looks.pulse["hex-1"], looks.sine["hex-2"])
        val (s, entries) = stack("S", 0, q1, q2)

        manager.activateEntry(state, s, entries[0])
        val pulse = one(q1)
        val (id, started) = pulse.id to pulse.startedAtMs

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(fxOf(q1).isEmpty(), "Q1 has nothing left to fade")
        val q2Fx = fxOf(q2)
        assertEquals(2, q2Fx.size)
        val continuing = q2Fx.single { it.id == id }
        assertSame(pulse, continuing, "the same instance runs on")
        assertEquals(started, continuing.startedAtMs)
        assertFull(continuing, "and is not faded")
        assertFalse(continuing.leaving)
        assertEquals(stackPriority(holds.ranks.placeOf(s), 1), continuing.priority, "at the incoming cue's priority")
        val arriving = q2Fx.single { it.id != id }
        assertNear(0.0, levelAfter(arriving, 0), "the Sine arrives from nothing")
        assertTrue(continuing.composeOrder < arriving.composeOrder, "composing in Q2's layer order")
    }

    @Test
    fun `a cue composes in its own layer order however it was reached`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        // The Sine is Q2's first layer, the Pulse it continues from Q1 its second, both on hex-1.
        val q2 = cue("Q2", 3000, looks.sine["hex-1"], looks.pulse["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val pulse = one(q1)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        val sine = fxOf(q2).single { it !== pulse }
        assertSame(pulse, fxOf(q2).single { it === pulse }, "the Pulse continues")
        assertTrue(sine.composeOrder < pulse.composeOrder, "and composes over the Sine, as a cold GO into Q2 would")
    }

    @Test
    fun `a paused effect or an N-shot is not continued`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val looks = client.seedLooks()
        val shot = client.look("Shot", PULSE_WAVE, listOf("hex-2"), runs = 3)
        val q1 = cue("Q1", null, looks.pulse["hex-1"], shot)
        val q2 = cue("Q2", 2000, looks.pulse["hex-1"], shot)
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val (paused, oneShot) = fxOf(q1).partition { it.target.targetKey == "hex-1" }.let { it.first.single() to it.second.single() }
        engine.pauseFx(paused.id)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(paused.leaving && oneShot.leaving, "both leave with Q1")
        val arrived = fxOf(q2)
        assertEquals(2, arrived.size)
        assertTrue(arrived.none { it === paused || it === oneShot }, "Q2 starts its own")
        assertTrue(arrived.all { it.isRunning })
    }

    @Test
    fun `a 0 s cue snaps its effects`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", null, looks.sine["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)

        manager.activateEntry(state, s, entries[0])
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(fxOf(q1).isEmpty(), "the outgoing effect is removed at once")
        assertFull(one(q2), "the incoming one is at full")
    }

    @Test
    fun `GO BACK fades as GO does`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", 1000, looks.pulse["hex-1"])
        val q2 = cue("Q2", null, looks.sine["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[1])

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.BACKWARD)

        val leaving = one(q2)
        assertTrue(leaving.leaving, "Q2 shrinks over Q1's fade")
        assertEquals(1000, leaving.envelope.durationMs)
        val arriving = one(q1)
        assertNear(0.0, levelAfter(arriving, 0), "Q1 grows")
        assertEquals(1000, arriving.envelope.durationMs)
    }

    @Test
    fun `an effect-only cue fades, and the run state says so`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 2000, looks.sine["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertFalse(engine.cueLayer.hasAssignments(q2), "no rows on either side")
        assertNotNull(manager.runState.runStateFor(state, s).fadeElapsedMs, "a fade is running")
        assertTrue(one(q1).leaving)
        assertNear(0.0, levelAfter(one(q2), 0), "Q2's effect grows")
    }

    @Test
    fun `a GO onto a cue another stack holds moves no envelope`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 2000, looks.sine["hex-2"])
        val (s, sEntries) = stack("S", 0, q1, q2)
        val (t, tEntries) = stack("T", 1, q2)
        manager.activateEntry(state, t, tEntries[0])
        val held = one(q2)
        // T's own first GO is fading it in; S's GO leaves that ramp where it is.
        val envelope = held.envelope
        manager.activateEntry(state, s, sEntries[0])

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertSame(held, one(q2))
        assertEquals(envelope, held.envelope, "already on stage: nothing moves")
        assertTrue(one(q1).leaving, "the outgoing side still fades")
    }

    @Test
    fun `a stack leaving a cue a press holds leaves its effects at full`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 2000, looks.sine["hex-2"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        holds.takeLooseCue(state, q1)
        val pressed = one(q1)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertSame(pressed, one(q1))
        assertFalse(pressed.leaving)
        assertFull(pressed)
    }

    @Test
    fun `a loose press snaps on and off`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q = cue("Q", 2000, looks.pulse["hex-1"])

        holds.takeLooseCue(state, q)
        assertFull(one(q), "a loose hold has no fade")

        holds.dropLoose(state, q)
        assertTrue(fxOf(q).isEmpty(), "and lets go at once")
    }

    @Test
    fun `a cue brought back on mid-fade keeps its instances and returns to full`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 3000, looks.sine["hex-2"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val pulse = one(q1)
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        assertTrue(pulse.leaving)

        // A press brings Q1 back while its fade-out runs: a snap arrival.
        holds.takeLooseCue(state, q1)

        assertSame(pulse, one(q1), "kept, not respawned")
        assertFalse(pulse.leaving)
        assertFull(pulse, "back to full at once")
        assertEquals(0, engine.retireFinishedLeaving(System.currentTimeMillis() + 10_000), "and never retired")
    }

    @Test
    fun `a cue taken back by another stack's fade grows from where it stood`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q0 = cue("Q0", null, looks.sine["hex-2"])
        val q1 = cue("Q1", 2000, looks.pulse["hex-1"])
        val q2 = cue("Q2", 3000, looks.sine["hex-2"])
        val (s, sEntries) = stack("S", 0, q1, q2)
        val (t, tEntries) = stack("T", 1, q0, q1)
        manager.activateEntry(state, s, sEntries[0])
        val pulse = one(q1)
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        val fadingOut = pulse.envelope
        manager.activateEntry(state, t, tEntries[0])

        manager.advanceStack(state, t, CueStackManager.AdvanceDirection.FORWARD)

        assertSame(pulse, one(q1))
        assertFalse(pulse.leaving)
        assertEquals(2000, pulse.envelope.durationMs, "over T's GO into Q1")
        assertNear(1.0, pulse.envelope.to, "back to full")
        val reached = fadingOut.at(pulse.envelope.startMs)
        assertTrue(kotlin.math.abs(pulse.envelope.from - reached) < 0.02, "from where its fade-out had reached ($reached), ${pulse.envelope.from}")
    }

    @Test
    fun `a GO BACK on the same stack mid-fade keeps the returning cue's instances`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", 1000, looks.pulse["hex-1"])
        val q2 = cue("Q2", 3000, looks.sine["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val pulse = one(q1).also { it.carryEnvelope(FxEnvelope.FULL) }
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        assertTrue(pulse.leaving)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.BACKWARD)

        assertSame(pulse, one(q1), "kept, not respawned")
        assertTrue(one(q2).leaving)
        assertFalse(pulse.leaving)
        assertEquals(1000, pulse.envelope.durationMs, "growing back over Q1's fade")
        assertTrue(pulse.envelope.from > 0.5, "from where it stood, ${pulse.envelope.from}")
    }

    @Test
    fun `a cue taken back gets back the effects the next cue took over, as fresh instances`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"], looks.sine["hex-2"])
        val q2 = cue("Q2", 3000, looks.pulse["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val (pulse, sine) = fxOf(q1).partition { it.target.targetKey == "hex-1" }.let { it.first.single() to it.second.single() }
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        assertSame(pulse, one(q2), "Q2 took the Pulse over")

        holds.takeLooseCue(state, q1)

        val back = fxOf(q1)
        assertEquals(2, back.size, "Q1 runs both its effects again")
        assertTrue(back.any { it === sine }, "its own Sine kept")
        assertTrue(back.single { it.target.targetKey == "hex-1" } !== pulse, "and a Pulse of its own")
        assertSame(pulse, one(q2), "while Q2 keeps the one it runs")
    }

    @Test
    fun `adoptions go back when the outgoing cue turns out to be held`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", null, looks.pulse["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val pulse = one(q1)
        val data = transaction(state.database) { buildCueGoData(DaoCue[q2], DaoCueStackEntry[entries[1]]) }

        // A GO's two halves with a press landing between them.
        val acquired = holds.acquire(
            state, data, CueHold.Stack(s, entries[1]), cueDerivedPriority(data, holds.ranks), CueHolds.Arrival.SNAP,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), fireEvents = false, stackTag = s, adoptFrom = q1,
        )
        assertSame(pulse, one(q2))
        holds.takeLooseCue(state, q1)
        assertFalse(holds.release(state, q1, CueHold.Stack(s, entries[0]), CueHolds.Departure.SNAP).last)

        holds.giveBack(state, acquired.adopted, respawnFor = q2)

        assertSame(pulse, one(q1), "Q1, still on, has its Pulse back")
        assertEquals(holds.priorityOf(q1), pulse.priority)
        assertTrue(one(q2) !== pulse, "and Q2 runs one of its own")
    }

    // ─── FX in and FX out ────────────────────────────────────────────────────────────────────

    private fun lanes(cueId: Int, vararg lanes: TransitionLaneDto) = transaction(state.database) { DaoCue[cueId].transition = lanes.toList() }

    private fun fxIn(startMs: Long? = null, timeMs: Long? = null, target: CueTargetDto? = null) = TransitionLaneDto(TransitionKind.FX_IN, target, startMs, timeMs)

    private fun fxOut(startMs: Long? = null, timeMs: Long? = null, target: CueTargetDto? = null) = TransitionLaneDto(TransitionKind.FX_OUT, target, startMs, timeMs)

    private fun lengthOf(stackId: Int) = manager.runState.runStateFor(state, stackId).transitionDurationMs

    @Test
    fun `a late FX in waits at nothing, in the phase of one started at the GO`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 3000, looks.sine["hex-1"])
        lanes(q2, fxIn(startMs = 60_000, timeMs = 1000))
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val outgoing = one(q1)

        manager.activateEntry(state, s, entries[1])

        val late = one(q2)
        assertEquals(3000, outgoing.envelope.durationMs, "no lane out, so the cue's fade")
        assertEquals(60_000, late.envelope.startMs - outgoing.envelope.startMs, "both from one instant")
        assertNear(0.0, levelAfter(late, -30_000), "waiting")
        assertNear(0.5, levelAfter(late, 500), "half way in")
        assertTrue(late.isRunning && late.startedAtMs < late.envelope.startMs - 30_000, "running since the GO")
        assertEquals(61_000, lengthOf(s))
        val elapsed = manager.runState.runStateFor(state, s).fadeElapsedMs
        assertTrue(assertNotNull(elapsed) < 30_000, "the fade runs from the GO, $elapsed ms in")
    }

    @Test
    fun `an early FX out goes before the cue is in`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"], looks.pulse["hex-2"])
        val q2 = cue("Q2", 3000, looks.sine["hex-1"])
        lanes(q2, fxOut(timeMs = 0), fxOut(timeMs = 500, target = CueTargetDto("fixture", "hex-2")))
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])

        manager.activateEntry(state, s, entries[1])

        val leaving = one(q1)
        assertEquals("hex-2", leaving.target.targetKey, "a time of 0 takes the other off at the GO")
        assertEquals(500, leaving.envelope.durationMs)
        assertEquals(1, engine.retireFinishedLeaving(leaving.envelope.startMs + 500))
        assertEquals(3000, one(q2).envelope.durationMs)
        assertEquals(3000, lengthOf(s))
    }

    @Test
    fun `an effect both cues run has no lane, and one on a group takes the group's`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        LocateTestSupport.seedGroup(state, projectId, "wash", "hex-1", "hex-2")
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 1000, looks.pulse["hex-1"])
        adHoc(q2, "wash", run = null, type = "group")
        lanes(q2, fxIn(startMs = 9000), fxIn(startMs = 2000, target = CueTargetDto("group", "wash")))
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val pulse = one(q1)

        manager.activateEntry(state, s, entries[1])

        assertFull(pulse, "the shared one runs on")
        val onGroup = fxOf(q2).single { it !== pulse }
        assertNear(0.0, levelAfter(onGroup, 0), "from nothing")
        assertEquals(3000, lengthOf(s), "the kind's lane has nothing to bring on")
    }

    @Test
    fun `an effect taken back from a release comes up on its lane, from where it stands`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 1000, looks.pulse["hex-1"])
        lanes(q2, fxIn(startMs = 60_000, timeMs = 400))
        val (s, entries) = stack("S", 0, q1, q2)
        transaction(state.database) { DaoCueStack[s].releaseTime = Duration.ofMinutes(10) }
        manager.activateEntry(state, s, entries[0])
        val shared = one(q1)
        manager.stopStack(state, s)

        manager.activateEntry(state, s, entries[1])

        assertSame(shared, one(q2))
        assertFalse(shared.leaving)
        assertEquals(400, shared.envelope.durationMs)
        assertTrue(levelAfter(shared, 0) in 0.9..1.0, "it stands until its lane starts")
        assertNear(1.0, levelAfter(shared, 400), "then grows to full")
    }

    @Test
    fun `a GO during a late start never shows an effect the next cue does not have, and starts one it has afresh`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 1000, looks.sine["hex-1"], looks.sine["hex-2"])
        lanes(q2, fxIn(startMs = 60_000))
        val q3 = cue("Q3", 2000, looks.sine["hex-2"])
        val (s, entries) = stack("S", 0, q1, q2, q3)
        manager.activateEntry(state, s, entries[0])
        manager.activateEntry(state, s, entries[1])
        val dropped = fxOf(q2).single { it.target.targetKey == "hex-1" }
        val shared = fxOf(q2).single { it.target.targetKey == "hex-2" }

        manager.activateEntry(state, s, entries[2])

        assertTrue(dropped.leaving)
        assertNear(0.0, dropped.envelope.from, "never seen")
        assertSame(shared, one(q3))
        assertNear(0.0, levelAfter(shared, 0), "from nothing")
        assertEquals(2000, shared.envelope.durationMs)
        assertNear(1.0, levelAfter(shared, 2000), "over Q3's own fade")
    }

    @Test
    fun `a stop during a late start leaves the effect at nothing`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", 1000, looks.sine["hex-1"])
        lanes(q1, fxIn(startMs = 60_000))
        val (s, entries) = stack("S", 0, q1)
        transaction(state.database) { DaoCueStack[s].releaseTime = Duration.ofMillis(2000) }
        manager.activateEntry(state, s, entries[0])
        val late = one(q1)

        manager.stopStack(state, s)

        assertTrue(late.leaving)
        assertNear(0.0, late.envelope.from, "it never came on")
        engine.retireFinishedLeaving()
        assertTrue(fxOf(q1).isEmpty())
    }

    @Test
    fun `a snap cue lands its rows at the GO and its effect on its lane, and a GO before that takes it off unseen`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val looks = client.seedLooks()
        val rowAndSine = client.look("Row and Sine", emptyMap(), listOf("hex-1"), rowOn = "hex-2")
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", null, rowAndSine)
        lanes(q2, fxIn(startMs = 60_000, timeMs = 500))
        val q3 = cue("Q3", 1000, looks.pulse["hex-2"])
        val (s, entries) = stack("S", 0, q1, q2, q3)
        manager.activateEntry(state, s, entries[0])

        manager.activateEntry(state, s, entries[1])

        assertTrue(fxOf(q1).isEmpty(), "the outgoing effect goes at once")
        // The crossfade's first tick lands them.
        runBlocking { withTimeoutOrNull(5_000) { while (engine.cueLayer.fadeWeightOf(q2) < 1.0) delay(5) } }
        assertEquals(1.0, engine.cueLayer.fadeWeightOf(q2), "its rows are in")
        val late = one(q2)
        assertEquals(500, late.envelope.durationMs)
        assertEquals(60_500, lengthOf(s))

        manager.activateEntry(state, s, entries[2])
        assertTrue(late.leaving)
        assertNear(0.0, late.envelope.from, "it never came on")
    }

    @Test
    fun `an effect waiting for its lane is never raised by a snap GO, a re-fire or a stop with no release`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", 1000, looks.sine["hex-1"])
        lanes(q1, fxIn(startMs = 60_000))
        val q2 = cue("Q2", null, looks.pulse["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        val leave = mapOf(
            "a snap GO" to { manager.activateEntry(state, s, entries[1]) },
            "a re-fire" to { manager.activateEntry(state, s, entries[0]) },
            "a stop" to { manager.deactivateStack(s, state) },
        )
        for ((how, go) in leave) {
            manager.activateEntry(state, s, entries[0])
            val late = one(q1)

            go()

            assertTrue(engine.getFx(late.id) == null, "$how takes it off")
            assertNear(0.0, late.envelope.at(System.currentTimeMillis()), "$how, unseen")
            manager.deactivateStack(s, state)
        }

        manager.activateEntry(state, s, entries[0])
        holds.takeLooseCue(state, q1)
        manager.deactivateStack(s, state)
        assertFull(one(q1), "one a press keeps")
    }

    @Test
    fun `a snap GO that takes over an effect still waiting puts it on in full`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", 1000, looks.sine["hex-1"])
        lanes(q1, fxIn(startMs = 60_000))
        val q2 = cue("Q2", null, looks.sine["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val late = one(q1)

        manager.activateEntry(state, s, entries[1])

        assertSame(late, one(q2))
        assertFull(late)
    }

    @Test
    fun `a GO that only lands or takes off an effect at once is as long as the stack says, 0`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val empty = cue("Empty", null)
        val lands = cue("Lands", 3000, looks.pulse["hex-1"])
        lanes(lands, fxIn(timeMs = 0))
        val same = cue("Same", 3000, looks.pulse["hex-1"])
        lanes(same, fxIn(timeMs = 0), fxOut(timeMs = 0))
        val goes = cue("Goes", 3000)
        lanes(goes, fxOut(timeMs = 0))
        val cues = listOf(empty, lands, same, goes)
        val (s, entries) = stack("S", 0, *cues.toIntArray())
        manager.activateEntry(state, s, entries[0])

        for ((i, length) in listOf(1 to 0L, 2 to 3000L, 3 to 0L)) {
            manager.activateEntry(state, s, entries[i])
            assertEquals(length, lengthOf(s), "entry $i")
            val told = transaction(state.database) { transitionLength(state, cues[i - 1], cues[i], DaoCueStack[s].moveInDarkSettings) }
            assertEquals(told, lengthOf(s), "entry $i, as the stack tells it")
        }
    }

    // ─── Effect runs (stack-timeline plan D7, D8) ────────────────────────────────────────────

    /** An immediate ad-hoc dimmer effect on [fixture] in [cueId], in run [run]; answers its row's uuid. */
    private fun adHoc(
        cueId: Int,
        fixture: String,
        run: UUID?,
        division: Double = 1.0,
        ownBpm: Double? = null,
        runs: Int? = null,
        sort: Int = 0,
        order: String = "NORMAL",
        wings: Int = 1,
        start: String? = null,
        type: String = "fixture",
    ): UUID = transaction(state.database) {
        DaoCueAdHocFxEntity.new {
            cue = DaoCue[cueId]
            targetType = type; targetKey = fixture
            fxType = "Wave"; family = "intensity"; attribute = "dimmer"
            cycle = division; blendMode = "OVERRIDE"; this.order = order
            parameters = PULSE_WAVE
            this.wings = wings
            this.ownBpm = ownBpm
            this.runs = runs
            this.start = start
            sortOrder = sort
            runUuid = run
        }.uuid
    }

    /** A stack of [cues] with its first entry live. */
    private fun runStack(vararg cues: Int): Pair<Int, List<Int>> {
        val (s, entries) = stack("S", 0, *cues)
        manager.activateEntry(state, s, entries[0])
        return s to entries
    }

    @Test
    fun `an effect run is handed on with its id and phase`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", run) }
        val q2 = cue("Q2", 3000)
        val row2 = adHoc(q2, "hex-1", run)
        val (s, _) = runStack(q1, q2)
        val pulse = one(q1)
        val (id, started) = pulse.id to pulse.startedAtMs

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(fxOf(q1).isEmpty(), "Q1 has nothing left to fade")
        assertSame(pulse, one(q2), "the same instance runs on")
        assertEquals(id, pulse.id)
        assertEquals(started, pulse.startedAtMs)
        assertFull(pulse, "and is not faded")
        assertEquals(row2, pulse.layerFxUuid, "stamped with Q2's row")
        assertEquals(run, pulse.runUuid)
        assertEquals(stackPriority(holds.ranks.placeOf(s), 1), pulse.priority)
    }

    @Test
    fun `a new speed inside a run is an edit in place at the GO`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", run) }
        val q2 = cue("Q2", 3000).also { adHoc(it, "hex-1", run, division = 0.5) }
        val (s, _) = runStack(q1, q2)
        val pulse = one(q1)
        val (id, started) = pulse.id to pulse.startedAtMs

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(fxOf(q1).isEmpty())
        val running = one(q2)
        assertEquals(id, running.id, "the same effect runs on")
        assertEquals(started, running.startedAtMs, "phase kept")
        assertEquals(0.5, running.timing.cycle, "at Q2's speed from the GO")
        assertFull(running, "with no fade of its own")
    }

    @Test
    fun `a run moving onto Own tempo restarts its phase`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", run) }
        val q2 = cue("Q2", 3000).also { adHoc(it, "hex-1", run, division = 4.0, ownBpm = 120.0) }
        val (s, _) = runStack(q1, q2)
        val id = one(q1).id

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        val running = one(q2)
        assertEquals(id, running.id, "edited in place")
        assertTrue(running.onOwnTempo)
        assertEquals(TimingSource.WALL_CLOCK, running.timingSource, "on the wall-clock loop")
        assertTrue(running.accumulatedScaledMs < 1000.0, "near the top of its 2 s cycle: ${running.accumulatedScaledMs}")
    }

    @Test
    fun `different run keys fade one effect out and the other in`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", UUID.randomUUID()) }
        val q2 = cue("Q2", 3000).also { adHoc(it, "hex-1", UUID.randomUUID()) }
        val (s, _) = runStack(q1, q2)
        val outgoing = one(q1)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(outgoing.leaving, "Q1's shrinks over the fade")
        val incoming = one(q2)
        assertTrue(incoming !== outgoing)
        assertNear(0.0, levelAfter(incoming, 0), "Q2's grows from nothing")
    }

    @Test
    fun `an effect with no run key restarts at every GO, as before`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", null) }
        val q2 = cue("Q2", 3000).also { adHoc(it, "hex-1", null) }
        val (s, _) = runStack(q1, q2)
        val outgoing = one(q1)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(outgoing.leaving)
        val incoming = one(q2)
        assertTrue(incoming !== outgoing && incoming.id != outgoing.id)
        assertNear(0.0, levelAfter(incoming, 0), "grows from nothing")
    }

    @Test
    fun `a paused effect or an N-shot is not handed on`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val (run, shotRun) = UUID.randomUUID() to UUID.randomUUID()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", run); adHoc(it, "hex-2", shotRun, runs = 3, sort = 1) }
        val q2 = cue("Q2", 2000).also { adHoc(it, "hex-1", run); adHoc(it, "hex-2", shotRun, runs = 3, sort = 1) }
        val (s, _) = runStack(q1, q2)
        val (paused, oneShot) = fxOf(q1).partition { it.target.targetKey == "hex-1" }.let { it.first.single() to it.second.single() }
        engine.pauseFx(paused.id)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(paused.leaving && oneShot.leaving, "both leave with Q1")
        val arrived = fxOf(q2)
        assertEquals(2, arrived.size)
        assertTrue(arrived.none { it.id == paused.id || it.id == oneShot.id }, "Q2 starts its own")
    }

    @Test
    fun `an N-shot row in a run starts afresh rather than taking the run over`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", run) }
        val q2 = cue("Q2", 2000).also { adHoc(it, "hex-1", run, runs = 3) }
        val (s, _) = runStack(q1, q2)
        val forever = one(q1)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(forever.leaving, "Q1's leaves over the fade")
        assertEquals(null, forever.dynamics.runs, "untouched")
        val accent = one(q2)
        assertTrue(accent.id != forever.id)
        assertEquals(3, accent.dynamics.runs)
        assertNear(0.0, levelAfter(accent, 0), "the accent grows from nothing")
    }

    @Test
    fun `GO BACK hands a run back with its own settings`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        val q1 = cue("Q1", 1000)
        val row1 = adHoc(q1, "hex-1", run)
        val q2 = cue("Q2", 1000).also { adHoc(it, "hex-1", run, division = 0.5) }
        val (s, _) = runStack(q1, q2)
        val (id, started) = one(q1).let { it.id to it.startedAtMs }
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        assertEquals(id, one(q2).id)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.BACKWARD)

        assertTrue(fxOf(q2).isEmpty())
        val back = one(q1)
        assertEquals(id, back.id, "the same effect runs on")
        assertEquals(started, back.startedAtMs)
        assertEquals(1.0, back.timing.cycle, "at Q1's speed again")
        assertEquals(row1, back.layerFxUuid)
    }

    @Test
    fun `a press between the GO's two holds gives a handed-on run back as it was`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        val q1 = cue("Q1", null)
        val row1 = adHoc(q1, "hex-1", run)
        val q2 = cue("Q2", null)
        val row2 = adHoc(q2, "hex-1", run, division = 0.5)
        val (s, entries) = runStack(q1, q2)
        val id = one(q1).id
        val data = transaction(state.database) { buildCueGoData(DaoCue[q2], DaoCueStackEntry[entries[1]]) }

        val acquired = holds.acquire(
            state, data, CueHold.Stack(s, entries[1]), cueDerivedPriority(data, holds.ranks), CueHolds.Arrival.SNAP,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), fireEvents = false, stackTag = s, adoptFrom = q1,
        )
        assertEquals(id, one(q2).id, "handed on")
        assertEquals(0.5, one(q2).timing.cycle)
        assertEquals(row2, one(q2).layerFxUuid)
        holds.takeLooseCue(state, q1)
        assertFalse(holds.release(state, q1, CueHold.Stack(s, entries[0]), CueHolds.Departure.SNAP).last)

        holds.giveBack(state, acquired.adopted, respawnFor = q2)

        val back = one(q1)
        assertEquals(id, back.id, "Q1, still on, has its effect back")
        assertEquals(1.0, back.timing.cycle, "at its own speed")
        assertEquals(row1, back.layerFxUuid, "stamped with its own row")
        assertEquals(holds.priorityOf(q1), back.priority)
        val own = one(q2)
        assertTrue(own.id != id, "and Q2 runs one of its own")
        assertEquals(0.5, own.timing.cycle)
        assertEquals(row2, own.layerFxUuid)
    }

    @Test
    fun `a run that cannot be edited back marks the cue it returns to`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        // Wings under Centre out spawn (the stored row is read leniently) but are refused by an edit
        // that moves the Order back onto it.
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", run, order = "CENTRE_OUT", wings = 2) }
        val q2 = cue("Q2", null).also { adHoc(it, "hex-1", run, wings = 2) }
        val (s, entries) = runStack(q1, q2)
        val id = one(q1).id
        val data = transaction(state.database) { buildCueGoData(DaoCue[q2], DaoCueStackEntry[entries[1]]) }
        val acquired = holds.acquire(
            state, data, CueHold.Stack(s, entries[1]), cueDerivedPriority(data, holds.ranks), CueHolds.Arrival.SNAP,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), fireEvents = false, stackTag = s, adoptFrom = q1,
        )
        assertEquals(id, one(q2).id, "handed on")
        holds.takeLooseCue(state, q1)
        holds.release(state, q1, CueHold.Stack(s, entries[0]), CueHolds.Departure.SNAP)

        holds.giveBack(state, acquired.adopted, respawnFor = q2)

        assertEquals(id, one(q1).id, "Q1 has its effect back")
        assertEquals(SpreadOrder.NORMAL, one(q1).order, "still as Q2 had it")
        assertTrue(holds.isEdited(q1), "so Q1 reads edited since GO")
    }

    @Test
    fun `a run key on two rows hands one instance to one row`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", run); adHoc(it, "hex-1", run, sort = 1) }
        val q2 = cue("Q2", 2000).also { adHoc(it, "hex-1", run); adHoc(it, "hex-1", run, sort = 1); adHoc(it, "hex-1", run, sort = 2) }
        val (s, _) = runStack(q1, q2)
        val outgoing = fxOf(q1).map { it.id }.toSet()
        assertEquals(2, outgoing.size)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(fxOf(q1).isEmpty(), "both of Q1's are taken")
        val arrived = fxOf(q2)
        assertEquals(3, arrived.size)
        assertEquals(3, arrived.map { it.id }.toSet().size, "no instance runs twice")
        assertEquals(outgoing, arrived.filter { it.id in outgoing }.map { it.id }.toSet())
        assertEquals(3, arrived.map { it.layerFxUuid }.toSet().size, "each row has its own")
        assertNear(0.0, levelAfter(arrived.single { it.id !in outgoing }, 0), "the third grows from nothing")
    }

    @Test
    fun `Update stage on a cue a run was handed to reconciles by its row`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", run) }
        val q2 = cue("Q2", null)
        val row2 = adHoc(q2, "hex-1", run)
        val (s, _) = runStack(q1, q2)
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        val running = one(q2)
        transaction(state.database) { DaoCue[q2].adHocFx.single { it.uuid == row2 }.cycle = 0.25 }

        val answer = assertNotNull(uk.me.cormack.lighting7.routes.updateStage(state, q2, dryRun = false))

        assertEquals(uk.me.cormack.lighting7.routes.UpdateStageFx(edited = 1, stopped = 0, started = 0), answer.fx)
        val after = one(q2)
        assertEquals(running.id, after.id, "the handed-on instance is Q2's own row's")
        assertEquals(0.25, after.timing.cycle)
    }

    @Test
    fun `a GO during a fade takes both cues' effects down from where they stand`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 3000, looks.sine["hex-1"])
        val q3 = cue("Q3", 1000, looks.pulse["hex-2"])
        val (s, entries) = stack("S", 0, q1, q2, q3)
        manager.activateEntry(state, s, entries[0])
        val pulse = one(q1)
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        val sine = one(q2)
        // Part way through the fade, whatever the clock says.
        val now = System.currentTimeMillis()
        pulse.carryEnvelope(FxEnvelope.ramp(0.7, 0.0, 60_000, EasingCurve.LINEAR, now, leaving = true))
        sine.carryEnvelope(FxEnvelope.ramp(0.3, 1.0, 60_000, EasingCurve.LINEAR, now))

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertSame(pulse, one(q1), "Q1's effect is still going")
        assertSame(sine, one(q2))
        for ((fx, level) in listOf(pulse to 0.7, sine to 0.3)) {
            assertTrue(fx.leaving)
            assertEquals(level, fx.envelope.from, 0.01)
            assertEquals(1000, fx.envelope.durationMs, "over Q3's fade")
        }

        manager.deactivateStack(s, state)
        assertTrue(fxOf(q1).isEmpty() && fxOf(q2).isEmpty() && fxOf(q3).isEmpty(), "a stop at once takes them all")
    }

    @Test
    fun `a snap GO during a fade that itself cut one short takes every leaving effect at once`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 60_000, looks.sine["hex-1"])
        val q3 = cue("Q3", 60_000, looks.pulse["hex-2"])
        val q4 = cue("Q4", null, looks.sine["hex-2"])
        val (s, entries) = stack("S", 0, q1, q2, q3, q4)
        manager.activateEntry(state, s, entries[0])
        repeat(2) { manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD) }
        assertTrue(one(q1).leaving && one(q2).leaving)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertTrue(fxOf(q1).isEmpty() && fxOf(q2).isEmpty() && fxOf(q3).isEmpty())
        assertFull(one(q4))
    }

    @Test
    fun `a re-fire during a fade takes the outgoing cue's effects at once`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 60_000, looks.sine["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        assertTrue(one(q1).leaving)

        manager.activateEntry(state, s, entries[1])

        assertTrue(fxOf(q1).isEmpty())
        assertFull(one(q2))
    }

    @Test
    fun `a stop after a GO during a fade lets every cue's effects go over the release`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 60_000, looks.sine["hex-1"])
        val q3 = cue("Q3", 60_000, looks.pulse["hex-2"])
        val (s, entries) = stack("S", 0, q1, q2, q3)
        manager.activateEntry(state, s, entries[0])
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        manager.stopStack(state, s)

        for (fx in listOf(one(q1), one(q2), one(q3))) {
            assertTrue(fx.leaving)
            assertEquals(2_000, fx.envelope.durationMs, "over the stack's release time")
        }
        assertTrue(manager.isReleasing(s), "the stack keeps its rank until they have gone")
        manager.deactivateStack(s, state)
    }

    @Test
    fun `a GO during a fade adopts an effect from where it stands`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.sine["hex-1"])
        val q2 = cue("Q2", 3000, looks.pulse["hex-1"])
        val q3 = cue("Q3", 1000, looks.sine["hex-1"], looks.pulse["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2, q3)
        manager.activateEntry(state, s, entries[0])
        val sine = one(q1)
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        val pulse = one(q2)
        val now = System.currentTimeMillis()
        sine.carryEnvelope(FxEnvelope.ramp(0.7, 0.0, 60_000, EasingCurve.LINEAR, now, leaving = true))
        pulse.carryEnvelope(FxEnvelope.ramp(0.3, 1.0, 60_000, EasingCurve.LINEAR, now))

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertEquals(setOf(sine.id, pulse.id), fxOf(q3).map { it.id }.toSet(), "both run on under Q3")
        for ((fx, level) in listOf(sine to 0.7, pulse to 0.3)) {
            assertFalse(fx.leaving)
            assertEquals(level, fx.envelope.from, 0.01)
            assertEquals(1.0, fx.envelope.to)
            assertEquals(1000, fx.envelope.durationMs)
        }
    }

    @Test
    fun `a stack stop snaps its effects`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 3000, looks.sine["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        manager.deactivateStack(s, state)

        assertTrue(fxOf(q1).isEmpty() && fxOf(q2).isEmpty())
    }

    @Test
    fun `a cue's timed ad-hoc effects are not faded but its immediate ones are`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null)
        transaction(state.database) {
            DaoCueAdHocFxEntity.new {
                cue = DaoCue[q1]
                targetType = "fixture"; targetKey = "hex-2"
                fxType = "Wave"; family = "intensity"; attribute = "dimmer"
                cycle = 1.0; blendMode = "OVERRIDE"; order = "NORMAL"
                parameters = emptyMap()
            }
        }
        val q2 = cue("Q2", 1000, looks.pulse["hex-1"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val adHoc = one(q1)

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertSame(adHoc, one(q1))
        assertTrue(adHoc.leaving, "an ad-hoc effect shrinks like a layer's")
        assertNotNull(adHoc.layerFxUuid, "matched by its own row when Q1 is taken back")
    }

    @Test
    fun `a Look FX's start reaches the stage, and an FX carried across a GO keeps its anchor`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.seedLooks()
        val restart = client.look("Restart pulse", PULSE_WAVE, listOf("hex-1"), start = "restart")
        val q1 = cue("Q1", null, restart)
        val q2 = cue("Q2", 3000, restart)
        val (s, entries) = stack("S", 0, q1, q2)

        manager.activateEntry(state, s, entries[0])
        val pulse = one(q1)
        assertEquals(FxStart.RESTART, pulse.dynamics.start, "stored canonically and spawned with it")
        val anchor = engine.speedMasters.clockFor(pulse.speedMasterSlot).currentTick.tickNumber
        pulse.anchorTick = anchor

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        val continuing = one(q2)
        assertSame(pulse, continuing, "the same instance runs on")
        assertEquals(anchor, continuing.anchorTick, "a GO is not a spawn: it keeps its place")
    }

    @Test
    fun `a run carried across a GO onto another start keeps its place`() = testApplication {
        mountTestApp(state)
        jsonClient().seedLooks()
        val run = UUID.randomUUID()
        val q1 = cue("Q1", null).also { adHoc(it, "hex-1", run, start = "RESTART") }
        val q2 = cue("Q2", 3000).also { adHoc(it, "hex-1", run, start = "NEXT_BAR") }
        val q3 = cue("Q3", 3000).also { adHoc(it, "hex-1", run) }
        val (s, _) = runStack(q1, q2, q3)
        val pulse = one(q1)
        val tick = engine.speedMasters.clockFor(pulse.speedMasterSlot).currentTick.tickNumber
        pulse.anchorTick = tick - 30

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        val onBar = one(q2)
        assertEquals(pulse.id, onBar.id, "the same effect runs on")
        assertEquals(FxStart.NEXT_BAR, onBar.dynamics.start, "at Q2's start")
        assertEquals(tick - 30, onBar.anchorTick, "a GO is not a spawn: the anchor holds")

        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)
        val free = one(q3)
        assertEquals(FxStart.FREE, free.dynamics.start)
        val shift = assertNotNull(free.cycleShift, "onto FREE the anchor becomes a shift")
        assertEquals(-(tick - 30 - FxPhase.ORIGIN_TICK).toDouble(), shift.ticks, "counting from the master's origin, as many ticks run")
    }

    // ─── The programmer ──────────────────────────────────────────────────────────────────────

    @Test
    fun `a pad press spawns a Look FX with its stored start`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.seedLooks()
        val nextBar = client.look("Bar pulse", PULSE_WAVE, listOf("hex-1"), start = "NEXT_BAR")
        val pressed = client.post("/api/rest/projects/$projectId/looks/${nextBar.id}/toggle") {
            contentType(ContentType.Application.Json)
            setBody(ToggleLookRequest(targets = listOf(CueTargetDto("fixture", "hex-1"))))
        }
        assertEquals(HttpStatusCode.OK, pressed.status)
        assertEquals(FxStart.NEXT_BAR, bandFx().single().dynamics.start)
    }

    @Test
    fun `a pad press at a 2 s programmer fade grows the effect, and a release shrinks it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val looks = client.seedLooks()
        suspend fun press() = client.post("/api/rest/projects/$projectId/looks/${looks.pulse["hex-1"].id}/toggle") {
            contentType(ContentType.Application.Json)
            setBody(ToggleLookRequest(targets = listOf(CueTargetDto("fixture", "hex-1")), fadeMs = 2000))
        }

        assertEquals(HttpStatusCode.OK, press().status)
        val effect = bandFx().single()
        assertEquals(2000, effect.envelope.durationMs)
        assertNear(0.0, levelAfter(effect, 0), "it grows from nothing")
        assertNear(1.0, levelAfter(effect, 2000), "to full")

        assertEquals(HttpStatusCode.OK, press().status)
        assertSame(effect, bandFx().single(), "the release leaves it to shrink")
        assertTrue(effect.leaving)
        assertTrue(engine.programmerLayerFx().isEmpty(), "and it is no longer its layer's")
        assertEquals(1, engine.retireFinishedLeaving(effect.envelope.startMs + 2000))
        assertTrue(bandFx().isEmpty())
    }

    @Test
    fun `a press over a value it moves lands its effect at full, and its release stops it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.seedLooks()
        val washPulse = client.look("Wash pulse", PULSE_WAVE, listOf("hex-1"), rowOn = "hex-1")
        val source = LayerSource.look(washPulse.id, UUID.fromString(washPulse.uuid), washPulse.name)
        val targets = listOf(CueTargetDto("fixture", "hex-1"))

        state.show.programmerLayerStack.toggle(source, targets, fadeMs = 2000)
        val effect = bandFx().single()
        assertFull(effect, "its own row's value would snap under a growing effect")

        state.show.programmerLayerStack.toggle(source, targets, fadeMs = 2000)
        assertTrue(bandFx().isEmpty(), "stopped, so the value ramps")
    }

    @Test
    fun `a press with no fade snaps, as before`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val source = LayerSource.look(looks.pulse["hex-1"].id, UUID.fromString(looks.pulse["hex-1"].uuid), looks.pulse["hex-1"].name)
        val targets = listOf(CueTargetDto("fixture", "hex-1"))

        state.show.programmerLayerStack.toggle(source, targets)
        assertFull(bandFx().single())

        state.show.programmerLayerStack.toggle(source, targets)
        assertTrue(bandFx().isEmpty(), "and comes off at once")
    }

    @Test
    fun `Clear at a fade shrinks the band, and a Release shrinks its local effects`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val source = LayerSource.look(looks.pulse["hex-1"].id, UUID.fromString(looks.pulse["hex-1"].uuid), looks.pulse["hex-1"].name)
        state.show.programmerLayerStack.toggle(source, listOf(CueTargetDto("fixture", "hex-1")))
        val layerFx = bandFx().single()

        clearProgrammerCompletely(state, fadeMs = 1500)

        assertTrue(layerFx.leaving, "Clear lets it go over its fade")
        assertEquals(1500, layerFx.envelope.durationMs)

        // A local effect: the programmer's own, on hex-2.
        val local = FxTestSupport.start(state, "Wave", "hex-2", "dimmer", programmerBand = true)
        assertTrue(local.isLocalFx)

        val answer = ProgrammerHandler.clearTarget(
            state, ProgrammerClearTargetInMessage("fixture", "hex-2", fadeMs = 800, requestId = "r"),
        )

        assertEquals(1, answer.fx)
        assertTrue(local.leaving, "Release lets it go over the programmer fade")
        assertFalse(local.isLocalFx, "and it is no longer the operator's")
        assertEquals(800, local.envelope.durationMs)
    }

    @Test
    fun `Clear at a fade stops a band effect over a programmer value`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val source = LayerSource.look(looks.pulse["hex-1"].id, UUID.fromString(looks.pulse["hex-1"].uuid), looks.pulse["hex-1"].name)
        ProgrammerHandler.setTyped(state, TargetRef.Fixture("hex-1"), "dimmer", CueAssignmentResolver.AttributeValue.Slider(200u), fadeMs = 0)
        state.show.programmerLayerStack.toggle(source, listOf(CueTargetDto("fixture", "hex-1")))

        clearProgrammerCompletely(state, fadeMs = 1500)

        assertTrue(bandFx().isEmpty(), "stopped, so the 200 under it ramps out")
    }

    @Test
    fun `leaving Blind grows the programmer's effects over the Blind fade`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val source = LayerSource.look(looks.pulse["hex-1"].id, UUID.fromString(looks.pulse["hex-1"].uuid), looks.pulse["hex-1"].name)
        engine.programmer.setBlind(true)
        state.show.programmerLayerStack.toggle(source, listOf(CueTargetDto("fixture", "hex-1")))
        val effect = bandFx().single()
        assertFull(effect, "held, not faded, while blind")

        engine.programmer.setBlind(false, fadeMs = 1200)

        assertEquals(1200, effect.envelope.durationMs)
        assertNear(0.0, levelAfter(effect, 0), "grows from nothing")
        assertNear(1.0, levelAfter(effect, 1200), "to full")
    }

    @Test
    fun `leaving Blind lands an effect over a programmer value at full`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val source = LayerSource.look(looks.pulse["hex-1"].id, UUID.fromString(looks.pulse["hex-1"].uuid), looks.pulse["hex-1"].name)
        ProgrammerHandler.setTyped(state, TargetRef.Fixture("hex-1"), "dimmer", CueAssignmentResolver.AttributeValue.Slider(200u), fadeMs = 0)
        engine.programmer.setBlind(true)
        state.show.programmerLayerStack.toggle(source, listOf(CueTargetDto("fixture", "hex-1")))
        val effect = bandFx().single()

        engine.programmer.setBlind(false, fadeMs = 1200)

        assertFull(effect, "the staged 200 under it would snap")
    }

    // ─── The envelope itself ─────────────────────────────────────────────────────────────────

    @Test
    fun `an instance the engine retired cannot be taken back`() = testApplication {
        mountTestApp(state)
        val looks = jsonClient().seedLooks()
        val q1 = cue("Q1", null, looks.pulse["hex-1"])
        val q2 = cue("Q2", 1000, looks.sine["hex-2"])
        val (s, entries) = stack("S", 0, q1, q2)
        manager.activateEntry(state, s, entries[0])
        val pulse = one(q1)
        manager.advanceStack(state, s, CueStackManager.AdvanceDirection.FORWARD)

        assertEquals(1, engine.retireFinishedLeaving(pulse.envelope.startMs + 1000))

        assertSame(FxEnvelope.RETIRED, pulse.envelope)
        assertTrue(engine.reclaimFx(listOf(pulse)).isEmpty(), "a retired instance stays gone")
        holds.takeLooseCue(state, q1)
        val fresh = one(q1)
        assertTrue(fresh !== pulse, "the cue spawns afresh")
        assertFull(fresh)
    }

    @Test
    fun `an envelope ramps on its curve and lands on its target`() {
        val ramp = FxEnvelope.ramp(0.2, 1.0, 1000, uk.me.cormack.lighting7.dmx.EasingCurve.LINEAR, nowMs = 5000)
        assertNear(0.2, ramp.at(4000), "before it starts")
        assertNear(0.6, ramp.at(5500), "halfway")
        assertNear(1.0, ramp.at(9000), "after it ends")
        assertFalse(ramp.finished(5999))
        assertTrue(ramp.finished(6000))

        val snap = FxEnvelope.ramp(0.2, 0.0, 0, uk.me.cormack.lighting7.dmx.EasingCurve.LINEAR, leaving = true)
        assertTrue(snap.isConstant && snap.spentAt(0), "a 0 ms fade lands on its target at once")
        assertFalse(FxEnvelope.constant(0.0).spentAt(0), "only a leaving envelope is ever spent")
    }
}
