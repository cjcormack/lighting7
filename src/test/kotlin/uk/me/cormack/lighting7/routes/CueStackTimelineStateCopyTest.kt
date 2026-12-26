package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.DaoCueAdHocFx
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `stateCopy` in `timeline/edit` (timeline-rig plan §3.3, D11–D13): a target's state in one cue made
 * another's with the fewest own rows — each row of the design page's paste table, the group and head
 * cases, the type refusals, its FX and their run keys, a source in another stack, and the batch's
 * all-or-nothing and nothing-to-the-stage rules.
 */
class CueStackTimelineStateCopyTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        LocateTestSupport.seedHex(state, projectId, "hex-3", 25)
        LocateTestSupport.seedHex(state, projectId, "hex-4", 37)
        LocateTestSupport.seedFixture(state, projectId, "led-lightbar-12-pixel-48ch", "bar-1", 49)
        LocateTestSupport.seedGroup(state, projectId, "wash", "hex-1", "hex-2")
        LocateTestSupport.seedGroup(state, projectId, "side", "hex-3", "hex-4")
        LocateTestSupport.seedGroup(state, projectId, "mixed", "hex-1", "bar-1")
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
        setBody(NewCue(name = name, cueStackId = stackId, layers = layers, adHocFx = effects, attributeAssignments = rows))
    }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<CueDetails>().id

    private suspend fun HttpClient.look(name: String, vararg rows: LookRowDto): Int =
        post("$base/looks") {
            contentType(ContentType.Application.Json)
            setBody(CreateLookRequest(name = name, rows = rows.toList()))
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<LookDetails>().id

    private suspend fun HttpClient.palette(name: String, value: String): PaletteDto =
        post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = name, rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", "rgbColour", value))))
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body()

    private fun row(type: String, key: String, attribute: String, value: String) = CueAttributeAssignmentDto(type, key, attribute, value)
    private fun fixture(key: String, attribute: String, value: String) = row("fixture", key, attribute, value)

    private fun wave(type: String, key: String) = CueAdHocFxDto(
        targetType = type, targetKey = key, fxType = "Wave", family = "intensity", attribute = "dimmer",
        cycle = 1.0, blendMode = "OVERRIDE", order = "NORMAL",
    )

    private fun target(key: String, type: String = "fixture") = buildJsonObject { put("type", type); put("key", key) }

    private fun copy(fromCue: Int, from: String, toCue: Int, to: String, type: String = "fixture", families: List<String>? = null) = buildJsonObject {
        put("op", "stateCopy")
        put("from", buildJsonObject { put("cueId", fromCue); put("target", target(from, type)) })
        put("to", buildJsonObject { put("cueId", toCue); put("target", target(to, type)) })
        if (families != null) putJsonArray("families") { families.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
    }

    private suspend fun HttpClient.editRaw(stackId: Int, ops: List<JsonObject>, dryRun: Boolean = false): HttpResponse =
        post("$base/cue-stacks/$stackId/timeline/edit") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("ops", JsonArray(ops))
                put("dryRun", dryRun)
            })
        }

    private suspend fun HttpClient.edit(stackId: Int, vararg ops: JsonObject, dryRun: Boolean = false): TimelineEditResponse {
        val resp = editRaw(stackId, ops.toList(), dryRun)
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private suspend fun HttpClient.details(cueId: Int): CueDetails = get("$base/cues/$cueId").body()

    /** The cue's own rows as `type:key attribute=value`, sorted. */
    private suspend fun HttpClient.rows(cueId: Int): List<String> =
        details(cueId).attributeAssignments.map { "${it.targetType}:${it.targetKey} ${it.attribute}=${it.value}" }.sorted()

    private suspend fun HttpClient.rig(stackId: Int): TimelineRigDto =
        get("$base/cue-stacks/$stackId/timeline/rig").also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()

    private suspend fun HttpClient.columns(stackId: Int, vararg columns: TimelineRigColumnWriteDto) =
        put("$base/cue-stacks/$stackId/timeline/rig-columns") {
            contentType(ContentType.Application.Json)
            setBody(TimelineRigColumnsRequest(columns.toList()))
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }

    private fun TimelineRigDto.cell(cueId: Int, column: String): TimelineRigCellDto? {
        val id = columns.single { it.targetKey == column }.id
        return entries.first { it.cueId == cueId }.cells.singleOrNull { it.columnId == id }
    }

    /** Each family's signature, which two cells share exactly when they land the same. */
    private fun TimelineRigCellDto?.state(): Map<String, String> = this?.families.orEmpty().associate { it.family to it.signature }

    private fun runKeysOf(cueId: Int): Map<String, UUID?> = transaction(state.database) {
        DaoCueAdHocFxEntity.find { DaoCueAdHocFx.cue eq cueId }.associate { "${it.targetType}:${it.targetKey}" to it.runUuid }
    }

    @Test
    fun `a literal is written as an own row, unless the destination already lands it`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", LookRowDto("fixture", "hex-1", "dimmer", "200"), LookRowDto("fixture", "hex-1", "rgbColour", "#00ff00"))
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "dimmer", "200"), fixture("hex-1", "rgbColour", "#ff0000")))
        val q2 = client.cue(act, "Q2")
        val q3 = client.cue(act, "Q3", layers = listOf(CueLayerDto(lookId = warm, sortOrder = 0)))

        val dry = client.edit(act, copy(q1, "hex-1", q2, "hex-1"), dryRun = true)
        assertEquals(2, dry.states.single().written, "the dry run answers what it would write")
        assertTrue(client.rows(q2).isEmpty(), "and writes nothing")

        val answer = client.edit(act, copy(q1, "hex-1", q2, "hex-1"), copy(q1, "hex-1", q3, "hex-1"))
        assertEquals(listOf(0, 1), answer.states.map { it.op })
        assertEquals(listOf("fixture:hex-1 dimmer=200", "fixture:hex-1 rgbColour=#ff0000"), client.rows(q2))
        assertEquals(listOf("fixture:hex-1 rgbColour=#ff0000"), client.rows(q3), "the Look already lands the level")
        assertEquals(1, answer.states[1].written)

        client.columns(act, TimelineRigColumnWriteDto(null, "fixture", "hex-1"))
        val rig = client.rig(act)
        assertEquals(rig.cell(q1, "hex-1").state(), rig.cell(q2, "hex-1").state())
        assertEquals(rig.cell(q1, "hex-1").state(), rig.cell(q3, "hex-1").state())
    }

    @Test
    fun `two cues layering one Look paste to no rows`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", LookRowDto("fixture", "hex-1", "dimmer", "200"), LookRowDto("fixture", "hex-1", "rgbColour", "#00ff00"))
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", layers = listOf(CueLayerDto(lookId = warm, sortOrder = 0)))
        val q2 = client.cue(act, "Q2", layers = listOf(CueLayerDto(lookId = warm, sortOrder = 0)))

        val answer = client.edit(act, copy(q1, "hex-1", q2, "hex-1"))

        assertTrue(answer.changed.isEmpty())
        assertEquals(0, answer.states.single().written)
        assertTrue(client.rows(q2).isEmpty())
    }

    @Test
    fun `a reference stays a reference, and a value from a Look or a group travels as its literal`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val amber = client.palette("Amber", "#ffbf00")
        val warm = client.look("Warm", LookRowDto("fixture", "hex-1", "dimmer", "200"), LookRowDto("fixture", "hex-1", "rgbColour", "#00ff00"))
        val act = client.stack("Act 1")
        val referenced = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "rgbColour", "pal:${amber.uuid}")))
        val looked = client.cue(act, "Q2", layers = listOf(CueLayerDto(lookId = warm, sortOrder = 0)))
        val grouped = client.cue(act, "Q3", rows = listOf(row("group", "wash", "dimmer", "100")))
        val (a, b, c) = listOf(client.cue(act, "Q4"), client.cue(act, "Q5"), client.cue(act, "Q6"))

        client.edit(act, copy(referenced, "hex-1", a, "hex-2"), copy(looked, "hex-1", b, "hex-1"), copy(grouped, "hex-2", c, "hex-2"))

        assertEquals(listOf("fixture:hex-2 rgbColour=pal:${amber.uuid}"), client.rows(a))
        assertEquals(listOf("fixture:hex-1 dimmer=200", "fixture:hex-1 rgbColour=#00ff00"), client.rows(b))
        assertEquals(listOf("fixture:hex-2 dimmer=100"), client.rows(c), "the group's row travels as the head's own")
    }

    @Test
    fun `a family the source sets nothing for loses the destination's own rows, and a Look's still there is named`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val tint = client.look("Tint", LookRowDto("fixture", "hex-1", "rgbColour", "#00ff00"))
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "dimmer", "255")))
        val q2 = client.cue(act, "Q2", rows = listOf(fixture("hex-1", "rgbColour", "#0000ff")), layers = listOf(CueLayerDto(lookId = tint, sortOrder = 0)))

        val copied = client.edit(act, copy(q1, "hex-1", q2, "hex-1")).states.single()

        assertEquals(listOf("fixture:hex-1 dimmer=255"), client.rows(q2))
        assertEquals(1, copied.removed)
        assertEquals(listOf(TimelineStateKeptDto("COLOUR", TimelineRigSourceDto("LOOK", "Tint"))), copied.kept)
    }

    @Test
    fun `the family mask narrows a copy to one family`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "dimmer", "200"), fixture("hex-1", "rgbColour", "#ff0000")))
        val q2 = client.cue(act, "Q2", rows = listOf(fixture("hex-1", "dimmer", "50"), fixture("hex-1", "rgbColour", "#0000ff")))

        client.edit(act, copy(q1, "hex-1", q2, "hex-1", families = listOf("COLOUR")))

        assertEquals(listOf("fixture:hex-1 dimmer=50", "fixture:hex-1 rgbColour=#ff0000"), client.rows(q2))
        val refused = client.editRaw(act, listOf(copy(q1, "hex-1", q2, "hex-1", families = listOf("GLITTER"))))
        assertEquals(HttpStatusCode.BadRequest, refused.status)
    }

    @Test
    fun `a dark head is written dark, dimmer 0 where it has a dimmer and its colour at black where it has none`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val lit = client.look("Lit", LookRowDto("fixture", "hex-1", "dimmer", "200"), LookRowDto("fixture", "bar-1.pixel-1", "rgbColour", "#ff0000"))
        val act = client.stack("Act 1")
        val dark = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "dimmer", "0")))
        val q2 = client.cue(act, "Q2", layers = listOf(CueLayerDto(lookId = lit, sortOrder = 0)))
        val q3 = client.cue(act, "Q3", layers = listOf(CueLayerDto(lookId = lit, sortOrder = 0)))

        client.edit(act, copy(dark, "hex-1", q2, "hex-1"), copy(dark, "bar-1", q2, "bar-1"), copy(dark, "bar-1.pixel-2", q3, "bar-1.pixel-1"))

        assertEquals(listOf("fixture:bar-1.pixel-1 rgbColour=#000000", "fixture:hex-1 dimmer=0"), client.rows(q2))
        assertEquals(listOf("fixture:bar-1.pixel-1 rgbColour=#000000"), client.rows(q3), "a head onto a head of its type")
        client.columns(act, TimelineRigColumnWriteDto(null, "fixture", "hex-1"))
        assertTrue(assertNotNull(client.rig(act).cell(q2, "hex-1")).dark)
    }

    @Test
    fun `a group paste writes one group row where every member takes one value, else member rows`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(row("group", "wash", "dimmer", "100"), fixture("hex-1", "rgbColour", "#ff0000")))
        val q2 = client.cue(act, "Q2", rows = listOf(fixture("hex-4", "dimmer", "30")))

        client.edit(act, copy(q1, "wash", q2, "side", type = "group"))

        assertEquals(listOf("fixture:hex-3 rgbColour=#ff0000", "group:side dimmer=100"), client.rows(q2), "a member's own row is the group's")
        client.columns(act, TimelineRigColumnWriteDto(null, "group", "wash"), TimelineRigColumnWriteDto(null, "group", "side"))
        val rig = client.rig(act)
        assertEquals(rig.cell(q1, "wash").state(), rig.cell(q2, "side").state())
    }

    @Test
    fun `a group row on an attribute only some members have is pasted as one, a reference as each member's own`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot-1", 1)
        LocateTestSupport.seedFixture(state, projectId, "adj-fog-fury-jett-7ch", "jett-1", 40)
        LocateTestSupport.seedGroup(state, projectId, "haze", "spot-1", "jett-1")
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val centre: PaletteDto = client.post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = "Centre", rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", "position", "pos:50,50"))))
        }.body()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(
            row("group", "haze", "position", "100,50"), row("group", "haze", "prism", "0"),
            row("group", "haze", "fog", "90"), row("group", "haze", "dimmer", "200"),
        ))
        val referenced = client.cue(act, "Q2", rows = listOf(row("group", "haze", "position", "pal:${centre.uuid}")))
        val q3 = client.cue(act, "Q3", rows = listOf(fixture("jett-1", "fog", "10")))
        val q4 = client.cue(act, "Q4")

        client.edit(act, copy(q1, "haze", q3, "haze", type = "group"))
        assertEquals(client.rows(q1), client.rows(q3))
        assertEquals(4, client.rows(q3).size)
        val again = client.edit(act, copy(q1, "haze", q3, "haze", type = "group"))
        assertTrue(again.changed.isEmpty(), "a second paste changes nothing")

        client.edit(act, copy(referenced, "haze", q4, "haze", type = "group"))
        assertEquals(listOf("fixture:spot-1 position=pal:${centre.uuid}"), client.rows(q4))
    }

    @Test
    fun `a state pastes onto the same fixture type only, and everything else is refused by name`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        val q1 = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "dimmer", "200")))
        val q2 = client.cue(act, "Q2")
        val elsewhere = client.cue(other, "Q9")

        val refused = client.editRaw(act, listOf(
            copy(q1, "hex-1", q2, "bar-1"),
            copy(q1, "wash", q2, "mixed", type = "group"),
            copy(q1, "bar-1.pixel-1", q2, "hex-1"),
            buildJsonObject {
                put("op", "stateCopy")
                put("from", buildJsonObject { put("cueId", q1); put("target", target("hex-1")) })
                put("to", buildJsonObject { put("cueId", q2); put("target", target("wash", "group")) })
            },
            copy(q1, "hex-9", q2, "hex-1"),
            copy(99999, "hex-1", q2, "hex-1"),
            copy(q1, "hex-1", elsewhere, "hex-1"),
            copy(q1, "hex-1", q2, "hex-2"),
        ))

        assertEquals(HttpStatusCode.BadRequest, refused.status)
        val problems = refused.body<TimelineEditRefusal>().problems
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), problems.map { it.op }, problems.toString())
        assertTrue(problems[0].message.contains("same fixture type"), problems[0].message)
        assertTrue(problems[1].message.contains("same fixture types in the same order"), problems[1].message)
        assertTrue(problems[5].message.contains("has gone"), problems[5].message)
        assertTrue(client.rows(q2).isEmpty(), "the good last op was rolled back with the rest")
    }

    @Test
    fun `FX on exactly the target travel with it, joining the source's run on the same target and taking a fresh key on another`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(wave("fixture", "hex-1"), wave("group", "wash").copy(fxType = "Flicker")))
        val q2 = client.cue(act, "Q2")
        val q3 = client.cue(act, "Q3")

        val answer = client.edit(act, copy(q1, "hex-1", q2, "hex-1"), copy(q1, "hex-1", q3, "hex-2"))

        val key = assertNotNull(runKeysOf(q1)["fixture:hex-1"], "the source keyed, as fxOn keys it")
        assertEquals(mapOf("fixture:hex-1" to key), runKeysOf(q2))
        val other = assertNotNull(runKeysOf(q3)["fixture:hex-2"])
        assertNotEquals(key, other, "another target takes a fresh run key")
        assertEquals(listOf(TimelineStateFxDto("Flicker", "dimmer", "wash")), answer.states[0].notCopied)
        assertEquals(listOf(q2, q1, q3).sorted(), answer.changed.sorted())
    }

    @Test
    fun `an identical paste onto another target changes nothing and keeps the destination's run key`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(wave("fixture", "hex-1")))
        val q2 = client.cue(act, "Q2")
        client.edit(act, copy(q1, "hex-1", q2, "hex-2"))
        val key = assertNotNull(runKeysOf(q2)["fixture:hex-2"])

        val again = client.edit(act, copy(q1, "hex-1", q2, "hex-2"))

        assertEquals(emptyList(), again.changed)
        assertEquals(0, again.states.single().written)
        assertEquals(mapOf("fixture:hex-2" to key), runKeysOf(q2))
    }

    @Test
    fun `a state copies from a cue of another stack, leaving that cue alone`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        val source = client.cue(other, "Q9", rows = listOf(fixture("hex-1", "dimmer", "180")), effects = listOf(wave("fixture", "hex-1")))
        val q1 = client.cue(act, "Q1")

        val answer = client.edit(act, copy(source, "hex-1", q1, "hex-1"))

        assertEquals(listOf(q1), answer.changed)
        assertEquals(listOf("fixture:hex-1 dimmer=180"), client.rows(q1))
        assertNull(runKeysOf(source)["fixture:hex-1"], "the other stack's cue is not written")
        assertNotNull(runKeysOf(q1)["fixture:hex-1"])
    }

    @Test
    fun `each op of a batch copies its source as the batch found it`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "dimmer", "120"), fixture("hex-1", "rgbColour", "#00ff00")))
        val q2 = client.cue(act, "Q2", rows = listOf(fixture("hex-1", "dimmer", "10")))
        val q3 = client.cue(act, "Q3")

        val q2Before = client.rows(q2)

        client.edit(act, copy(q1, "hex-1", q2, "hex-1"), copy(q2, "hex-1", q3, "hex-1"))

        assertEquals(client.rows(q1), client.rows(q2))
        assertEquals(q2Before, client.rows(q3))
    }

    @Test
    fun `a copy into a live cue marks it edited since GO and sends nothing to the stage`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "dimmer", "200")))
        val q2 = client.cue(act, "Q2", rows = listOf(fixture("hex-2", "dimmer", "10")))
        state.show.cueStackManager.activateEntry(state, act, client.details(q2).entries.single().entryId)
        val controller = state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController
        val before = controller.currentValues.toMap()

        val answer = client.edit(act, copy(q1, "hex-1", q2, "hex-1"))

        assertEquals(listOf(q2), answer.edited)
        assertTrue(state.show.cueStackManager.holds.isEdited(q2))
        assertEquals(before, controller.currentValues.toMap(), "no channel moved")
    }
}
