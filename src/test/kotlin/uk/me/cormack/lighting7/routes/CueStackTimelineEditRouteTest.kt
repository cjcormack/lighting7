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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.models.asDuration
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.CueTiming
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueAdHocFx
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.SceneryChangeDto
import uk.me.cormack.lighting7.models.PaletteFxDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.timing
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `POST /cue-stacks/{id}/timeline/edit` (stack-timeline plan §3.6): the Timeline's every gesture as
 * one batch of ops over the stack's stored cues — one transaction, all or nothing, sending nothing to
 * the stage — and `restore`, the Undo that puts a cue back exactly as an answer's `before` holds it.
 */
class CueStackTimelineEditRouteTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        LocateTestSupport.seedGroup(state, projectId, "wash", "hex-1", "hex-2")
        state.show.fixtures.patchListChanged()
    }

    private suspend fun HttpClient.palette(name: String, value: String = "#8f7bff", attribute: String = "rgbColour"): Int =
        post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = name, rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", attribute, value))))
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<PaletteDto>().id

    /** A palette holding one colour effect, which a press still puts on as a layer. */
    private suspend fun HttpClient.effectPalette(name: String): Int =
        post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(
                PaletteInput(
                    name = name,
                    fx = PaletteFxDto(
                        fxType = "ColourCycle", family = "colour", attribute = "rgbColour",
                        cycle = 0.5, blendMode = "OVERRIDE", order = "NORMAL",
                    ),
                ),
            )
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<PaletteDto>().id

    /** A cue row on [key] referencing the palette [paletteId]. */
    private suspend fun HttpClient.ref(paletteId: Int, key: String, attribute: String = "rgbColour") =
        CueAttributeAssignmentDto("fixture", key, attribute, "pal:${get("$base/palettes/$paletteId").body<PaletteDto>().uuid}")

    private suspend fun HttpClient.look(name: String): Int =
        post("$base/looks") {
            contentType(ContentType.Application.Json)
            setBody(CreateLookRequest(name = name, rows = listOf(LookRowDto("fixture", "hex-1", "dimmer", "200"))))
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<LookDetails>().id

    private suspend fun HttpClient.stack(name: String): Int =
        post("$base/cue-stacks") {
            contentType(ContentType.Application.Json)
            setBody(NewCueStack(name = name))
        }.body<CueStackDetails>().id

    private suspend fun HttpClient.cue(
        stackId: Int?,
        name: String,
        layers: List<CueLayerDto> = emptyList(),
        effects: List<CueAdHocFxDto> = emptyList(),
        rows: List<CueAttributeAssignmentDto> = emptyList(),
    ): Int = post("$base/cues") {
        contentType(ContentType.Application.Json)
        setBody(NewCue(name = name, cueStackId = stackId, layers = layers, adHocFx = effects, attributeAssignments = rows))
    }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<CueDetails>().id

    private suspend fun HttpClient.drape(name: String): String =
        post("$base/stage-elements") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("name", name); put("kind", "DRAPE"); put("layer", "VENUE")
                put("widthM", 8.0); put("depthM", 0.1); put("heightM", 5.0)
                putJsonObject("params") { put("role", "TABS"); put("operation", "DRAW"); putJsonObject("states") { put("open", 1.0) } }
            })
        }.body<StageElementDto>().uuid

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

    private fun source(kind: String, id: Int) = buildJsonObject { put("kind", kind); put("id", id) }
    private fun target(key: String, type: String = "fixture") = buildJsonObject { put("type", type); put("key", key) }

    private fun layerOn(cueId: Int, kind: String, id: Int, key: String?, settingsFrom: Int? = null) = buildJsonObject {
        put("op", "layerOn"); put("cueId", cueId); put("source", source(kind, id))
        if (key != null) put("target", target(key))
        if (settingsFrom != null) put("settingsFrom", settingsFrom)
    }

    private fun layerOff(cueId: Int, kind: String, id: Int, key: String?) = buildJsonObject {
        put("op", "layerOff"); put("cueId", cueId); put("source", source(kind, id))
        if (key != null) put("target", target(key))
    }

    private suspend fun HttpClient.details(cueId: Int): CueDetails = get("$base/cues/$cueId").body()

    /** The cue's stored layers as `name: targets`, bottom first. */
    private suspend fun HttpClient.layers(cueId: Int): List<String> =
        details(cueId).layers.map { layer -> "${layer.source?.name}: ${layer.targets.joinToString(",") { it.key }}" }

    /** The cue's reference rows as `palette: key attribute`, sorted. */
    private suspend fun HttpClient.references(cueId: Int): List<String> {
        val names = get("$base/palettes").body<List<PaletteDto>>().associate { "pal:${it.uuid}" to it.name }
        return details(cueId).attributeAssignments
            .filter { it.value.startsWith("pal:") }
            .map { "${names[it.value] ?: it.value}: ${it.targetKey} ${it.attribute}" }
            .sorted()
    }

    @Test
    fun `layerOn puts an effect palette on one cell as a new layer on top, with the settings of settingsFrom`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val shimmer = client.effectPalette("Shimmer")
        val warm = client.look("Warm")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", layers = listOf(
            CueLayerDto(paletteId = shimmer, targets = listOf(CueTargetDto("fixture", "hex-1")), amount = 0.6, attributeMask = "COLOUR"),
        ))
        val q2 = client.cue(act, "Q2", layers = listOf(CueLayerDto(lookId = warm)))
        val from = client.details(q1).layers.single().id!!

        val answer = client.edit(act, layerOn(q2, "PALETTE", shimmer, "hex-1", settingsFrom = from))

        assertEquals(listOf(q2), answer.changed)
        assertEquals(listOf("Warm: ", "Shimmer: hex-1"), client.layers(q2), "on top")
        assertEquals(0.6, client.details(q2).layers.last().amount)
        assertEquals(listOf(q2), answer.before.map { it.cueId })
        assertEquals(listOf("Warm"), answer.before.single().layers.map { it.source?.name })

        // Without settingsFrom, a fresh press's defaults.
        client.edit(act, layerOn(q2, "PALETTE", shimmer, "hex-2"))
        assertEquals(listOf("Warm: ", "Shimmer: hex-1", "Shimmer: hex-2"), client.layers(q2), "0.6 is not a fresh press's: no widening")
        assertEquals(1.0, client.details(q2).layers.last().amount)
    }

    @Test
    fun `layerOn puts a value palette on one cell as a reference row`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val lavender = client.palette("Lavender")
        val warm = client.look("Warm")
        val act = client.stack("Act 1")
        val q2 = client.cue(act, "Q2", layers = listOf(CueLayerDto(lookId = warm)))

        val answer = client.edit(act, layerOn(q2, "PALETTE", lavender, "hex-1"))

        assertEquals(listOf(q2), answer.changed)
        assertEquals(listOf("Warm: "), client.layers(q2), "no layer")
        assertEquals(listOf("Lavender: hex-1 rgbColour"), client.references(q2))
        assertTrue(answer.before.single().attributeAssignments.isEmpty(), "the Undo holds the rows it replaces")
    }

    @Test
    fun `a layer widened by layerOn keeps its own identity and settings`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val shimmer = client.effectPalette("Shimmer")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", layers = listOf(
            CueLayerDto(paletteId = shimmer, targets = listOf(CueTargetDto("fixture", "hex-1")), amount = 0.6, attributeMask = "COLOUR"),
        ))
        val stored = client.details(q1).layers.single()

        client.edit(act, layerOn(q1, "PALETTE", shimmer, "hex-2", settingsFrom = stored.id))

        val widened = client.details(q1).layers.single()
        assertEquals(stored.uuid, widened.uuid)
        assertEquals(listOf("hex-1", "hex-2"), widened.targets.map { it.key })
        assertEquals(0.6, widened.amount)
    }

    @Test
    fun `a palette on takes its family's other palettes off the cell, and says so in released`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val lavender = client.palette("Lavender")
        // UV is Colour too, on an attribute Lavender does not name.
        val glow = client.palette("Glow", "dmx:200", attribute = "uv")
        val act = client.stack("Act 1")
        val q5 = client.cue(act, "Q5", rows = listOf(client.ref(lavender, "hex-1"), client.ref(lavender, "hex-2")))

        val answer = client.edit(act, layerOn(q5, "PALETTE", glow, "hex-1"))

        assertEquals(listOf("Glow: hex-1 uv", "Lavender: hex-2 rgbColour"), client.references(q5))
        val released = answer.released.single()
        assertEquals(q5, released.cueId)
        assertEquals("Lavender", released.source.name)
        assertEquals(listOf("hex-1"), released.targets.map { it.key })
    }

    @Test
    fun `layerOff takes the cell off, and an op over a cell already in that state changes nothing`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val lavender = client.palette("Lavender")
        val warm = client.look("Warm")
        val act = client.stack("Act 1")
        val q1 = client.cue(
            act, "Q1",
            layers = listOf(CueLayerDto(lookId = warm)),
            rows = listOf(client.ref(lavender, "hex-1"), client.ref(lavender, "hex-2")),
        )

        assertEquals(emptyList(), client.edit(act, layerOn(q1, "PALETTE", lavender, "hex-1")).changed, "already on")
        client.edit(act, layerOff(q1, "PALETTE", lavender, "hex-1"))
        assertEquals(listOf("Lavender: hex-2 rgbColour"), client.references(q1))
        assertEquals(emptyList(), client.edit(act, layerOff(q1, "PALETTE", lavender, "hex-1")).changed, "already off")
        client.edit(act, layerOff(q1, "LOOK", warm, null))
        assertTrue(client.layers(q1).isEmpty())
        assertEquals(listOf("Lavender: hex-2 rgbColour"), client.references(q1))
        assertEquals(emptyList(), client.edit(act, layerOff(q1, "LOOK", warm, null)).changed, "already off")
    }

    @Test
    fun `a Look goes on a cue whole, and off takes every layer of it`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm")
        val shimmer = client.effectPalette("Shimmer")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")

        client.edit(act, layerOn(q1, "LOOK", warm, null))
        assertEquals(listOf("Warm: "), client.layers(q1), "a Look layer names no target")
        client.edit(act, layerOn(q1, "PALETTE", shimmer, "hex-2"))
        client.edit(act, layerOn(q1, "LOOK", warm, null))
        assertEquals(listOf("Warm: ", "Shimmer: hex-2"), client.layers(q1), "the Look was on already: no second layer")

        // A second layer of it, as an older write could have left one.
        transaction(state.database) {
            uk.me.cormack.lighting7.models.DaoCueLayer.new {
                cue = uk.me.cormack.lighting7.models.DaoCue[q1]
                look = uk.me.cormack.lighting7.models.DaoLook[warm]
                targets = emptyList()
                sortOrder = 2
            }
        }
        assertEquals(listOf("Warm: ", "Shimmer: hex-2", "Warm: "), client.layers(q1))

        client.edit(act, layerOff(q1, "LOOK", warm, null))
        assertEquals(listOf("Shimmer: hex-2"), client.layers(q1))
    }

    @Test
    fun `an op giving a Look's cell a target is refused by name`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm")
        val lavender = client.palette("Lavender")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", layers = listOf(CueLayerDto(lookId = warm)))
        val before = client.edit(act, layerOff(q1, "LOOK", warm, null), dryRun = true).before.single()
        val targeted = before.copy(layers = before.layers.map { it.copy(targets = listOf(CueTargetDto("fixture", "hex-1"))) })

        val refused = client.editRaw(act, listOf(
            layerOn(q1, "LOOK", warm, "hex-2"),
            layerOff(q1, "LOOK", warm, "hex-1"),
            buildJsonObject {
                put("op", "replace")
                putJsonArray("cueIds") { add(JsonPrimitive(q1)) }
                putJsonObject("from") { put("source", source("LOOK", warm)) }
                putJsonObject("to") { put("source", source("PALETTE", lavender)); put("target", target("hex-1")) }
            },
            buildJsonObject {
                put("op", "replace")
                putJsonArray("cueIds") { add(JsonPrimitive(q1)) }
                putJsonObject("from") { put("source", source("LOOK", warm)); put("target", target("hex-1")) }
                putJsonObject("to") { put("source", source("PALETTE", lavender)); put("target", target("hex-1")) }
            },
            restoreOf(targeted),
        ))
        assertEquals(HttpStatusCode.BadRequest, refused.status, refused.bodyAsText())
        val problems = refused.body<TimelineEditRefusal>().problems
        assertEquals(listOf(0, 1, 3, 4), problems.map { it.op }, "the replace from the Look's own cell is fine")
        assertTrue(problems.all { "LOOK_LAYER_TARGETED" in it.message }, problems.toString())
        assertEquals(listOf("Warm: "), client.layers(q1), "nothing was written")
    }

    @Test
    fun `layerSettings writes a layer's fields and names every bad one`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", layers = listOf(CueLayerDto(lookId = warm)))
        val layer = client.details(q1).layers.single()

        client.edit(act, buildJsonObject {
            put("op", "layerSettings"); put("cueId", q1); put("layerId", layer.id!!)
            putJsonObject("fields") { put("amount", 0.5); put("blendMode", "ADDITIVE"); put("attributeMask", "COLOUR"); put("stomp", true); put("delayMs", 500) }
        })
        val written = client.details(q1).layers.single()
        assertEquals(layer.uuid, written.uuid)
        assertEquals(0.5, written.amount)
        assertEquals("ADDITIVE", written.blendMode)
        assertEquals("COLOUR", written.attributeMask)
        assertTrue(written.stomp)
        assertEquals(500L, written.delayMs)

        val refused = client.editRaw(act, listOf(buildJsonObject {
            put("op", "layerSettings"); put("cueId", q1); put("layerId", layer.id!!)
            putJsonObject("fields") { put("amount", 2.0); put("blendMode", "SIDEWAYS"); put("colour", "red") }
        }))
        assertEquals(HttpStatusCode.BadRequest, refused.status)
        val problems = refused.body<TimelineEditRefusal>()
        assertEquals(CODE_TIMELINE_EDIT_INVALID, problems.code)
        assertEquals(3, problems.problems.size, problems.problems.toString())
        assertTrue(problems.problems.all { it.op == 0 })
    }

    @Test
    fun `replace swaps a record in place where the cue lacks the replacement, and takes it off where it has it`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val shimmer = client.effectPalette("Shimmer")
        val sparkle = client.effectPalette("Sparkle")
        val warm = client.look("Warm")
        val act = client.stack("Act 1")
        val shimmerOnHex1 = CueLayerDto(paletteId = shimmer, targets = listOf(CueTargetDto("fixture", "hex-1")), amount = 0.6, attributeMask = "COLOUR")
        val q2 = client.cue(act, "Q2", layers = listOf(shimmerOnHex1, CueLayerDto(lookId = warm)))
        val q5 = client.cue(act, "Q5", layers = listOf(
            CueLayerDto(paletteId = shimmer, targets = listOf(CueTargetDto("fixture", "hex-1"))),
            CueLayerDto(paletteId = sparkle, targets = listOf(CueTargetDto("fixture", "hex-1"))),
        ))

        val answer = client.edit(act, buildJsonObject {
            put("op", "replace")
            putJsonArray("cueIds") { add(JsonPrimitive(q2)); add(JsonPrimitive(q5)) }
            putJsonObject("from") { put("source", source("PALETTE", shimmer)); put("target", target("hex-1")) }
            putJsonObject("to") { put("source", source("PALETTE", sparkle)); put("target", target("hex-1")) }
            put("keepSettings", true)
        })

        assertEquals(setOf(q2, q5), answer.changed.toSet())
        assertEquals(listOf("Sparkle: hex-1", "Warm: "), client.layers(q2), "rank kept")
        assertEquals(0.6, client.details(q2).layers.first().amount, "settings kept")
        assertEquals(listOf("Sparkle: hex-1"), client.layers(q5), "Q5 held Sparkle already: Shimmer came off")
    }

    @Test
    fun `replace swaps a value palette's rows where the cue lacks the replacement, and takes them off where it has it`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val lavender = client.palette("Lavender")
        val glow = client.palette("Glow", "dmx:200", attribute = "uv")
        val act = client.stack("Act 1")
        val q2 = client.cue(act, "Q2", rows = listOf(client.ref(lavender, "hex-1")))
        val q5 = client.cue(act, "Q5", rows = listOf(client.ref(lavender, "hex-1"), client.ref(glow, "hex-1", attribute = "uv")))

        val answer = client.edit(act, buildJsonObject {
            put("op", "replace")
            putJsonArray("cueIds") { add(JsonPrimitive(q2)); add(JsonPrimitive(q5)) }
            putJsonObject("from") { put("source", source("PALETTE", lavender)); put("target", target("hex-1")) }
            putJsonObject("to") { put("source", source("PALETTE", glow)); put("target", target("hex-1")) }
            put("keepSettings", true)
        })

        assertEquals(setOf(q2, q5), answer.changed.toSet())
        assertEquals(listOf("Glow: hex-1 uv"), client.references(q2))
        assertEquals(listOf("Glow: hex-1 uv"), client.references(q5), "Q5 held Glow already: Lavender came off")
    }

    @Test
    fun `scenerySet writes a cue's change, sceneryClear hands the cue back to tracking, and a bad state is refused`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val tabs = client.drape("House tabs")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")

        client.edit(act, buildJsonObject {
            put("op", "scenerySet"); put("cueId", q1); put("elementUuid", tabs)
            putJsonObject("state") { put("open", 0.0) }; put("transitionMs", 4000)
        })
        val change = client.details(q1).scenery.single()
        assertEquals(tabs, change.elementUuid)
        assertEquals(4000L, change.transitionMs)

        val refused = client.editRaw(act, listOf(buildJsonObject {
            put("op", "scenerySet"); put("cueId", q1); put("elementUuid", tabs)
            putJsonObject("state") { put("trimM", 3.0) }
        }))
        assertEquals(HttpStatusCode.BadRequest, refused.status, "a drawn drape has no trim")

        client.edit(act, buildJsonObject { put("op", "sceneryClear"); put("cueId", q1); put("elementUuid", tabs) })
        assertTrue(client.details(q1).scenery.isEmpty())
    }

    @Test
    fun `a batch that fails on its last op rolls back its first, naming every problem`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val lavender = client.palette("Lavender")
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        val q1 = client.cue(act, "Q1")
        val elsewhere = client.cue(other, "Q9")

        val refused = client.editRaw(act, listOf(
            layerOn(q1, "PALETTE", lavender, "hex-1"),
            layerOn(elsewhere, "PALETTE", lavender, "hex-1"),
            layerOn(q1, "PALETTE", 99999, "hex-1"),
        ))

        assertEquals(HttpStatusCode.BadRequest, refused.status)
        val problems = refused.body<TimelineEditRefusal>().problems
        assertEquals(listOf(1, 2), problems.map { it.op })
        assertEquals("Its cue has no entry in this stack", problems[0].message, "the window's toast names the cue, so its id would read as another")
        assertTrue(client.references(q1).isEmpty(), "the first op was rolled back")
    }

    @Test
    fun `dryRun answers the batch and writes nothing`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val lavender = client.palette("Lavender")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")

        val answer = client.edit(act, layerOn(q1, "PALETTE", lavender, "hex-1"), dryRun = true)

        assertEquals(listOf(q1), answer.changed)
        assertTrue(client.references(q1).isEmpty())
    }

    @Test
    fun `restore returns a cue to its before exactly, uuids and run keys included`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val shimmer = client.effectPalette("Shimmer")
        val sparkle = client.effectPalette("Sparkle")
        val half = client.palette("Half", "pct:50", attribute = "dimmer")
        val warm = client.look("Warm")
        val tabs = client.drape("House tabs")
        val act = client.stack("Act 1")
        val q1 = client.cue(
            act, "Q1",
            layers = listOf(
                CueLayerDto(lookId = warm, amount = 0.8, sortOrder = 0),
                CueLayerDto(paletteId = shimmer, targets = listOf(CueTargetDto("fixture", "hex-1")), attributeMask = "COLOUR", sortOrder = 1),
            ),
            effects = listOf(
                CueAdHocFxDto(
                    targetType = "group", targetKey = "wash", fxType = "Wave", family = "intensity", attribute = "dimmer",
                    cycle = 1.0, blendMode = "OVERRIDE", order = "NORMAL",
                ),
            ),
            rows = listOf(client.ref(half, "hex-2", attribute = "dimmer")),
        )
        val run = UUID.randomUUID()
        transaction(state.database) { DaoCueAdHocFxEntity.find { DaoCueAdHocFx.cue eq q1 }.single().runUuid = run }
        client.edit(act, buildJsonObject {
            put("op", "scenerySet"); put("cueId", q1); put("elementUuid", tabs); putJsonObject("state") { put("open", 0.0) }
        })
        val found = client.details(q1)

        val answer = client.edit(
            act,
            layerOn(q1, "PALETTE", sparkle, "hex-1"),
            layerOff(q1, "LOOK", warm, null),
            layerOff(q1, "PALETTE", half, "hex-2"),
            buildJsonObject { put("op", "sceneryClear"); put("cueId", q1); put("elementUuid", tabs) },
        )
        assertEquals(listOf("Sparkle: hex-1"), client.layers(q1))
        assertTrue(client.references(q1).isEmpty())
        val before = answer.before.single()

        client.edit(act, restoreOf(before))

        val restored = client.details(q1)
        assertEquals(found.layers.map { it.copy(id = null) }, restored.layers.map { it.copy(id = null) })
        assertEquals(found.adHocFx, restored.adHocFx)
        assertEquals(run.toString(), restored.adHocFx.single().runUuid)
        assertEquals(found.scenery.map(SceneryChangeDto::uuid), restored.scenery.map(SceneryChangeDto::uuid))
        assertEquals(found.scenery.map { it.state }, restored.scenery.map { it.state })
        assertEquals(found.attributeAssignments, restored.attributeAssignments, "the reference row is back, uuid and all")
    }

    @Test
    fun `a restore puts back a cue's transition lanes, none included, and leaves them where it names none`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val sparkle = client.effectPalette("Sparkle")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")
        val lanes = listOf(TransitionLaneDto(TransitionKind.DOWN, CueTargetDto("fixture", "hex-1"), timeMs = 900))
        fun stored() = transaction(state.database) { DaoCue[q1].transition }

        val bare = client.edit(act, layerOn(q1, "PALETTE", sparkle, "hex-1")).before.single()
        transaction(state.database) { DaoCue[q1].transition = lanes }
        val laned = client.edit(act, layerOff(q1, "PALETTE", sparkle, "hex-1")).before.single()
        assertEquals(lanes, laned.transition)

        client.edit(act, restoreOf(bare))
        assertEquals(emptyList(), stored())
        client.edit(act, restoreOf(laned))
        assertEquals(lanes, stored())
        client.edit(act, JsonObject(restoreOf(bare) - "transition"))
        assertEquals(lanes, stored())
    }

    @Test
    fun `an edit to a live cue marks it edited since GO and sends nothing to the stage`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val half = client.palette("Half", "pct:50", attribute = "dimmer")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")
        val entry = client.details(q1).entries.single().entryId
        state.show.cueStackManager.activateEntry(state, act, entry)
        val controller = state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController
        val before = controller.currentValues.toMap()
        val effectsBefore = state.show.fxEngine.getActiveFx().map { it.id }

        val answer = client.edit(act, layerOn(q1, "PALETTE", half, "hex-1"))

        assertEquals(listOf(q1), answer.edited)
        assertTrue(state.show.cueStackManager.holds.isEdited(q1))
        assertEquals(before, controller.currentValues.toMap(), "no channel moved")
        assertTrue(state.show.programmerStore.layers.isEmpty(), "the programmer was not touched")
        assertEquals(effectsBefore, state.show.fxEngine.getActiveFx().map { it.id }, "no effect started or stopped")
    }

    @Test
    fun `a dry run on a live cue marks nothing`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val half = client.palette("Half", "pct:50", attribute = "dimmer")
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")
        state.show.cueStackManager.activateEntry(state, act, client.details(q1).entries.single().entryId)

        assertEquals(listOf(q1), client.edit(act, layerOn(q1, "PALETTE", half, "hex-1"), dryRun = true).edited)
        assertFalse(state.show.cueStackManager.holds.isEdited(q1))
    }

    @Test
    fun `another project's stack is not found, and a project that is not current is refused`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (otherProject, elsewhere) = transaction(state.database) {
            val other = DaoProject.new { name = "other"; isCurrent = false }
            other.id.value to DaoCueStack.new { name = "Theirs"; project = other }.id.value
        }
        assertEquals(HttpStatusCode.NotFound, client.editRaw(elsewhere, emptyList()).status)
        val offRig = client.post("/api/rest/projects/$otherProject/cue-stacks/$elsewhere/timeline/edit") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("ops", JsonArray(emptyList())) })
        }
        assertEquals(HttpStatusCode.Conflict, offRig.status)
    }

    // ─── Effect cells and runs (session 5) ───────────────────────────────────────────────────────

    private fun pulse(fixture: String = "hex-1", fxType: String = "Wave") = CueAdHocFxDto(
        targetType = "fixture", targetKey = fixture, fxType = fxType, family = "intensity", attribute = "dimmer",
        cycle = 1.0, blendMode = "OVERRIDE", order = "NORMAL",
    )

    private fun fxOp(op: String, cueId: Int, fxUuid: String, entryId: Int? = null) = buildJsonObject {
        put("op", op); put("cueId", cueId); put("fxUuid", fxUuid)
        if (entryId != null) put("entryId", entryId)
    }

    private fun fxOn(cueId: Int, from: String) = buildJsonObject { put("op", "fxOn"); put("cueId", cueId); put("fromFxUuid", from) }

    private suspend fun HttpClient.fx(cueId: Int): List<CueAdHocFxDto> = details(cueId).adHocFx

    /** The run key of each cue's one effect, in [cues]' order. */
    private suspend fun HttpClient.keys(vararg cues: Int): List<String?> = cues.map { fx(it).single().runUuid }

    private suspend fun HttpClient.marker(stackId: Int, label: String) {
        post("$base/cue-stacks/$stackId/markers") {
            contentType(ContentType.Application.Json)
            setBody(MarkerEntryRequest(label = label))
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }
    }

    private fun setKey(cueId: Int, key: UUID?) = transaction(state.database) {
        DaoCueAdHocFxEntity.find { DaoCueAdHocFx.cue eq cueId }.forEach { it.runUuid = key }
    }

    @Test
    fun `fxOn from an unkeyed effect copies it into the cue and keys both, and fxOff deletes the row`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(pulse().copy(cycle = 0.5, amount = 0.6)))
        val q2 = client.cue(act, "Q2", effects = listOf(pulse("hex-2", "Flicker")))
        val source = client.fx(q1).single()
        assertEquals(null, source.runUuid)

        val answer = client.edit(act, fxOn(q2, source.uuid!!))

        assertEquals(listOf(q2, q1).toSet(), answer.changed.toSet(), "the source took the key too")
        val copy = client.fx(q2).last()
        assertEquals(listOf("Flicker", "Wave"), client.fx(q2).map { it.fxType }, "the copy goes on top")
        assertEquals(0.5, copy.cycle)
        assertEquals(0.6, copy.amount)
        assertTrue(copy.uuid != source.uuid, "a row of its own")
        val key = client.fx(q1).single().runUuid
        assertTrue(key != null, "the source was keyed")
        assertEquals(key, copy.runUuid, "and the copy joins its run")
        assertEquals(null, client.fx(q2).first().runUuid, "the cue's other effect is untouched")
        assertEquals(null, answer.before.single { it.cueId == q1 }.adHocFx.single().runUuid, "Undo puts the source back unkeyed")

        // A keyed source lends its key; a cue already filling the column is left alone.
        val q3 = client.cue(act, "Q3")
        client.edit(act, fxOn(q3, copy.uuid!!))
        assertEquals(key, client.fx(q3).single().runUuid)
        assertEquals(emptyList(), client.edit(act, fxOn(q3, source.uuid)).changed, "already on")

        client.edit(act, fxOp("fxOff", q2, copy.uuid))
        assertEquals(listOf("Flicker"), client.fx(q2).map { it.fxType })

        val refused = client.editRaw(act, listOf(fxOp("fxOff", q2, UUID.randomUUID().toString()), fxOn(q2, "not-a-uuid")))
        assertEquals(HttpStatusCode.BadRequest, refused.status)
        assertEquals(listOf(0, 1), refused.body<TimelineEditRefusal>().problems.map { it.op })
    }

    @Test
    fun `breakRun and joinRun walk a run down the stack past a marker`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(pulse()))
        val q2 = client.cue(act, "Q2", effects = listOf(pulse()))
        client.marker(act, "Scene 2")
        val q3 = client.cue(act, "Q3", effects = listOf(pulse()))
        val q4 = client.cue(act, "Q4", effects = listOf(pulse()))
        val q5 = client.cue(act, "Q5", effects = listOf(pulse()))
        val run = UUID.randomUUID()
        listOf(q1, q2, q3, q4).forEach { setKey(it, run) }
        val other = UUID.randomUUID()
        setKey(q5, other)

        // Break at Q2: Q2, and Q3 and Q4 past the marker, take one fresh key; Q1 keeps the run's, Q5 its own.
        client.edit(act, fxOp("breakRun", q2, client.fx(q2).single().uuid!!))
        val (k1, k2, k3, k4, k5) = client.keys(q1, q2, q3, q4, q5)
        assertEquals(run.toString(), k1)
        assertTrue(k2 != null && k2 != k1)
        assertEquals(listOf(k2, k2), listOf(k3, k4), "the run below, past the marker")
        assertEquals(other.toString(), k5, "a run that only met this one is not part of it")
        assertEquals(emptyList(), client.edit(act, fxOp("breakRun", q2, client.fx(q2).single().uuid!!)).changed, "it starts its run already")

        // Join at Q2: the key of Q1, for Q2 and the rest of its run below.
        client.edit(act, fxOp("joinRun", q2, client.fx(q2).single().uuid!!))
        assertEquals(List(4) { run.toString() } + other.toString(), client.keys(q1, q2, q3, q4, q5))

        // An unkeyed cell joins too (C5): the cell above it is given a key, and the two share it.
        setKey(q1, null); setKey(q2, null)
        client.edit(act, fxOp("joinRun", q2, client.fx(q2).single().uuid!!))
        val joined = client.keys(q1, q2)
        assertTrue(joined[0] != null && joined[0] == joined[1], joined.toString())
        assertEquals(run.toString(), client.keys(q3).single(), "Q2 was in no run, so nothing below it moved")

        val refused = client.editRaw(act, listOf(fxOp("joinRun", q1, client.fx(q1).single().uuid!!)))
        assertEquals(HttpStatusCode.BadRequest, refused.status, "nothing above Q1 to join")

        // A run joins neighbours only: across an empty cue there is nothing to join.
        client.cue(act, "Q6")
        val q7 = client.cue(act, "Q7", effects = listOf(pulse()))
        val gap = client.editRaw(act, listOf(fxOp("joinRun", q7, client.fx(q7).single().uuid!!)))
        assertEquals(HttpStatusCode.BadRequest, gap.status, gap.bodyAsText())
        assertEquals(listOf(null), client.keys(q7))
    }

    @Test
    fun `a cue placed twice joins the run above the place an op names`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val x = client.cue(act, "X", effects = listOf(pulse()))
        val y = client.cue(act, "Y", effects = listOf(pulse()))
        client.post("$base/cue-stacks/$act/add-cue") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("cueId", x) })
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        val key = UUID.randomUUID()
        setKey(y, key)
        val places = client.details(x).entries.map { it.entryId }
        assertEquals(2, places.size)
        val row = client.fx(x).single().uuid!!

        assertEquals(HttpStatusCode.BadRequest, client.editRaw(act, listOf(fxOp("joinRun", x, row))).status, "nothing above its first place")
        client.edit(act, fxOp("joinRun", x, row, entryId = places[1]))
        assertEquals(listOf(key.toString(), key.toString()), client.keys(x, y))

        val wrong = client.editRaw(act, listOf(fxOp("breakRun", x, row, entryId = client.details(y).entries.single().entryId)))
        assertEquals(HttpStatusCode.BadRequest, wrong.status, "an entry of another cue")
    }

    @Test
    fun `a break at a cell between two places of one cue parts it from the place above, once`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val x = client.cue(act, "X", effects = listOf(pulse()))
        val y = client.cue(act, "Y", effects = listOf(pulse()))
        client.post("$base/cue-stacks/$act/add-cue") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("cueId", x) })
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        val run = UUID.randomUUID()
        setKey(x, run); setKey(y, run)
        val broken = fxOp("breakRun", y, client.fx(y).single().uuid!!)

        assertEquals(listOf(y), client.edit(act, broken).changed)
        val (above, cell) = client.keys(x, y)
        assertEquals(run.toString(), above)
        assertTrue(cell != null && cell != above)
        assertEquals(emptyList(), client.edit(act, broken).changed)
    }

    /**
     * What a window sends again when it cannot tell whether a restarted desk has it (ui-latency plan P2):
     * every edit but a toggle and a copy from a cell the batch writes, which it does not send.
     */
    @Test
    fun `an edit the desk has, sent again under another id, changes nothing and makes no entry`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val shimmer = client.effectPalette("Shimmer")
        val sparkle = client.effectPalette("Sparkle")
        val half = client.palette("Half", "pct:50", attribute = "dimmer")
        val warm = client.look("Warm")
        val tabs = client.drape("House tabs")
        val act = client.stack("Act 1")
        val run = UUID.randomUUID()
        val timed = pulse().copy(delayMs = 250, intervalMs = 40, randomWindowMs = 10)
        val q1 = client.cue(
            act, "Q1",
            layers = listOf(CueLayerDto(paletteId = shimmer, targets = listOf(CueTargetDto("fixture", "hex-1")), attributeMask = "COLOUR", sortOrder = 0)),
            effects = listOf(timed),
            rows = listOf(
                CueAttributeAssignmentDto("fixture", "hex-2", "dimmer", "80", sortOrder = 0),
                CueAttributeAssignmentDto("fixture", "hex-1", "dimmer", "120", sortOrder = 1),
            ),
        )
        val q2 = client.cue(
            act, "Q2",
            layers = listOf(CueLayerDto(lookId = warm, sortOrder = 0)),
            effects = listOf(pulse(), pulse("hex-2", "Flicker")),
            rows = listOf(
                CueAttributeAssignmentDto("fixture", "hex-1", "dimmer", "40", sortOrder = 0),
                CueAttributeAssignmentDto("fixture", "hex-2", "rgbColour", "#ff0000", sortOrder = 1),
            ),
        )
        val q3 = client.cue(act, "Q3", effects = listOf(pulse()))
        listOf(q1, q2, q3).forEach { cue -> transaction(state.database) { DaoCueAdHocFxEntity.find { DaoCueAdHocFx.cue eq cue }.first().runUuid = run } }
        val snapshot = client.edit(
            act,
            buildJsonObject { put("op", "scenerySet"); put("cueId", q1); put("elementUuid", tabs); putJsonObject("state") { put("open", 0.0) } },
            layerOff(q1, "PALETTE", shimmer, "hex-1"),
        ).before.single()
        suspend fun uuid(cueId: Int, type: String = "Wave") = client.fx(cueId).first { it.fxType == type }.uuid!!
        fun state(cueId: Int, key: String, type: String = "fixture") = buildJsonObject { put("cueId", cueId); put("target", target(key, type)) }
        fun stateCopy(from: JsonObject, to: JsonObject) = buildJsonObject { put("op", "stateCopy"); put("from", from); put("to", to) }
        fun stateSet(cueId: Int, attribute: String, value: String?) = buildJsonObject {
            put("op", "stateSet"); put("cueId", cueId); put("target", target("hex-1")); put("attribute", attribute); put("value", value)
        }

        val edits: List<Pair<String, suspend () -> List<JsonObject>>> = listOf(
            "a break" to { listOf(fxOp("breakRun", q2, uuid(q2))) },
            "a join" to { listOf(fxOp("joinRun", q2, uuid(q2))) },
            "an effect copied over its like, its timing apart" to { listOf(fxOn(q2, uuid(q1))) },
            "an effect copied" to { listOf(fxOn(q3, uuid(q2, "Flicker"))) },
            "an effect copied to another fixture" to { listOf(JsonObject(fxOn(q3, uuid(q1)) + ("target" to target("hex-2")))) },
            "an effect picked" to {
                listOf(buildJsonObject { put("op", "fxOn"); put("cueId", q1); put("effect", Json.encodeToJsonElement(pulse("hex-2", "Flicker"))) })
            },
            "a state copied down" to { listOf(stateCopy(state(q1, "hex-1"), state(q2, "hex-1"))) },
            "a state copied down, only its run apart" to {
                setKey(q3, UUID.randomUUID())
                listOf(stateCopy(state(q2, "hex-2"), state(q3, "hex-2")))
            },
            "a state copied along" to { listOf(stateCopy(state(q1, "hex-1"), state(q2, "hex-2"))) },
            "a state copied to a group" to { listOf(stateCopy(state(q1, "wash", "group"), state(q3, "wash", "group"))) },
            "an own row set" to { listOf(stateSet(q2, "dimmer", "200")) },
            "an own row added" to { listOf(stateSet(q3, "rgbColour", "#00ff00")) },
            "an own row taken away" to { listOf(stateSet(q3, "rgbColour", null)) },
            "own rows cleared" to { listOf(buildJsonObject { put("op", "stateClear"); put("cueId", q2); put("target", target("hex-1")) }) },
            "an effect palette on" to { listOf(layerOn(q3, "PALETTE", sparkle, "hex-1")) },
            "a value palette on" to { listOf(layerOn(q3, "PALETTE", half, "hex-2")) },
            "a Look off" to { listOf(layerOff(q2, "LOOK", warm, null)) },
            "a cue restored" to { listOf(restoreOf(snapshot)) },
        )
        state.ensureHistory(projectId)
        for ((name, opsOf) in edits) {
            val ops = opsOf()
            val first = client.editRaw(act, ops)
            assertEquals(HttpStatusCode.OK, first.status, "$name: ${first.bodyAsText()}")
            assertTrue(first.body<TimelineEditResponse>().changed.isNotEmpty(), "$name changes something the first time")
            val entries = state.history.entries(projectId).size
            val again = client.editRaw(act, ops)
            assertEquals(HttpStatusCode.OK, again.status, "$name: ${again.bodyAsText()}")
            assertEquals(emptyList(), again.body<TimelineEditResponse>().changed, name)
            assertEquals(entries, state.history.entries(projectId).size, "$name: no entry of its own")
        }
    }

    @Test
    fun `an op that would give a cue one run key on two effects is refused`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(pulse()))
        val q2 = client.cue(act, "Q2", effects = listOf(pulse(fxType = "Flicker")))
        val key = UUID.randomUUID()
        setKey(q1, key)
        setKey(q2, key)

        val refused = client.editRaw(act, listOf(fxOn(q2, client.fx(q1).single().uuid!!)))

        assertEquals(HttpStatusCode.BadRequest, refused.status)
        val problem = refused.body<TimelineEditRefusal>().problems.single()
        assertEquals(0, problem.op)
        assertTrue("run key" in problem.message, problem.message)
        assertEquals(listOf("Flicker"), client.fx(q2).map { it.fxType }, "nothing written")

        // A key two effects already shared as the batch found the cue is not the op's to refuse.
        transaction(state.database) {
            DaoCueAdHocFxEntity.new {
                cue = uk.me.cormack.lighting7.models.DaoCue[q2]
                targetType = "fixture"; targetKey = "hex-2"
                fxType = "Wave"; family = "intensity"; attribute = "dimmer"
                cycle = 1.0; blendMode = "OVERRIDE"; order = "NORMAL"; parameters = emptyMap()
                sortOrder = 1; runUuid = key
            }
        }
        val q3 = client.cue(act, "Q3", effects = listOf(pulse("hex-1", "FluorescentFlicker")))
        client.edit(act, fxOn(q2, client.fx(q3).single().uuid!!))
        assertEquals(listOf("Flicker", "Wave", "FluorescentFlicker"), client.fx(q2).map { it.fxType })
    }

    @Test
    fun `breaking or joining a live cue's run does not mark it edited, and nothing reaches the stage`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(pulse()))
        val q2 = client.cue(act, "Q2", effects = listOf(pulse()))
        val run = UUID.randomUUID()
        setKey(q1, run); setKey(q2, run)
        state.show.cueStackManager.activateEntry(state, act, client.details(q2).entries.single().entryId)
        val effectsBefore = state.show.fxEngine.getActiveFx().map { it.id }

        val broken = client.edit(act, fxOp("breakRun", q2, client.fx(q2).single().uuid!!))
        val joined = client.edit(act, fxOp("joinRun", q2, client.fx(q2).single().uuid!!))

        assertEquals(listOf(q2), broken.changed)
        assertEquals(emptyList(), broken.edited, "a run key is not stage content (P4)")
        assertEquals(emptyList(), joined.edited)
        assertFalse(state.show.cueStackManager.holds.isEdited(q2))
        assertEquals(effectsBefore, state.show.fxEngine.getActiveFx().map { it.id }, "the running effect runs on")
        assertEquals(run, state.show.fxEngine.getActiveFx().single { it.cueId == q2 }.runUuid, "and carries the key it has again")

        // Taking the effect off is stage content.
        val off = client.edit(act, fxOp("fxOff", q2, client.fx(q2).single().uuid!!))
        assertEquals(listOf(q2), off.edited)
    }

    @Test
    fun `a run made in the timeline continues across a GO with its phase kept`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(pulse()))
        val q2 = client.cue(act, "Q2")
        client.edit(act, fxOn(q2, client.fx(q1).single().uuid!!))
        val manager = state.show.cueStackManager
        manager.activateEntry(state, act, client.details(q1).entries.single().entryId)
        val pulse = state.show.fxEngine.getActiveFx().single { it.cueId == q1 }
        val (id, started) = pulse.id to pulse.startedAtMs

        manager.advanceStack(state, act, uk.me.cormack.lighting7.fx.CueStackManager.AdvanceDirection.FORWARD)

        val running = state.show.fxEngine.getActiveFx().single { it.cueId == q2 }
        assertEquals(id, running.id, "the same effect runs on")
        assertEquals(started, running.startedAtMs, "phase kept")
        assertEquals(client.fx(q2).single().uuid, running.layerFxUuid.toString(), "stamped with Q2's row")
    }

    @Test
    fun `a run key written to a live cue reaches its running effect, so the next GO follows the grid`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(pulse()))
        val q2 = client.cue(act, "Q2", effects = listOf(pulse()))
        val q3 = client.cue(act, "Q3", effects = listOf(pulse()))
        val run = UUID.randomUUID()
        listOf(q1, q2, q3).forEach { setKey(it, run) }
        val manager = state.show.cueStackManager
        manager.activateEntry(state, act, client.details(q2).entries.single().entryId)

        // Break at the live Q2: Q2 and Q3 are one run under a new key, which the running Pulse takes.
        client.edit(act, fxOp("breakRun", q2, client.fx(q2).single().uuid!!))
        val pulse = state.show.fxEngine.getActiveFx().single { it.cueId == q2 }
        assertEquals(client.fx(q2).single().runUuid, pulse.runUuid.toString())
        manager.advanceStack(state, act, uk.me.cormack.lighting7.fx.CueStackManager.AdvanceDirection.FORWARD)
        assertEquals(pulse.id, state.show.fxEngine.getActiveFx().single { it.cueId == q3 }.id, "handed on at the GO")
    }

    @Test
    fun `an effect keyed by fxOn while live is handed on at the next GO`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", effects = listOf(pulse()))
        val q2 = client.cue(act, "Q2")
        val manager = state.show.cueStackManager
        manager.activateEntry(state, act, client.details(q1).entries.single().entryId)
        val pulse = state.show.fxEngine.getActiveFx().single { it.cueId == q1 }
        assertEquals(null, pulse.runUuid)

        client.edit(act, fxOn(q2, client.fx(q1).single().uuid!!))
        manager.advanceStack(state, act, uk.me.cormack.lighting7.fx.CueStackManager.AdvanceDirection.FORWARD)

        val running = state.show.fxEngine.getActiveFx().single { it.cueId == q2 }
        assertEquals(pulse.id, running.id, "the same effect runs on")
        assertEquals(pulse.startedAtMs, running.startedAtMs, "phase kept")
    }

    // ── A cue's transition ────────────────────────────────────────────────────────────────────────

    private fun transitionOp(op: String, cueId: Int, body: String = "{}") =
        JsonObject(mapOf("op" to JsonPrimitive(op), "cueId" to JsonPrimitive(cueId)) + Json.parseToJsonElement(body).jsonObject)

    private fun lanesOf(cueId: Int) = transaction(state.database) { DaoCue[cueId].transition }
    private fun fadeOf(cueId: Int) = transaction(state.database) { DaoCue[cueId].fadeDuration?.toMillis() }

    private fun seedTransition(cueId: Int, fadeMs: Long?, vararg lanes: TransitionLaneDto) = transaction(state.database) {
        DaoCue[cueId].fadeDuration = fadeMs.asDuration()
        DaoCue[cueId].transition = lanes.toList()
    }

    private fun level(key: String, level: Int) = CueAttributeAssignmentDto("fixture", key, "dimmer", "$level")

    private val hex1 = CueTargetDto("fixture", "hex-1")

    @Test
    fun `transitionSet writes the fields it gives, null clears one, and a lane left empty goes`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")

        val first = client.edit(act, transitionOp("transitionSet", q1, """{"lanes":[{"kind":"COLOUR","startMs":1500,"timeMs":3000},{"kind":"UP","target":{"type":"fixture","key":"hex-1"},"curve":"sine_in"}]}"""))
        val colour = TransitionLaneDto(TransitionKind.COLOUR, startMs = 1_500, timeMs = 3_000)
        val up = TransitionLaneDto(TransitionKind.UP, hex1, curve = EasingCurve.SINE_IN)
        assertEquals(listOf(colour, up), lanesOf(q1))
        assertEquals(listOf(q1), first.changed)
        assertEquals(emptyList(), first.before.single().transition)

        client.edit(act, transitionOp("transitionSet", q1, """{"lanes":[{"kind":"COLOUR","startMs":null,"curve":"LINEAR"}]}"""))
        assertEquals(listOf(colour.copy(startMs = null, curve = EasingCurve.LINEAR), up), lanesOf(q1), "timeMs was not named, so it stays")

        client.edit(act, transitionOp("transitionSet", q1, """{"lanes":[{"kind":"UP","target":{"type":"fixture","key":"hex-1"},"curve":null}]}"""))
        assertEquals(listOf(TransitionKind.COLOUR), lanesOf(q1).map { it.kind })
        assertTrue(client.edit(act, transitionOp("transitionSet", q1, """{"lanes":[{"kind":"COLOUR","timeMs":3000}]}""")).changed.isEmpty())
    }

    @Test
    fun `transitionClear takes away one lane, a kind's own, a target's, or every one`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")
        val wide = TransitionLaneDto(TransitionKind.UP, timeMs = 1_000)
        val up = TransitionLaneDto(TransitionKind.UP, hex1, timeMs = 2_000)
        val down = TransitionLaneDto(TransitionKind.DOWN, hex1, timeMs = 3_000)
        val target = """{"type":"fixture","key":"hex-1"}"""
        for ((body, left) in listOf(
            """{"kind":"UP"}""" to listOf(up, down),
            """{"kind":"UP","target":$target}""" to listOf(wide, down),
            """{"target":$target}""" to listOf(wide),
            "{}" to emptyList(),
        )) {
            seedTransition(q1, 5_000, wide, up, down)
            client.edit(act, transitionOp("transitionClear", q1, body))
            assertEquals(left, lanesOf(q1), body)
        }
    }

    @Test
    fun `transitionStretch scales every time and the fade by one ratio, from the cue it names`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(level("hex-1", 0)))
        client.cue(act, "Q2", rows = listOf(level("hex-1", 255)))
        val q3 = client.cue(act, "Q3", rows = listOf(level("hex-1", 200)))
        val lanes = arrayOf(
            TransitionLaneDto(TransitionKind.UP, startMs = 1_000, timeMs = 3_000, perHeadMs = 333),
            TransitionLaneDto(TransitionKind.DOWN, timeMs = 2_000),
        )
        fun assertDoubled() {
            assertEquals(listOf(lanes[0].copy(startMs = 2_000, timeMs = 6_000, perHeadMs = 670), lanes[1].copy(timeMs = 4_000)), lanesOf(q3))
            assertEquals(10_000, fadeOf(q3))
        }

        seedTransition(q3, 5_000, *lanes)
        client.edit(act, transitionOp("transitionStretch", q3, """{"toMs":4000}"""))
        assertDoubled()

        val entries = client.stackEntries(act)
        seedTransition(q3, 5_000, *lanes)
        val answer = client.edit(act, transitionOp("transitionStretch", q3, """{"toMs":8000,"fromEntryId":${entries.getValue(q1)}}"""))
        assertDoubled()
        assertEquals(5_000, answer.before.single().fadeDurationMs)

        assertTrue(client.edit(act, transitionOp("transitionStretch", q3, """{"toMs":8000,"fromEntryId":${entries.getValue(q1)}}""")).changed.isEmpty(), "it takes that already")

        client.edit(act, restoreOf(answer.before.single()))
        assertEquals(lanes.toList() to 5_000L, lanesOf(q3) to fadeOf(q3))
    }

    @Test
    fun `a cue with no lanes stretches by its fade alone, and a restore says whether to put the fade back`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(level("hex-1", 255)))
        seedTransition(q1, 5_000)
        val before = client.edit(act, transitionOp("transitionStretch", q1, """{"toMs":7500}""")).before.single()
        assertEquals(7_500, fadeOf(q1))
        client.edit(act, JsonObject(restoreOf(before) - "fadeDurationMs"))
        assertEquals(7_500, fadeOf(q1))
        client.edit(act, restoreOf(before))
        assertEquals(5_000, fadeOf(q1))
        client.edit(act, restoreOf(before.copy(fadeDurationMs = null)))
        assertEquals(null, fadeOf(q1))
        seedTransition(q1, 1_000)
        client.edit(act, transitionOp("transitionStretch", q1, """{"toMs":1010}"""))
        assertEquals(1_010, fadeOf(q1), "by a single step")
    }

    @Test
    fun `a dry run answers how long the transition would take from each cue, and writes nothing`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(level("hex-1", 0)))
        client.cue(act, "Q2", rows = listOf(level("hex-1", 255)))
        val q3 = client.cue(act, "Q3", rows = listOf(level("hex-1", 200)))
        seedTransition(q3, 2_000, TransitionLaneDto(TransitionKind.DOWN, timeMs = 4_000))
        val from = client.stackEntries(act).getValue(q1)
        val lanes = """"lanes":[{"kind":"UP","startMs":1000,"timeMs":6000}]"""

        assertEquals(4_000, client.edit(act, transitionOp("transitionSet", q3, "{$lanes}"), dryRun = true).transitions.single().lengthMs)
        val fromQ1 = client.edit(act, transitionOp("transitionSet", q3, """{$lanes,"fromEntryId":$from}"""), dryRun = true).transitions.single()
        assertEquals(from to 7_000L, fromQ1.fromEntryId to fromQ1.lengthMs)
        assertEquals(1, lanesOf(q3).size)
        assertTrue(client.edit(act, transitionOp("transitionSet", q3, "{$lanes}")).transitions.isEmpty(), "only a dry run is asked")
    }

    @Test
    fun `a cue in two places takes its transition from the place an op names, and one edit shows at both`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        client.cue(act, "Q1", rows = listOf(level("hex-1", 0)))
        val both = client.cue(act, "Q2", rows = listOf(level("hex-1", 200)))
        client.cue(other, "Q1", rows = listOf(level("hex-1", 255)))
        val there = transaction(state.database) {
            DaoCueStackEntry.new { stack = DaoCueStack[other]; cue = DaoCue[both]; ordinal = 10.0; cueNumber = "9" }.id.value
        }
        seedTransition(both, 1_000, TransitionLaneDto(TransitionKind.UP, timeMs = 4_000), TransitionLaneDto(TransitionKind.DOWN, timeMs = 2_000))

        client.edit(other, transitionOp("transitionStretch", both, """{"toMs":6000,"entryId":$there}"""))
        assertEquals(listOf<Long?>(12_000, 6_000), lanesOf(both).map { it.timeMs }, "down from full there: 2 s to 6 s")
        assertEquals(12_000, client.edit(act, transitionOp("transitionClear", both, """{"kind":"BEAM"}"""), dryRun = true).transitions.single().lengthMs)

        val wrong = client.editRaw(act, listOf(transitionOp("transitionStretch", both, """{"toMs":6000,"entryId":$there}""")))
        assertEquals(HttpStatusCode.BadRequest, wrong.status)
    }

    @Test
    fun `a transition op's problems are all named, and nothing is written`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val snap = client.cue(act, "Q1", rows = listOf(level("hex-1", 255)))
        val slow = client.cue(act, "Q2", rows = listOf(level("hex-1", 0)))
        val stray = client.cue(null, "Stray")
        seedTransition(slow, 1_000, TransitionLaneDto(TransitionKind.DOWN, timeMs = 1_000), TransitionLaneDto(TransitionKind.UP, timeMs = 500_000))
        val ops = listOf(
            transitionOp("transitionSet", slow, """{"lanes":[{"kind":"UP","startMs":-1,"timeMs":"5"},{"kind":"SIDEWAYS"}]}"""),
            transitionOp("transitionSet", slow, """{"lanes":[]}"""),
            transitionOp("transitionSet", slow, """{"lanes":[{"kind":"UP","timeMs":1},{"kind":"UP","timeMs":2}]}"""),
            transitionOp("transitionSet", stray, """{"lanes":[{"kind":"UP","timeMs":1}]}"""),
            transitionOp("transitionClear", slow, """{"target":{"type":"wall","key":"x"}}"""),
            transitionOp("transitionStretch", snap, """{"toMs":5000}"""),
            transitionOp("transitionStretch", slow, """{"toMs":0}"""),
            transitionOp("transitionStretch", slow, """{"toMs":9000}"""),
            transitionOp("transitionStretch", slow, """{"toMs":2000,"fromEntryId":999999}"""),
        )
        val resp = client.editRaw(act, ops)
        assertEquals(HttpStatusCode.BadRequest, resp.status)
        val refusal = resp.body<TimelineEditRefusal>()
        assertEquals(CODE_TIMELINE_EDIT_INVALID, refusal.code)
        assertEquals(3, refusal.problems.count { it.op == 0 }, refusal.error)
        assertEquals(ops.indices.toSet(), refusal.problems.mapTo(HashSet()) { it.op }, refusal.error)
        assertEquals(listOf<Long?>(1_000, 500_000), lanesOf(slow).map { it.timeMs })
    }

    @Test
    fun `transitionShape replaces the lanes, and gives a snap cue's times of their own`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(level("hex-1", 255)))
        fun shape(name: String) = transitionOp("transitionShape", q1, """{"shape":"$name"}""")

        seedTransition(q1, 2_000, TransitionLaneDto(TransitionKind.BEAM, hex1, timeMs = 100))
        val answer = client.edit(act, shape("LEAD_WITH_POSITION"))
        assertEquals(listOf(TransitionKind.UP, TransitionKind.COLOUR, TransitionKind.POSITION, TransitionKind.BEAM), lanesOf(q1).map { it.kind })
        assertEquals(TransitionLaneDto(TransitionKind.UP, startMs = 800), lanesOf(q1).first())
        assertEquals(2_000, fadeOf(q1))
        assertEquals(1, answer.before.single().transition.size)
        assertEquals(2_800, client.edit(act, shape("LEAD_WITH_POSITION"), dryRun = true).transitions.single().lengthMs)

        seedTransition(q1, null)
        client.edit(act, shape("LEAD_WITH_POSITION"))
        assertEquals(TransitionLaneDto(TransitionKind.UP, startMs = 2_000, timeMs = 5_000), lanesOf(q1).first())
        assertEquals(null, fadeOf(q1))

        seedTransition(q1, 590_000)
        val refusal = client.editRaw(act, listOf(shape("ROLL_ACROSS_HEADS"), shape("SPIRAL"))).body<TimelineEditRefusal>()
        assertEquals(listOf(0, 1), refusal.problems.map { it.op }, refusal.error)
        assertTrue("COLOUR_LAST" in refusal.problems.last().message, refusal.error)
        assertEquals(emptyList(), lanesOf(q1))
    }

    @Test
    fun `transitionCopy gives lanes, fade and curve to cues of other stacks, a shared one and a loose one, whatever they use`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        val from = client.cue(act, "Q1")
        val shared = client.cue(act, "Q2")
        val far = client.cue(other, "Q1")
        val loose = client.cue(null, "Loose")
        transaction(state.database) { DaoCueStackEntry.new { stack = DaoCueStack[other]; cue = DaoCue[shared]; ordinal = 10.0; cueNumber = "9" } }
        val lane = TransitionLaneDto(TransitionKind.POSITION, CueTargetDto("group", "elsewhere"), startMs = 700)
        seedTransition(from, 3_000, lane)
        transaction(state.database) { DaoCue[from].fadeCurve = "SINE_OUT" }
        fun copyTo(vararg cueIds: Int) = Json.parseToJsonElement("""{"op":"transitionCopy","fromCueId":$from,"cueIds":${cueIds.toList()}}""").jsonObject

        val answer = client.edit(act, copyTo(shared, far, loose, from))
        assertEquals(listOf(shared, far, loose), answer.changed)
        val timing = CueTiming(listOf(lane), 3_000, "SINE_OUT")
        assertEquals(listOf(timing, timing, timing), transaction(state.database) { listOf(shared, far, loose).map { DaoCue[it].timing } })
        assertTrue(client.edit(act, copyTo(shared, far)).changed.isEmpty())

        val before = answer.before.first()
        assertEquals(EasingCurve.LINEAR, before.fadeCurve)
        client.edit(act, *answer.before.map(::restoreOf).toTypedArray())
        val untimed = CueTiming(emptyList(), null, "LINEAR")
        assertEquals(listOf(untimed, untimed, untimed), transaction(state.database) { listOf(shared, far, loose).map { DaoCue[it].timing } })
        transaction(state.database) { DaoCue[shared].timing = timing.copy(curve = "QUAD_IN") }
        assertEquals(listOf(shared), client.edit(act, copyTo(shared)).changed, "the curve alone is a change")
        assertEquals("QUAD_IN", transaction(state.database) { DaoCue[shared].timing = timing.copy(curve = "QUAD_IN"); DaoCue[shared].fadeCurve })
        client.edit(act, JsonObject(restoreOf(before) - "fadeCurve"))
        assertEquals("QUAD_IN", transaction(state.database) { DaoCue[shared].fadeCurve })

        for (bad in listOf(copyTo(), copyTo(999_999), JsonObject(copyTo(far) + ("fromCueId" to JsonPrimitive(999_999))))) {
            assertEquals(HttpStatusCode.BadRequest, client.editRaw(act, listOf(bad)).status, "$bad")
        }
    }

    private suspend fun HttpClient.stackEntries(stackId: Int): Map<Int, Int> =
        get("$base/cue-stacks/$stackId").body<CueStackDetails>().cues.associate { it.id!! to it.entryId }

    private fun restoreOf(snapshot: TimelineCueSnapshotDto): JsonObject {
        val encoded = Json.encodeToJsonElement(snapshot).jsonObject
        return JsonObject(encoded + ("op" to JsonPrimitive("restore")))
    }
}
