package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.captureLogs
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Database step 24, run as a desk meets it: inside `State`'s `initDatabase`, over a step 23 database. */
class FadeCurveMigrationTest {

    private var state: State? = null

    @Before
    fun setUp() {
        IntegrationTestDb.reset()
        backups().forEach(Files::delete)
    }

    @After
    fun tearDown() {
        state?.let { runCatching { it.shutdown() } }
        backups().forEach(Files::delete)
    }

    private fun runDesk(use: (State) -> Unit = {}) {
        val desk = State(testAppConfig()).also { state = it }
        use(desk)
        desk.shutdown()
        state = null
    }

    private fun <T> sql(path: Path, use: (java.sql.Statement) -> T): T =
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection -> connection.createStatement().use(use) }

    private val db get() = Path.of(IntegrationTestDb.path)

    private fun backups(): List<Path> = Files.list(db.toAbsolutePath().parent).use { files ->
        files.filter { it.fileName.toString().startsWith("${db.fileName}.pre-fade-curves-") }.toList()
    }

    private fun curves(path: Path = db): Map<String, String> = sql(path) { s ->
        s.executeQuery("SELECT name, fade_curve FROM cues").use { rs -> buildMap { while (rs.next()) put(rs.getString(1), rs.getString(2)) } }
    }

    private fun userVersion(): Int = sql(db) { s -> s.executeQuery("PRAGMA user_version").use { it.next(); it.getInt(1) } }

    /** A step 23 database, with no `transition` column, of one cue per curve name in [names]. */
    private fun seed(vararg names: String) {
        runDesk { desk ->
            val projectId = seedMinimalProject(desk)
            transaction(desk.database) {
                for (curve in names) DaoCue.new { project = DaoProject[projectId]; name = curve; fadeCurve = curve }
            }
        }
        sql(db) {
            it.executeUpdate("ALTER TABLE cues DROP COLUMN transition")
            it.executeUpdate("PRAGMA user_version = $BUSK_PAD_FUNCTION_USER_VERSION")
        }
    }

    @Test
    fun `the screens' old names become the curves they meant, and an unknown one LINEAR with a warning, once, behind a backup`() {
        seed("EASE_IN", "EASE_OUT", "EASE_IN_OUT", "CUBIC_IN", "BOUNCE")
        val before = curves()

        val (_, logs) = captureLogs("FadeCurveMigration") { runDesk() }

        val after = mapOf(
            "EASE_IN" to "SINE_IN", "EASE_OUT" to "SINE_OUT", "EASE_IN_OUT" to "SINE_IN_OUT", "CUBIC_IN" to "CUBIC_IN", "BOUNCE" to "LINEAR",
        )
        assertEquals(after, curves())
        assertEquals(SCHEMA_USER_VERSION, userVersion())
        assertEquals(1, logs.count { "'BOUNCE'" in it }, "$logs")
        assertEquals(before, curves(backups().single()))

        sql(db) { it.executeUpdate("UPDATE cues SET fade_curve = 'EASE_IN' WHERE name = 'EASE_IN'") }
        runDesk { desk ->
            transaction(desk.database) { assertTrue(DaoCue.all().all { it.transition.isEmpty() }, "the new column is empty") }
        }
        assertEquals("EASE_IN", curves()["EASE_IN"], "it runs once")
        assertEquals(1, backups().size)
    }

    @Test
    fun `a database whose curves are all known is only marked`() {
        seed("LINEAR", "STEP_HALF")
        runDesk()
        assertEquals(mapOf("LINEAR" to "LINEAR", "STEP_HALF" to "STEP_HALF"), curves())
        assertEquals(SCHEMA_USER_VERSION, userVersion())
        assertEquals(emptyList(), backups())
    }
}
