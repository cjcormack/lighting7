package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.testing.testApplication
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Test
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The desk's side of the shared stack cases (ui-latency plan P4):
 * `src/test/resources/cueStack/edits.fixture.json` run through the stack and cue routes, each edit asking
 * for the stacks it leaves (`after=stacks`). The window's own working-out of the same edits runs them in
 * `frontend/src/lib/showEdits/showEdits.test.ts`.
 */
class CueStackEditSharedCasesTest : RouteIntegrationTest() {

    @Serializable
    private data class Vector(val about: String, val cases: List<Case>, val settings: List<Settings>)

    @Serializable
    private data class Case(
        val name: String,
        val stacks: Map<String, List<String>>,
        val edit: JsonObject,
        val asks: Neighbours? = null,
        val leaves: Map<String, List<String>>,
    )

    @Serializable
    private data class Neighbours(val previous: String?, val next: String?)

    @Serializable
    private data class Settings(val name: String, val saves: List<JsonObject>, val leaves: JsonObject)

    private val base get() = "/api/rest/projects/$projectId"

    private suspend fun HttpClient.send(method: HttpMethod, path: String, body: JsonObject? = null): HttpResponse =
        request("$base/$path") {
            this.method = method
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }

    private suspend inline fun <reified T> HttpClient.make(path: String, body: JsonObject): T =
        send(HttpMethod.Post, path, body).also { assertEquals(HttpStatusCode.Created, it.status, "$path: ${it.bodyAsText()}") }.body()

    private suspend fun HttpClient.stacks(): List<CueStackDetails> = get("$base/cue-stacks").body()

    /** A case's stacks as the routes made them. */
    private inner class Made(val stackIds: Map<String, Int>, val stacks: List<CueStackDetails>) {
        private fun entry(name: String): Pair<Int, CueStackCueEntry> =
            stacks.filter { it.id in stackIds.values }.firstNotNullOf { s -> s.cues.find { it.name == name }?.let { s.id to it } }

        private fun entryIds(edit: JsonObject) = edit.getValue("entries").jsonArray.map { entry(it.jsonPrimitive.content).second.entryId }

        suspend fun send(client: HttpClient, edit: JsonObject): HttpResponse {
            fun text(key: String) = edit.getValue(key).jsonPrimitive.content
            val stack = "cue-stacks/${stackIds.values.first()}"
            fun at(key: String) = entry(text(key))
            fun to() = stackIds.getValue(text("to"))
            val after = "after=stacks"
            return when (val op = text("op")) {
                "number" -> {
                    val (stackId, row) = at("cue")
                    client.send(HttpMethod.Patch, "cue-stacks/$stackId/entries/${row.entryId}?$after", buildJsonObject {
                        put("cueNumber", edit["number"] ?: JsonNull)
                        edit["placement"]?.let { put("placement", it) }
                    })
                }
                "order" -> client.send(HttpMethod.Post, "$stack/reorder?$after", buildJsonObject { putJsonArray("entryIds") { entryIds(edit).forEach { add(it) } } })
                "sort" -> client.send(HttpMethod.Post, "$stack/sort-by-cue-number?$after")
                "renumber" -> client.send(HttpMethod.Post, "$stack/renumber?$after", buildJsonObject {
                    putJsonArray("entryIds") { entryIds(edit).forEach { add(it) } }
                    put("start", edit.getValue("start")); put("step", edit.getValue("step"))
                })
                "remove" -> at("entry").let { (stackId, row) -> client.send(HttpMethod.Delete, "cue-stacks/$stackId/entries/${row.entryId}?$after") }
                "delete" -> client.send(HttpMethod.Post, "cues/delete?$after", buildJsonObject {
                    putJsonArray("cueIds") { edit.getValue("cues").jsonArray.forEach { add(entry(it.jsonPrimitive.content).second.id) } }
                    put("force", true)
                })
                "addMarker" -> client.send(HttpMethod.Post, "$stack/markers?$after", buildJsonObject { put("label", text("label")) })
                "renameMarker" -> client.send(HttpMethod.Put, "$stack/markers/${at("entry").second.entryId}?$after", buildJsonObject { put("label", text("label")) })
                "removeMarker" -> client.send(HttpMethod.Delete, "$stack/markers/${at("entry").second.entryId}?$after")
                "duplicate" -> at("cue").let { (stackId, row) ->
                    client.send(HttpMethod.Post, "cues/${row.id}/duplicate?$after", buildJsonObject { put("stackId", stackId); put("entryId", row.entryId) })
                }
                "add" -> client.send(HttpMethod.Post, "cue-stacks/${to()}/add-cue?$after", buildJsonObject { put("cueId", at("cue").second.id) })
                "move" -> at("entry").let { (stackId, row) ->
                    client.send(HttpMethod.Post, "cue-stacks/$stackId/entries/${row.entryId}/move?$after", buildJsonObject { put("toStackId", to()) })
                }
                else -> error("No $op")
            }
        }

        /** The case's stacks in [all], as the fixture spells them. */
        fun spelled(all: List<CueStackDetails>): Map<String, List<String>> =
            stackIds.mapValues { (_, id) -> spell(all.single { it.id == id }.cues) }
    }

    private fun spell(rows: List<CueStackCueEntry>): List<String> = rows.map { row ->
        when {
            row.cueType == "MARKER" -> "-- ${row.name}"
            row.cueNumber == null -> row.name
            row.cueNumberAuto -> "${row.name} (${row.cueNumber})"
            else -> "${row.name} ${row.cueNumber}"
        }
    }

    private suspend fun HttpClient.makeStacks(case: Case, mark: String): Made {
        val stackIds = case.stacks.mapValues { (name, rows) ->
            val stackId = make<CueStackDetails>("cue-stacks", buildJsonObject { put("name", "$name $mark"); put("loop", false) }).id
            for (row in rows) {
                if (row.startsWith("-- ")) {
                    make<CueStackCueEntry>("cue-stacks/$stackId/markers", buildJsonObject { put("label", row.removePrefix("-- ")) })
                    continue
                }
                val number = TYPED.find(row)?.groupValues?.get(1)
                val cueId = make<CueDetails>("cues", buildJsonObject { put("name", number?.let { row.removeSuffix(" $it") } ?: row); put("cueStackId", stackId) }).id
                if (number == null) continue
                val entryId = stacks().single { it.id == stackId }.cues.single { it.id == cueId }.entryId
                val typed = send(HttpMethod.Patch, "cue-stacks/$stackId/entries/$entryId", buildJsonObject { put("cueNumber", number) })
                assertTrue(typed.status.isSuccess(), typed.bodyAsText())
            }
            stackId
        }
        return Made(stackIds, stacks())
    }

    private val vector: Vector = Json.decodeFromString(
        checkNotNull(javaClass.getResource("/cueStack/edits.fixture.json")) { "the shared cases" }.readText(),
    )

    @Test
    fun `each shared edit leaves the stacks the fixture says, and answers them`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        vector.cases.forEachIndexed { i, case ->
            val made = client.makeStacks(case, "#$i")
            val answer = made.send(client, case.edit)
            val text = answer.bodyAsText()
            if (case.asks != null) {
                assertEquals(HttpStatusCode.Conflict, answer.status, "${case.name}: $text")
                val refusal = Json.parseToJsonElement(text).jsonObject
                fun side(key: String) = refusal[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
                assertEquals(case.asks, Neighbours(side("previous"), side("next")), case.name)
            } else {
                assertTrue(answer.status.isSuccess(), "${case.name}: ${answer.status} $text")
                val after = checkNotNull(answer.body<ShowEditAnswer>().stacks) { "${case.name}: $text" }
                val changed = after.changed.associateBy { it.id }
                // What the answer names, over what the window had, is the whole of what the edit left.
                assertEquals(case.leaves, made.spelled(made.stacks.map { changed[it.id] ?: it }), "${case.name}, answered")
                assertEquals(client.stacks().map { StackPlaceDto(it.id, it.sortOrder) }, after.order, case.name)
            }
            assertEquals(case.leaves, made.spelled(client.stacks()), "${case.name}, stored")
        }
    }

    @Test
    fun `each shared save leaves the settings the fixture says, and answers them`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        for (case in vector.settings) {
            val stackId = client.make<CueStackDetails>("cue-stacks", case.saves.first()).id
            for (input in case.saves.drop(1)) {
                val answer = client.send(HttpMethod.Put, "cue-stacks/$stackId?after=stacks", input)
                assertTrue(answer.status.isSuccess(), "${case.name}: ${answer.bodyAsText()}")
                assertEquals(client.stacks().single { it.id == stackId }, answer.body<ShowEditAnswer>().stacks!!.changed.single(), case.name)
            }
            val stored = Json.encodeToJsonElement(client.stacks().single { it.id == stackId }).jsonObject
            // A field at its default is not sent.
            assertEquals(case.leaves.toMap(), case.leaves.keys.associateWith { stored[it] ?: JsonPrimitive(false) }, case.name)
            client.send(HttpMethod.Delete, "cue-stacks/$stackId")
        }
    }

    private companion object {
        val TYPED = Regex(" (\\d[\\d.]*)$")
    }
}
