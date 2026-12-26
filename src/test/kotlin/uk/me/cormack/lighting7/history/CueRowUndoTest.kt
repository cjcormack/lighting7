package uk.me.cormack.lighting7.history

import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import uk.me.cormack.lighting7.sync.ProjectExporter
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Back-to-here over a cue's local rows: a Timeline cell turned off deletes its row, and turned on again
 * writes one with a new uuid, so one cell's edits make and delete several records.
 */
class CueRowUndoTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun snapshot() =
        ProjectExporter(state).exportRecords(projectId).images.mapValues { (_, image) -> image.hash to image.rowId }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpClient.ok(path: String, body: String): HttpResponse =
        post("$base$path") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.also { assertTrue(it.status.value in 200..299, "$path: ${it.status} ${it.bodyAsText()}") }

    /** Three pairs of presses of one palette on one cell of a cue, then back to the first of them, then all of them again. */
    private fun backOverThreePairs(startsOn: Boolean) = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        LocateTestSupport.seedHex(state, projectId, "ring", 25)
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val palette = client.ok(
            "/palettes",
            """{"name":"Lilac","rows":[{"targetType":"deferred","targetKey":"","attribute":"rgbColour","value":"#8f7bff"}]}""",
        ).json()
        val lilac = "pal:" + palette["uuid"]!!.jsonPrimitive.content
        val paletteId = palette["id"]!!.jsonPrimitive.int
        val stack = client.ok("/cue-stacks", """{"name":"Act 1"}""").json()["id"]!!.jsonPrimitive.int
        val rows = listOf("hex-1", "hex-2", "ring")
            .flatMap { listOf(Triple(it, "dimmer", "200"), Triple(it, "rgbColour", lilac)) }
            .filter { (key, attribute) -> startsOn || key != "ring" || attribute != "rgbColour" }
            .joinToString(",") { (key, attribute, value) ->
                """{"targetType":"fixture","targetKey":"$key","attribute":"$attribute","value":"$value"}"""
            }
        val cue = client.ok("/cues", """{"name":"Q1","cueStackId":$stack,"attributeAssignments":[$rows]}""").json()["id"]!!.jsonPrimitive.int
        val before = snapshot()

        repeat(6) { press ->
            val op = if ((press % 2 == 0) == startsOn) "layerOff" else "layerOn"
            client.ok(
                "/cue-stacks/$stack/timeline/edit",
                """{"ops":[{"op":"$op","cueId":$cue,"source":{"kind":"PALETTE","id":$paletteId},"target":{"type":"fixture","key":"ring"}}]}""",
            )
        }
        val after = snapshot().mapValues { (_, image) -> image.first }
        val sixth = state.history.entries(projectId)[5].id

        val answer = client.ok("/history/undo", """{"entryId":"$sixth","backToHere":true,"confirm":true}""").json()
        assertEquals(6, answer["undone"]!!.jsonArray.size)
        assertEquals(before, snapshot(), "the rows the cue had, and no other")

        repeat(6) { client.ok("/history/redo", "{}") }
        assertEquals(after, snapshot().mapValues { (_, image) -> image.first }, "and each press redone in turn")
    }

    @Test
    fun `back to here over a cell turned off and on again leaves its one row`() = backOverThreePairs(startsOn = true)

    @Test
    fun `back to here over a cell turned on and off again leaves no row`() = backOverThreePairs(startsOn = false)
}
