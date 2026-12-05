package uk.me.cormack.lighting7.plugins

import io.ktor.client.plugins.websocket.sendSerialized
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.testing.testApplication
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.show.CheckDirection
import uk.me.cormack.lighting7.show.CheckListing
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.awaitOfType
import uk.me.cormack.lighting7.testsupport.createWsClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `check.state` and `check.level` over a real socket (phone-views plan §3, D17). */
class CheckSocketTest : RouteIntegrationTest() {
    private val controller get() = state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController

    @Test
    fun `the state reaches every socket, the level drags, and a closing socket changes nothing`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        val show = state.show

        createWsClient().webSocket("/api") {
            val connect = awaitOfType<CheckStateOutMessage>()
            assertFalse(connect.check.active, "no check on a fresh desk")
            assertEquals(projectId, connect.check.projectId)

            show.checkManager.start(show.checkRig, "Chris", at = null) { _, _ -> CheckListing(listOf("hex-a")) }
            show.checkManager.step(show.checkRig, CheckDirection.NEXT)
            awaitOfType<CheckStateOutMessage> { it.check.current == "hex-a" }

            sendSerialized<InMessage>(CheckLevelInMessage(100))
            val dragged = awaitOfType<CheckStateOutMessage> { it.check.level == 100 }
            assertEquals("Chris", dragged.check.startedBy)
        }

        assertTrue(show.checkManager.state.value.active, "the check outlives the socket")
        assertEquals(100, controller.getEffectiveValue(1).toInt(), "and the fixture stays up")
    }

    @Test
    fun `the Blackout re-sends the state with its reason`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        val show = state.show
        show.checkManager.start(show.checkRig, "Chris", at = null) { _, _ -> CheckListing(listOf("hex-a")) }

        createWsClient().webSocket("/api") {
            awaitOfType<CheckStateOutMessage> { it.check.active && it.check.reasons.isEmpty() }
            show.globalScalerState.setBlackout(true)
            awaitOfType<CheckStateOutMessage> { it.check.reasons == listOf("BLACKOUT") }
            show.globalScalerState.setBlackout(false)
            awaitOfType<CheckStateOutMessage> { it.check.reasons.isEmpty() }
        }
    }
}
