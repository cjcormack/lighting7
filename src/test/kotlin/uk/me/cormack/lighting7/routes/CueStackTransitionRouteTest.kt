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
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.CueMoveInDarkMode
import uk.me.cormack.lighting7.models.CueMoveInDarkSettings
import uk.me.cormack.lighting7.models.CueStackEntryKind
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoCueSceneryRow
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoStageElement
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.LookFxDto
import uk.me.cormack.lighting7.models.MoveInDarkSettings
import uk.me.cormack.lighting7.models.SettingsAt
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.TransitionSpanDto
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `GET …/cue-stacks/{sid}/transition`: what going to a cue does and when, by the plan a GO runs on. */
class CueStackTransitionRouteTest : RouteIntegrationTest() {

    private class SeedCue(
        val name: String,
        val fadeMs: Long = 5_000,
        val lanes: List<TransitionLaneDto> = emptyList(),
        val followMs: Long? = null,
        val dark: CueMoveInDarkSettings = CueMoveInDarkSettings.DEFAULT,
        val rows: List<Triple<CueTargetDto, String, String>> = emptyList(),
        val fx: List<SeedFx> = emptyList(),
        val looks: List<SeedLook> = emptyList(),
        val stomp: Boolean = false,
    )

    /** An ad-hoc Wave on a dimmer. */
    private class SeedFx(
        val on: CueTargetDto,
        val run: UUID? = null,
        val cycle: Double = 1.0,
        val runs: Int? = null,
        val delayMs: Long? = null,
        val everyMs: Long? = null,
    )

    private class SeedLook(val id: Int, val speedMaster: UUID? = null)

    private val wash = CueTargetDto("group", "wash")
    private fun fixture(key: String) = CueTargetDto("fixture", key)

    private fun seedRig() {
        for (i in 1..3) LocateTestSupport.seedHex(state, projectId, "hex-$i", i * 12)
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot", 100)
        LocateTestSupport.seedGroup(state, projectId, "wash", "hex-1", "hex-2", "hex-3")
    }

    /** A stack of [cues], and its entries' ids in order. */
    private fun seedStack(vararg cues: SeedCue, loop: Boolean = false, project: Int = projectId, dark: Boolean = false): Pair<Int, List<Int>> =
        transaction(state.database) {
            val owner = DaoProject.findById(project)!!
            val stack = DaoCueStack.new {
                this.project = owner; name = "Act ${DaoCueStack.all().count() + 1}"; type = CueStackType.STACK.name; this.loop = loop
                moveInDarkSettings = MoveInDarkSettings.NEW_STACK.copy(on = dark)
            }
            stack.id.value to cues.mapIndexed { index, seed ->
                val cue = DaoCue.new {
                    this.project = owner; name = seed.name; fadeDuration = Duration.ofMillis(seed.fadeMs); transition = seed.lanes
                    moveInDarkSettings = seed.dark; stomp = seed.stomp
                }
                seed.fx.forEachIndexed { at, fx ->
                    DaoCueAdHocFxEntity.new {
                        this.cue = cue; targetType = fx.on.type; targetKey = fx.on.key
                        fxType = "Wave"; family = "intensity"; attribute = "dimmer"; cycle = fx.cycle; blendMode = "OVERRIDE"; order = "NORMAL"
                        parameters = emptyMap(); sortOrder = at; runUuid = fx.run; runs = fx.runs
                        delay = fx.delayMs?.let(Duration::ofMillis); interval = fx.everyMs?.let(Duration::ofMillis)
                    }
                }
                seed.looks.forEachIndexed { at, layer ->
                    DaoCueLayer.new { this.cue = cue; look = DaoLook[layer.id]; targets = emptyList(); sortOrder = at; speedMasterUuid = layer.speedMaster }
                }
                seed.rows.forEachIndexed { at, (target, attribute, value) ->
                    DaoCueAttributeAssignment.new {
                        this.cue = cue; targetType = target.type; targetKey = target.key
                        this.attribute = attribute; this.value = value; sortOrder = at
                    }
                }
                DaoCueStackEntry.new {
                    this.stack = stack; this.cue = cue; ordinal = index.toDouble(); cueNumber = seed.name.drop(1)
                    seed.followMs?.let { autoAdvance = true; autoAdvanceDelay = Duration.ofMillis(it) }
                }.id.value
            }
        }

    private suspend fun HttpClient.transition(stack: Int, entry: Int, from: Int? = null, project: Int = projectId): CueTransitionDto =
        get("/api/rest/projects/$project/cue-stacks/$stack/transition?entryId=$entry" + from?.let { "&fromEntryId=$it" }.orEmpty())
            .also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()

    private fun CueTransitionDto.kind(kind: TransitionKind) = kinds.single { it.kind == kind }

    private fun CueTransitionDto.fx(kind: TransitionKind) = kind(kind).rows.flatMap { it.fx }

    @Test
    fun `each lane's times, where each field came from, and what its rows do`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(
            SeedCue("Q1", rows = listOf(Triple(wash, "dimmer", "51"), Triple(wash, "rgbColour", "#ff0000"), Triple(fixture("spot"), "dimmer", "255"))),
            SeedCue(
                "Q2",
                followMs = 8_000,
                lanes = listOf(
                    TransitionLaneDto(TransitionKind.UP, startMs = 1_000, curve = EasingCurve.SINE_IN),
                    TransitionLaneDto(TransitionKind.COLOUR, wash, startMs = 2_000),
                    TransitionLaneDto(TransitionKind.COLOUR, fixture("hex-3"), timeMs = 1_000, settingsAt = SettingsAt.END),
                    TransitionLaneDto(TransitionKind.BEAM, CueTargetDto("group", "ghosts"), timeMs = 900),
                ),
                rows = listOf(
                    Triple(wash, "dimmer", "255"), Triple(fixture("hex-2"), "dimmer", "102"),
                    Triple(wash, "rgbColour", "#0000ff"), Triple(fixture("spot"), "dimmer", "0"),
                ),
            ),
        )
        val client = jsonClient()
        val read = client.transition(stack, entries[1])

        assertTrue(read.rigLoaded)
        assertEquals(entries[0], read.fromEntryId)
        assertEquals(5_000, read.fadeMs)
        assertEquals(7_000, read.lengthMs, "Colour ends last: 2 s in, over the cue's 5 s")
        assertEquals(8_000, read.followMs)
        assertEquals(TransitionKind.entries, read.kinds.map { it.kind })

        val up = read.kind(TransitionKind.UP)
        assertTrue(up.own)
        assertEquals(TransitionTimesDto(1_000, 5_000, EasingCurve.SINE_IN, SettingsAt.HALF, 0, "NORMAL", ColourPath.STRAIGHT, startFrom = TransitionSourceDto(), curveFrom = TransitionSourceDto()), up.times)
        val levels = up.rows.single()
        assertEquals(wash, levels.target)
        assertFalse(levels.own)
        assertEquals(3 to 3, levels.heads to levels.of)
        assertEquals(listOf(TransitionHow.FADE to ("20%" to "100%")), levels.changes.map { it.how to (it.from?.text to it.to?.text) })
        assertEquals(listOf("20%" to "40%"), levels.rows.map { it.changes.single() }.map { it.from?.text to it.to?.text }, "the head that differs is under its group")
        assertEquals(fixture("hex-2"), levels.rows.single().target)

        val down = read.kind(TransitionKind.DOWN)
        assertFalse(down.own)
        assertEquals(fixture("spot"), down.rows.single().target)
        assertEquals(0L to 5_000L, down.rows.single().times.let { it.startMs to it.timeMs })
        assertNull(down.rows.single().times.startFrom)

        val colour = read.kind(TransitionKind.COLOUR).rows.single()
        assertTrue(colour.own)
        assertEquals(TransitionSourceDto(wash), colour.times.startFrom)
        assertNull(colour.times.timeFrom)
        val path = colour.changes.single { it.attribute == "rgbColour" }.paths.single()
        assertEquals("#ff0000" to "#0000ff", path.first() to path.last())
        assertEquals("#7f007f", path[path.size / 2])
        val apart = colour.rows.single()
        assertEquals(fixture("hex-3"), apart.target)
        assertTrue(apart.own)
        assertEquals(2_000L to 1_000L, apart.times.let { it.startMs to it.timeMs })
        assertEquals(TransitionSourceDto(wash) to TransitionSourceDto(fixture("hex-3")), apart.times.startFrom to apart.times.timeFrom)

        val ghosts = read.kind(TransitionKind.BEAM).rows.single()
        assertTrue(ghosts.missing)
        assertTrue(ghosts.own)
        assertTrue(ghosts.changes.isEmpty())

        val listed = client.get("/api/rest/projects/$projectId/cue-stacks/$stack").body<CueStackDetails>().cues
        assertEquals(read.lengthMs, listed[1].transitionDurationMs, "the stack read says the same")
        assertEquals(
            listOf(TransitionSpanDto(TransitionKind.UP, 1_000, 6_000), TransitionSpanDto(TransitionKind.DOWN, 0, 5_000), TransitionSpanDto(TransitionKind.COLOUR, 2_000, 7_000)),
            listed[1].transitionSpans,
        )
        assertTrue(listed[0].transitionSpans.isEmpty())
    }

    @Test
    fun `a roll answers each head's place and a colour the way it goes, and the length counts both`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(
            SeedCue("Q1", rows = listOf(Triple(wash, "dimmer", "0"), Triple(wash, "rgbColour", "#0000ff"), Triple(fixture("spot"), "dimmer", "0"))),
            SeedCue(
                "Q2",
                lanes = listOf(
                    TransitionLaneDto(TransitionKind.UP, startMs = 1_000, perHeadMs = 500, order = "REVERSE"),
                    TransitionLaneDto(TransitionKind.COLOUR, timeMs = 2_000, colourPath = ColourPath.LONG),
                    TransitionLaneDto(TransitionKind.COLOUR, wash, perHeadMs = 100, order = "CENTRE_OUT"),
                ),
                rows = listOf(Triple(wash, "dimmer", "255"), Triple(wash, "rgbColour", "#ff8000"), Triple(fixture("spot"), "dimmer", "255")),
            ),
        )
        val client = jsonClient()
        val read = client.transition(stack, entries[1])
        assertEquals(7_500, read.lengthMs, "the fourth head starts 1.5s after the first")

        val up = read.kind(TransitionKind.UP)
        assertEquals(listOf(3, 2, 1, 0), up.steps)
        val washUp = up.rows.single { it.target == wash }
        assertEquals(listOf(3, 2, 1), washUp.steps)
        assertEquals(listOf(0), up.rows.single { it.target == fixture("spot") }.steps)
        assertEquals(1_000L to 500L, washUp.times.startMs to washUp.times.perHeadMs)
        assertEquals("REVERSE", washUp.times.order)
        assertEquals(TransitionSourceDto() to TransitionSourceDto(), washUp.times.perHeadFrom to washUp.times.orderFrom)
        assertNull(washUp.times.pathFrom)

        val colour = read.kind(TransitionKind.COLOUR).rows.single()
        assertEquals(listOf(1, 0, 1), colour.steps)
        assertEquals(TransitionSourceDto(wash) to TransitionSourceDto(), colour.times.perHeadFrom to colour.times.pathFrom)
        val path = colour.changes.single { it.attribute == "rgbColour" }.paths.single()
        assertEquals(listOf("#0000ff", "#00ff40", "#ff8000"), listOf(path.first(), path[path.size / 2], path.last()))
        assertTrue(read.kind(TransitionKind.COLOUR).steps.isEmpty(), "the kind has no roll of its own")

        val spans = client.get("/api/rest/projects/$projectId/cue-stacks/$stack").body<CueStackDetails>().cues[1].transitionSpans
        assertEquals(listOf(TransitionSpanDto(TransitionKind.UP, 1_000, 7_500), TransitionSpanDto(TransitionKind.COLOUR, 0, 2_100)), spans)
    }

    @Test
    fun `an attribute one cue sets lands at the GO or stands to the end, and a setting changes half way`() = testApplication {
        mountTestApp(state)
        seedRig()
        val spot = fixture("spot")
        val (stack, entries) = seedStack(
            SeedCue("Q1", rows = listOf(Triple(spot, "dimmer", "255"), Triple(spot, "position", "10,10"), Triple(spot, "gobo", "0"))),
            SeedCue("Q2", rows = listOf(Triple(spot, "dimmer", "255"), Triple(spot, "colourWheel", "20"), Triple(spot, "gobo", "20"))),
        )
        val read = jsonClient().transition(stack, entries[1])
        assertEquals(5_000, read.lengthMs)
        assertTrue(read.kind(TransitionKind.UP).rows.isEmpty(), "a level both cues hold does not change")
        val position = read.kind(TransitionKind.POSITION).rows.single().changes.single()
        assertEquals(TransitionHow.AT_END to 5_000L, position.how to position.atMs)
        assertEquals("Set" to null, position.from?.text to position.to)
        val colour = read.kind(TransitionKind.COLOUR).rows.single().changes.single()
        assertEquals(TransitionHow.AT_GO to 0L, colour.how to colour.atMs)
        val gobo = read.kind(TransitionKind.BEAM).rows.single().changes.single()
        assertEquals(TransitionHow.STEP to 2_500L, gobo.how to gobo.atMs)
        assertTrue(gobo.from != gobo.to)
    }

    @Test
    fun `from the entry above, the last on a looping stack, nothing for the first cue, or the one chosen`() = testApplication {
        mountTestApp(state)
        seedRig()
        fun lit(name: String, level: String) = SeedCue(name, rows = listOf(Triple(wash, "dimmer", level)))
        val cues = arrayOf(lit("Q1", "51"), lit("Q2", "102"), lit("Q3", "255"))
        val client = jsonClient()
        fun CueTransitionDto.start() = kinds.flatMap { it.rows }.single().changes.single().from?.text

        val (plain, entries) = seedStack(*cues)
        val first = client.transition(plain, entries[0])
        assertNull(first.fromEntryId)
        assertEquals("0%", first.start())
        assertEquals("40%", client.transition(plain, entries[2]).start())
        val chosen = client.transition(plain, entries[2], from = entries[0])
        assertEquals(entries[0], chosen.fromEntryId)
        assertEquals("20%", chosen.start())

        val (looping, looped) = seedStack(*cues, loop = true)
        val wrapped = client.transition(looping, looped[0])
        assertEquals(looped[2], wrapped.fromEntryId)
        assertEquals(TransitionKind.DOWN, wrapped.kinds.single { it.rows.isNotEmpty() }.kind)

        val path = "/api/rest/projects/$projectId/cue-stacks/$plain/transition"
        assertEquals(HttpStatusCode.NotFound, client.get("$path?entryId=${looped[0]}").status)
        assertEquals(HttpStatusCode.NotFound, client.get("$path?entryId=${entries[0]}&fromEntryId=${looped[0]}").status)
        val marker = transaction(state.database) {
            DaoCueStackEntry.new { stack = DaoCueStack[plain]; kind = CueStackEntryKind.MARKER.name; label = "Interval"; ordinal = 9.0 }.id.value
        }
        assertEquals(HttpStatusCode.NotFound, client.get("$path?entryId=$marker").status)
    }

    @Test
    fun `a project that is not current answers its stored lanes alone`() = testApplication {
        mountTestApp(state)
        seedRig()
        val other = transaction(state.database) { DaoProject.new { name = "Other" }.id.value }
        val lanes = listOf(TransitionLaneDto(TransitionKind.COLOUR, startMs = 500), TransitionLaneDto(TransitionKind.COLOUR, wash, timeMs = 900))
        val (stack, entries) = seedStack(SeedCue("Q1"), SeedCue("Q2", lanes = lanes, rows = listOf(Triple(wash, "rgbColour", "#00ff00"))), project = other)
        val client = jsonClient()
        val read = client.transition(stack, entries[1], project = other)
        assertFalse(read.rigLoaded)
        assertNull(read.lengthMs)
        val row = read.kind(TransitionKind.COLOUR).rows.single()
        assertEquals(500L to 900L, row.times.startMs to row.times.timeMs)
        assertTrue(row.changes.isEmpty())
        assertEquals(5_000, client.transition(stack, entries[0], project = other).lengthMs)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/rest/projects/$projectId/cue-stacks/$stack/transition?entryId=${entries[1]}").status)
    }

    @Test
    fun `scenery moves on its own clock, and an effect on its lane`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(SeedCue("Q1"), SeedCue("Q2", lanes = listOf(TransitionLaneDto(TransitionKind.FX_IN, timeMs = 100))))
        transaction(state.database) {
            val element = DaoStageElement.new {
                project = DaoProject.findById(projectId)!!; name = "Box"; kind = "FLAT"; layer = "SET"
            }
            val cue = DaoCueStackEntry[entries[1]].cue!!
            DaoCueSceneryRow.new { this.cue = cue; this.element = element; stateJson = """{"visible":false}"""; transition = Duration.ofSeconds(3); sortOrder = 0 }
            DaoCueAdHocFxEntity.new {
                this.cue = cue; targetType = "group"; targetKey = "wash"
                fxType = "Wave"; family = "intensity"; cycle = 1.0; blendMode = "OVERRIDE"; order = "NORMAL"; attribute = "dimmer"; phaseOffset = 0.0
                parameters = emptyMap(); sortOrder = 0
            }
        }
        val read = jsonClient().transition(stack, entries[1])
        val move = read.scenery.single()
        assertEquals("Box" to 3_000L, move.name to move.timeMs)
        assertEquals(JsonPrimitive(true) to JsonPrimitive(false), move.from["visible"] to move.to["visible"])
        val fx = read.kind(TransitionKind.FX_IN)
        assertEquals("wash", fx.rows.single().fx.single().on)
        assertEquals(100, fx.times.timeMs)
        assertEquals(100, read.lengthMs)
        assertTrue(read.kind(TransitionKind.FX_OUT).rows.isEmpty())
    }

    @Test
    fun `effects are read by the target whose lane each goes by, and one in both cues runs on`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val spot = fixture("spot")
        val both = SeedFx(CueTargetDto("selection", FxTargetsRef.Selection(listOf(TargetRef.Fixture("spot"), TargetRef.Group("wash"))).key))
        val run = UUID.randomUUID()
        val lanes = listOf(
            TransitionLaneDto(TransitionKind.FX_IN, startMs = 1_000),
            TransitionLaneDto(TransitionKind.FX_IN, wash, startMs = 3_000, timeMs = 4_000),
            TransitionLaneDto(TransitionKind.FX_IN, CueTargetDto("group", "ghosts"), timeMs = 100),
            TransitionLaneDto(TransitionKind.FX_OUT, spot, timeMs = 2_000),
        )
        val (stack, entries) = seedStack(
            SeedCue("Q1", fx = listOf(SeedFx(spot), SeedFx(fixture("hex-3"), run))),
            SeedCue("Q2", lanes = lanes, fx = listOf(SeedFx(wash), both, SeedFx(fixture("hex-3"), run), SeedFx(spot))),
        )

        val read = client.transition(stack, entries[1])

        val arriving = read.kind(TransitionKind.FX_IN)
        assertEquals(1_000L to 5_000L, arriving.times.startMs to arriving.times.timeMs)
        assertEquals(listOf(wash, spot, CueTargetDto("group", "ghosts")), arriving.rows.map { it.target })
        val (onWash, onSpot, ghosts) = arriving.rows
        assertEquals(3_000L to 4_000L, onWash.times.startMs to onWash.times.timeMs)
        assertTrue(onWash.own)
        assertEquals(wash, onWash.times.timeFrom?.target)
        assertEquals(2, onWash.fx.size, "the selection goes by its group's lane")
        assertEquals(1_000L to false, onSpot.times.startMs to onSpot.own)
        assertTrue(ghosts.missing && ghosts.own && ghosts.fx.isEmpty())
        val leaving = read.kind(TransitionKind.FX_OUT).rows.single()
        assertEquals(spot to 2_000L, leaving.target to leaving.times.timeMs)
        assertEquals("hex-3", read.runsOn.single().on)
        assertEquals(7_000, read.lengthMs)

        val spans = client.get("/api/rest/projects/$projectId/cue-stacks/$stack").body<CueStackDetails>().cues[1].transitionSpans
        assertEquals(listOf(TransitionSpanDto(TransitionKind.FX_IN, 1_000, 7_000), TransitionSpanDto(TransitionKind.FX_OUT, 0, 2_000)), spans)
    }

    @Test
    fun `an effect counts where the GO fades it, and not where both cues run it, it is fired later or it goes at once`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val look = client.post("/api/rest/projects/$projectId/looks") {
            contentType(ContentType.Application.Json)
            setBody(
                CreateLookRequest(
                    name = "Pulse",
                    fx = listOf(LookFxDto(targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity", attribute = "dimmer", cycle = 1.0, blendMode = "OVERRIDE", order = "NORMAL")),
                ),
            )
        }.body<LookDetails>().id
        val run = UUID.randomUUID()
        val hex = fixture("hex-1")
        val held = Triple(hex, "dimmer", "200")
        class Case(val name: String, val from: SeedCue, val to: SeedCue, val arrive: Int, val leave: Int)
        fun case(
            name: String, arrive: Int, leave: Int, from: List<SeedFx> = emptyList(), to: List<SeedFx> = emptyList(),
            fromLooks: List<SeedLook> = emptyList(), toLooks: List<SeedLook> = emptyList(), stomp: Boolean = false,
        ) = Case(
            name,
            SeedCue("Q1", fadeMs = 0, rows = listOf(held, Triple(fixture("spot"), "dimmer", "0")), fx = from, looks = fromLooks),
            SeedCue(
                "Q2", lanes = listOf(TransitionLaneDto(TransitionKind.UP, timeMs = 2_000)),
                rows = listOf(held, Triple(fixture("spot"), "dimmer", "255")), fx = to, looks = toLooks, stomp = stomp,
            ),
            arrive, leave,
        )
        val cases = listOf(
            case("one coming", 1, 0, to = listOf(SeedFx(hex))),
            case("one going", 0, 1, from = listOf(SeedFx(hex))),
            case("one layer's in both", 0, 0, fromLooks = listOf(SeedLook(look)), toLooks = listOf(SeedLook(look))),
            case("one layer's at another speed", 1, 1, fromLooks = listOf(SeedLook(look)), toLooks = listOf(SeedLook(look, UUID.randomUUID()))),
            case("one run in both, though its speed changes", 0, 0, listOf(SeedFx(hex, run)), listOf(SeedFx(hex, run, cycle = 2.0))),
            case("a run in both twice in the second", 1, 0, listOf(SeedFx(hex, run)), listOf(SeedFx(hex, run), SeedFx(hex, run))),
            case("alike, but in no run", 1, 1, listOf(SeedFx(hex)), listOf(SeedFx(hex))),
            case("an N-shot in a run", 1, 1, listOf(SeedFx(hex, run, runs = 90)), listOf(SeedFx(hex, run, runs = 90))),
            case("fired later", 0, 0, listOf(SeedFx(hex, everyMs = 60_000)), listOf(SeedFx(hex, delayMs = 60_000))),
            case("stomped", 0, 0, from = listOf(SeedFx(hex)), stomp = true),
            case("handed on to a cue that stomps", 0, 0, listOf(SeedFx(hex, run)), listOf(SeedFx(hex, run)), stomp = true),
            case("on nothing the rig has", 0, 0, listOf(SeedFx(CueTargetDto("group", "ghosts"))), listOf(SeedFx(CueTargetDto("group", "ghosts")))),
        )
        val manager = state.show.cueStackManager
        for (case in cases) {
            val (stack, entries) = seedStack(case.from, case.to)
            val read = client.transition(stack, entries[1])
            assertEquals(case.arrive to case.leave, read.fx(TransitionKind.FX_IN).size to read.fx(TransitionKind.FX_OUT).size, case.name)
            val length = if (case.arrive + case.leave > 0) 5_000L else 2_000L
            assertEquals(length, read.lengthMs, case.name)
            val row = client.get("/api/rest/projects/$projectId/cue-stacks/$stack").body<CueStackDetails>().cues[1]
            assertEquals(length, row.transitionDurationMs, case.name)
            assertEquals(
                listOfNotNull(TransitionKind.UP, TransitionKind.FX_IN.takeIf { case.arrive > 0 }, TransitionKind.FX_OUT.takeIf { case.leave > 0 }),
                row.transitionSpans.map { it.kind },
                case.name,
            )

            manager.activateEntry(state, stack, entries[0])
            manager.activateEntry(state, stack, entries[1])
            assertEquals(length, manager.runState.runStateFor(state, stack).transitionDurationMs, "${case.name}, on stage")
            val (from, to) = transaction(state.database) { entries.map { DaoCueStackEntry[it].cueId!! } }
            val engine = state.show.fxEngine
            assertEquals(case.arrive to case.leave, engine.cueFx(to).count { !it.envelope.isConstant } to engine.leavingCueFx(from).size, "${case.name}, on stage")
            manager.stopStack(state, stack)
        }
    }

    @Test
    fun `a cue gone to from itself moves none of its effects`() = testApplication {
        mountTestApp(state)
        seedRig()
        val (stack, entries) = seedStack(
            SeedCue("Q1", lanes = listOf(TransitionLaneDto(TransitionKind.UP, timeMs = 2_000)), fx = listOf(SeedFx(fixture("hex-1")), SeedFx(fixture("hex-2"), runs = 90))),
        )
        val again = transaction(state.database) {
            DaoCueStackEntry.new { this.stack = DaoCueStack[stack]; cue = DaoCueStackEntry[entries[0]].cue; ordinal = 1.0; cueNumber = "2" }.id.value
        }
        val client = jsonClient()
        val read = client.transition(stack, again)
        assertTrue(read.kinds.all { it.rows.isEmpty() })
        assertEquals(5_000, read.lengthMs)
        assertTrue(client.get("/api/rest/projects/$projectId/cue-stacks/$stack").body<CueStackDetails>().cues[1].transitionSpans.isEmpty())
    }

    @Test
    fun `an effect lights a strobe's head only once it runs`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "gear4music-orbit-70-13ch", "orbit", 200)
        val orbit = fixture("orbit")
        fun cue(name: String, strobe: String, vararg fx: SeedFx) =
            SeedCue(name, fadeMs = 4_000, rows = listOf(Triple(orbit, "dimmer", "0"), Triple(orbit, "strobe", strobe)), fx = fx.toList())
        val client = jsonClient()
        for ((fx, at) in listOf(SeedFx(orbit) to 0L, SeedFx(orbit, delayMs = 60_000) to 2_000L)) {
            val (stack, entries) = seedStack(cue("Q1", "60"), cue("Q2", "160", fx))
            val strobe = client.transition(stack, entries[1]).kinds.flatMap { it.rows }.flatMap { it.changes }.single { it.attribute == "strobe" }
            assertEquals(TransitionHow.STEP to at, strobe.how to strobe.atMs, "delayed by ${fx.delayMs}")
        }
    }

    @Test
    fun `a head moved in the dark is in place before its cue, and spans the move after the cue that takes it out`() = testApplication {
        mountTestApp(state)
        seedRig()
        val spot = fixture("spot")
        val (stack, entries) = seedStack(
            SeedCue("Q1", rows = listOf(Triple(spot, "dimmer", "255"), Triple(spot, "position", "10,10"))),
            SeedCue("Q2", fadeMs = 1_000, rows = listOf(Triple(spot, "dimmer", "0"))),
            SeedCue("Q3", rows = listOf(Triple(spot, "dimmer", "255"), Triple(spot, "position", "200,100"))),
            dark = true,
        )
        val client = jsonClient()
        val span = client.transition(stack, entries[1]).dark.single()
        assertEquals(entries[2] to "Q3", span.forEntryId to span.forLabel)
        assertEquals(listOf("POSITION"), span.families)
        assertEquals(1_000 + MoveInDarkSettings.NEW_STACK.delay.toMillis(), span.startMs, "dark once Q2 has faded it")
        assertEquals(MoveInDarkSettings.NEW_STACK.time.toMillis(), span.timeMs)

        val lit = client.transition(stack, entries[2])
        assertEquals(TransitionHow.IN_PLACE, lit.kind(TransitionKind.POSITION).rows.single().changes.single().how)
        assertTrue(lit.dark.isEmpty())
        val chosen = client.transition(stack, entries[2], from = entries[0])
        assertEquals(TransitionHow.FADE, chosen.kind(TransitionKind.POSITION).rows.single().changes.single().how, "lit in Q1, so it moves in view")
    }

    @Test
    fun `move in dark after a chosen cue is for that cue's own next`() = testApplication {
        mountTestApp(state)
        seedRig()
        val spot = fixture("spot")
        fun at(name: String, position: String) = SeedCue(name, rows = listOf(Triple(spot, "dimmer", "255"), Triple(spot, "position", position)))
        val (stack, entries) = seedStack(
            SeedCue("Q1", rows = listOf(Triple(spot, "dimmer", "0"))),
            at("Q2", "10,10"),
            SeedCue("Q3", rows = listOf(Triple(spot, "dimmer", "0"))),
            at("Q4", "200,100"),
            dark = true,
        )
        val client = jsonClient()
        fun CueTransitionDto.position() = kind(TransitionKind.POSITION).rows.single().changes.single().how
        assertEquals(TransitionHow.IN_PLACE, client.transition(stack, entries[3]).position())
        assertEquals(TransitionHow.AT_GO, client.transition(stack, entries[3], from = entries[0]).position(), "after Q1 the desk sets the spot for Q2")
    }

    @Test
    fun `a dark head Move in dark has not set lands at the GO, unless the cue keeps it live or moves it lit`() = testApplication {
        mountTestApp(state)
        seedRig()
        val spot = fixture("spot")
        fun at(name: String, level: String, position: String, dark: CueMoveInDarkSettings = CueMoveInDarkSettings.DEFAULT) =
            SeedCue(name, dark = dark, rows = listOf(Triple(spot, "dimmer", level), Triple(spot, "position", position), Triple(spot, "gobo", if (level == "0") "0" else "20")))
        fun cues(last: CueMoveInDarkSettings = CueMoveInDarkSettings.DEFAULT) =
            arrayOf(at("Q1", "0", "10,10"), at("Q2", "255", "50,50"), at("Q3", "0", "10,10"), at("Q4", "255", "200,100", last))
        val client = jsonClient()
        suspend fun HttpClient.position(stack: Int, to: Int, from: Int?) =
            transition(stack, to, from).kind(TransitionKind.POSITION).rows.single().changes.single().let { it.how to it.atMs }
        val landed = TransitionHow.AT_GO to 0L
        val fades = TransitionHow.FADE to null

        val (stack, entries) = seedStack(*cues(), dark = true)
        assertEquals(landed, client.position(stack, entries[3], entries[0]))
        suspend fun HttpClient.gobo() = transition(stack, entries[3], entries[0]).kind(TransitionKind.BEAM).rows.single().changes.single().how
        assertEquals(TransitionHow.AT_GO, client.gobo())
        transaction(state.database) { DaoCueStack[stack].moveInDarkSettings = MoveInDarkSettings.NEW_STACK.copy(families = setOf(AttributeFamily.POSITION)) }
        assertEquals(TransitionHow.STEP, client.gobo(), "only the families the stack moves")
        assertEquals(landed, client.position(stack, entries[1], entries[2]), "from a later cue, on a stack that does not loop")
        assertEquals(fades, client.position(stack, entries[3], entries[1]), "lit in Q2")
        assertEquals(TransitionHow.IN_PLACE to null, client.position(stack, entries[3], null))

        val (still, off) = seedStack(*cues())
        assertEquals(fades, client.position(still, off[3], off[0]), "the stack moves nothing in the dark")
        for (setting in listOf(CueMoveInDarkSettings(CueMoveInDarkMode.OFF), CueMoveInDarkSettings(live = listOf("spot")))) {
            val (own, ids) = seedStack(*cues(setting), dark = true)
            assertEquals(fades, client.position(own, ids[3], ids[0]), "$setting")
        }
        val (early, ids) = seedStack(*cues(CueMoveInDarkSettings(CueMoveInDarkMode.EARLY)))
        assertEquals(landed, client.position(early, ids[3], ids[0]), "the cue moves its heads on a stack that is off")
    }

    @Test
    fun `a follow too quick for the move lands it at the GO`() = testApplication {
        mountTestApp(state)
        seedRig()
        val spot = fixture("spot")
        fun rows(level: String, position: String) = listOf(Triple(spot, "dimmer", level), Triple(spot, "position", position))
        fun cues(followMs: Long) = arrayOf(
            SeedCue("Q1", rows = rows("255", "10,10")),
            SeedCue("Q2", fadeMs = 1_000, followMs = followMs, rows = rows("0", "10,10")),
            SeedCue("Q3", rows = rows("255", "200,100")),
        )
        val client = jsonClient()
        for ((followMs, how) in listOf(3_500L to TransitionHow.AT_GO, 4_000L to TransitionHow.IN_PLACE)) {
            val (stack, entries) = seedStack(*cues(followMs), dark = true)
            assertEquals(how, client.transition(stack, entries[2]).kind(TransitionKind.POSITION).rows.single().changes.single().how, "$followMs ms")
            assertEquals(how == TransitionHow.AT_GO, client.transition(stack, entries[1]).dark.single().tooQuick, "the cue that takes it out says so, at $followMs ms")
        }
    }

    @Test
    fun `a dimmerless head's colour comes up over its lane, and what it carries besides lands at the GO`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "kam-liteobar-252-11ch", "bar", 200)
        val cell = fixture("bar.cell-1")
        fun at(name: String, colour: String, macro: String) = SeedCue(name, rows = listOf(Triple(cell, "rgbColour", colour), Triple(fixture("bar"), "macro", macro)))
        val (stack, entries) = seedStack(at("Q1", "#000000", "81"), at("Q2", "#00ff00", "81"), at("Q3", "#000000", "81"), at("Q4", "#ff0000", "41"), dark = true)
        val client = jsonClient()
        suspend fun hows(from: Int) = client.transition(stack, entries[3], entries[from]).kinds.flatMap { it.rows }.flatMap { it.changes }.associate { it.attribute to it.how }
        assertEquals(mapOf("rgbColour" to TransitionHow.FADE, "macro" to TransitionHow.AT_GO), hows(from = 0))
        assertEquals(mapOf("rgbColour" to TransitionHow.FADE, "macro" to TransitionHow.STEP), hows(from = 1), "its colour lights it in Q2")
    }

    @Test
    fun `a cue's answer holds the laned rows that start from it`() = testApplication {
        mountTestApp(state)
        seedRig()
        fun cue(name: String, level: String, vararg lanes: TransitionLaneDto) = SeedCue(name, lanes = lanes.toList(), rows = listOf(Triple(wash, "dimmer", level)))
        val up = TransitionLaneDto(TransitionKind.UP, timeMs = 9_000)
        val (stack, entries) = seedStack(cue("Q1", "51", up), cue("Q2", "102", up), cue("Q3", "255"), loop = true)
        val client = jsonClient()
        val rows = client.get("/api/rest/projects/$projectId/cue-stacks/$stack").body<CueStackDetails>().cues
        suspend fun answer(index: Int) = client.get("/api/rest/projects/$projectId/cue-stacks/$stack/timeline/cues?ids=${rows[index].id}").body<StackCuesDto>()

        assertEquals(entries[1], rows[1].entryId)
        assertEquals(listOf(rows[0]) to listOf(rows[1]), answer(0).let { it.rows to it.rowsBelow })
        assertTrue(answer(1).rowsBelow.isEmpty(), "Q3 has no lanes")
        assertEquals(listOf(rows[0]), answer(2).rowsBelow, "the first row, where the stack loops")
    }

    @Test
    fun `a group's row has its heads' own times, where another group's lane fills them`() = testApplication {
        mountTestApp(state)
        seedRig()
        LocateTestSupport.seedGroup(state, projectId, "front", "hex-1", "hex-2", "hex-3")
        val front = CueTargetDto("group", "front")
        val (stack, entries) = seedStack(
            SeedCue("Q1"),
            SeedCue(
                "Q2",
                lanes = listOf(TransitionLaneDto(TransitionKind.UP, wash, timeMs = 2_000), TransitionLaneDto(TransitionKind.UP, front, startMs = 1_000)),
                rows = listOf(Triple(wash, "dimmer", "255")),
            ),
        )
        val row = jsonClient().transition(stack, entries[1]).kind(TransitionKind.UP).rows.single { it.target == front }
        assertEquals(1_000L to 2_000L, row.times.startMs to row.times.timeMs)
        assertEquals(TransitionSourceDto(front) to TransitionSourceDto(wash), row.times.startFrom to row.times.timeFrom)
    }

    @Test
    fun `a strobe stands with the lit side, changes half way between two, and blends within a band`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "gear4music-orbit-70-13ch", "orbit", 200)
        val orbit = fixture("orbit")
        val lane = listOf(TransitionKind.UP, TransitionKind.DOWN).map { TransitionLaneDto(it, startMs = 1_000, timeMs = 4_000, settingsAt = SettingsAt.END) }
        fun cue(name: String, dimmer: Int, strobe: Int?) = SeedCue(
            name, lanes = lane, rows = listOfNotNull(Triple(orbit, "dimmer", "$dimmer"), strobe?.let { Triple(orbit, "strobe", "$it") }),
        )
        val client = jsonClient()
        val step = TransitionHow.STEP
        val cases = listOf(
            Triple("up from dark", (0 to 0) to (255 to 60), step to 1_000L),
            Triple("down to dark", (255 to 60) to (0 to 0), step to 5_000L),
            Triple("a side that sets none is at rest", (255 to 60) to (0 to null), step to 5_000L),
            Triple("both lit", (255 to 60) to (200 to 160), step to 3_000L),
            Triple("neither lit", (0 to 60) to (0 to 160), step to 3_000L),
            Triple("one band", (255 to 20) to (200 to 120), TransitionHow.FADE to null),
        )
        val (stack, entries) = seedStack(
            *cases.flatMap { (_, sides, _) -> listOf(sides.first, sides.second) }
                .mapIndexed { i, (dimmer, strobe) -> cue("Q${i + 1}", dimmer, strobe) }.toTypedArray(),
        )
        cases.forEachIndexed { i, (name, _, expected) ->
            val change = client.transition(stack, entries[2 * i + 1]).kinds.flatMap { it.rows }.flatMap { it.changes }.single { it.attribute == "strobe" }
            assertEquals(expected, change.how to change.atMs, name)
        }
    }

    @Test
    fun `a fixture's lane holds its cells that a lane of their own times apart, and a group counts fixtures`() = testApplication {
        mountTestApp(state)
        for (i in 1..2) LocateTestSupport.seedFixture(state, projectId, "slender-beam-bar-quad-12ch", "bar-$i", i * 20)
        LocateTestSupport.seedGroup(state, projectId, "bars", "bar-1", "bar-2")
        val heads = (1..2).flatMap { bar -> (0..3).map { fixture("bar-$bar.head-$it") } }
        fun aimed(name: String, position: String, vararg lanes: TransitionLaneDto) =
            SeedCue(name, lanes = lanes.toList(), rows = heads.map { Triple(it, "position", position) })
        val cell = TransitionLaneDto(TransitionKind.POSITION, heads[0], startMs = 1_000)
        val bar = TransitionLaneDto(TransitionKind.POSITION, fixture("bar-1"), timeMs = 2_000)
        val bars = TransitionLaneDto(TransitionKind.POSITION, CueTargetDto("group", "bars"), curve = EasingCurve.LINEAR)
        val client = jsonClient()

        val (stack, entries) = seedStack(aimed("Q1", "10,10"), aimed("Q2", "200,100", bars, bar, cell), aimed("Q3", "10,10", bars, cell))
        val group = client.transition(stack, entries[1]).kind(TransitionKind.POSITION).rows.single()
        assertEquals(CueTargetDto("group", "bars"), group.target)
        assertEquals(2 to 2, group.heads to group.of)
        val own = group.rows.single { it.target == fixture("bar-1") }
        assertTrue(own.own)
        assertEquals(0L to 2_000L, own.times.startMs to own.times.timeMs)
        assertTrue(own.changes.isNotEmpty())
        val apart = own.rows.single()
        assertEquals(heads[0], apart.target)
        assertEquals(1_000L to 2_000L, apart.times.startMs to apart.times.timeMs)
        val name = state.show.fixtures.untypedFixture("bar-1").fixtureName
        assertEquals(listOf(name, "$name Element 1"), listOf(own.name, apart.name))

        val split = client.transition(stack, entries[2]).kind(TransitionKind.POSITION).rows.single()
        assertEquals(2 to 2, split.heads to split.of)
        assertEquals(listOf(heads[0]), split.rows.map { it.target })
    }

    @Test
    fun `a head set in the dark takes no step of a roll and adds nothing to the length, here and in the stack's list`() = testApplication {
        mountTestApp(state)
        val spots = (1..3).map { i -> fixture("spot-$i").also { LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", it.key, i * 20) } }
        fun rows(levels: List<String>, position: String) =
            spots.zip(levels).flatMap { (spot, level) -> listOf(Triple(spot, "dimmer", level), Triple(spot, "position", position)) }
        val client = jsonClient()
        for ((dark, steps) in listOf(true to listOf(0, 1), false to listOf(0, 1, 2))) {
            val (stack, entries) = seedStack(
                SeedCue("Q1", rows = rows(listOf("255", "255", "0"), "10,10")),
                SeedCue("Q2", rows = rows(listOf("255", "255", "255"), "200,100"), lanes = listOf(TransitionLaneDto(TransitionKind.POSITION, timeMs = 8_000, perHeadMs = 500))),
                dark = dark,
            )
            val read = client.transition(stack, entries[1])
            assertEquals(steps, read.kind(TransitionKind.POSITION).steps, "Move in dark on: $dark")
            val length = 8_000L + 500 * steps.last()
            assertEquals(length, read.lengthMs)
            val listed = client.get("/api/rest/projects/$projectId/cue-stacks/$stack").body<CueStackDetails>().cues[1]
            assertEquals(length, listed.transitionDurationMs)
        }
    }
}
