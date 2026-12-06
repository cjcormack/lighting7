package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.BuskDeskFunction
import uk.me.cormack.lighting7.models.BuskPadKind
import uk.me.cormack.lighting7.models.DaoBuskBank
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.DaoBuskPads
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.captureLogs
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.io.path.name
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Database step 23 (pyro plan D9), run the way a desk meets it — inside `State`'s `initDatabase` — over
 * `src/test/resources/db/pre-busk-pad-function.sql`: a database at step 22 whose `busk_pads` has the
 * four-arm CHECK, holding a cue pad and a stack pad in one solo bank.
 */
class BuskPadFunctionMigrationTest {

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
        val sql = javaClass.getResourceAsStream("/db/pre-busk-pad-function.sql")!!.readBytes().toString(Charsets.UTF_8)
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

    private fun padsDdl(): String = sql { s ->
        s.executeQuery("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'busk_pads'").use { rs -> rs.next(); rs.getString(1) }
    }

    private fun checkNamesFunction(): Boolean = "desk_function" in BuskPadStackMigration.checkExpression(padsDdl())!!

    private fun backups(): List<Path> {
        val db = Path.of(IntegrationTestDb.path)
        return Files.list(db.parent).use { files -> files.filter { it.name.startsWith("${db.name}.pre-busk-pad-function-") }.toList() }
    }

    @Test
    fun `the table is rebuilt with a five-arm CHECK, every pad kept by id, backed up first`() {
        loadOldDatabase()
        assertEquals(CUE_EVENT_ALL_USER_VERSION, userVersion())
        assertTrue(!checkNamesFunction())

        val (desk, logs) = captureLogs("BuskPadFunctionMigration") { startDesk() }

        assertEquals(SCHEMA_USER_VERSION, userVersion())
        assertTrue(checkNamesFunction(), padsDdl())
        transaction(desk.database) {
            val pads = DaoBuskPad.all().sortedBy { it.id.value }
            assertEquals(listOf(1 to BuskPadKind.CUE, 2 to BuskPadKind.CUE_STACK), pads.map { it.id.value to it.kind })
            assertEquals("9a1c3d5f-7b8e-4a0c-2d4f-6b8e0a2c4d5f", pads.first().uuid.toString())
            assertEquals(1, pads.first().cue?.id?.value)
            DaoBuskPad.new { bank = DaoBuskBank[1]; sortOrder = 2; deskFunction = BuskDeskFunction.EFFECTS_ARM.name }
        }
        transaction(desk.database) {
            assertEquals(BuskPadKind.DESK_FUNCTION, DaoBuskPad.all().single { it.sortOrder == 2 }.kind)
        }
        val refused = assertFailsWith<ExposedSQLException> {
            transaction(desk.database) {
                DaoBuskPad.new { bank = DaoBuskBank[1]; sortOrder = 3; cue = DaoCue[1]; deskFunction = BuskDeskFunction.EFFECTS_ARM.name }
            }
        }
        assertTrue(DaoBuskPads.EXACTLY_ONE_CHECK in refused.message.orEmpty(), refused.message)
        val backup = backups().single()
        DriverManager.getConnection("jdbc:sqlite:$backup").use { c ->
            c.createStatement().use { s ->
                s.executeQuery("SELECT COUNT(*) FROM busk_pads").use { rs -> rs.next(); assertEquals(2, rs.getInt(1)) }
            }
        }
        assertTrue(logs.any { "2 pads carried" in it }, logs.joinToString("\n"))
    }

    @Test
    fun `an empty table is rebuilt without a backup`() {
        loadOldDatabase { s -> s.execute("DELETE FROM busk_pads") }

        startDesk()

        assertEquals(SCHEMA_USER_VERSION, userVersion())
        assertTrue(checkNamesFunction())
        assertTrue(backups().isEmpty())
    }

    @Test
    fun `a fresh database already takes a desk-function pad and is only marked`() {
        val (desk, logs) = captureLogs("BuskPadFunctionMigration") { startDesk() }
        assertTrue(logs.none { "rebuilt" in it }, "a fresh table is never rebuilt: ${logs.joinToString("\n")}")
        desk.shutdown()
        state = null
        val ddl = padsDdl()
        assertEquals(SCHEMA_USER_VERSION, userVersion())
        assertTrue(checkNamesFunction())
        assertTrue(backups().isEmpty())

        startDesk()
        assertEquals(ddl, padsDdl(), "a marked database is left as it is")
    }
}
