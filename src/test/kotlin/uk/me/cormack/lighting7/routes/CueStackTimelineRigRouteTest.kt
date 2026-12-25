package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.fx.AttributeChannelWriter
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.buildCueApplyDataForCues
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackRigColumn
import uk.me.cormack.lighting7.models.DaoCueStackRigColumns
import uk.me.cormack.lighting7.models.DaoCueStacks
import uk.me.cormack.lighting7.models.DaoFixtureGroup
import uk.me.cormack.lighting7.models.DaoFixtureGroups
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.HideKind
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.models.RigScope
import uk.me.cormack.lighting7.models.rigColumnsOf
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.seedShowOnVenue
import uk.me.cormack.lighting7.venue.ShowHides
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A stack's Timeline rig columns (timeline-rig plan §3.1, §3.2): the stored list and its refusals, the
 * sweeps that take a column with its patch, group or stack, a column on a record the show hides, the
 * History undo of a write, and the read's cells against the cook and the cue preview (P3).
 */
class CueStackTimelineRigRouteTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        LocateTestSupport.seedFixture(state, projectId, "led-lightbar-12-pixel-48ch", "bar-1", 40)
        LocateTestSupport.seedGroup(state, projectId, "wash", "hex-1", "hex-2")
        state.show.fixtures.patchListChanged()
    }

    private suspend fun HttpClient.stack(name: String): Int =
        post("$base/cue-stacks") {
            contentType(ContentType.Application.Json)
            setBody(NewCueStack(name = name))
        }.body<CueStackDetails>().id

    private suspend fun HttpClient.cue(
        stackId: Int,
        name: String,
        rows: List<CueAttributeAssignmentDto> = emptyList(),
        layers: List<CueLayerDto> = emptyList(),
        effects: List<CueAdHocFxDto> = emptyList(),
    ): Int = post("$base/cues") {
        contentType(ContentType.Application.Json)
        setBody(NewCue(name = name, cueStackId = stackId, cueNumber = name.removePrefix("Q"), layers = layers, adHocFx = effects, attributeAssignments = rows))
    }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<CueDetails>().id

    private fun row(type: String, key: String, attribute: String, value: String) = CueAttributeAssignmentDto(type, key, attribute, value)

    private suspend fun HttpClient.putColumns(stackId: Int, vararg columns: TimelineRigColumnWriteDto, project: Int = projectId): HttpResponse =
        put("/api/rest/projects/$project/cue-stacks/$stackId/timeline/rig-columns") {
            contentType(ContentType.Application.Json)
            setBody(TimelineRigColumnsRequest(columns.toList()))
        }

    private suspend fun HttpClient.columns(stackId: Int, project: Int = projectId): TimelineRigColumnsDto =
        get("/api/rest/projects/$project/cue-stacks/$stackId/timeline/rig-columns")
            .also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()

    private suspend fun HttpClient.rig(stackId: Int): TimelineRigDto =
        get("$base/cue-stacks/$stackId/timeline/rig").also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()

    private fun fixture(key: String, showHeads: Boolean = false, id: String? = null) = TimelineRigColumnWriteDto(id, "fixture", key, showHeads)
    private fun group(name: String, id: String? = null) = TimelineRigColumnWriteDto(id, "group", name)

    private fun TimelineRigDto.cell(cueId: Int, column: String): TimelineRigCellDto {
        val id = columns.single { it.targetKey == column }.id
        return entries.first { it.cueId == cueId }.cells.single { it.columnId == id }
    }

    private fun TimelineRigCellDto.family(name: String) = families.single { it.family == name }

    @Test
    fun `the columns are stored in order, a new one's id is minted, and a bad list is refused whole`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")

        val written = client.putColumns(act, fixture("hex-1"), group("wash")).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
            .body<TimelineRigColumnsDto>()
        assertEquals(listOf("fixture" to "hex-1", "group" to "wash"), written.columns.map { it.targetType to it.targetKey })
        val hexId = written.columns[0].id

        val again = client.putColumns(act, fixture("bar-1", showHeads = true), fixture("hex-1", id = hexId)).body<TimelineRigColumnsDto>()
        assertEquals(listOf("bar-1", "hex-1"), again.columns.map { it.targetKey })
        assertEquals(hexId, again.columns[1].id, "a stored column keeps its id")
        assertEquals(listOf(true, false), again.columns.map { it.showHeads })

        val refused = client.putColumns(
            act,
            fixture("nope"),
            fixture("hex-2"),
            fixture("hex-2"),
            TimelineRigColumnWriteDto(null, "cell", "x"),
        )
        assertEquals(HttpStatusCode.BadRequest, refused.status)
        val refusal = refused.body<TimelineRigRefusal>()
        assertEquals(CODE_TIMELINE_RIG_INVALID, refusal.code)
        assertEquals(3, refusal.problems.size, refusal.problems.toString())
        assertEquals(listOf("bar-1", "hex-1"), client.columns(act).columns.map { it.targetKey }, "nothing written")
    }

    @Test
    fun `a column goes with its patch, its group and its stack`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        client.putColumns(act, fixture("hex-2"), group("wash"), fixture("hex-1")).also { assertEquals(HttpStatusCode.OK, it.status) }
        client.putColumns(other, fixture("hex-1")).also { assertEquals(HttpStatusCode.OK, it.status) }
        val (hex2, wash) = transaction(state.database) {
            DaoFixturePatch.find { DaoFixturePatches.key eq "hex-2" }.single().id.value to
                DaoFixtureGroup.find { DaoFixtureGroups.name eq "wash" }.single().id.value
        }

        assertEquals(HttpStatusCode.NoContent, client.delete("$base/patch-groups/$wash").status)
        assertEquals(HttpStatusCode.NoContent, client.delete("$base/patches/$hex2").status)
        assertEquals(listOf("hex-1"), client.columns(act).columns.map { it.targetKey })

        assertEquals(HttpStatusCode.OK, client.delete("$base/cue-stacks/$act").status)
        val left = transaction(state.database) { DaoCueStackRigColumns.selectAll().map { it[DaoCueStackRigColumns.stack].value } }
        assertEquals(listOf(other), left)
    }

    @Test
    fun `a write is one History entry, and its undo puts the column back with its id`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        // Untracked, so the PUT below is the History's only entry rather than one merged into these.
        val act = transaction(state.database) {
            val stack = DaoCueStack.new { project = DaoProject[projectId]; name = "Act 1" }
            DaoCueStackRigColumn.new { this.stack = stack; patch = DaoFixturePatch.find { DaoFixturePatches.key eq "hex-1" }.single(); sortOrder = 0 }
            DaoCueStackRigColumn.new { this.stack = stack; group = DaoFixtureGroup.find { DaoFixtureGroups.name eq "wash" }.single(); sortOrder = 1 }
            stack.id.value
        }
        val first = client.columns(act)
        assertEquals(listOf("hex-1", "wash"), first.columns.map { it.targetKey })

        client.putColumns(act, group("wash", id = first.columns[1].id)).also { assertEquals(HttpStatusCode.OK, it.status) }
        assertEquals(listOf("wash"), client.columns(act).columns.map { it.targetKey })

        val undone = client.post("$base/history/undo") { contentType(ContentType.Application.Json); setBody("""{"confirm":true}""") }
        assertEquals(HttpStatusCode.OK, undone.status, undone.bodyAsText())
        assertEquals(first.columns, client.columns(act).columns, "both back, in order, ids kept")
    }

    @Test
    fun `each cue's cell is its state on the target, its source named, joined to an equal neighbour`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val amber = client.post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = "Amber", rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", "rgbColour", "#ffbf00"))))
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<PaletteDto>()
        val warm = client.post("$base/looks") {
            contentType(ContentType.Application.Json)
            setBody(CreateLookRequest(name = "Warm", rows = listOf(LookRowDto("fixture", "hex-1", "dimmer", "200"), LookRowDto("fixture", "hex-1", "rgbColour", "#00ff00"))))
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<LookDetails>().id
        val wave = CueAdHocFxDto(
            targetType = "group", targetKey = "wash", fxType = "Wave", family = "intensity", attribute = "dimmer",
            cycle = 1.0, blendMode = "OVERRIDE", order = "NORMAL",
        )

        val act = client.stack("Act 1")
        // A group row under a fixture row, and an FX over the group.
        val q1 = client.cue(act, "Q1", rows = listOf(row("group", "wash", "dimmer", "100"), row("fixture", "hex-1", "dimmer", "200")), effects = listOf(wave))
        val q2 = client.cue(act, "Q2", layers = listOf(CueLayerDto(lookId = warm, sortOrder = 0)))
        // A `pal:` row on a group one member of which sets its own colour, and a head on a bar.
        val q3 = client.cue(
            act, "Q3",
            rows = listOf(
                row("group", "wash", "rgbColour", "pal:${amber.uuid}"),
                row("fixture", "hex-1", "rgbColour", "#0000ff"),
                row("fixture", "hex-2", "dimmer", "0"),
                row("fixture", "bar-1.pixel-1", "rgbColour", "#ff0000"),
            ),
        )
        val q4 = client.cue(act, "Q4", rows = listOf(row("group", "wash", "dimmer", "100"), row("fixture", "hex-1", "dimmer", "200")))
        client.putColumns(act, fixture("hex-1"), fixture("hex-2"), group("wash"), fixture("bar-1", showHeads = true))
            .also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }

        val rig = client.rig(act)
        assertTrue(rig.rigLoaded)
        assertEquals(listOf("hex-1", "hex-2", "wash", "bar-1"), rig.columns.map { it.targetKey })
        assertEquals(listOf("hex-1", "hex-2"), rig.columns[2].heads.map { it.key }, "a group's members, in order")
        assertEquals("hex", rig.columns[0].typeKey)
        val bar = rig.columns[3]
        assertEquals(12, bar.heads.size, "a multi-head fixture's cells")
        assertTrue(bar.heads.all { it.key.startsWith("bar-1.") })

        // Q1: hex-1's own row beats the group's; hex-2 has the group's; the group is its own and mixed.
        val hex1 = rig.cell(q1, "hex-1").family("INTENSITY")
        assertEquals(200, hex1.level)
        assertEquals("OWN", hex1.source.kind)
        assertTrue(rig.cell(q1, "hex-1").own)
        val reached = rig.cell(q1, "hex-1").fx.single()
        assertEquals(Triple("Wave", "dimmer", false), Triple(reached.fxType, reached.attribute, reached.exact))
        val hex2 = rig.cell(q1, "hex-2")
        assertEquals(100, hex2.family("INTENSITY").level)
        assertEquals(TimelineRigSourceDto("GROUP", "wash"), hex2.family("INTENSITY").source)
        assertFalse(hex2.own, "an outlined cell: its state is its group's")
        val wash = rig.cell(q1, "wash")
        assertTrue(wash.own)
        assertFalse(wash.uniform)
        assertEquals(100 to 200, wash.family("INTENSITY").level to wash.family("INTENSITY").levelMax)
        assertTrue(wash.fx.single().exact, "the FX is on exactly the group")

        // Q2: the Look's.
        val looked = rig.cell(q2, "hex-1")
        assertFalse(looked.own)
        assertEquals(TimelineRigSourceDto("LOOK", "Warm"), looked.family("COLOUR").source)
        assertEquals(listOf("#00ff00"), looked.family("COLOUR").colours)
        assertEquals(200, looked.family("INTENSITY").level)

        // Q3: the reference reaches hex-2 through its group; hex-1's own colour wins; hex-2 is dark.
        val referenced = rig.cell(q3, "hex-2")
        assertEquals("Amber", referenced.family("COLOUR").reference)
        assertEquals(listOf("#ffbf00"), referenced.family("COLOUR").colours)
        assertTrue(referenced.dark)
        val mixed = rig.cell(q3, "wash").family("COLOUR")
        assertFalse(mixed.uniform)
        assertEquals(listOf("#0000ff", "#ffbf00"), mixed.colours)
        val heads = rig.cell(q3, "bar-1")
        assertEquals(12, heads.heads.size)
        assertEquals("#ff0000", heads.heads.single { it.key == "bar-1.pixel-1" }.colour)
        assertTrue(heads.own)
        assertFalse(heads.uniform)

        // Q4 lands what Q1 does, but for the FX: equal Intensity, unequal cells.
        assertEquals(rig.cell(q1, "hex-2").family("INTENSITY").signature, rig.cell(q4, "hex-2").family("INTENSITY").signature)
        assertTrue(rig.cell(q1, "hex-2").signature != rig.cell(q4, "hex-2").signature)
        assertTrue(rig.cell(q1, "hex-2").signature != rig.cell(q3, "hex-2").signature)

        // Off the current project: the columns, and no cells.
        val off = transaction(state.database) { stackRigRead(state, DaoCueStack[act], RigScope.of(projectId), show = null) }
        assertFalse(off.rigLoaded)
        assertEquals(listOf("hex-1", "hex-2", "wash", "bar-1"), off.columns.map { it.targetKey })
        assertEquals(listOf("bar-1"), off.columns[3].heads.map { it.key }, "no cells to read off a rig that is not running")
        assertTrue(off.entries.all { it.cells.isEmpty() })
    }

    @Test
    fun `a fog machine's column reads its fog down the stack, and other controls by name`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "adj-fog-fury-jett-7ch", "jett-1", 1)
        LocateTestSupport.seedFixture(state, projectId, "adj-fog-fury-jett-7ch", "jett-2", 11)
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot-1", 21)
        LocateTestSupport.seedGroup(state, projectId, "jetts", "jett-1", "jett-2")
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(row("group", "jetts", "fog", "255"), row("fixture", "jett-1", "dimmer", "0")))
        val q2 = client.cue(act, "Q2", rows = listOf(row("group", "jetts", "fog", "0"), row("fixture", "jett-2", "fog", "51")))
        val q3 = client.cue(act, "Q3", rows = listOf(row("fixture", "spot-1", "panTiltMacro", "241"), row("fixture", "spot-1", "goboRotation", "0")))
        val q4 = client.cue(act, "Q4", rows = listOf(row("fixture", "spot-1", "panTiltMacro", "100")))
        val q5 = client.cue(act, "Q5", rows = listOf(row("fixture", "spot-1", "panTiltMacro", "250")))
        client.putColumns(act, fixture("jett-1"), group("jetts"), fixture("spot-1")).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }

        val rig = client.rig(act)
        val on = rig.cell(q1, "jett-1").family("BEAM")
        assertEquals(listOf(TimelineRigControlDto("fog", "Fog", "100%")), on.controls)
        assertEquals("Fog 100%", on.label)
        assertTrue(rig.cell(q1, "jett-1").dark, "its LEDs are out, and its fog still named")
        assertEquals("Fog 0%", rig.cell(q2, "jett-1").family("BEAM").label, "the cue that stops it")
        assertEquals("Fog 0–20%", rig.cell(q2, "jetts").family("BEAM").label, "a range where the heads differ")

        val spot = rig.cell(q3, "spot-1").family("BEAM")
        assertEquals(TimelineRigControlDto("panTiltMacro", "Pan/tilt macro", "Sound Active"), spot.controls.single())
        assertEquals("Pan/tilt macro Sound Active, Gobo rotation", spot.label, "a step by its option, then the rest by name")
        assertEquals("Pan Tilt Macro 2", rig.cell(q4, "spot-1").family("BEAM").controls.single().value, "a level inside a band is that band's option")
        assertEquals("Sound Active", rig.cell(q5, "spot-1").family("BEAM").controls.single().value, "and so is one inside the last band")
    }

    @Test
    fun `one FX at two speeds in consecutive cues is a change`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        fun wave(cycle: Double) = CueAdHocFxDto(
            targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity", attribute = "dimmer",
            cycle = cycle, blendMode = "OVERRIDE", order = "NORMAL",
        )
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(wave(1.0)))
        val q2 = client.cue(act, "Q2", effects = listOf(wave(2.0)))
        val q3 = client.cue(act, "Q3", effects = listOf(wave(2.0)))
        client.putColumns(act, fixture("hex-1")).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }

        val rig = client.rig(act)
        assertEquals(listOf(1.0, 2.0), listOf(q1, q2).map { rig.cell(it, "hex-1").fx.single().settings.cycle })
        assertTrue(rig.cell(q1, "hex-1").signature != rig.cell(q2, "hex-1").signature, "a speed change is a change")
        assertEquals(rig.cell(q2, "hex-1").signature, rig.cell(q3, "hex-1").signature, "the same settings join")
    }

    @Test
    fun `the read's values are the cue preview's channels for a cue composed alone`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.post("$base/looks") {
            contentType(ContentType.Application.Json)
            setBody(CreateLookRequest(name = "Warm", rows = listOf(LookRowDto("fixture", "hex-2", "dimmer", "180"), LookRowDto("fixture", "hex-2", "rgbColour", "#ff8000"))))
        }.body<LookDetails>().id
        val act = client.stack("Act 1")
        val cues = listOf(
            client.cue(act, "Q1", rows = listOf(row("group", "wash", "dimmer", "100"), row("fixture", "hex-1", "dimmer", "200"))),
            client.cue(act, "Q2", rows = listOf(row("fixture", "bar-1.pixel-3", "rgbColour", "#00ff00")), layers = listOf(CueLayerDto(lookId = warm, sortOrder = 0))),
        )
        val fixtures = state.show.fixtures
        for (cueId in cues) {
            val data = transaction(state.database) { buildCueApplyDataForCues(setOf(cueId)).getValue(cueId) }
            val cook = rigCueCook(state, cueId, data)
            val channels = sortedMapOf<Pair<Int, Int>, Int>(compareBy({ it.first }, { it.second }))
            for ((key, value) in CueAssignmentResolver().resolve(cook.rows.values.flatten())) {
                val target = fixtures.untypedGroupableFixture(key.targetKey)
                for (write in AttributeChannelWriter.resolve(target, key.attribute, value)) {
                    channels[write.universe.universe to write.channel] = write.value.toInt()
                }
            }
            val preview = previewLooseCue(state, cueId).channels.associate { (it.universe to it.channel) to it.value.toInt() }
            assertEquals(preview, channels.toMap(), "cue $cueId")
        }
        client.putColumns(act, fixture("hex-1"))
        assertEquals(200, client.rig(act).cell(cues[0], "hex-1").family("INTENSITY").level, "the dimmer channel the preview sends")
    }

    @Test
    fun `a column on a venue record stays through a hide, an Update and a Detach`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val f = seedShowOnVenue(state)
        val stackId = transaction(state.database) {
            DaoCueStack.find { (DaoCueStacks.project eq f.showId) and (DaoCueStacks.name eq "show-1") }.single().id.value
        }
        val stored = client.columns(stackId, f.showId)
        assertEquals(listOf("front-wash", "bar-1"), stored.columns.map { it.targetKey })

        // The column never stops the show hiding the group; a busk tile still would, so it goes first.
        transaction(state.database) {
            val show = DaoProject[f.showId]
            val group = RigScope.of(show).groups(DaoFixtureGroups.name eq "front-wash").single()
            deleteBuskRigTilesReferencing(groupId = group.id.value)
            assertTrue(ShowHides.setHiddenByUuid(show, HideKind.GROUP, group.uuid, hidden = true))
        }
        val hidden = client.columns(stackId, f.showId)
        assertEquals(listOf(true, false), hidden.columns.map { it.hidden })
        val kept = client.putColumns(stackId, group("front-wash", id = hidden.columns[0].id), fixture("bar-1", id = hidden.columns[1].id, showHeads = true), project = f.showId)
        assertEquals(HttpStatusCode.OK, kept.status, kept.bodyAsText())
        val fresh = client.putColumns(stackId, group("front-wash"), project = f.showId)
        assertEquals(HttpStatusCode.BadRequest, fresh.status, "a new column on a hidden record is a target this rig lacks")

        runBlocking { state.venueUpdate.update(f.showId, null, emptyList(), dryRun = false) }
        val updated = client.columns(stackId, f.showId)
        assertEquals(stored.columns.map { it.id }, updated.columns.map { it.id }, "the same columns, on the new version's rows")
        val snapshot = transaction(state.database) { RigScope.of(f.showId).venue!!.snapshotId.value }
        transaction(state.database) {
            val bar = rigColumnsOf(DaoCueStack[stackId].id).single { it.patchRow != null }.patchRow!!
            assertEquals(snapshot, bar.project.id.value)
        }

        runBlocking { state.venueDetach.detach(f.showId, dryRun = false) }
        val detached = client.columns(stackId, f.showId)
        assertEquals(listOf("bar-1"), detached.columns.map { it.targetKey }, "the hidden group's column goes with the rest of its links")
        transaction(state.database) {
            val column = DaoCueStackRigColumn.find { DaoCueStackRigColumns.stack eq stackId }.single()
            assertEquals(f.showId, assertNotNull(column.patchRow).project.id.value)
            assertTrue(column.showHeads)
        }
    }
}
