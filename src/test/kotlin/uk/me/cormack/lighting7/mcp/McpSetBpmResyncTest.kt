package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.ai.ToolExecutionResult
import uk.me.cormack.lighting7.models.DaoSpeedMaster
import uk.me.cormack.lighting7.models.DaoSpeedMasters
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `set_bpm`'s `resync` (beat-timing plan D6): on its own or after a tempo, and refused on a follower. */
class McpSetBpmResyncTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }

    private fun call(arguments: String): ToolExecutionResult =
        runBlocking { tools.executeTool("set_bpm", Json.parseToJsonElement(arguments).jsonObject) }

    @Test
    fun `resync alone moves master 1's origin onto a beat`() {
        val result = call("""{"resync":true}""")
        assertTrue(result.success, result.description)
        assertTrue(Json.parseToJsonElement(result.result).jsonObject["resynced"]!!.jsonPrimitive.boolean)
        val origin = state.show.speedMasterBank.master1().originTick
        assertEquals(0L, Math.floorMod(origin - 1, 24L), "on a beat event, at $origin")
    }

    @Test
    fun `a tempo and a resync land together`() {
        val result = call("""{"bpm":100.0,"resync":true}""")
        assertTrue(result.success, result.description)
        assertEquals(100.0, state.show.speedMasterBank.master1().bpm.value)
        assertTrue("Resynced" in result.description, result.description)
    }

    @Test
    fun `neither a tempo nor a resync is refused`() {
        assertFalse(call("""{}""").success)
    }

    @Test
    fun `a bpm that is not a number is refused, not ignored`() {
        val result = call("""{"bpm":"fast","resync":true}""")
        assertFalse(result.success)
        assertTrue("bpm" in result.description, result.description)
    }

    @Test
    fun `hold without a bpm is refused`() {
        val result = call("""{"hold":true,"resync":true}""")
        assertFalse(result.success)
        assertTrue("hold" in result.description, result.description)
    }

    @Test
    fun `a follower's resync is refused, naming its leader`() {
        val uuid = transaction(state.database) {
            val master = DaoSpeedMaster
                .find { DaoSpeedMasters.masterIndex eq 2 }
                .single { it.project.id.value == projectId }
            master.followNum = 1
            master.followDen = 2
            master.uuid.toString()
        }
        state.show.reloadSpeedMasters()

        val result = call("""{"resync":true,"speedMasterUuid":"$uuid"}""")
        assertFalse(result.success)
        assertTrue("resync" in result.description, result.description)
    }
}
