package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueEvent
import uk.me.cormack.lighting7.models.DaoCueEvents
import uk.me.cormack.lighting7.models.cueEventsOf
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.captureLogs
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.time.Duration
import kotlin.io.path.name
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Database step 22 (pyro plan D8), run the way a desk meets it — inside `State`'s `initDatabase` —
 * over `src/test/resources/db/pre-cue-event-all.sql`: a database at step 21 whose `cue_events` requires
 * a patch and a trigger, holding three events on two cues.
 */
class CueEventAllMigrationTest {

    private var state: State? = null

    @Before
    fun setUp() {
        IntegrationTestDb.reset()
    }

    @After
    fun tearDown() {
        state?.let { runCatching { it.shutdown() } }
    }

    private fun loadOldDatabase(after: (java.sql.Statement) -> Unit = {}) {
        val sql = javaClass.getResourceAsStream("/db/pre-cue-event-all.sql")!!.readBytes().toString(Charsets.UTF_8)
        DriverManager.getConnection("jdbc:sqlite:${IntegrationTestDb.path}").use { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                sql.split(";\n")
                    .map { chunk -> chunk.lines().filterNot { it.trimStart().startsWith("--") }.joinToString("\n").trim() }
                    .filter { it.isNotEmpty() }
                    .forEach { statement.execute(it) }
                after(statement)
            }
            connection.commit()
        }
    }

    private fun startDesk(): State = State(testAppConfig()).also { state = it }

    private fun <T> sql(block: (java.sql.Statement) -> T): T =
        DriverManager.getConnection("jdbc:sqlite:${IntegrationTestDb.path}").use { connection -> connection.createStatement().use(block) }

    private fun userVersion(): Int = sql { s -> s.executeQuery("PRAGMA user_version").use { rs -> rs.next(); rs.getInt(1) } }

    private fun patchRequired(): Boolean = sql { s ->
        s.executeQuery("PRAGMA table_info(cue_events)").use { rs ->
            var required = false
            while (rs.next()) if (rs.getString("name") == "patch_id") required = rs.getInt("notnull") == 1
            required
        }
    }

    private fun eventsDdl(): String = sql { s ->
        s.executeQuery("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'cue_events'").use { rs -> rs.next(); rs.getString(1) }
    }

    private fun backups(): List<Path> {
        val db = Path.of(IntegrationTestDb.path)
        return Files.list(db.parent).use { files -> files.filter { it.name.startsWith("${db.name}.pre-cue-event-all-") }.toList() }
    }

    @Test
    fun `the table is rebuilt with patch and trigger nullable, every event kept by id, backed up first`() {
        loadOldDatabase()
        assertEquals(LEGACY_COLOUR_USER_VERSION, userVersion())
        assertTrue(patchRequired())

        val (desk, logs) = captureLogs("CueEventAllMigration") { startDesk() }

        assertEquals(SCHEMA_USER_VERSION, userVersion())
        assertTrue(!patchRequired())
        assertTrue(DaoCueEvents.TUBE_OR_ALL_CHECK in eventsDdl(), eventsDdl())
        transaction(desk.database) {
            val events = DaoCueEvent.all().sortedBy { it.id.value }
            assertEquals(
                listOf(Triple(1, "output1", 0L), Triple(1, "output2", 1500L), Triple(2, "output1", 250L)),
                events.map { Triple(it.cue.id.value, it.trigger, it.offset.toMillis()) },
            )
            assertEquals("0e1d2c3b-4a59-4f6e-8d7c-6b5a49382716", events.first().uuid.toString())
            assertTrue(events.all { it.patch?.key == "confetti-sl" })
            DaoCueEvent.new { cue = DaoCue[2]; patch = null; trigger = null; offset = Duration.ofSeconds(2) }
        }
        transaction(desk.database) { assertTrue(cueEventsOf(DaoCue[2].id).any { it.allLoaded }) }
        val refused = assertFailsWith<ExposedSQLException> {
            transaction(desk.database) {
                DaoCueEvent.new { cue = DaoCue[1]; patch = null; trigger = "output1"; offset = Duration.ZERO; sortOrder = 9 }
            }
        }
        assertTrue(DaoCueEvents.TUBE_OR_ALL_CHECK in refused.message.orEmpty(), refused.message)
        val backup = backups().single()
        DriverManager.getConnection("jdbc:sqlite:$backup").use { c ->
            c.createStatement().use { s ->
                s.executeQuery("SELECT COUNT(*) FROM cue_events").use { rs -> rs.next(); assertEquals(3, rs.getInt(1)) }
            }
        }
        assertTrue(logs.any { "3 events carried" in it }, logs.joinToString("\n"))
    }

    @Test
    fun `an empty table is rebuilt without a backup`() {
        loadOldDatabase { s -> s.execute("DELETE FROM cue_events") }

        startDesk()

        assertEquals(SCHEMA_USER_VERSION, userVersion())
        assertTrue(!patchRequired())
        assertTrue(backups().isEmpty())
    }

    @Test
    fun `a fresh database already takes all loaded tubes and is only marked`() {
        val (desk, logs) = captureLogs("CueEventAllMigration") { startDesk() }
        assertTrue(logs.none { "rebuilt" in it }, "a fresh table is never rebuilt: ${logs.joinToString("\n")}")
        desk.shutdown()
        state = null
        val ddl = eventsDdl()
        assertEquals(SCHEMA_USER_VERSION, userVersion())
        assertTrue(!patchRequired())
        assertTrue(DaoCueEvents.TUBE_OR_ALL_CHECK in ddl, ddl)
        assertTrue(backups().isEmpty())

        startDesk()
        assertEquals(ddl, eventsDdl(), "a marked database is left as it is")
    }
}
