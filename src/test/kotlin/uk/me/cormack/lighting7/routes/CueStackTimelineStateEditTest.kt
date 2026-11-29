package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.PaletteFxDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * `timeline/edit`'s state edits and its copy and paste: `stateSet` and `stateClear` (§3.4); `fxOn`
 * onto another target or a fresh run, a layer's or an effect's source anywhere in the project,
 * *Paste settings* through `layerSettings`, a scenery change copied by reference, a block pasted
 * over its own sources, and a cut as one batch that turns its source off (§3.5); and the rig popover's
 * press and FX pick as `layerPress` and a fresh `fxOn`.
 */
class CueStackTimelineStateEditTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        LocateTestSupport.seedFixture(state, projectId, "led-lightbar-12-pixel-48ch", "bar-1", 49)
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
        setBody(NewCue(name = name, cueStackId = stackId, layers = layers, adHocFx = effects, attributeAssignments = rows))
    }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<CueDetails>().id

    private suspend fun HttpClient.palette(name: String, value: String = "#ffbf00"): PaletteDto =
        post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = name, rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", "rgbColour", value))))
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body()

    private suspend fun HttpClient.effectPalette(name: String, fxType: String = "ColourCycle"): Int =
        post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(
                PaletteInput(
                    name = name,
                    fx = PaletteFxDto(fxType = fxType, family = "colour", attribute = "rgbColour", cycle = 0.5, blendMode = "OVERRIDE", order = "NORMAL"),
                ),
            )
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<PaletteDto>().id

    private suspend fun HttpClient.element(name: String, kind: String = "DRAPE"): String =
        post("$base/stage-elements") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("name", name); put("kind", kind); put("layer", "VENUE")
                put("widthM", 8.0); put("depthM", 0.1); put("heightM", 5.0)
                if (kind == "DRAPE") putJsonObject("params") { put("role", "TABS"); put("operation", "DRAW"); putJsonObject("states") { put("open", 1.0) } }
            })
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<StageElementDto>().uuid

    private suspend fun HttpClient.editRaw(stackId: Int, ops: List<JsonObject>): HttpResponse =
        post("$base/cue-stacks/$stackId/timeline/edit") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("ops", JsonArray(ops)) })
        }

    private suspend fun HttpClient.edit(stackId: Int, vararg ops: JsonObject): TimelineEditResponse {
        val resp = editRaw(stackId, ops.toList())
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private suspend fun HttpClient.refused(stackId: Int, vararg ops: JsonObject): List<TimelineEditProblem> {
        val resp = editRaw(stackId, ops.toList())
        assertEquals(HttpStatusCode.BadRequest, resp.status, resp.bodyAsText())
        return resp.body<TimelineEditRefusal>().problems
    }

    private suspend fun HttpClient.details(cueId: Int): CueDetails = get("$base/cues/$cueId").body()

    private suspend fun HttpClient.rows(cueId: Int): List<String> =
        details(cueId).attributeAssignments.map { "${it.targetType}:${it.targetKey} ${it.attribute}=${it.value}" }.sorted()

    private fun fixture(key: String, attribute: String, value: String) = CueAttributeAssignmentDto("fixture", key, attribute, value)
    private fun group(key: String, attribute: String, value: String) = CueAttributeAssignmentDto("group", key, attribute, value)
    private fun target(key: String, type: String = "fixture") = buildJsonObject { put("type", type); put("key", key) }

    private fun set(cueId: Int, key: String, attribute: String, value: String?, type: String = "fixture") = buildJsonObject {
        put("op", "stateSet"); put("cueId", cueId); put("target", target(key, type)); put("attribute", attribute)
        put("value", value?.let(::JsonPrimitive) ?: JsonNull)
    }

    private fun clear(cueId: Int, key: String, type: String = "fixture", families: List<String>? = null) = buildJsonObject {
        put("op", "stateClear"); put("cueId", cueId); put("target", target(key, type))
        if (families != null) putJsonArray("families") { families.forEach { add(JsonPrimitive(it)) } }
    }

    private fun wave(key: String, type: String = "fixture", attribute: String = "dimmer") = CueAdHocFxDto(
        targetType = type, targetKey = key, fxType = "Wave", family = "intensity", attribute = attribute,
        cycle = 1.0, blendMode = "OVERRIDE", order = "NORMAL",
    )

    private fun fxOn(cueId: Int, from: String, target: JsonObject? = null, newRun: Boolean = false) = buildJsonObject {
        put("op", "fxOn"); put("cueId", cueId); put("fromFxUuid", from)
        if (target != null) put("target", target)
        if (newRun) put("newRun", true)
    }

    private fun source(kind: String, id: Int) = buildJsonObject { put("kind", kind); put("id", id) }

    // ─── stateSet and stateClear (§3.4) ─────────────────────────────────────────────────────────────

    @Test
    fun `a set over a group row writes the one fixture's own row, which beats the group's`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(group("wash", "dimmer", "100")))

        client.edit(act, set(q1, "hex-1", "dimmer", "200"))

        assertEquals(listOf("fixture:hex-1 dimmer=200", "group:wash dimmer=100"), client.rows(q1))
        val cooked = client.get("$base/cues/$q1/cooked").body<CueCookedResponse>().rows
        assertEquals("200", cooked.single { it.targetKey == "hex-1" && it.attribute == "dimmer" }.value)
        assertEquals("100", cooked.single { it.targetKey == "hex-2" && it.attribute == "dimmer" }.value)

        client.edit(act, set(q1, "hex-1", "dimmer", "90"))
        assertEquals(listOf("fixture:hex-1 dimmer=90", "group:wash dimmer=100"), client.rows(q1), "a set replaces the row in place")
        client.edit(act, set(q1, "hex-1", "dimmer", null))
        assertEquals(listOf("group:wash dimmer=100"), client.rows(q1), "a null value takes the row away")
    }

    @Test
    fun `a set names what it refuses — an attribute the target lacks, a bad reference, a target the rig has not`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")

        val problems = client.refused(
            act,
            set(q1, "hex-1", "gobo", "10"),
            set(q1, "hex-1", "rgbColour", "pal:00000000-0000-0000-0000-000000000000"),
            set(q1, "hex-9", "dimmer", "10"),
            set(q1, "hex-1", "dimmer", " "),
        )

        assertEquals(listOf(0, 1, 2, 3), problems.map { it.op }, problems.toString())
        assertTrue(problems[0].message.contains("no 'gobo'"), problems[0].message)
        assertTrue(problems[2].message.contains("no fixture 'hex-9'"), problems[2].message)
        assertTrue(client.rows(q1).isEmpty())
    }

    @Test
    fun `a position is refused on a head with no pan or tilt, as a set and as an effect`() = testApplication {
        mountTestApp(state)
        seedRig()
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot-1", 101)
        val client = jsonClient()
        val act = client.stack("Act 1")
        val circle = CueAdHocFxDto(
            targetType = "fixture", targetKey = "spot-1", fxType = "Path", family = "position", attribute = "position",
            cycle = 8.0, blendMode = "OVERRIDE", order = "NORMAL",
        )
        val q1 = client.cue(act, "Q1", effects = listOf(circle))
        val q2 = client.cue(act, "Q2")
        val from = client.details(q1).adHocFx.single().uuid!!

        val problems = client.refused(act, set(q2, "hex-1", "position", "128,128"), fxOn(q2, from, target("wash", "group")))

        assertEquals(listOf(0, 1), problems.map { it.op }, problems.toString())
        assertTrue(problems[0].message.contains("no 'position'"), problems[0].message)
        assertTrue(problems[1].message.contains("no 'position'"), problems[1].message)
        client.edit(act, set(q2, "spot-1", "position", "128,128"))
        assertEquals(listOf("fixture:spot-1 position=128,128"), client.rows(q2))
    }

    @Test
    fun `a set keeps a palette reference a reference`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val amber = client.palette("Amber")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")

        client.edit(act, set(q1, "wash", "rgbColour", "pal:${amber.uuid}", type = "group"))

        assertEquals(listOf("group:wash rgbColour=pal:${amber.uuid}"), client.rows(q1))
    }

    @Test
    fun `a cleared cell lands its group's value again, and a family mask clears that family alone`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(
            act, "Q1",
            rows = listOf(group("wash", "dimmer", "100"), fixture("hex-1", "dimmer", "200"), fixture("hex-1", "rgbColour", "#ff0000"), fixture("bar-1.pixel-1", "rgbColour", "#00ff00")),
        )

        client.edit(act, clear(q1, "hex-1", families = listOf("INTENSITY")))
        assertEquals(
            listOf("fixture:bar-1.pixel-1 rgbColour=#00ff00", "fixture:hex-1 rgbColour=#ff0000", "group:wash dimmer=100"),
            client.rows(q1),
        )
        val cooked = client.get("$base/cues/$q1/cooked").body<CueCookedResponse>().rows
        assertEquals("100", cooked.single { it.targetKey == "hex-1" && it.attribute == "dimmer" }.value, "the group's value lands again")

        client.edit(act, clear(q1, "hex-1"), clear(q1, "bar-1"))
        assertEquals(listOf("group:wash dimmer=100"), client.rows(q1), "a fixture's own rows are its cells' too")
        val nothing = client.edit(act, clear(q1, "hex-1"))
        assertTrue(nothing.changed.isEmpty())
    }

    @Test
    fun `a set into a live cue marks it edited since GO and sends nothing to the stage`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(fixture("hex-2", "dimmer", "10")))
        state.show.cueStackManager.activateEntry(state, act, client.details(q1).entries.single().entryId)
        val controller = state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController
        val before = controller.currentValues.toMap()

        val answer = client.edit(act, set(q1, "hex-1", "dimmer", "255"))

        assertEquals(listOf(q1), answer.edited)
        assertTrue(state.show.cueStackManager.holds.isEdited(q1))
        assertEquals(before, controller.currentValues.toMap(), "no channel moved")
        assertEquals(q1, answer.before.single().cueId, "the Timeline's Undo has the cue as it was")
    }

    // ─── Copy and paste for the other kinds (§3.5) ─────────────────────────────────────────────────

    @Test
    fun `an FX pasted onto another target takes a fresh run key, and is refused where the target lacks the attribute`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(wave("hex-1")))
        val q2 = client.cue(act, "Q2")
        val from = client.details(q1).adHocFx.single().uuid!!

        client.edit(act, fxOn(q2, from, target("hex-2")))

        val copy = client.details(q2).adHocFx.single()
        assertEquals("hex-2", copy.targetKey)
        assertNotNull(copy.runUuid)
        assertEquals(null, client.details(q1).adHocFx.single().runUuid, "the source is not keyed for a copy elsewhere")

        val problems = client.refused(act, fxOn(q2, from, target("bar-1.pixel-1")))
        assertTrue(problems.single().message.contains("no 'dimmer'"), problems.toString())
    }

    @Test
    fun `newRun pastes an FX on its own target with a fresh key, and a source in another stack joins its key`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        val q1 = client.cue(act, "Q1", effects = listOf(wave("hex-1")))
        val q2 = client.cue(act, "Q2")
        val q3 = client.cue(act, "Q3")
        val far = client.cue(other, "Q9", effects = listOf(wave("hex-2")))
        val near = client.details(q1).adHocFx.single().uuid!!
        val elsewhere = client.details(far).adHocFx.single().uuid!!

        client.edit(act, fxOn(q3, near, newRun = true), fxOn(q2, elsewhere))

        assertEquals(null, client.details(q1).adHocFx.single().runUuid, "a fresh run leaves the source alone")
        assertNotNull(client.details(q3).adHocFx.single().runUuid)
        val copied = client.details(q2).adHocFx.single()
        assertEquals("hex-2", copied.targetKey)
        assertNotNull(copied.runUuid, "a keyless source outside the stack gives the copy a fresh key")
        assertEquals(null, client.details(far).adHocFx.single().runUuid, "and is not written")
    }

    @Test
    fun `a layer lends its settings from another stack, onto its own record or another's`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val glow = client.effectPalette("Glow")
        val cycle = client.effectPalette("Cycle", fxType = "RainbowCycle")
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        val far = client.cue(
            other, "Q9",
            layers = listOf(CueLayerDto(paletteId = glow, targets = listOf(CueTargetDto("fixture", "hex-1")), amount = 0.4, stomp = true, sortOrder = 0)),
        )
        val from = client.details(far).layers.single().id!!
        val q1 = client.cue(act, "Q1")
        val q2 = client.cue(act, "Q2", layers = listOf(CueLayerDto(paletteId = cycle, targets = listOf(CueTargetDto("fixture", "hex-1")), sortOrder = 0)))

        client.edit(
            act,
            buildJsonObject {
                put("op", "layerOn"); put("cueId", q1); put("source", source("PALETTE", glow)); put("target", target("hex-1")); put("settingsFrom", from)
            },
            buildJsonObject {
                put("op", "layerSettings"); put("cueId", q2)
                put("cell", buildJsonObject { put("source", source("PALETTE", cycle)); put("target", target("hex-1")) })
                put("settingsFrom", from)
            },
        )

        val on = client.details(q1).layers.single()
        assertEquals(0.4, on.amount)
        assertTrue(on.stomp)
        val pasted = client.details(q2).layers.single()
        assertEquals("Cycle", pasted.source?.name)
        assertEquals(0.4, pasted.amount)
        assertTrue(pasted.stomp)

        val problems = client.refused(
            act,
            buildJsonObject { put("op", "layerSettings"); put("cueId", q1); put("settingsFrom", from) },
            buildJsonObject {
                put("op", "layerSettings"); put("cueId", q1); put("settingsFrom", from)
                put("cell", buildJsonObject { put("source", source("PALETTE", cycle)); put("target", target("hex-1")) })
            },
        )
        assertEquals(listOf(0, 1), problems.map { it.op })
        assertTrue(problems[1].message.contains("no Cycle layer"), problems[1].message)
    }

    @Test
    fun `a paste onto a cell its own column already fills takes the source's settings in place`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val glow = client.effectPalette("Glow")
        val act = client.stack("Act 1")
        val hex1 = listOf(CueTargetDto("fixture", "hex-1"))
        val q1 = client.cue(
            act, "Q1",
            layers = listOf(CueLayerDto(paletteId = glow, targets = hex1, amount = 0.5, sortOrder = 0)),
            effects = listOf(wave("hex-1").copy(cycle = 2.0)),
        )
        val q2 = client.cue(
            act, "Q2",
            layers = listOf(CueLayerDto(paletteId = glow, targets = hex1, sortOrder = 0)),
            effects = listOf(wave("hex-1"), wave("hex-2")),
        )
        val before = client.details(q2).adHocFx

        client.edit(
            act,
            buildJsonObject {
                put("op", "layerSettings"); put("cueId", q2)
                put("cell", buildJsonObject { put("source", source("PALETTE", glow)); put("target", target("hex-1")) })
                put("settingsFrom", client.details(q1).layers.single().id!!)
            },
            fxOn(q2, client.details(q1).adHocFx.single().uuid!!),
        )

        assertEquals(0.5, client.details(q2).layers.single().amount)
        val after = client.details(q2).adHocFx
        assertEquals(before.map { it.uuid }, after.map { it.uuid }, "the row keeps its uuid and its place")
        assertEquals(2.0, after[0].cycle)
        assertEquals(before[0].runUuid, after[0].runUuid)
        assertEquals(before[1], after[1])
        assertEquals(emptyList(), client.edit(act, fxOn(q2, client.details(q1).adHocFx.single().uuid!!)).changed, "the same settings write nothing")
    }

    @Test
    fun `a scenery change pastes by reference onto an element of its kind, and is refused onto another kind`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val tabs = client.element("Tabs")
        val legs = client.element("Legs")
        val box = client.element("Box", kind = "FLAT")
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        val far = client.cue(other, "Q9")
        client.edit(other, buildJsonObject {
            put("op", "scenerySet"); put("cueId", far); put("elementUuid", tabs); putJsonObject("state") { put("open", 0.25) }; put("transitionMs", 3000)
        })
        val q1 = client.cue(act, "Q1")

        client.edit(act, buildJsonObject {
            put("op", "scenerySet"); put("cueId", q1); put("elementUuid", legs)
            putJsonObject("from") { put("cueId", far); put("elementUuid", tabs) }
        })

        val change = client.details(q1).scenery.single()
        assertEquals(legs, change.elementUuid)
        assertEquals(0.25, change.state["open"].toString().toDouble())
        assertEquals(3000L, change.transitionMs)

        val problems = client.refused(act, buildJsonObject {
            put("op", "scenerySet"); put("cueId", q1); put("elementUuid", box)
            putJsonObject("from") { put("cueId", far); put("elementUuid", tabs) }
        })
        assertTrue(problems.single().message.contains("same kind"), problems.toString())
    }

    @Test
    fun `a block pasted over its own sources copies them as the batch found them`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val tabs = client.element("Tabs")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "rgbColour", "#ff0000")), effects = listOf(wave("hex-1")))
        val q2 = client.cue(act, "Q2", rows = listOf(fixture("hex-1", "rgbColour", "#0000ff")), effects = listOf(wave("hex-1").copy(cycle = 4.0)))
        val q3 = client.cue(act, "Q3")
        val fx1 = client.details(q1).adHocFx.single().uuid!!
        val fx2 = client.details(q2).adHocFx.single().uuid!!
        fun scenery(cueId: Int, open: Double) = buildJsonObject {
            put("op", "scenerySet"); put("cueId", cueId); put("elementUuid", tabs); putJsonObject("state") { put("open", open) }
        }
        client.edit(act, scenery(q1, 0.25), scenery(q2, 0.75))
        fun copy(from: Int, to: Int) = buildJsonObject {
            put("op", "stateCopy")
            put("from", buildJsonObject { put("cueId", from); put("target", target("hex-1")) })
            put("to", buildJsonObject { put("cueId", to); put("target", target("hex-1")) })
        }
        fun pasteScenery(from: Int, to: Int) = buildJsonObject {
            put("op", "scenerySet"); put("cueId", to); put("elementUuid", tabs)
            putJsonObject("from") { put("cueId", from); put("elementUuid", tabs) }
        }

        client.edit(act, copy(q1, q2), copy(q2, q3), pasteScenery(q1, q2), pasteScenery(q2, q3), fxOn(q2, fx1), fxOn(q3, fx2))

        assertEquals(listOf("fixture:hex-1 rgbColour=#ff0000"), client.rows(q2))
        assertEquals(listOf("fixture:hex-1 rgbColour=#0000ff"), client.rows(q3), "Q3 takes Q2 as it was, not Q1's paste")
        assertEquals(0.25, client.details(q2).scenery.single().state["open"].toString().toDouble())
        assertEquals(0.75, client.details(q3).scenery.single().state["open"].toString().toDouble())
        assertEquals(1.0, client.details(q2).adHocFx.single().cycle)
        assertEquals(4.0, client.details(q3).adHocFx.single().cycle, "Q3's FX takes Q2's as it was, not Q1's paste over it")
    }

    @Test
    fun `a cut is one request that pastes and then turns its source off`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(fixture("hex-1", "dimmer", "200")), effects = listOf(wave("hex-1")))
        val q2 = client.cue(act, "Q2")
        val fx = client.details(q1).adHocFx.single().uuid!!

        val answer = client.edit(
            act,
            buildJsonObject {
                put("op", "stateCopy")
                put("from", buildJsonObject { put("cueId", q1); put("target", target("hex-1")) })
                put("to", buildJsonObject { put("cueId", q2); put("target", target("hex-2")) })
            },
            clear(q1, "hex-1"),
            fxOn(q2, fx, target("hex-2")),
            buildJsonObject { put("op", "fxOff"); put("cueId", q1); put("fxUuid", fx) },
        )

        assertEquals(listOf(q2, q1).sorted(), answer.changed.sorted())
        assertEquals(2, answer.before.size, "one Undo takes both back")
        assertEquals(listOf("fixture:hex-2 dimmer=200"), client.rows(q2))
        assertTrue(client.rows(q1).isEmpty())
        assertTrue(client.details(q1).adHocFx.isEmpty())
        assertNotEquals(emptyList(), client.details(q2).adHocFx)
    }

    // ─── The rig popover's press and FX pick ────────────────────────────────────────────────────────

    private fun press(cueId: Int, source: JsonObject, vararg targets: JsonObject, families: List<String>? = null) = buildJsonObject {
        put("op", "layerPress"); put("cueId", cueId); put("source", source)
        putJsonArray("targets") { targets.forEach { add(it) } }
        if (families != null) putJsonArray("families") { families.forEach { add(JsonPrimitive(it)) } }
    }

    private fun fresh(cueId: Int, effect: CueAdHocFxDto) = buildJsonObject {
        put("op", "fxOn"); put("cueId", cueId)
        put("effect", Json.encodeToJsonElement(CueAdHocFxDto.serializer(), effect))
    }

    @Test
    fun `a press toggles as the cue editor's press does, a value palette as its reference rows, and says which arm it took`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val amber = client.palette("Amber")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")

        val on = client.edit(act, press(q1, source("PALETTE", amber.id), target("hex-1"), families = listOf("COLOUR")))
        assertEquals(listOf(TimelinePressDto(0, "applied")), on.presses)
        assertEquals(listOf("fixture:hex-1 rgbColour=pal:${amber.uuid}"), client.rows(q1))
        assertEquals(1, on.before.size, "the press is one Undo step")

        val off = client.edit(act, press(q1, source("PALETTE", amber.id), target("hex-1")))
        assertEquals(listOf(TimelinePressDto(0, "removed")), off.presses)
        assertTrue(client.rows(q1).isEmpty())

        val problems = client.refused(act, press(q1, source("PALETTE", amber.id), target("hex-1"), families = listOf("POSITION")))
        assertEquals(listOf(0), problems.map { it.op }, problems.toString())
        assertTrue(client.rows(q1).isEmpty())
    }

    @Test
    fun `an FX palette's press is a layer on the pressed targets`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val cycle = client.effectPalette("Cycle")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")

        val answer = client.edit(act, press(q1, source("PALETTE", cycle), target("wash", "group")))

        assertEquals("applied", answer.presses.single().action)
        val layer = client.details(q1).layers.single()
        assertEquals(cycle, layer.paletteId)
        assertEquals(listOf(CueTargetDto("group", "wash")), layer.targets)
    }

    @Test
    fun `a fresh effect lands on top in no run, and a second in its column takes its fields in place`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")

        client.edit(act, fresh(q1, wave("hex-1")))
        val first = client.details(q1).adHocFx.single()
        assertEquals("Wave", first.fxType)
        assertEquals(null, first.runUuid)

        client.edit(act, fresh(q1, wave("hex-1").copy(cycle = 4.0)))
        val second = client.details(q1).adHocFx.single()
        assertEquals(first.uuid, second.uuid)
        assertEquals(4.0, second.cycle)

        val problems = client.refused(act, buildJsonObject { put("op", "fxOn"); put("cueId", q1) })
        assertTrue(problems.single().message.contains("fromFxUuid or effect"), problems.toString())
    }
}
