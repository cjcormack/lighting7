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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** `check.state`, `check.level` and `check.nudge` over a real socket (phone-views plan §3, D17, D21). */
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
    fun `the pad's nudge moves the fixture up, and a frame for another project, fixture or locate moves nothing`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "martin-mac-250-mode-4", "mac-1", 1)
        val show = state.show
        show.checkManager.start(show.checkRig, "Chris", at = null) { _, _ -> CheckListing(listOf("mac-1")) }
        show.checkManager.step(show.checkRig, CheckDirection.NEXT)

        createWsClient().webSocket("/api") {
            val pad = assertNotNull(awaitOfType<CheckStateOutMessage> { it.check.current == "mac-1" }.check.pad)
            val pan = pad.pan.locate
            val tilt = pad.tilt.locate
            sendSerialized<InMessage>(CheckNudgeInMessage(projectId + 1, "mac-1", 9.0, 9.0, pan, tilt))
            sendSerialized<InMessage>(CheckNudgeInMessage(projectId, "mac-2", 8.0, 8.0, pan, tilt))
            sendSerialized<InMessage>(CheckNudgeInMessage(projectId, "mac-1", 7.0, 7.0, pan + 1, tilt))
            sendSerialized<InMessage>(CheckNudgeInMessage(projectId, "mac-1", 3.0, -2.0, pan, tilt))
            val nudged = awaitOfType<CheckStateOutMessage> { it.check.nudge != null }
            assertEquals(3.0, nudged.check.nudge?.pan, "only the frame for the project on the rig, the fixture up and its locate lands")
            assertEquals(-2.0, nudged.check.nudge?.tilt)
        }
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
