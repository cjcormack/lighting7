package uk.me.cormack.lighting7.state

import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.captureLogs
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.io.path.name
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Database step 20 (pyro plan D1), run the way a desk meets it — inside `State`'s `initDatabase` —
 * over `src/test/resources/db/pre-cartridges.sql`: a database at step 19 whose `effect_tube_state`
 * holds both tubes of one Twin Shot as spent.
 */
class CartridgesMigrationTest {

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
        val sql = javaClass.getResourceAsStream("/db/pre-cartridges.sql")!!.readBytes().toString(Charsets.UTF_8)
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

    private fun tables(): Set<String> = sql { s ->
        s.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'").use { rs -> buildSet { while (rs.next()) add(rs.getString(1)) } }
    }

    private fun cartridgeRows(): Int = sql { s -> s.executeQuery("SELECT COUNT(*) FROM effect_cartridges").use { rs -> rs.next(); rs.getInt(1) } }

    private fun backups(): List<Path> {
        val db = Path.of(IntegrationTestDb.path)
        return Files.list(db.parent).use { files -> files.filter { it.name.startsWith("${db.name}.pre-cartridges-") }.toList() }
    }

    @Test
    fun `the spent tubes go, backed up first, and every tube comes up empty`() {
        loadOldDatabase()
        assertEquals(CYCLE_UNIT_USER_VERSION, userVersion())
        assertTrue("effect_tube_state" in tables())

        val (_, logs) = captureLogs("CartridgesMigration") { startDesk() }

        assertEquals(CARTRIDGES_USER_VERSION, userVersion())
        assertEquals(SCHEMA_USER_VERSION, userVersion())
        assertFalse("effect_tube_state" in tables())
        assertEquals(0, cartridgeRows(), "no spent row becomes a cartridge")
        val backup = backups().single()
        DriverManager.getConnection("jdbc:sqlite:$backup").use { c ->
            c.createStatement().use { s ->
                s.executeQuery("SELECT COUNT(*) FROM effect_tube_state").use { rs -> rs.next(); assertEquals(2, rs.getInt(1)) }
            }
        }
        assertTrue(logs.any { "2 spent tube row(s) dropped" in it }, logs.joinToString("\n"))
    }

    @Test
    fun `an empty table goes unbacked`() {
        loadOldDatabase { s -> s.execute("DELETE FROM effect_tube_state") }

        startDesk()

        assertEquals(CARTRIDGES_USER_VERSION, userVersion())
        assertFalse("effect_tube_state" in tables())
        assertTrue(backups().isEmpty())
    }

    @Test
    fun `a fresh database is only marked, and the step never runs twice`() {
        startDesk().shutdown()
        state = null
        assertEquals(CARTRIDGES_USER_VERSION, userVersion())
        assertFalse("effect_tube_state" in tables())
        assertTrue("effect_cartridges" in tables())

        // A start past 20 changes nothing, even with a table of the old name put back.
        sql { it.execute("CREATE TABLE effect_tube_state (id INTEGER PRIMARY KEY)") }
        startDesk()
        assertTrue("effect_tube_state" in tables())
        assertTrue(backups().isEmpty())
    }
}
