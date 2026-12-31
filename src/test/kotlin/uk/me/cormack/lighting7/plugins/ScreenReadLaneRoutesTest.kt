package uk.me.cormack.lighting7.plugins

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.seedRichProject
import uk.me.cormack.lighting7.testsupport.testAppConfig
import kotlin.test.assertEquals

/** Every path on the screen-read lane answers over a full project, so none of them writes on a reader. */
class ScreenReadLaneRoutesTest {
    @get:Rule
    val testTimeout: Timeout = Timeout.seconds(60)

    private lateinit var state: State

    @Before
    fun setUp() {
        IntegrationTestDb.reset()
        state = State(testAppConfig())
        seedRichProject(state)
        state.initializeShow()
        state.show.start()
    }

    @After
    fun tearDown() {
        runCatching { state.shutdown() }
    }

    @Test
    fun `every listed GET answers on the lane`() = testApplication {
        mountTestApp(state)
        val (projectId, stackId, cueId, entryId) = transaction(state.database) {
            val entry = DaoCueStackEntry.all().first { it.cue != null }
            listOf(entry.stack.project.id.value, entry.stack.id.value, entry.cue!!.id.value, entry.id.value)
        }
        val paths = SCREEN_READ_PATHS.map { regex ->
            regex.pattern.removePrefix("^").removeSuffix("/?$")
                .replaceFirst("projects/\\d+", "projects/$projectId")
                .replaceFirst("cue-stacks/\\d+", "cue-stacks/$stackId")
                .replaceFirst("cues/\\d+", "cues/$cueId") + when {
                    regex.pattern.contains("timeline/cues") -> "?ids=$cueId"
                    regex.pattern.contains("transition") -> "?entryId=$entryId"
                    else -> ""
                }
        }
        for (path in paths) {
            val response = client.get(path)
            assertEquals(HttpStatusCode.OK, response.status, "$path: ${response.bodyAsText()}")
        }
    }
}
