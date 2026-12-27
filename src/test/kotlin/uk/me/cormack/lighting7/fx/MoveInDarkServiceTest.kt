package uk.me.cormack.lighting7.fx

import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.ChannelChange
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.models.CueStackEntryKind
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.LookFxDto
import uk.me.cormack.lighting7.models.MoveInDarkSettings
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.plugins.MoveInDarkPositionDto
import uk.me.cormack.lighting7.plugins.toMessage
import uk.me.cormack.lighting7.routes.CreateLookRequest
import uk.me.cormack.lighting7.routes.LookDetails
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Move in dark on the output (move-in-dark plan D4–D7, P4): a mover lit in Q10, faded out by Q11 (which
 * points it elsewhere), lit somewhere else by Q12 — a marker between them — moves to Q12's position once
 * dark for the delay, holds it over Q11's while its dimmer reads 0, and Q12's GO moves no pan or tilt
 * byte across its fade.
 *
 * The spot is a Fusion 100 Spot in 15-channel mode at 1: pan 1, tilt 3, dimmer 6.
 */
class MoveInDarkServiceTest : RouteIntegrationTest() {

    private val pan = 1
    private val tilt = 3
    private val dimmer = 6

    /** [q13] lights the head at 30,220 after Q12; [q11Cue] and [q12Cue] are the cues' ids. */
    private data class Rig(val stackId: Int, val q10: Int, val q11: Int, val q12: Int, val q13: Int, val q11Cue: Int, val q12Cue: Int)

    private val manager get() = state.show.cueStackManager
    private val controller get() = state.show.fixtures.controllers.first()

    /** [q12ThroughGroup]: Q12 points the spot through a group, Q11 at it directly. */
    private fun seed(on: Boolean, q12ThroughGroup: Boolean = false): Rig {
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot", 1)
        if (q12ThroughGroup) LocateTestSupport.seedGroup(state, projectId, "movers", "spot")
        return transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            val stack = DaoCueStack.new {
                this.project = project
                name = "Act 1"; loop = false
                type = CueStackType.STACK.name; sortOrder = 0
                moveInDarkSettings = MoveInDarkSettings.NEW_STACK.copy(
                    on = on, delay = Duration.ofMillis(200), time = Duration.ofMillis(300),
                )
            }
            fun cue(name: String, fadeMs: Long, vararg rows: Pair<String, String>, group: Boolean = false) = DaoCue.new {
                this.project = project
                this.name = name
                fadeDuration = Duration.ofMillis(fadeMs)
            }.also { cue ->
                rows.forEachIndexed { index, (attribute, value) ->
                    DaoCueAttributeAssignment.new {
                        this.cue = cue
                        if (group && attribute == "position") { targetType = "group"; targetKey = "movers" }
                        else { targetType = "fixture"; targetKey = "spot" }
                        this.attribute = attribute; this.value = value; sortOrder = index
                    }
                }
            }
            fun entry(cue: DaoCue, ordinal: Double, number: String) = DaoCueStackEntry.new {
                this.stack = stack; this.cue = cue; this.ordinal = ordinal; cueNumber = number
            }.id.value
            val q10 = entry(cue("Q10", 0, "dimmer" to "255", "position" to "10,10"), 1.0, "10")
            // Q11 keeps a position of its own, so Q12's crossfade would blend from it were the head not held.
            val q11 = entry(cue("Q11", 200, "dimmer" to "0", "position" to "50,50"), 2.0, "11")
            DaoCueStackEntry.new {
                this.stack = stack; kind = CueStackEntryKind.MARKER.name; label = "Scene 2"; ordinal = 2.5
            }
            val q12Cue = cue("Q12", 600, "dimmer" to "255", "position" to "200,100", group = q12ThroughGroup)
            val q12 = entry(q12Cue, 3.0, "12")
            val q13 = entry(cue("Q13", 600, "dimmer" to "255", "position" to "30,220"), 4.0, "13")
            Rig(stack.id.value, q10, q11, q12, q13, DaoCueStackEntry.findById(q11)!!.cueId!!, q12Cue.id.value)
        }
    }

    private fun value(channel: Int) = controller.getValue(channel).toInt()

    /** The mock writes a fade's end value at once and logs its time: each write to [channel] since [from]. */
    private fun changesTo(channel: Int, from: Int = 0) =
        (controller as MockDmxController).changeLog.drop(from).filter { it.first == channel }.map { it.second }

    private fun changeCount() = (controller as MockDmxController).changeLog.size

    private fun awaitUntil(what: String, timeoutMs: Long = 3_000, check: () -> Boolean) = runBlocking {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            if (System.currentTimeMillis() > deadline) fail("timed out waiting for $what")
            delay(10)
        }
    }

    private fun contributorPublished(stackId: Int) =
        state.show.fxEngine.cueLayer.hasAssignments(MoveInDarkService.contributorId(stackId))

    @Test
    fun `a contributor stays in its stack's rank when another live stack's stop renumbers it`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        val (other, otherEntry) = transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            val stack = DaoCueStack.new {
                this.project = project
                name = "Other"; loop = false; type = CueStackType.STACK.name; sortOrder = 1
            }
            val cue = DaoCue.new { this.project = project; name = "Empty" }
            stack.id.value to DaoCueStackEntry.new { this.stack = stack; this.cue = cue; ordinal = 1.0; cueNumber = "1" }.id.value
        }
        manager.activateEntry(state, other, otherEntry)
        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 }
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("the head in Q12's place") { value(pan) == 200 && value(tilt) == 100 }
        assertEquals(2, manager.holds.ranks.placeOf(rig.stackId)?.rank)

        manager.deactivateStack(other, state)

        assertEquals(1, manager.holds.ranks.placeOf(rig.stackId)?.rank)
        val contributor = state.show.fxEngine.cueLayer.publishedPriorityOf(MoveInDarkService.contributorId(rig.stackId))!!
        assertEquals(rig.stackId, manager.holds.ranks.stackAt(contributor), "the contributor moved down with its stack")
        assertTrue(contributor > manager.holds.priorityOf(rig.q11Cue)!!, "and is still above its stack's live cue")
        assertEquals(200, value(pan), "the head stays where it was moved")
    }

    @Test
    fun `a dark head moves to the next cue that lights it, and that cue's GO moves nothing`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)

        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 && value(pan) == 10 }

        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("Q11 faded the head out") { value(dimmer) == 0 }
        awaitUntil("the head in Q12's place") { value(pan) == 200 && value(tilt) == 100 }
        assertEquals(0, value(dimmer), "it moved in the dark")
        val waited = manager.moveInDark!!.statusOf(rig.stackId).getValue("spot")
        assertEquals(rig.q12, waited.targetEntryId, "through the marker to Q12")

        manager.activateEntry(state, rig.stackId, rig.q12)
        val samples = mutableListOf<Pair<Int, Int>>()
        runBlocking {
            val end = System.currentTimeMillis() + 700
            while (System.currentTimeMillis() < end) {
                samples += value(pan) to value(tilt)
                delay(16)
            }
        }
        assertTrue(value(dimmer) == 255, "Q12 brought it up")
        assertEquals(setOf(200 to 100), samples.toSet(), "no pan or tilt byte moved across Q12's fade")
        awaitUntil("the contributor let go once the fade ended") { !contributorPublished(rig.stackId) }
        assertEquals(200, value(pan), "and Q12 holds what it held")
    }

    @Test
    fun `a stack that is off sends what it sends today`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = false)

        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 && value(pan) == 10 }
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("Q11 faded the head out") { value(dimmer) == 0 }
        val pans = mutableSetOf<Int>()
        runBlocking {
            val end = System.currentTimeMillis() + 900
            while (System.currentTimeMillis() < end) {
                pans += value(pan)
                assertFalse(contributorPublished(rig.stackId), "nothing in the cue tier but the cues")
                delay(20)
            }
        }
        assertEquals(setOf(50), pans, "the head stayed where Q11 points it")
        assertTrue(manager.moveInDark!!.statusOf(rig.stackId).isEmpty())
    }

    @Test
    fun `going back onto a cue that lights the head lets the move go`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        manager.activateEntry(state, rig.stackId, rig.q10)
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("the head in Q12's place") { value(pan) == 200 }

        manager.goToEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10's position, lit") { value(dimmer) == 255 && value(pan) == 10 && value(tilt) == 10 }
        awaitUntil("nothing held once the GO has landed") { !contributorPublished(rig.stackId) }
    }

    @Test
    fun `a target that points the head through a group moves it beside the live cue's own row`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true, q12ThroughGroup = true)
        manager.activateEntry(state, rig.stackId, rig.q10)
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("the head in Q12's place") { value(pan) == 200 && value(tilt) == 100 }
    }

    @Test
    fun `Record reads where the cues put a moved head, never the move`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        manager.activateEntry(state, rig.stackId, rig.q10)
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("the head in Q12's place") { value(pan) == 200 }
        val key = CueAssignmentResolver.Key.fixture("spot", "position")
        assertEquals(CueAssignmentResolver.AttributeValue.Position(200u, 100u), state.show.fxEngine.layerResolver.currentCueLayerState[key])
        assertEquals(
            CueAssignmentResolver.AttributeValue.Position(50u, 50u),
            state.show.fxEngine.cueLayer.cuesOnly().state[key],
            "Q11's own position, as Record and Update read it",
        )
    }

    @Test
    fun `stopping the stack lets the move go`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        manager.activateEntry(state, rig.stackId, rig.q10)
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("the head in Q12's place") { value(pan) == 200 }
        assertTrue(contributorPublished(rig.stackId))

        manager.deactivateStack(rig.stackId, state)
        assertFalse(contributorPublished(rig.stackId))
        assertTrue(manager.moveInDark!!.statusOf(rig.stackId).isEmpty())
    }

    @Test
    fun `turning the stack off lets go of a head it moved, without releasing the stack`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        manager.activateEntry(state, rig.stackId, rig.q10)
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("the head in Q12's place") { value(pan) == 200 }

        transaction(state.database) {
            val stack = DaoCueStack.findById(rig.stackId)!!
            stack.moveInDarkSettings = stack.moveInDarkSettings.copy(on = false)
        }
        state.show.moveInDark.onStackSettingsChanged(rig.stackId)
        awaitUntil("the contributor gone") { !contributorPublished(rig.stackId) }
        assertEquals(rig.q11, manager.getActiveEntryId(rig.stackId), "the stack still runs Q11")
    }

    // ─── Session 2: every edge ───────────────────────────────────────────────────────────────

    /** (pan, tilt, dimmer) every frame for [ms]. */
    private fun sample(ms: Long): List<Triple<Int, Int, Int>> = runBlocking {
        val out = mutableListOf<Triple<Int, Int, Int>>()
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            out += Triple(value(pan), value(tilt), value(dimmer))
            delay(10)
        }
        out
    }

    private fun setRow(cueId: Int, attribute: String, value: String) = transaction(state.database) {
        DaoCueAttributeAssignment.all().first { it.cue.id.value == cueId && it.attribute == attribute }.value = value
    }

    /** Live on Q11 with the head set at Q12's 200,100. */
    private fun setAtQ12(rig: Rig) {
        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 }
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("the head set in Q12's place") {
            value(pan) == 200 && manager.moveInDark!!.statusOf(rig.stackId)["spot"]?.state == MoveInDarkService.HeadState.SET
        }
    }

    @Test
    fun `an edit of the target cue re-plans on cueListChanged`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)
        setRow(rig.q12Cue, "position", "220,90")
        state.show.fixtures.cueListChanged()
        awaitUntil("the head at Q12's new place") { value(pan) == 220 && value(tilt) == 90 }
        assertEquals(0, value(dimmer), "moved in the dark")
    }

    @Test
    fun `a Look or palette retune re-plans on cuesRecomposed`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)
        setRow(rig.q12Cue, "position", "180,60")
        state.show.fixtures.cuesRecomposed(listOf(rig.q12Cue))
        awaitUntil("the head at Q12's new place") { value(pan) == 180 && value(tilt) == 60 }
    }

    @Test
    fun `an entry placed ahead re-plans on cueStackListChanged, and the head moves to it in the dark`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)
        val inserted = transaction(state.database) {
            val cue = DaoCue.new {
                project = DaoProject.findById(projectId)!!
                name = "Q11.5"
                fadeDuration = Duration.ofMillis(0)
            }
            for ((index, row) in listOf("dimmer" to "255", "position" to "90,140").withIndex()) {
                DaoCueAttributeAssignment.new {
                    this.cue = cue; targetType = "fixture"; targetKey = "spot"
                    attribute = row.first; value = row.second; sortOrder = index
                }
            }
            DaoCueStackEntry.new {
                stack = DaoCueStack.findById(rig.stackId)!!; this.cue = cue; ordinal = 2.2; cueNumber = "11.5"
            }.id.value
        }
        val from = changeCount()
        state.show.fixtures.cueStackListChanged()
        awaitUntil("the head at Q11.5's place") { value(pan) == 90 && value(tilt) == 140 }
        assertEquals(0, value(dimmer), "moved in the dark")
        assertEquals(listOf(300L), changesTo(pan, from).filter { it.newValue.toInt() == 90 }.map { it.fadeMs }, "over the move time")
        assertEquals(inserted, manager.moveInDark!!.statusOf(rig.stackId).getValue("spot").targetEntryId)
    }

    @Test
    fun `a target that no longer lights the head takes it back to the live cue's place in the dark`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)
        setRow(rig.q12Cue, "dimmer", "0")
        setRow(transaction(state.database) { DaoCueStackEntry.findById(rig.q13)!!.cueId!! }, "dimmer", "0")
        val from = changeCount()
        state.show.fixtures.cueListChanged()
        awaitUntil("back at Q11's own place") { value(pan) == 50 }
        assertEquals(0, value(dimmer), "moved in the dark")
        assertEquals(listOf(300L), changesTo(pan, from).map { it.fadeMs }, "back over the move time")
        awaitUntil("nothing left in the contributor") { !contributorPublished(rig.stackId) }
    }

    @Test
    fun `arming a standby re-plans for the armed entry`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)
        manager.runState.setStandby(state, rig.stackId, rig.q13)
        awaitUntil("the head at Q13's place") { value(pan) == 30 && value(tilt) == 220 }
        assertEquals(rig.q13, manager.moveInDark!!.statusOf(rig.stackId).getValue("spot").targetEntryId)
    }

    @Test
    fun `a GO that comes too soon lands the rest of the move at once, and nothing moves while the head is up`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 && value(pan) == 10 }
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("moving") { manager.moveInDark!!.statusOf(rig.stackId)["spot"]?.state == MoveInDarkService.HeadState.MOVING }

        val from = changeCount()
        manager.activateEntry(state, rig.stackId, rig.q12)
        assertTrue(ChannelChange(200u, 0L) in changesTo(pan, from), "the ramp in progress ended at the GO: ${changesTo(pan, from)}")
        val samples = sample(700)
        val lit = samples.filter { it.third > 0 }
        assertTrue(lit.isNotEmpty(), "Q12 brought it up")
        assertEquals(setOf(200 to 100), lit.map { it.first to it.second }.toSet(), "every frame it was up, it was already in place")
    }

    @Test
    fun `GO TO a cue lands its dark heads at once, even one set for another cue`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)

        manager.goToEntry(state, rig.stackId, rig.q13)
        val samples = sample(700)
        val lit = samples.filter { it.third > 0 }
        assertTrue(lit.isNotEmpty(), "Q13 brought it up")
        assertEquals(setOf(30 to 220), lit.map { it.first to it.second }.toSet(), "in Q13's place before it was seen")
        awaitUntil("the hand-over over") { !contributorPublished(rig.stackId) }
        assertEquals(30, value(pan))
    }

    @Test
    fun `a press that lights a set head lets it go over the move time, and it moves again once dark`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)
        val press = transaction(state.database) {
            DaoCue.new {
                project = DaoProject.findById(projectId)!!
                name = "Flash"
                fadeDuration = Duration.ofMillis(0)
            }.also { cue ->
                DaoCueAttributeAssignment.new {
                    this.cue = cue; targetType = "fixture"; targetKey = "spot"
                    attribute = "dimmer"; value = "255"; sortOrder = 0
                }
            }.id.value
        }

        val from = changeCount()
        manager.holds.takeLooseCue(state, press)
        awaitUntil("back at Q11's place, lit") { value(pan) == 50 && value(dimmer) == 255 }
        assertEquals(listOf(300L), changesTo(pan, from).map { it.fadeMs }, "back over the move time, not at once")
        assertEquals(MoveInDarkService.HeadState.LIT_EARLY, manager.moveInDark!!.statusOf(rig.stackId).getValue("spot").state)

        manager.holds.dropLoose(state, press)
        awaitUntil("dark again") { value(dimmer) == 0 }
        awaitUntil("waiting again") { manager.moveInDark!!.statusOf(rig.stackId)["spot"]?.state == MoveInDarkService.HeadState.WAITING }
        assertEquals(50, value(pan), "nothing moves before the delay")
        awaitUntil("moved again") { value(pan) == 200 }
    }

    @Test
    fun `a reload moves nothing`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)

        runBlocking { state.projectManager.switchProject(projectId, reload = true) }
        val samples = sample(800)
        assertEquals(setOf(Triple(200, 100, 0)), samples.toSet(), "the head stayed where it was, dark")
        assertEquals(
            CueAssignmentResolver.AttributeValue.Position(200u, 100u),
            state.show.fxEngine.layerResolver.currentCueLayerState[CueAssignmentResolver.Key.fixture("spot", "position")],
            "the move is still held",
        )
        assertEquals(MoveInDarkService.HeadState.SET, state.show.moveInDark.statusOf(rig.stackId).getValue("spot").state)
    }

    @Test
    fun `two stacks on one head, the higher stack's move wins`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        val (higher, b1, b2) = transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            val stack = DaoCueStack.new {
                this.project = project
                name = "Act 2"; loop = false
                type = CueStackType.STACK.name; sortOrder = 1
                moveInDarkSettings = MoveInDarkSettings.NEW_STACK.copy(delay = Duration.ofMillis(200), time = Duration.ofMillis(300))
            }
            fun entry(name: String, ordinal: Double, vararg rows: Pair<String, String>) = DaoCueStackEntry.new {
                this.stack = stack; this.ordinal = ordinal; cueNumber = name
                cue = DaoCue.new { this.project = project; this.name = name; fadeDuration = Duration.ZERO }.also { cue ->
                    rows.forEachIndexed { index, (attribute, value) ->
                        DaoCueAttributeAssignment.new {
                            this.cue = cue; targetType = "fixture"; targetKey = "spot"
                            this.attribute = attribute; this.value = value; sortOrder = index
                        }
                    }
                }
            }.id.value
            Triple(stack.id.value, entry("B1", 1.0, "dimmer" to "0"), entry("B2", 2.0, "dimmer" to "255", "position" to "120,60"))
        }
        assertTrue(higher > rig.stackId, "the second stack composes above the first")
        setAtQ12(rig)
        manager.activateEntry(state, higher, b1)
        awaitUntil("the higher stack's target") { value(pan) == 120 && value(tilt) == 60 }
        assertEquals(b2, manager.moveInDark!!.statusOf(higher).getValue("spot").targetEntryId)
        assertTrue(contributorPublished(rig.stackId), "the lower stack still holds its own move, under it")
    }

    @Test
    fun `the key stack names the move, above the cue it beats`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)
        val stack = state.show.fxEngine.provenance.keyStack("spot", "position")!!
        val kinds = stack.layers.map { it.kind }
        val move = stack.layers.single { it.kind == KeyStackLayer.Kind.MOVE_IN_DARK }
        assertTrue(move.onStage)
        assertEquals(CueAssignmentResolver.AttributeValue.Position(200u, 100u), move.value)
        assertEquals(rig.stackId, move.cueStackId)
        assertEquals(rig.q12, move.targetEntryId)
        assertEquals(rig.q12Cue, move.targetCueId)
        assertEquals("Q12", move.label)
        val cue = stack.layers.single { it.kind == KeyStackLayer.Kind.CUE }
        assertFalse(cue.onStage, "Q11 is under the move")
        assertEquals(rig.q11Cue, cue.cueId)
        assertEquals(CueAssignmentResolver.AttributeValue.Position(50u, 50u), cue.value)
        assertTrue(kinds.indexOf(KeyStackLayer.Kind.MOVE_IN_DARK) < kinds.indexOf(KeyStackLayer.Kind.CUE))
    }

    @Test
    fun `provenance names the cue a held key is moved for, and no cue`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)
        val entry = state.show.fxEngine.provenance.compute().single { it.targetKey == "spot" && it.attribute == "position" }
        assertEquals(ProvenanceSource.CUE, entry.source)
        assertNull(entry.cueId)
        assertEquals(rig.stackId, entry.cueStackId)
        assertEquals(MoveInDarkService.Holding(rig.stackId, rig.q12, rig.q12Cue, "Q12"), entry.moveInDark)
        val dimmer = state.show.fxEngine.provenance.compute().single { it.targetKey == "spot" && it.attribute == "dimmer" }
        assertNull(dimmer.moveInDark, "the live cue's dimmer is no move")
    }

    @Test
    fun `the frame reports each head's state as it changes`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        val seen = CopyOnWriteArrayList<MoveInDarkService.HeadState>()
        val collector = CoroutineScope(Dispatchers.Default).launch {
            state.show.moveInDark.state.collect { snapshot ->
                snapshot.stacks[rig.stackId]?.firstOrNull { it.head == "spot" }?.let { if (seen.lastOrNull() != it.state) seen += it.state }
            }
        }
        try {
            setAtQ12(rig)
            awaitUntil("the frame says set") { seen.lastOrNull() == MoveInDarkService.HeadState.SET }
            assertEquals(
                listOf(MoveInDarkService.HeadState.WAITING, MoveInDarkService.HeadState.MOVING, MoveInDarkService.HeadState.SET),
                seen.toList(),
            )
            val head = state.show.moveInDark.state.value.stacks.getValue(rig.stackId).single()
            assertEquals(rig.q12, head.targetEntryId)
            assertEquals(setOf(AttributeFamily.POSITION), head.families)
            assertEquals(CueAssignmentResolver.AttributeValue.Position(200u, 100u), head.position)

            val message = state.show.moveInDark.state.value.toMessage(projectId)
            val dto = message.stacks.single().heads.single()
            assertEquals("SET", dto.state)
            assertEquals(listOf("POSITION"), dto.families)
            assertEquals(MoveInDarkPositionDto(200, 100), dto.position)

            manager.deactivateStack(rig.stackId, state)
            awaitUntil("an empty frame once the stack stops") { state.show.moveInDark.state.value.stacks.isEmpty() }
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `a GO before the stack's first plan still catches its dark heads up`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        // The stack's first GO, straight into the dark cue, then Q12 before any plan can have landed.
        manager.activateEntry(state, rig.stackId, rig.q11)
        manager.activateEntry(state, rig.stackId, rig.q12)
        val lit = sample(700).filter { it.third > 0 }
        assertTrue(lit.isNotEmpty(), "Q12 brought it up")
        assertEquals(setOf(200 to 100), lit.map { it.first to it.second }.toSet(), "in Q12's place before it was seen")
    }

    @Test
    fun `a GO onto a target edited since it was planned brings the head up where the cue now says`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setAtQ12(rig)
        // An edit nothing has announced yet, so the held move is still the old one.
        setRow(rig.q12Cue, "position", "220,90")
        manager.activateEntry(state, rig.stackId, rig.q12)
        val lit = sample(700).filter { it.third > 0 }
        assertTrue(lit.isNotEmpty(), "Q12 brought it up")
        assertEquals(setOf(220 to 90), lit.map { it.first to it.second }.toSet(), "the cue's own place, not the stale move")
    }

    @Test
    fun `a head the live cue lights but park holds dark is never moved`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 && value(pan) == 10 }
        runBlocking { state.show.parkManager.park(universe = controller.universe.universe, channel = dimmer, value = 0u) }
        awaitUntil("dark under the park") { value(dimmer) == 0 }
        val pans = sample(900).map { it.first }.toSet()
        assertEquals(setOf(10), pans, "Q10 still points it")
        assertTrue(manager.moveInDark!!.statusOf(rig.stackId).isEmpty(), "nothing waits to move it")
        assertFalse(contributorPublished(rig.stackId))
    }

    // ─── The cue's own setting (D3) ─────────────────────────────────────────────────────────

    private fun setQ12(rig: Rig, setting: uk.me.cormack.lighting7.models.CueMoveInDarkSettings) = transaction(state.database) {
        DaoCue[rig.q12Cue].moveInDarkSettings = setting
    }

    @Test
    fun `a cue's Early moves its heads on a stack that is off`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = false)
        setQ12(rig, uk.me.cormack.lighting7.models.CueMoveInDarkSettings(uk.me.cormack.lighting7.models.CueMoveInDarkMode.EARLY))

        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 && value(pan) == 10 }
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("the head in Q12's place") { value(pan) == 200 && value(tilt) == 100 }
        assertEquals(0, value(dimmer), "it moved in the dark")
    }

    @Test
    fun `a cue set Off leaves its heads to move in its fade, lit`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setQ12(rig, uk.me.cormack.lighting7.models.CueMoveInDarkSettings(uk.me.cormack.lighting7.models.CueMoveInDarkMode.OFF))

        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 }
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("Q11 faded the head out") { value(dimmer) == 0 }
        assertTrue(sample(800).all { it.first == 50 }, "past the delay and the move time it stays in Q11's place")
        assertTrue(manager.moveInDark!!.statusOf(rig.stackId).isEmpty())
        assertFalse(contributorPublished(rig.stackId))
    }

    @Test
    fun `a head the target keeps live is neither moved nor caught up at its GO, so it flies in`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = true)
        setQ12(rig, uk.me.cormack.lighting7.models.CueMoveInDarkSettings(live = listOf("spot")))

        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 }
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("Q11 faded the head out") { value(dimmer) == 0 && value(pan) == 50 }
        assertTrue(sample(600).all { it.first == 50 }, "kept live: not moved in the dark")

        manager.activateEntry(state, rig.stackId, rig.q12)
        val pans = sample(800).map { it.first }
        assertTrue(pans.any { it in 51..199 }, "it moves across Q12's fade, not at once: $pans")
        assertEquals(200, value(pan))
    }

    @Test
    fun `a GO onto a cue that moves nothing lets a held head go at once, while it is still dark`() = testApplication {
        mountTestApp(state)
        val rig = seed(on = false)
        setQ12(rig, uk.me.cormack.lighting7.models.CueMoveInDarkSettings(uk.me.cormack.lighting7.models.CueMoveInDarkMode.EARLY))

        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10 lit") { value(dimmer) == 255 && value(pan) == 10 }
        manager.activateEntry(state, rig.stackId, rig.q11)
        awaitUntil("the head set in Q12's place") {
            value(pan) == 200 && manager.moveInDark!!.statusOf(rig.stackId)["spot"]?.state == MoveInDarkService.HeadState.SET
        }

        // Back to Q10, on Stack in a stack that is off: it moves nothing, and lights the head.
        val from = changeCount()
        manager.activateEntry(state, rig.stackId, rig.q10)
        awaitUntil("Q10's place again") { value(pan) == 10 && !contributorPublished(rig.stackId) }
        assertTrue(changesTo(pan, from).none { it.fadeMs > 0 }, "let go at once, not ramped lit: ${changesTo(pan, from)}")
    }

    @Test
    fun `a head whose rows are all instant is set the moment it goes dark`() = testApplication {
        mountTestApp(state)
        // A 2-cell blinder at 1: dimmer 1, program 3, program speed 4. The stack waits 5 s and moves over 5 s.
        LocateTestSupport.seedFixture(state, projectId, "china-2-cell-led-blinder-8ch", "blinder", 1)
        val (stackId, entries) = transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            val stack = DaoCueStack.new {
                this.project = project
                name = "Blinders"; loop = false; type = CueStackType.STACK.name; sortOrder = 0
                moveInDarkSettings = MoveInDarkSettings.NEW_STACK.copy(
                    on = true, delay = Duration.ofSeconds(5), time = Duration.ofSeconds(5),
                )
            }
            fun entry(name: String, ordinal: Double, vararg rows: Pair<String, String>): Int {
                val cue = DaoCue.new { this.project = project; this.name = name }
                rows.forEachIndexed { index, (attribute, value) ->
                    DaoCueAttributeAssignment.new {
                        this.cue = cue; targetType = "fixture"; targetKey = "blinder"
                        this.attribute = attribute; this.value = value; sortOrder = index
                    }
                }
                return DaoCueStackEntry.new { this.stack = stack; this.cue = cue; this.ordinal = ordinal; cueNumber = name }.id.value
            }
            stack.id.value to listOf(
                entry("1", 1.0, "dimmer" to "255", "program" to "0"),
                entry("2", 2.0, "dimmer" to "0"),
                entry("3", 3.0, "dimmer" to "255", "program" to "80", "progSpeed" to "120"),
            )
        }
        val seen = CopyOnWriteArrayList<MoveInDarkService.HeadState>()
        val collector = CoroutineScope(Dispatchers.Default).launch {
            state.show.moveInDark.state.collect { snapshot ->
                snapshot.stacks[stackId]?.firstOrNull { it.head == "blinder" }?.let { if (seen.lastOrNull() != it.state) seen += it.state }
            }
        }
        try {
            manager.activateEntry(state, stackId, entries[0])
            awaitUntil("Q1 lit") { value(1) == 255 }
            manager.activateEntry(state, stackId, entries[1])
            awaitUntil("Q2 took it out") { value(1) == 0 }
            awaitUntil("the program set for Q3 well inside the 5 s delay", timeoutMs = 2_000) { value(3) == 80 && value(4) == 120 }
            assertEquals(0, value(1), "it moved in the dark")
            awaitUntil("the frame says set") { seen.lastOrNull() == MoveInDarkService.HeadState.SET }
            assertEquals(listOf(MoveInDarkService.HeadState.SET), seen.toList(), "never waiting or moving")
            assertEquals(MoveInDarkService.HeadState.SET, manager.moveInDark!!.statusOf(stackId).getValue("blinder").state)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `an iris it moves goes at once from a pulse, and over the move time inside its range`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "robe-color-spot-575-mode-2", "robe", 1)
        val robe = state.show.fixtures.untypedGroupableFixture("robe")
        fun channel(attribute: String) = AttributeChannelWriter.channelsFor(robe, attribute).single().channel
        val (stackId, entries) = transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            val stack = DaoCueStack.new {
                this.project = project
                name = "Spots"; loop = false; type = CueStackType.STACK.name; sortOrder = 0
                moveInDarkSettings = MoveInDarkSettings.NEW_STACK.copy(
                    on = true, delay = Duration.ofMillis(200), time = Duration.ofMillis(300),
                )
            }
            stack.id.value to listOf(255 to 200, 0 to 200, 255 to 60, 0 to 60, 255 to 120).mapIndexed { i, (level, iris) ->
                val cue = DaoCue.new { this.project = project; name = "Spots $i" }
                listOf("dimmer" to level, "iris" to iris).forEachIndexed { index, (attribute, value) ->
                    DaoCueAttributeAssignment.new {
                        this.cue = cue; targetType = "fixture"; targetKey = "robe"
                        this.attribute = attribute; this.value = "$value"; sortOrder = index
                    }
                }
                DaoCueStackEntry.new { this.stack = stack; this.cue = cue; ordinal = i + 1.0; cueNumber = "${i + 1}" }.id.value
            }
        }
        val iris = channel("iris")
        fun move(lit: Int, dark: Int, from: Int, to: Int, fadeMs: Long) {
            manager.activateEntry(state, stackId, entries[lit])
            awaitUntil("lit at $from") { value(channel("dimmer")) == 255 && value(iris) == from && !contributorPublished(stackId) }
            val start = changeCount()
            manager.activateEntry(state, stackId, entries[dark])
            awaitUntil("moved to $to") { value(iris) == to }
            assertEquals(0, value(channel("dimmer")), "in the dark")
            assertEquals(to to fadeMs, changesTo(iris, start).last().let { it.newValue.toInt() to it.fadeMs })
        }
        move(lit = 0, dark = 1, from = 200, to = 60, fadeMs = 0)
        move(lit = 2, dark = 3, from = 60, to = 120, fadeMs = 300)
    }

    // ─── A head a GO takes dark stays where it is ───────────────────────────────────────────

    private val neutral = 128 to 128

    /** One cue of [seedList]: its rows on the spot, null for none. */
    private data class Q(val dimmer: Int, val position: String? = null, val fadeMs: Long = 200)

    private fun newCue(name: String, q: Q): DaoCue = DaoCue.new {
        project = DaoProject.findById(projectId)!!
        this.name = name
        fadeDuration = Duration.ofMillis(q.fadeMs)
    }.also { cue ->
        listOfNotNull("dimmer" to "${q.dimmer}", q.position?.let { "position" to it }).forEachIndexed { index, (attribute, value) ->
            DaoCueAttributeAssignment.new {
                this.cue = cue; targetType = "fixture"; targetKey = "spot"
                this.attribute = attribute; this.value = value; sortOrder = index
            }
        }
    }

    /** A stack of [cues], waiting 200 ms and moving over 300: its id and its entries' ids. */
    private fun seedList(
        vararg cues: Q,
        settings: MoveInDarkSettings.() -> MoveInDarkSettings = { this },
        patch: Boolean = true,
        name: String = "Act 1",
    ): Pair<Int, List<Int>> {
        if (patch) LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot", 1)
        return transaction(state.database) {
            val stack = DaoCueStack.new {
                project = DaoProject.findById(projectId)!!
                this.name = name; loop = false; type = CueStackType.STACK.name; sortOrder = if (patch) 0 else 1
                moveInDarkSettings = MoveInDarkSettings.NEW_STACK.copy(
                    on = true, delay = Duration.ofMillis(200), time = Duration.ofMillis(300),
                ).settings()
            }
            stack.id.value to cues.mapIndexed { index, q ->
                DaoCueStackEntry.new {
                    this.stack = stack; cue = newCue("$name $index", q); ordinal = index + 1.0; cueNumber = "${index + 1}"
                }.id.value
            }
        }
    }

    /** GO [entry], which brings the spot up at [at], and wait for its fade and hand-over to end. */
    private fun goLit(stackId: Int, entry: Int, at: Pair<Int, Int>) {
        manager.activateEntry(state, stackId, entry)
        awaitUntil("lit at $at") { value(dimmer) == 255 && place() == at && !contributorPublished(stackId) }
    }

    /** Each write to pan since [from], with its fade. */
    private fun panWrites(from: Int) = changesTo(pan, from).map { it.newValue.toInt() to it.fadeMs }

    private fun place() = value(pan) to value(tilt)

    private fun places(samples: List<Triple<Int, Int, Int>>) = samples.map { it.first to it.second }.toSet()

    @Test
    fun `GO BACK from a cue lighting a moved head to the dark cue before it leaves the head still`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0), Q(255, "200,100"))
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        awaitUntil("set for Q12") { place() == 200 to 100 }
        goLit(stack, q[2], 200 to 100)

        val from = changeCount()
        manager.activateEntry(state, stack, q[1])
        // The fade, the delay, the move and some more.
        val samples = sample(1_200)
        assertEquals(0, value(dimmer), "Q11 took it out")
        assertEquals(setOf(200 to 100), places(samples), "it never left")
        assertEquals(emptyList(), changesTo(pan, from) + changesTo(tilt, from), "nor was it sent anywhere")
        assertEquals(MoveInDarkService.HeadState.SET, manager.moveInDark!!.statusOf(stack).getValue("spot").state)
    }

    @Test
    fun `a GO BACK during the fade up leaves the head still`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0), Q(255, "200,100", fadeMs = 1_000))
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        awaitUntil("set for Q12") { manager.moveInDark!!.statusOf(stack)["spot"]?.state == MoveInDarkService.HeadState.SET }
        manager.activateEntry(state, stack, q[2])
        awaitUntil("part way up") { value(dimmer) in 40..200 }

        val from = changeCount()
        manager.activateEntry(state, stack, q[1])
        assertEquals(setOf(200 to 100), places(sample(1_200)))
        assertEquals(emptyList(), changesTo(pan, from) + changesTo(tilt, from))
        assertEquals(0, value(dimmer))
    }

    @Test
    fun `a GO forward out of a lit cue holds the head until its planned move`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0), Q(255, "200,100"))
        goLit(stack, q[0], 10 to 10)

        val from = changeCount()
        manager.activateEntry(state, stack, q[1])
        assertEquals(listOf(10 to 10, 200 to 100), sample(1_200).map { it.first to it.second }.distinct(), "from Q10's place to Q12's")
        assertEquals(listOf(200 to 300L), panWrites(from), "one move, over the move time")
    }

    @Test
    fun `under Late a head stays where a GO left it until the GO before its cue`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(
            Q(255, "10,10"), Q(0), Q(0), Q(255, "200,100"),
            settings = { copy(whenMode = uk.me.cormack.lighting7.models.MoveInDarkWhen.LATE) },
        )
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        assertEquals(setOf(10 to 10), places(sample(1_000)), "not next yet")
        manager.activateEntry(state, stack, q[2])
        assertEquals(listOf(10 to 10, 200 to 100), sample(1_000).map { it.first to it.second }.distinct())
    }

    @Test
    fun `a dark head no cue ahead lights stays where it is, through a snap and a second dark cue`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0, fadeMs = 0), Q(0))
        goLit(stack, q[0], 10 to 10)
        val from = changeCount()
        manager.activateEntry(state, stack, q[1])
        assertEquals(setOf(10 to 10), places(sample(600)))
        manager.activateEntry(state, stack, q[2])
        assertEquals(setOf(10 to 10), places(sample(600)))
        assertEquals(emptyList(), changesTo(pan, from), "not even for a frame")
        assertNull(
            state.show.fxEngine.cueLayer.cuesOnly().state[CueAssignmentResolver.Key.fixture("spot", "position")],
            "no cue points it, so Record sees nothing",
        )
    }

    @Test
    fun `a cue that lights a held head with no position takes it to neutral at its GO, while it is dark`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0), Q(255, fadeMs = 600))
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        assertEquals(setOf(10 to 10), places(sample(800)), "dark, with nothing to move it for")

        val from = changeCount()
        manager.activateEntry(state, stack, q[2])
        val lit = sample(900).filter { it.third > 0 }
        assertTrue(lit.isNotEmpty(), "it came up")
        assertEquals(setOf(neutral), places(lit))
        assertEquals(listOf(128 to 0L), panWrites(from))
    }

    @Test
    fun `a cue set Off flies a held head in from where it stood`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0), Q(255, "200,100", fadeMs = 600))
        transaction(state.database) {
            DaoCueStackEntry[q[2]].cue!!.moveInDarkSettings =
                uk.me.cormack.lighting7.models.CueMoveInDarkSettings(uk.me.cormack.lighting7.models.CueMoveInDarkMode.OFF)
        }
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        assertEquals(setOf(10 to 10), places(sample(800)))

        manager.activateEntry(state, stack, q[2])
        val pans = sample(900).map { it.first }
        assertEquals(pans.sorted(), pans, "straight there, from 10 up")
        assertTrue(pans.any { it in 20..100 }, "in the fade: $pans")
        assertEquals(200 to 100, place())
    }

    @Test
    fun `a target that no longer lights the head leaves it where it was moved when no cue points it`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0), Q(255, "200,100"))
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        awaitUntil("set for Q12") { manager.moveInDark!!.statusOf(stack)["spot"]?.state == MoveInDarkService.HeadState.SET }
        setRow(transaction(state.database) { DaoCueStackEntry[q[2]].cueId!! }, "dimmer", "0")
        state.show.fixtures.cueListChanged()
        awaitUntil("the move let go") { !contributorPublished(stack) }
        assertEquals(setOf(200 to 100), places(sample(500)))
    }

    @Test
    fun `a press that lights a held head with no position takes it to neutral over the move time`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0))
        val press = transaction(state.database) { newCue("Flash", Q(255, fadeMs = 0)).id.value }
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        assertEquals(setOf(10 to 10), places(sample(500)))

        val from = changeCount()
        manager.holds.takeLooseCue(state, press)
        awaitUntil("neutral, lit") { place() == neutral && value(dimmer) == 255 }
        assertEquals(listOf(128 to 300L), panWrites(from))
    }

    @Test
    fun `a held head goes back to its place after a press that points it, and stays there when the programmer lights it`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0))
        val press = transaction(state.database) { newCue("Aim", Q(255, "90,140", fadeMs = 0)).id.value }
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        awaitUntil("dark") { value(dimmer) == 0 }
        manager.holds.takeLooseCue(state, press)
        awaitUntil("where the press points it") { place() == 90 to 140 }
        assertEquals(setOf(90 to 140), places(sample(200)))
        manager.holds.dropLoose(state, press)
        assertEquals(10 to 10, place())

        val from = changeCount()
        state.show.fxEngine.programmer.writeAttribute(
            ProgrammerOwner.WEB, state.show.fixtures.untypedFixture("spot"), "dimmer", CueAssignmentResolver.AttributeValue.Slider(200u),
        )
        awaitUntil("lit by the programmer") { value(dimmer) == 200 }
        assertEquals(setOf(10 to 10), places(sample(500)))
        assertEquals(emptyList(), panWrites(from))
    }

    @Test
    fun `another stack that points a held head has it, over the place it was held in`() = testApplication {
        mountTestApp(state)
        val (lower, b) = seedList(Q(0), Q(255, "60,70", fadeMs = 0), settings = { copy(on = false) })
        val (higher, q) = seedList(Q(255, "10,10"), Q(0), patch = false, name = "Act 2")
        manager.activateEntry(state, lower, b[0])
        goLit(higher, q[0], 10 to 10)
        manager.activateEntry(state, higher, q[1])
        assertEquals(setOf(10 to 10), places(sample(500)))

        manager.activateEntry(state, lower, b[1])
        val lit = sample(500).filter { it.third > 0 }
        assertTrue(lit.isNotEmpty(), "the lower stack brought it up")
        assertEquals(setOf(60 to 70), places(lit))
    }

    @Test
    fun `a stack that is off, and one that does not move Position, let a dark head go to neutral`() = testApplication {
        mountTestApp(state)
        val (off, a) = seedList(Q(255, "10,10"), Q(0), settings = { copy(on = false) })
        val (colour, b) = seedList(Q(255, "10,10"), Q(0), settings = { copy(families = setOf(AttributeFamily.COLOUR)) }, patch = false, name = "Act 2")
        for ((stack, q) in listOf(off to a, colour to b)) {
            goLit(stack, q[0], 10 to 10)
            manager.activateEntry(state, stack, q[1])
            awaitUntil("neutral once the fade ends") { value(dimmer) == 0 && place() == neutral }
            manager.deactivateStack(stack, state)
        }
    }

    @Test
    fun `a stop, and turning the stack off, let a held head go`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0))
        fun hold() {
            goLit(stack, q[0], 10 to 10)
            manager.activateEntry(state, stack, q[1])
            assertEquals(setOf(10 to 10), places(sample(500)))
        }
        hold()
        manager.deactivateStack(stack, state)
        assertEquals(neutral, place(), "stopped")

        hold()
        transaction(state.database) {
            val dao = DaoCueStack.findById(stack)!!
            dao.moveInDarkSettings = dao.moveInDarkSettings.copy(on = false)
        }
        state.show.moveInDark.onStackSettingsChanged(stack)
        awaitUntil("turned off") { place() == neutral }
    }

    @Test
    fun `a reload leaves a held head where it is`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0))
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        assertEquals(setOf(10 to 10), places(sample(500)))
        runBlocking { state.projectManager.switchProject(projectId, reload = true) }
        assertEquals(setOf(Triple(10, 10, 0)), sample(800).toSet())
    }

    /** The spot lit at 200 by the programmer. */
    private fun programmerLights() {
        state.show.fxEngine.programmer.writeAttribute(
            ProgrammerOwner.WEB, state.show.fixtures.untypedFixture("spot"), "dimmer", CueAssignmentResolver.AttributeValue.Slider(200u),
        )
        awaitUntil("lit by the programmer") { value(dimmer) == 200 }
    }

    /** [entry]'s cue pointing the spot by [attribute] alone, in place of its position. */
    private fun pointBy(entry: Int, attribute: String, value: String) = transaction(state.database) {
        val cueId = DaoCueStackEntry[entry].cueId!!
        val row = DaoCueAttributeAssignment.all().first { it.cue.id.value == cueId && it.attribute == "position" }
        row.attribute = attribute
        row.value = value
    }

    private fun setOff(entry: Int) = transaction(state.database) {
        DaoCueStackEntry[entry].cue!!.moveInDarkSettings =
            uk.me.cormack.lighting7.models.CueMoveInDarkSettings(uk.me.cormack.lighting7.models.CueMoveInDarkMode.OFF)
    }

    @Test
    fun `a head a replacing stack takes over never goes to the stack under it`() = testApplication {
        mountTestApp(state)
        val (show, s) = seedList(Q(0, "60,70", fadeMs = 0), settings = { copy(on = false) })
        val (busk, q) = seedList(Q(255, "10,10", fadeMs = 0), Q(255, "200,100", fadeMs = 800), patch = false, name = "Busk")
        transaction(state.database) {
            val dao = DaoCueStack.findById(busk)!!
            dao.inRunningOrder = false
            dao.overShow = uk.me.cormack.lighting7.models.CueStackOverShow.REPLACES
        }
        manager.activateEntry(state, show, s[0])
        manager.activateEntry(state, busk, q[0])
        awaitUntil("lit at 10,10") { value(dimmer) == 255 && place() == 10 to 10 }

        manager.activateEntry(state, busk, q[1])
        val pans = sample(1_100).map { it.first }
        assertEquals(pans.sorted(), pans, "straight from 10 to 200, never by way of 60")
        assertTrue(pans.any { it in 11..40 }, "over the fade: ${pans.distinct()}")
        assertEquals(200 to 100, place())
    }

    @Test
    fun `a head an Intensity FX lit stays where a fading GO took it dark`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(0, "10,10"), Q(0, fadeMs = 600))
        val look = jsonClient().post("/api/rest/projects/$projectId/looks") {
            contentType(ContentType.Application.Json)
            setBody(
                CreateLookRequest(
                    name = "Pulse",
                    fx = listOf(
                        LookFxDto(
                            targetType = "fixture", targetKey = "spot", fxType = "Wave", family = "intensity", attribute = "dimmer",
                            cycle = 1.0, blendMode = "OVERRIDE", order = "NORMAL",
                        ),
                    ),
                ),
            )
        }.body<LookDetails>()
        transaction(state.database) {
            DaoCueLayer.new {
                cue = DaoCueStackEntry[q[0]].cue!!
                this.look = DaoLook[look.id]
                targets = emptyList()
                sortOrder = 0
            }
        }
        manager.activateEntry(state, stack, q[0])
        awaitUntil("lit by the FX") { value(dimmer) > 0 && place() == 10 to 10 }
        assertEquals(setOf(10 to 10), places(sample(400)))

        val from = changeCount()
        manager.activateEntry(state, stack, q[1])
        assertEquals(setOf(10 to 10), places(sample(1_500)))
        assertEquals(emptyList(), changesTo(pan, from) + changesTo(tilt, from))
        assertEquals(0, value(dimmer), "the FX went with its cue")
    }

    @Test
    fun `another stack's fading cue lands a held head at the start of its fade, and keeps it there until it is out`() = testApplication {
        mountTestApp(state)
        val (lower, b) = seedList(Q(0), Q(255, "200,100", fadeMs = 600), Q(0, fadeMs = 600), settings = { copy(on = false) })
        val (higher, q) = seedList(Q(255, "10,10"), Q(0), patch = false, name = "Act 2")
        manager.activateEntry(state, lower, b[0])
        goLit(higher, q[0], 10 to 10)
        manager.activateEntry(state, higher, q[1])
        assertEquals(setOf(10 to 10), places(sample(500)))

        manager.activateEntry(state, lower, b[1])
        val coming = sample(900).filter { it.third > 0 }
        assertTrue(coming.any { it.third in 1..200 }, "it faded up")
        assertEquals(setOf(200 to 100), places(coming))

        manager.activateEntry(state, lower, b[2])
        val going = sample(900)
        assertTrue(going.any { it.third in 1..200 }, "it faded out")
        assertEquals(setOf(200 to 100), places(going.filter { it.third > 0 }))
        assertEquals(10 to 10, place(), "back in its place once dark")
    }

    @Test
    fun `a head another stack's release fades out stays where that stack pointed it`() = testApplication {
        mountTestApp(state)
        val (lower, b) = seedList(Q(255, "200,100", fadeMs = 600), settings = { copy(on = false) })
        val (higher, q) = seedList(Q(255, "10,10"), Q(0), patch = false, name = "Act 2")
        goLit(higher, q[0], 10 to 10)
        manager.activateEntry(state, higher, q[1])
        awaitUntil("dark") { value(dimmer) == 0 }
        transaction(state.database) { DaoCueStack.findById(lower)!!.releaseTime = Duration.ofMillis(600) }
        manager.activateEntry(state, lower, b[0])
        awaitUntil("up") { value(dimmer) == 255 }

        manager.stopStack(state, lower)
        val going = sample(1_000)
        assertTrue(going.any { it.third in 1..200 }, "it faded out: ${going.map { it.third }.distinct()}")
        assertEquals(setOf(200 to 100), places(going.filter { it.third > 0 }))
    }

    @Test
    fun `a cue on Stack in a stack that is off lands a held head at the start of its fade`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0), Q(255, "200,100", fadeMs = 600), Q(255, "30,40"), settings = { copy(on = false) })
        transaction(state.database) {
            DaoCueStackEntry[q[3]].cue!!.moveInDarkSettings =
                uk.me.cormack.lighting7.models.CueMoveInDarkSettings(uk.me.cormack.lighting7.models.CueMoveInDarkMode.EARLY)
        }
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        assertEquals(setOf(10 to 10), places(sample(500)))
        manager.activateEntry(state, stack, q[2])
        val lit = sample(900).filter { it.third > 0 }
        assertTrue(lit.any { it.third in 1..200 })
        assertEquals(setOf(200 to 100), places(lit))
    }

    @Test
    fun `a cue that points a held head by pan alone brings it up where it says, moved in the dark or not`() = testApplication {
        mountTestApp(state)
        val (early, a) = seedList(Q(255, "10,10"), Q(0), Q(255, "0,0", fadeMs = 600))
        val (off, b) = seedList(Q(255, "10,10"), Q(0), Q(255, "0,0", fadeMs = 600), patch = false, name = "Act 2")
        pointBy(a[2], "pan", "200")
        pointBy(b[2], "pan", "200")
        setOff(b[2])
        for ((stack, q) in listOf(early to a, off to b)) {
            goLit(stack, q[0], 10 to 10)
            manager.activateEntry(state, stack, q[1])
            sample(1_000)
            manager.activateEntry(state, stack, q[2])
            val lit = sample(1_200).filter { it.third > 0 }
            assertTrue(lit.any { it.third in 1..200 })
            assertEquals(setOf(200 to 128), places(lit), "stack $stack")
            assertEquals(200 to 128, place())
            manager.deactivateStack(stack, state)
        }
    }

    @Test
    fun `a reload leaves a held head the programmer lights where it is`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0))
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        awaitUntil("dark") { value(dimmer) == 0 }
        programmerLights()
        runBlocking { state.projectManager.switchProject(projectId, reload = true) }
        assertEquals(setOf(Triple(10, 10, 200)), sample(800).toSet())
    }

    @Test
    fun `a held head the programmer lights goes to neutral over the move time when a cue lights it with no position`() = testApplication {
        mountTestApp(state)
        val (stack, q) = seedList(Q(255, "10,10"), Q(0), Q(255))
        goLit(stack, q[0], 10 to 10)
        manager.activateEntry(state, stack, q[1])
        sample(500)
        programmerLights()

        val from = changeCount()
        manager.activateEntry(state, stack, q[2])
        awaitUntil("neutral") { place() == neutral }
        sample(500)
        assertEquals(listOf(128 to 300L), panWrites(from))
    }
}
