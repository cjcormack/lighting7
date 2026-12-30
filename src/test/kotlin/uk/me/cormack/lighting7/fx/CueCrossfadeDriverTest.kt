package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Test
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.show.Fixtures
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A fade's tick already under way as its cues are taken from it writes nothing to them afterwards. */
class CueCrossfadeDriverTest {
    private lateinit var ticker: Thread
    private val executor = Executors.newSingleThreadExecutor { task -> Thread(task).also { ticker = it } }
    private val scope = CoroutineScope(executor.asCoroutineDispatcher())
    private val now = AtomicLong(1_000)

    private val engine = ProgrammerStore().let { store ->
        FxEngine(
            fixtures = Fixtures().apply {
                register {
                    val universe = Universe(0, 0)
                    addController(MockDmxController(universe))
                    addFixture(HexFixture(universe, "hex", "Hex", 1))
                }
            },
            speedMasters = SpeedMasterBank(),
            programmerStore = store,
            layerResolver = LayerResolver(CueAssignmentResolver(), store),
        )
    }
    private val driver = CueCrossfadeDriver(engine, now::get)

    @After
    fun stopTicking() {
        scope.cancel()
        executor.shutdown()
    }

    private fun publish(cueId: Int, weight: Double) = engine.cueLayer.setAssignments(
        cueId,
        listOf(
            CueAssignmentResolver.Assignment(
                cueId = cueId, priority = cueId, fadeWeight = 1.0, targetKey = "hex", targetIsGroup = false,
                attribute = "dimmer", category = AttributeCategory.DIMMER,
                value = CueAssignmentResolver.AttributeValue.Slider(200u),
            ),
        ),
        weight = weight,
    )

    private fun fade() {
        publish(OUT, 1.0)
        publish(IN, 0.0)
        driver.start(STACK, OUT, IN, 1_000, EasingCurve.LINEAR, scope)
    }

    private fun release() {
        publish(OUT, 1.0)
        driver.startRelease(STACK, mapOf(OUT to 1.0), 1_000, EasingCurve.LINEAR, scope)
    }

    /** Run [act] with a tick waiting to publish, then let that tick finish. */
    private fun duringATick(act: () -> Unit) {
        engine.cueLayer.locked {
            now.addAndGet(400)
            val deadline = System.currentTimeMillis() + 10_000
            while (ticker.state != Thread.State.BLOCKED) {
                assertTrue(System.currentTimeMillis() < deadline, "no tick came")
                Thread.sleep(1)
            }
            act()
        }
        executor.submit {}.get()
    }

    private fun putAtFull(cueId: Int) = engine.cueLayer.updateFadeWeights(mapOf(cueId to 1.0))

    private fun assertAtFull(vararg cueIds: Int) = cueIds.forEach { assertEquals(1.0, engine.cueLayer.fadeWeightOf(it), "cue $it") }

    @Test
    fun `a cancel`() {
        fade()
        duringATick { driver.cancel(STACK, isHeld = { it == OUT }) }
        assertAtFull(OUT, IN)
    }

    @Test
    fun `a GO that takes over the fade`() {
        fade()
        duringATick { driver.interrupt(STACK, IN, liveIsShared = true, liveReturns = false, isHeld = { true }) }
        assertAtFull(OUT, IN)
    }

    @Test
    fun `a stop`() {
        fade()
        duringATick {
            driver.detach(STACK)
            putAtFull(IN)
        }
        assertAtFull(IN)
    }

    @Test
    fun `a released cue back on`() {
        release()
        duringATick {
            driver.forgetOutgoing(OUT)
            putAtFull(OUT)
        }
        assertAtFull(OUT)
    }

    private companion object {
        const val STACK = 1
        const val OUT = 10
        const val IN = 20
    }
}
