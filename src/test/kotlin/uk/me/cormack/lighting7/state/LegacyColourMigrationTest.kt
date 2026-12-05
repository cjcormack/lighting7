package uk.me.cormack.lighting7.state

import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.sync.LegacyNames
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.captureLogs
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.io.path.name
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Database step 20 (beats-everywhere plan D11, D12), run the way a desk meets it — inside `State`'s
 * `openDatabase` — over `src/test/resources/db/pre-legacy-colour.sql`: a database at step 19 whose Look, cue
 * and palettes, a published venue version's among them, hold Colour Fades and Colour Waves of every shape the
 * step moves and every shape it keeps. That each move plays within a DMX step is `LegacyEquivalenceTest`'s.
 */
class LegacyColourMigrationTest {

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
        val sql = javaClass.getResourceAsStream("/db/pre-legacy-colour.sql")!!.readBytes().toString(Charsets.UTF_8)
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

    private fun backups(): List<Path> {
        val db = Path.of(IntegrationTestDb.path)
        return Files.list(db.parent).use { files -> files.filter { it.name.startsWith("${db.name}.pre-legacy-colour-") }.toList() }
    }

    /** One stored FX as the step reads and writes it, and the columns it must leave alone. */
    private data class Row(
        val fx: LegacyNames.LegacyColourFx,
        val untouched: List<Any?>,
    )

    /** Every stored FX, by `table#id`. */
    private fun rows(): Map<String, Row> = sql { s ->
        buildMap {
            for (table in listOf("look_fx", "cue_ad_hoc_fx", "palette_fx")) {
                s.executeQuery("SELECT * FROM $table").use { rs ->
                    while (rs.next()) {
                        val fx = LegacyNames.LegacyColourFx(
                            fxType = rs.getString("fx_type"),
                            parameters = Json.decodeFromString<Map<String, String>>(rs.getString("parameters")),
                            cycle = rs.getDouble("cycle"),
                            timing = rs.getString("timing"),
                            cycleUnit = rs.getString("cycle_unit"),
                            order = rs.getString("spread_order"),
                            phaseOffset = rs.getDouble("phase_offset"),
                            direction = rs.getString("direction"),
                            runs = rs.getObject("runs")?.let { (it as Number).toInt() },
                            spread = rs.getDouble("spread"),
                            spreadUnit = rs.getString("spread_unit"),
                        )
                        val untouched = listOf("family", "attribute", "blend_mode", "own_bpm", "amount", "spread_wings", "spread_segments", "spread_parts", "start_mode", "uuid")
                            .map { column -> rs.getObject(column).let { if (it is ByteArray) it.toList() else it } }
                        put("$table#${rs.getInt("id")}", Row(fx, untouched))
                    }
                }
            }
        }
    }

    @Test
    fun `every legacy colour row Colour Cycle plays moves onto it, the rest stay, backed up first`() {
        loadOldDatabase()
        assertEquals(CYCLE_UNIT_USER_VERSION, userVersion())
        val before = rows()

        val (_, logs) = captureLogs("LegacyColourMigration") { startDesk() }

        assertEquals(LEGACY_COLOUR_USER_VERSION, userVersion())
        assertEquals(1, backups().size, "the database is backed up before anything moves")
        val after = rows()
        val moved = after.filter { (key, row) -> before.getValue(key).fx != row.fx }.keys
        assertEquals(
            setOf("look_fx#1", "look_fx#2", "look_fx#6", "look_fx#7", "cue_ad_hoc_fx#2", "palette_fx#2"),
            moved,
            "the Fades on Bounce and the Waves on Forward and Backward move, the venue version's palette with the rest",
        )
        for ((key, row) in after) {
            val was = before.getValue(key)
            assertEquals(was.untouched, row.untouched, "$key: nothing but the FX and its timing moves")
            val expected = when (val move = LegacyNames.legacyColourMove(was.fx)) {
                is LegacyNames.LegacyColourMove.Moves -> move.fx
                else -> was.fx
            }
            assertEquals(expected, row.fx, key)
        }
        assertEquals(
            LegacyNames.LegacyColourFx(
                "ColourCycle", mapOf("colours" to "#ff8000;w40,#0000ff", "between" to "FADE", "fade" to "1"), 2.0, "HEAD", "CYCLE",
                "NORMAL", 0.25, "FORWARD", 2, 0.75, null,
            ),
            after.getValue("look_fx#2").fx,
            "a Fade on Head runs the doubled whole cycle, its phase, spread and runs halved",
        )
        assertEquals(
            LegacyNames.LegacyColourFx(
                "ColourCycle", mapOf("colours" to "#000000,#ffffff", "between" to "SMOOTH"), 2.0, null, "STEP", "NORMAL", 0.25, "FORWARD", null, 1.0, null,
            ),
            after.getValue("cue_ad_hoc_fx#2").fx,
            "a Wave naming no colours takes its old defaults",
        )

        val log = logs.joinToString("\n")
        assertTrue(logs.any { "Look 'Chases' in 'Panto': ColourFade is now Colour Cycle, 2.0 a step" in it }, log)
        assertTrue(logs.any { "Look 'Chases' in 'Panto': ColourFade stays: on Forward it ramps and snaps back" in it }, log)
        assertTrue(logs.any { "Cue 'Q1' in 'Panto': ColourFade stays: 'fromColour' names a palette" in it }, log)
        assertTrue(logs.any { "Palette 'Chase palette' in 'Panto': ColourFade stays: its spread counts steps" in it }, log)
        assertTrue(logs.any { "Palette 'House chase' in 'Hall v1': ColourWave is now Colour Cycle, 4.0 a step" in it }, log)
        assertTrue(logs.any { "6 now Colour Cycle, 7 kept on their legacy FX" in it }, log)

        // Never twice: a restart finds the step marked and moves nothing.
        state?.shutdown()
        state = null
        startDesk()
        assertEquals(1, backups().size)
        assertEquals(after, rows())
    }

    @Test
    fun `a database with no legacy row to move is only marked`() {
        loadOldDatabase { s ->
            for (table in listOf("look_fx", "cue_ad_hoc_fx", "palette_fx")) s.execute("UPDATE $table SET direction = 'FORWARD' WHERE fx_type = 'ColourFade'")
            for (table in listOf("look_fx", "cue_ad_hoc_fx", "palette_fx")) s.execute("DELETE FROM $table WHERE fx_type = 'ColourWave'")
        }
        val before = rows()
        startDesk()
        assertEquals(LEGACY_COLOUR_USER_VERSION, userVersion())
        assertEquals(emptyList(), backups())
        assertEquals(before, rows())
    }

    @Test
    fun `an FX whose type its project's FX definitions take is left alone`() {
        loadOldDatabase { s ->
            s.execute(
                "INSERT INTO fx_definitions (project_id, fx_id, name, family, output_type, script, uuid) " +
                    "VALUES (1, 'colour fade', 'Colour Fade', 'colour', 'COLOUR', '', X'77777777777747778777777777777777')",
            )
        }
        startDesk()
        val after = rows()
        assertEquals("ColourFade", after.getValue("look_fx#1").fx.fxType, "the show's own Colour Fade runs instead")
        assertEquals("ColourCycle", after.getValue("look_fx#6").fx.fxType, "the show's Colour Waves still move")
        assertEquals("ColourCycle", after.getValue("palette_fx#2").fx.fxType, "the venue version has no such definition")
    }

    @Test
    fun `a row stays where its project's FX definitions take Colour Cycle's id`() {
        loadOldDatabase { s ->
            s.execute(
                "INSERT INTO fx_definitions (project_id, fx_id, name, family, output_type, script, uuid) " +
                    "VALUES (1, 'ColourCycle', 'Colour Cycle', 'colour', 'COLOUR', '', X'77777777777747778777777777777777')",
            )
        }
        val before = rows()
        val (_, logs) = captureLogs("LegacyColourMigration") { startDesk() }
        val after = rows()
        for (key in listOf("look_fx#1", "look_fx#2", "look_fx#6", "look_fx#7", "cue_ad_hoc_fx#2")) {
            assertEquals(before.getValue(key), after.getValue(key), "$key would run the show's own Colour Cycle")
        }
        assertEquals("ColourCycle", after.getValue("palette_fx#2").fx.fxType, "the venue version has no such definition")
        assertTrue(logs.any { "Look 'Chases' in 'Panto': ColourFade stays: its project's own FX takes the Colour Cycle id" in it }, logs.joinToString("\n"))
    }
}
