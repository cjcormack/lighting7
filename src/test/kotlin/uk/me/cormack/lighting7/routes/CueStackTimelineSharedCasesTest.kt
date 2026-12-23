package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Test
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.PaletteFxDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals

/**
 * The desk's side of the shared Timeline cases (ui-latency plan P4):
 * `src/test/resources/stackTimeline/edits.fixture.json` run through `timeline/edit`. The window's own
 * working-out of the same edits runs them in `frontend/src/lib/stackTimeline/predict.test.ts`.
 */
class CueStackTimelineSharedCasesTest : RouteIntegrationTest() {

    @Serializable
    private data class Vector(
        val about: String,
        val fixtures: List<RigFixture>,
        val groups: List<RigGroup>,
        val palettes: List<Palette>,
        val looks: List<String>,
        val elements: List<String>,
        val cases: List<Case>,
    )

    @Serializable
    private data class RigFixture(val key: String, val type: String, val cells: List<String> = emptyList())

    @Serializable
    private data class RigGroup(val name: String, val members: List<String>)

    @Serializable
    private data class Palette(val name: String, val family: String, val rows: List<Row> = emptyList(), val fx: Fx? = null)

    @Serializable
    private data class Row(val on: String? = null, val attribute: String, val value: String)

    @Serializable
    private data class Fx(val on: String = "", val fxType: String, val family: String, val attribute: String, val cycle: Double = 1.0)

    @Serializable
    private data class Case(val name: String, val cues: List<Cue>, val steps: List<Step>)

    @Serializable
    private data class Cue(val name: String, val layers: List<Layer> = emptyList(), val fx: List<Fx> = emptyList())

    @Serializable
    private data class Layer(
        val look: String? = null,
        val palette: String? = null,
        val on: List<String> = emptyList(),
        val amount: Double = 1.0,
        val blendMode: String = "OVERRIDE",
        val attributeMask: String? = null,
        val delayMs: Long? = null,
    )

    @Serializable
    private data class Step(
        val ops: List<JsonObject>,
        val changed: List<String> = emptyList(),
        val released: List<String> = emptyList(),
        val after: Map<String, List<String>> = emptyMap(),
    )

    private val base get() = "/api/rest/projects/$projectId"

    private fun targetOf(spelled: String) = CueTargetDto(spelled.substringBefore(':'), spelled.substringAfter(':'))

    private suspend inline fun <reified T> HttpClient.create(path: String, crossinline body: HttpRequestBuilder.() -> Unit): T =
        post("$base/$path") {
            contentType(ContentType.Application.Json)
            body()
        }.also { assertEquals(HttpStatusCode.Created, it.status, "$path: ${it.bodyAsText()}") }.body()

    /** The records the cases name, each by its name. */
    private class Records(val palettes: Map<String, Int>, val looks: Map<String, Int>, val elements: Map<String, String>)

    private suspend fun HttpClient.seed(vector: Vector): Records {
        vector.fixtures.forEachIndexed { i, fixture ->
            LocateTestSupport.seedFixture(state, projectId, fixture.type, fixture.key, 1 + i * 20)
        }
        for (group in vector.groups) LocateTestSupport.seedGroup(state, projectId, group.name, *group.members.toTypedArray())
        state.show.fixtures.patchListChanged()
        return Records(
            palettes = vector.palettes.associate { palette ->
                val rows = palette.rows.map { row ->
                    val target = row.on?.let(::targetOf)
                    PaletteRowDto(target?.type ?: DEFERRED_TARGET_TYPE, target?.key ?: "", row.attribute, row.value)
                }
                val fx = palette.fx?.let { PaletteFxDto(it.fxType, it.family, it.attribute, cycle = it.cycle, blendMode = "OVERRIDE", order = "NORMAL") }
                val made = create<PaletteDto>("palettes") { setBody(PaletteInput(name = palette.name, rows = rows, fx = fx)) }
                assertEquals(palette.family, made.family)
                palette.name to made.id
            },
            looks = vector.looks.associateWith { name ->
                create<LookDetails>("looks") {
                    setBody(CreateLookRequest(name = name, rows = listOf(LookRowDto("fixture", "hex-1", "dimmer", "200"))))
                }.id
            },
            elements = vector.elements.associateWith { name ->
                create<StageElementDto>("stage-elements") {
                    setBody(buildJsonObject {
                        put("name", name); put("kind", "DRAPE"); put("layer", "VENUE")
                        put("widthM", 8.0); put("depthM", 0.1); put("heightM", 5.0)
                        putJsonObject("params") { put("role", "TABS"); put("operation", "DRAW"); putJsonObject("states") { put("open", 1.0) } }
                    })
                }.uuid
            },
        )
    }

    /** One case's stack: its cues by name, and its ops' names turned into the wire's ids. */
    private inner class Stack(val records: Records, val stackId: Int, val cues: Map<String, Int>) {
        private val names = cues.entries.associate { (name, id) -> id to name }
        private val layerLetters = LinkedHashMap<Int, String>()

        suspend fun read(client: HttpClient): CueStackTimelineDto = client.get("$base/cue-stacks/$stackId/timeline").body()

        fun nameOf(cueId: Int) = names.getValue(cueId)

        private fun entryOf(timeline: CueStackTimelineDto, cue: String) = timeline.entries.single { it.cueId == cues[cue] }

        fun wire(value: JsonElement, timeline: CueStackTimelineDto, key: String = "", kind: String? = null): JsonElement = when (value) {
            is JsonArray -> JsonArray(value.map { wire(it, timeline, key) })
            is JsonObject -> {
                val recordKind = (value["kind"] as? JsonPrimitive)?.content
                JsonObject(value.mapValues { (k, v) -> wire(v, timeline, k, recordKind) })
            }
            is JsonPrimitive -> {
                val name = value.content
                val (cue, at) = name.substringBefore('/') to name.substringAfter('/', "")
                when (key) {
                    "cueId", "cueIds" -> JsonPrimitive(cues.getValue(name))
                    "id" -> JsonPrimitive((if (kind == "LOOK") records.looks else records.palettes).getValue(name))
                    "elementUuid" -> JsonPrimitive(records.elements.getValue(name))
                    "target", "targets" -> targetOf(name).let { target -> buildJsonObject { put("type", target.type); put("key", target.key) } }
                    "layerId", "settingsFrom" -> JsonPrimitive(entryOf(timeline, cue).layers.single { it.rank == at.toInt() && !it.reference }.id)
                    "fxUuid", "fromFxUuid" -> JsonPrimitive(entryOf(timeline, cue).fx[at.toInt()].uuid)
                    else -> value
                }
            }
        }

        /** The stack as `after` writes it. */
        fun written(timeline: CueStackTimelineDto): Map<String, List<String>> {
            val runs = LinkedHashMap<String, String>()
            val elementNames = records.elements.entries.associate { (name, uuid) -> uuid to name }
            fun state(state: JsonObject) = state.entries.joinToString(" ") { (k, v) -> "$k ${number((v as JsonPrimitive).content.toDouble())}" }
            return timeline.entries.associate { entry ->
                val lines = entry.layers.map { layer ->
                    val id = if (layer.reference) "rows" else "#${layerLetters.getOrPut(layer.id) { letter(layerLetters.size) }}"
                    val on = if (layer.source.kind == "LOOK") "" else " on ${layer.targets.joinToString(" ") { "${it.type}:${it.key}" }.ifEmpty { "its own" }} (${layer.heads.sorted().joinToString(" ")})"
                    val settings = listOfNotNull(
                        number(layer.amount).takeIf { layer.amount != 1.0 },
                        layer.blendMode.takeIf { it != "OVERRIDE" },
                        layer.attributeMask,
                        "stomp".takeIf { layer.stomp },
                        "timed ${layer.delayMs}".takeIf { layer.timed },
                        "off".takeIf { !layer.enabled },
                    )
                    (listOf("${layer.rank} ${layer.source.name} $id$on") + settings).joinToString(", ")
                } + entry.fx.map { fx ->
                    val run = fx.runUuid?.let { runs.getOrPut(it) { letter(runs.size) } } ?: "none"
                    "${fx.fxType} ${fx.attribute} on ${fx.targetType}:${fx.targetKey} (${fx.heads.sorted().joinToString(" ")}), cycle ${number(fx.settings.cycle)}, run $run"
                } + entry.scenery.map { "${elementNames[it.elementUuid]} to ${state(it.state)}${it.transitionMs?.let { ms -> " in $ms" }.orEmpty()}" } +
                    entry.trackedScenery.map { "${elementNames[it.elementUuid]} still ${state(it.state)} from ${it.fromCueId?.let(::nameOf) ?: "the set"}" }
                nameOf(entry.cueId!!) to lines
            }.filterValues { it.isNotEmpty() }
        }
    }

    private fun letter(index: Int) = ('a' + index).toString()

    private fun number(value: Double) = value.toString().removeSuffix(".0")

    @Test
    fun `the desk writes every shared case as it says`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val text = checkNotNull(javaClass.getResource("/stackTimeline/edits.fixture.json")) { "the shared cases are missing" }.readText()
        val vector = Json.decodeFromString<Vector>(text)
        val records = client.seed(vector)
        for (case in vector.cases) {
            val stackId = client.create<CueStackDetails>("cue-stacks") { setBody(NewCueStack(name = case.name)) }.id
            val cues = case.cues.associate { cue ->
                cue.name to client.create<CueDetails>("cues") {
                    setBody(NewCue(
                        name = "${case.name} ${cue.name}",
                        cueStackId = stackId,
                        layers = cue.layers.map { layer ->
                            CueLayerDto(
                                lookId = layer.look?.let(records.looks::getValue),
                                paletteId = layer.palette?.let(records.palettes::getValue),
                                targets = layer.on.map(::targetOf),
                                amount = layer.amount,
                                blendMode = layer.blendMode,
                                attributeMask = layer.attributeMask,
                                delayMs = layer.delayMs,
                            )
                        },
                        adHocFx = cue.fx.map { fx ->
                            val target = targetOf(fx.on)
                            CueAdHocFxDto(
                                targetType = target.type, targetKey = target.key, fxType = fx.fxType, family = fx.family,
                                attribute = fx.attribute, cycle = fx.cycle, blendMode = "OVERRIDE", order = "NORMAL",
                            )
                        },
                    ))
                }.id
            }
            val stack = Stack(records, stackId, cues)
            stack.written(stack.read(client))
            case.steps.forEachIndexed { index, step ->
                val at = "${case.name}, step ${index + 1}"
                val before = stack.read(client)
                val response = client.post("$base/cue-stacks/$stackId/timeline/edit") {
                    contentType(ContentType.Application.Json)
                    setBody(buildJsonObject { put("ops", JsonArray(step.ops.map { stack.wire(it, before) })) })
                }
                assertEquals(HttpStatusCode.OK, response.status, "$at: ${response.bodyAsText()}")
                val answer = response.body<TimelineEditResponse>()
                val after = stack.written(stack.read(client))
                assertEquals(step.after, after, at)
                assertEquals(step.changed, answer.changed.map(stack::nameOf).sorted(), "$at: changed")
                assertEquals(step.released, answer.released.map { "${it.source.name} in ${stack.nameOf(it.cueId)}" }.sorted(), "$at: released")
            }
        }
    }
}
