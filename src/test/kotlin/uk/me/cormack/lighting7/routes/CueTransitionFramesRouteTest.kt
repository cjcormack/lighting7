package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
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
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.takeLooseCue
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueSceneryRow
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoStageElement
import uk.me.cormack.lighting7.models.ElementStates
import uk.me.cormack.lighting7.models.MoveInDarkSettings
import uk.me.cormack.lighting7.models.SettingsAt
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.encodeSceneryState
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `GET …/cue-stacks/{sid}/transition/frames`: what the stage shows through a GO, against the GO itself. */
class CueTransitionFramesRouteTest : RouteIntegrationTest() {

    @After
    fun endEveryFade() {
        now.addAndGet(600_000)
    }

    private val now = AtomicLong(1_000_000)
    private val manager get() = state.show.cueStackManager

    private class SeedCue(val fadeMs: Long, val rows: List<Triple<CueTargetDto, String, String>>, val lanes: List<TransitionLaneDto> = emptyList())

    private val wash = CueTargetDto("group", "wash")
    private val spot = CueTargetDto("fixture", "spot")

    private fun seedRig() {
        manager.crossfadeClock = now::get
        for (i in 1..3) LocateTestSupport.seedHex(state, projectId, "hex-$i", i * 12)
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot", 100)
        LocateTestSupport.seedGroup(state, projectId, "wash", "hex-1", "hex-2", "hex-3")
    }

    private fun seedStack(vararg cues: SeedCue, dark: Boolean = false, loop: Boolean = false): Pair<Int, List<Int>> = transaction(state.database) {
        val project = DaoProject.findById(projectId)!!
        val stack = DaoCueStack.new {
            this.project = project; name = "Act ${DaoCueStack.count() + 1}"; type = CueStackType.STACK.name; this.loop = loop
            moveInDarkSettings = MoveInDarkSettings.NEW_STACK.copy(on = dark)
        }
        stack.id.value to cues.mapIndexed { index, seed ->
            val cue = DaoCue.new {
                this.project = project; name = "Q${index + 1}"; fadeDuration = Duration.ofMillis(seed.fadeMs); transition = seed.lanes
            }
            seed.rows.forEachIndexed { at, (target, attribute, value) ->
                DaoCueAttributeAssignment.new {
                    this.cue = cue; targetType = target.type; targetKey = target.key; this.attribute = attribute; this.value = value; sortOrder = at
                }
            }
            DaoCueStackEntry.new { this.stack = stack; this.cue = cue; ordinal = index.toDouble(); cueNumber = "${index + 1}" }.id.value
        }
    }

    private suspend fun HttpClient.frames(stack: Int, entry: Int, from: Int? = null): TransitionFramesDto =
        get("/api/rest/projects/$projectId/cue-stacks/$stack/transition/frames?entryId=$entry" + from?.let { "&fromEntryId=$it" }.orEmpty())
            .also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()

    /** Every channel at frame [index]. */
    private fun TransitionFramesDto.at(index: Int): Map<Int, Int> {
        val bytes = Base64.getDecoder().decode(levels)
        assertEquals(frameCount * moving.size, bytes.size)
        return still.associate { it.channel to it.value.toInt() } +
            moving.withIndex().associate { (i, channel) -> channel.channel to bytes[index * moving.size + i].toUByte().toInt() }
    }

    private fun stage(channels: Set<Int>): Map<Int, Int> =
        state.show.fixtures.controller(Universe(0, 0)).let { rig -> channels.associateWith { rig.getValue(it).toInt() } }

    private fun awaitStage(what: String, expected: Map<Int, Int>) = runBlocking {
        val met = withTimeoutOrNull(5_000) {
            while (stage(expected.keys) != expected) delay(5)
            true
        }
        val stands = stage(expected.keys)
        assertTrue(met == true, "$what: channel to frame and stage ${expected.filter { stands[it.key] != it.value }.mapValues { it.value to stands[it.key] }}")
    }

    private fun assertFramesAreTheStage(frames: TransitionFramesDto, stack: Int, to: Int) {
        val started = now.get()
        manager.activateEntry(state, stack, to)
        for (index in (0 until frames.frameCount step 10) + (frames.frameCount - 1)) {
            now.set(started + frames.lengthMs * index / (frames.frameCount - 1))
            awaitStage("frame $index of ${frames.frameCount}", frames.at(index))
        }
    }

    private val before = SeedCue(
        0,
        listOf(
            Triple(wash, "dimmer", "51"), Triple(wash, "rgbColour", "#ff0000"), Triple(CueTargetDto("fixture", "hex-3"), "dimmer", "240"),
            Triple(spot, "dimmer", "255"), Triple(spot, "position", "10,200"), Triple(spot, "gobo", "0"), Triple(spot, "colourWheel", "20"),
        ),
    )

    private val after = listOf(
        Triple(wash, "dimmer", "255"), Triple(wash, "rgbColour", "#0000ff"), Triple(CueTargetDto("fixture", "hex-3"), "dimmer", "20"),
        Triple(spot, "dimmer", "100"), Triple(spot, "position", "240,30"), Triple(spot, "gobo", "20"),
    )

    @Test
    fun `every kind of lane reads as the stage does at the same instants, and moves nothing`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(
            before,
            SeedCue(
                4_000, after,
                listOf(
                    TransitionLaneDto(TransitionKind.UP, startMs = 500, perHeadMs = 400, order = "CENTRE_OUT"),
                    TransitionLaneDto(TransitionKind.DOWN, timeMs = 1_500, curve = EasingCurve.SINE_IN_OUT),
                    TransitionLaneDto(TransitionKind.COLOUR, startMs = 1_000, colourPath = ColourPath.LONG),
                    TransitionLaneDto(TransitionKind.POSITION, startMs = 1_000, timeMs = 5_000),
                    TransitionLaneDto(TransitionKind.BEAM, startMs = 2_000, timeMs = 1_000, settingsAt = SettingsAt.END),
                ),
            ),
        )
        manager.activateEntry(state, stack, entries[0])
        val composed = state.show.fxEngine.layerResolver.currentCueLayerState
        val frames = jsonClient().frames(stack, entries[1])
        assertEquals(composed, state.show.fxEngine.layerResolver.currentCueLayerState)

        assertEquals(6_000, frames.lengthMs)
        assertEquals(121, frames.frameCount)
        assertEquals(entries[0], frames.fromEntryId)
        assertTrue(frames.moving.isNotEmpty())
        assertEquals(51, frames.at(0)[12], "the first hex starts where Q1 has it")
        assertFramesAreTheStage(frames, stack, entries[1])
    }

    @Test
    fun `a cue with no lanes, and one from nothing, read as the stage does`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(before.let { SeedCue(1_000, it.rows) }, SeedCue(800, after))
        val client = jsonClient()
        val first = client.frames(stack, entries[0])
        assertEquals(null, first.fromEntryId)
        assertFramesAreTheStage(first, stack, entries[0])
        val second = client.frames(stack, entries[1])
        assertEquals(51, second.frameCount, "one at most a tick")
        assertFramesAreTheStage(second, stack, entries[1])
    }

    @Test
    fun `it goes from the entry chosen whatever the stack is on, and a snap is one frame`() = testApplication {
        mountTestApp(state)
        seedRig()
        val level = { value: String -> listOf(Triple(wash, "dimmer", value)) }
        val (stack, entries) = seedStack(SeedCue(0, level("10")), SeedCue(1_000, level("200")), SeedCue(0, level("100")))
        val client = jsonClient()
        manager.activateEntry(state, stack, entries[0])
        val frames = client.frames(stack, entries[1], from = entries[2])
        assertEquals(100 to 200, frames.at(0)[12] to frames.at(frames.frameCount - 1)[12])

        val snap = client.frames(stack, entries[2])
        assertEquals(1, snap.frameCount)
        assertEquals(100, snap.at(0)[12])
        assertTrue(snap.moving.isEmpty())
    }

    @Test
    fun `a head Move in dark has in place is there from the GO`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(
            SeedCue(0, listOf(Triple(spot, "dimmer", "0"), Triple(spot, "position", "10,200"))),
            SeedCue(2_000, listOf(Triple(spot, "dimmer", "255"), Triple(spot, "position", "240,30"))),
            dark = true,
        )
        val frames = jsonClient().frames(stack, entries[1])
        val landed = frames.at(frames.frameCount - 1)
        assertEquals(setOf(240, 30), landed.values.toSet().intersect(setOf(240, 30)))
        assertTrue(frames.still.map { it.value.toInt() }.containsAll(listOf(240, 30)), "it travels nowhere")
        assertEquals(1, frames.moving.size, "its level alone moves")
    }

    @Test
    fun `scenery goes from the cue above's to this one's over its own time`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(SeedCue(0, before.rows), SeedCue(1_000, after))
        val uuid = transaction(state.database) {
            val tabs = DaoStageElement.new {
                project = DaoProject.findById(projectId)!!; name = "Tabs"; kind = "DRAPE"; layer = "SET"; params = """{"operation":"DRAW","role":"TABS"}"""
            }
            fun row(entry: Int, open: Double, ms: Long) = DaoCueSceneryRow.new {
                cue = DaoCueStackEntry[entry].cue!!; element = tabs; stateJson = encodeSceneryState(ElementStates(open = open)); transition = Duration.ofMillis(ms)
            }
            row(entries[0], 0.0, 0)
            row(entries[1], 1.0, 3_000)
            tabs.uuid.toString()
        }
        val move = jsonClient().frames(stack, entries[1]).scenery.single { it.elementUuid == uuid }
        assertEquals("0.0" to "1.0", move.from["open"].toString() to move.state["open"].toString())
        assertEquals(3_000, move.durationMs)
    }

    @Test
    fun `a cue on its way out is left out, and one another stack holds stays, here and in the preview`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(SeedCue(1_000, listOf(Triple(CueTargetDto("fixture", "hex-1"), "dimmer", "51"))))
        val (going, goingEntries) = seedStack(SeedCue(0, listOf(Triple(CueTargetDto("fixture", "hex-1"), "dimmer", "255"))))
        val (held, heldEntries) = seedStack(SeedCue(0, listOf(Triple(CueTargetDto("fixture", "hex-2"), "dimmer", "200"))))
        transaction(state.database) { DaoCueStack[going].releaseTime = Duration.ofSeconds(20) }
        manager.activateEntry(state, going, goingEntries[0])
        manager.activateEntry(state, held, heldEntries[0])
        manager.stopStack(state, going)
        assertTrue(manager.isReleasing(going))

        val client = jsonClient()
        val frames = client.frames(stack, entries[0])
        assertEquals(0 to 200, frames.at(0)[12] to frames.at(0)[24])
        assertEquals(51 to 200, frames.at(frames.frameCount - 1)[12] to frames.at(frames.frameCount - 1)[24])
        val preview = client.get("/api/rest/projects/$projectId/cue-stacks/$stack/preview?entryId=${entries[0]}").body<PreviewCueResponse>()
        assertEquals(listOf(51, 200), listOf(12, 24).map { at -> preview.channels.single { it.channel == at }.value.toInt() })
    }

    @Test
    fun `beside another stack it takes as long as the GO does, and reads as the stage does`() = testApplication {
        mountTestApp(state)
        seedRig()
        val lanes = listOf(TransitionLaneDto(TransitionKind.UP, timeMs = 2_000), TransitionLaneDto(TransitionKind.COLOUR, timeMs = 5_000))
        val (stack, entries) = seedStack(SeedCue(1_000, listOf(Triple(wash, "dimmer", "255"), Triple(wash, "rgbColour", "#0000ff")), lanes))
        val (other, others) = seedStack(SeedCue(0, listOf(Triple(wash, "dimmer", "51"), Triple(wash, "rgbColour", "#ff0000"))))
        val client = jsonClient()
        assertEquals(2_000, client.frames(stack, entries[0]).lengthMs, "alone, its colour crosses from nothing")
        manager.activateEntry(state, other, others[0])
        val frames = client.frames(stack, entries[0])
        assertEquals(5_000, frames.lengthMs)
        assertFramesAreTheStage(frames, stack, entries[0])
        assertEquals(5_000, manager.runState.runStateFor(state, stack).transitionDurationMs)
    }

    @Test
    fun `a cue something else has up already takes the cue's own time, and moves nothing`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(SeedCue(1_000, listOf(Triple(wash, "dimmer", "255")), listOf(TransitionLaneDto(TransitionKind.UP, timeMs = 4_000))))
        manager.holds.takeLooseCue(state, transaction(state.database) { DaoCueStackEntry[entries[0]].cue!!.id.value })
        val frames = jsonClient().frames(stack, entries[0])
        assertEquals(1_000, frames.lengthMs)
        assertTrue(frames.moving.isEmpty())
        manager.activateEntry(state, stack, entries[0])
        assertEquals(1_000, manager.runState.runStateFor(state, stack).transitionDurationMs)
    }

    @Test
    fun `a cue alone in a looping stack goes from nothing, for the frames, the read and the play alike`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(SeedCue(1_000, listOf(Triple(wash, "dimmer", "200"))), loop = true)
        val client = jsonClient()
        val frames = client.frames(stack, entries[0])
        assertEquals(null, frames.fromEntryId)
        assertEquals(0 to 200, frames.at(0)[12] to frames.at(frames.frameCount - 1)[12])
        val path = "/api/rest/projects/$projectId/cue-stacks/$stack/transition"
        assertEquals(null, client.get("$path?entryId=${entries[0]}").body<CueTransitionDto>().fromEntryId)
        val played = client.post("$path/play") {
            contentType(ContentType.Application.Json)
            setBody(PlayTransitionRequest(entries[0]))
        }
        assertEquals(null, played.body<PlayTransitionResponse>().fromEntryId)
        manager.endPlays()
    }

    @Test
    fun `an entry the stack lacks is not found`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(before)
        val at = "/api/rest/projects/$projectId/cue-stacks/$stack/transition/frames"
        val client = jsonClient()
        assertEquals(HttpStatusCode.NotFound, client.get("$at?entryId=99999").status)
        assertEquals(HttpStatusCode.NotFound, client.get("$at?entryId=${entries[0]}&fromEntryId=99999").status)
    }
}
