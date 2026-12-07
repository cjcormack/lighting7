package uk.me.cormack.lighting7.testsupport

import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.Timeout
import uk.me.cormack.lighting7.moduleWithState
import uk.me.cormack.lighting7.state.EffectsService
import uk.me.cormack.lighting7.state.State
import java.time.Duration

/** Matches the server's `ContentNegotiation { json() }` install; tolerant on decode. */
val TestJson: Json = Json { ignoreUnknownKeys = true }

/**
 * Mount the test application over an externally-provided [state]. Sets the test
 * [ApplicationConfig][io.ktor.server.config.ApplicationConfig] and invokes
 * [moduleWithState] — skipping the heavy `state.initializeShow()` bootstrap that
 * production `module()` runs. The test's `@Before` owns the show lifecycle.
 */
fun ApplicationTestBuilder.mountTestApp(state: State) {
    environment { config = testAppConfig() }
    application { moduleWithState(state) }
}

/**
 * Cannon fires timed in tens of milliseconds, which every [RouteIntegrationTest] runs with, so a test
 * that waits one out takes a fraction of a second rather than the desk's seconds.
 */
val SHORT_FIRES = EffectsService.FireTiming(
    selectLead = Duration.ofMillis(40),
    minimumFire = Duration.ofMillis(200),
    releaseLag = Duration.ofMillis(40),
    maxHold = Duration.ofSeconds(2),
)

/** Shared JSON-only client for pure-HTTP tests. WS-enabled tests build their own. */
fun ApplicationTestBuilder.jsonClient(): HttpClient =
    createClient { install(ContentNegotiation) { json(TestJson) } }

/**
 * Base class for tests that drive real REST routes through [testApplication].
 * Spins up one project-and-show per test against [IntegrationTestDb], rotating
 * to a fresh SQLite file each time for hermetic isolation.
 */
abstract class RouteIntegrationTest {

    /**
     * Per-test wall-clock cap so a hung integration test fails loudly instead of
     * dragging `gradlew test` out for the worker idle timeout (~30 min on this host).
     * 60 s is well above the slowest legitimate route round-trip in this suite. See
     * `FU-TEST-COREMIDI-INIT-DEADLOCK`. Opt-in profile harnesses override this with a
     * longer cap.
     */
    @get:Rule
    open val testTimeout: Timeout = Timeout.seconds(60)

    protected lateinit var state: State
    protected var projectId: Int = 0

    /** Config the test's [State] is built with, beyond [testAppConfig]'s. */
    protected open val extraConfig: List<Pair<String, String>> = emptyList()

    /** Whether the test's [State] syncs with `file:` remotes, which stand in for a remote. */
    protected open val localSyncRepos: Boolean = false

    @Before
    fun setUpIntegrationTest() {
        IntegrationTestDb.reset()
        state = State(testAppConfig(*extraConfig.toTypedArray()), localSyncRepos = localSyncRepos)
        state.effectsService.timing = SHORT_FIRES
        projectId = seedMinimalProject(state)
        state.initializeShow()
        state.show.start()
    }

    @After
    fun tearDownIntegrationTest() {
        if (::state.isInitialized) {
            runCatching { state.shutdown() }
        }
    }
}
