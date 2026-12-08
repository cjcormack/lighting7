package uk.me.cormack.lighting7.plugins

import io.ktor.client.plugins.websocket.receiveDeserialized
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.createWsClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.reflect.KClass
import kotlin.test.assertTrue

/**
 * The one-snapshot rule (backend sweep F5, documented in `docs/websocket-engineering.md`
 * §"Snapshot rule"): a client should be able to render the desk from the connect burst alone,
 * without sending a single request message.
 *
 * This is a guard test, not a coverage test. The rule keeps getting broken in the same two
 * silent ways, and neither is visible in a unit test:
 *
 *  - a family whose snapshot rides a **replay-1 `MutableSharedFlow`**, which has nothing to
 *    replay on a desk where the thing has never happened — no effect ever added, nothing ever
 *    parked, no project ever switched. This test runs on exactly that desk: a freshly seeded
 *    project where none of those has happened.
 *  - a family whose connect frame was suppressed by a `.drop(1)` meant for a replayed event.
 *
 * Driven over a real socket rather than asserted on the setup functions, for the same reason
 * `CueRunStateBroadcastTest` is: a message missing from the `OutMessage` polymorphic scope
 * serializes fine in isolation and closes the socket in production.
 */
class WsConnectSnapshotTest : RouteIntegrationTest() {

    private val required: List<KClass<out OutMessage>> = listOf(
        ChannelStateOutMessage::class,
        UniversesStateOutMessage::class,
        ChannelMappingStateOutMessage::class,
        ParkStateOutMessage::class,
        FxStateOutMessage::class,
        ProjectStateOutMessage::class,
        ProgrammerStateOutMessage::class,
        // Provenance is the one family whose live flow deliberately stays a replay-1 SharedFlow
        // (content-equal frames are a real signal there), so its connect frame is an explicit
        // push and nothing else would catch its loss.
        ProvenanceStateOutMessage::class,
        SpeedMastersStateOutMessage::class,
        SurfaceBankStateOutMessage::class,
        SurfaceScalerStateOutMessage::class,
        SurfaceDevicesStateOutMessage::class,
        // Registered in the machine band, before the warm-up gate — this is the guard that it
        // stayed there. A windows registry in the show band would announce nothing until the
        // desk was warm (multi-screen plan §10).
        WindowsStateOutMessage::class,
        // The hand, in the show band beside the selection. Empty on a fresh desk, which is exactly
        // the case a replay-1 SharedFlow would have nothing to say about.
        HandStateOutMessage::class,
        // Lighting7 Cloud (cloud-p0 plan D14), machine band, admin sockets only — and a zero-user
        // desk's socket is one.
        CloudStateOutMessage::class,
        // The remote sessions waiting for an admin (cloud-p1 plan D13), machine band, admin sockets on
        // the desk's own listener: empty on a fresh desk, which is still what every window's toasts read.
        RemoteSessionPendingOutMessage::class,
        // OSC in (OSC plan §3 "Wire"), machine band, every socket on the desk's own listener: off on a
        // fresh desk, which is still what the OSC tab starts from.
        OscStateOutMessage::class,
        // Art-Net controller reachability (cloud-p3 plan D4), machine band, every socket: not polling
        // on a test desk, which is still what the Universes settings start from.
        ArtNetReachabilityOutMessage::class,
        // Scenery, in the show band: on a desk where nothing has gone yet its frame names no
        // element, and that empty frame is still what a Stage view starts from.
        SceneryStateOutMessage::class,
        // The programmer's scenery (scenery-programmer plan D1), a StateFlow: an empty overlay is
        // still a real state — "nothing held" — and the rail's Scenery band starts from it.
        ProgrammerSceneryStateOutMessage::class,
        // The programmer's tempos, likewise: an empty list is "nothing held", and the rail starts from it.
        ProgrammerTempoStateOutMessage::class,
        // The arm, in the show band: on a fresh desk it is disarmed with no tube holding a cartridge,
        // and that is still the frame every window's ARMED chip and cannon panel start from.
        EffectsArmedOutMessage::class,
        // The hold (venue plan session 6), in the show band: a standalone show's frame says nothing is
        // held, and that is still what every window's banner and Blind chip start from.
        VenueHoldOutMessage::class,
        // The grand master (venue-visit S5), a StateFlow following the live show: at full on a fresh
        // desk, which is still the level every Grand Master panel starts from.
        GrandMasterStateOutMessage::class,
        // The programmer's history (undo plan §3.7), a StateFlow hosted on State: empty on a fresh desk,
        // which is still what the action bar's Undo and Redo start from.
        HistoryStateOutMessage::class,
        // Each stack's FX amount (effects plan D10), a StateFlow following the live show: on a fresh
        // desk no stack is below full, and that empty frame is still what every FX size slider starts from.
        StackFxAmountStateOutMessage::class,
        // Move in dark (move-in-dark plan session 2), a StateFlow following the live show: on a fresh
        // desk no head moves, and that empty frame is still what every Dark chip starts from.
        MoveInDarkStateOutMessage::class,
        // Show time, a StateFlow following the live show: on a fresh desk the
        // show is stopped, and that frame is still what every show-time chip starts from.
        ShowTimeStateOutMessage::class,
        // The cue holds (cue model plan §3.4), a StateFlow hosted on State: on a fresh desk nothing
        // is held, and that empty frame is still what every cue pad's and cue slot's ring starts from.
        CueHoldsStateOutMessage::class,
        // The located targets, a StateFlow following the live show: on a fresh desk nothing is
        // located, and that empty frame is still what every Locate button starts from.
        LocateStateOutMessage::class,
        // The check (phone-views plan §3), a StateFlow following the live show: on a fresh desk no
        // check runs, and that frame is still what every Check chip and phone starts from.
        CheckStateOutMessage::class,
        // Recent values (programmer-fixes plan D16), a StateFlow following the live show: on a fresh
        // desk every list is empty, and that empty frame is still what every Recent band starts from.
        RecentValuesStateOutMessage::class,
    )

    @Test
    fun `every stateful family pushes its snapshot on connect, unasked`() = testApplication {
        mountTestApp(state)
        val client = createWsClient()

        client.webSocket("/api") {
            val seen = mutableListOf<OutMessage>()
            // Each family's snapshot is launched in its own coroutine, so the burst has no
            // fixed order and no fixed tail frame to stop on. Read until every family has been
            // seen, bounded by a timeout rather than a frame count: a missing snapshot means the
            // read blocks, and the timeout is what turns that into a legible assertion failure
            // instead of the 60 s per-test cap.
            withTimeoutOrNull(20_000) {
                while (required.any { cls -> seen.none(cls::isInstance) }) {
                    seen += receiveDeserialized<OutMessage>()
                }
            }

            val missing = required.filterNot { cls -> seen.any(cls::isInstance) }
            assertTrue(
                missing.isEmpty(),
                "no connect snapshot for ${missing.map { it.simpleName }} — a client would have " +
                    "to ask for it, which the one-snapshot rule says it must not have to. " +
                    "Saw: ${seen.map { it::class.simpleName }.distinct()}",
            )
        }
    }
}
