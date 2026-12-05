package uk.me.cormack.lighting7.state

import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.fx.ColourTarget
import uk.me.cormack.lighting7.fx.CycleUnit
import uk.me.cormack.lighting7.fx.FxDynamics
import uk.me.cormack.lighting7.fx.FxFileLoader
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.FxPhase
import uk.me.cormack.lighting7.fx.FxRegistry
import uk.me.cormack.lighting7.fx.FxScriptCompiler
import uk.me.cormack.lighting7.fx.FxTiming
import uk.me.cormack.lighting7.fx.PaletteRegistry
import uk.me.cormack.lighting7.fx.createFxWithPalettes
import uk.me.cormack.lighting7.fx.loadPaletteSnapshot
import uk.me.cormack.lighting7.models.Timing
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.captureLogs
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.io.path.name
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Database step 19 (beat-timing plan D13, P1), run the way a desk meets it — inside `State`'s
 * `openDatabase` — over `src/test/resources/db/pre-cycle-unit.sql`: a database at step 18 whose Look,
 * cue and palettes, a published venue version's among them, hold step FX with no cycle unit.
 */
class CycleUnitMigrationTest {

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
        val sql = javaClass.getResourceAsStream("/db/pre-cycle-unit.sql")!!.readBytes().toString(Charsets.UTF_8)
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
        return Files.list(db.parent).use { files -> files.filter { it.name.startsWith("${db.name}.pre-cycle-unit-") }.toList() }
    }

    /** One stored FX as the step reads and writes it. */
    private data class Row(
        val fxType: String,
        val attribute: String?,
        val parameters: String,
        val cycle: Double,
        val timing: String?,
        val ownBpm: Double?,
        val unit: String?,
    )

    /** Every stored FX, by `table#id`. */
    private fun rows(): Map<String, Row> = sql { s ->
        buildMap {
            for (table in listOf("look_fx", "cue_ad_hoc_fx", "palette_fx")) {
                s.executeQuery("SELECT id, fx_type, attribute, parameters, cycle, timing, own_bpm, cycle_unit FROM $table").use { rs ->
                    while (rs.next()) {
                        put(
                            "$table#${rs.getInt("id")}",
                            Row(
                                rs.getString("fx_type"), rs.getString("attribute"), rs.getString("parameters"), rs.getDouble("cycle"),
                                rs.getString("timing"), rs.getObject("own_bpm")?.let { (it as Number).toDouble() }, rs.getString("cycle_unit"),
                            ),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `every step FX counts per step, or keeps its whole cycle, backed up first`() {
        loadOldDatabase()
        assertEquals(GITHUB_RETIREMENT_USER_VERSION, userVersion())
        val before = rows()

        val (_, logs) = captureLogs("CycleUnitMigration") { startDesk() }

        assertEquals(LEGACY_COLOUR_USER_VERSION, userVersion())
        assertEquals(1, backups().size, "the database is backed up before anything moves")
        val after = rows()
        val moved = after.mapValues { (_, row) -> row.cycle to row.unit }.filter { (key, value) -> before.getValue(key).let { it.cycle to it.unit } != value }
        assertEquals(
            mapOf(
                "look_fx#1" to (2.0 to "STEP"),
                "look_fx#2" to (4.0 / 3 to "STEP"),
                "look_fx#3" to (0.5 to "STEP"),
                "look_fx#4" to (0.6 to "STEP"),
                "look_fx#5" to (0.7 / 3 to "STEP"),
                "look_fx#6" to (4.0 / 3 to "STEP"),
                "look_fx#7" to (4.0 to "CYCLE"),
                "look_fx#9" to (1.0 to "CYCLE"),
                "look_fx#10" to (1.4 / 3 to "STEP"),
                "cue_ad_hoc_fx#1" to (2.0 to "STEP"),
                "cue_ad_hoc_fx#2" to (2.0 to "STEP"),
                "palette_fx#1" to (4.0 to "STEP"),
                "palette_fx#2" to (2.0 to "STEP"),
            ),
            moved,
            "two to five colours divide by their count; no colours parameter counts the default three; Each head and an " +
                "empty Slot Steps keep the whole cycle; Palette Steps counts the two palettes that can be steps; the venue " +
                "version's palette moves with the rest; a Wave and an FX already STEP are untouched",
        )
        for ((key, row) in after) {
            val was = before.getValue(key)
            assertEquals(was.copy(cycle = row.cycle, unit = row.unit), row, "$key: nothing but the cycle and unit moves")
        }

        val log = logs.joinToString("\n")
        assertTrue(logs.any { "Look 'Chases' in 'Panto': ColourCycle over 2 step(s), cycle 4.0 now 2.0 a step" in it }, log)
        assertTrue(logs.any { "Look 'Chases' in 'Panto': ColourCycle over 3 step(s), cycle 1.0 kept as the whole cycle" in it }, log)
        assertTrue(logs.any { "Cue 'Q1' in 'Panto': PaletteSteps over 2 step(s), cycle 4.0 now 2.0 a step" in it }, log)
        assertTrue(logs.any { "Palette 'House chase' in 'Hall v1': ColourCycle over 3 step(s)" in it }, log)
        assertTrue(logs.any { "11 step FX now count per step, 2 kept as the whole cycle" in it }, log)

        // Never twice: a restart finds the step marked and moves nothing.
        state?.shutdown()
        state = null
        startDesk()
        assertEquals(1, backups().size)
        assertEquals(after, rows())
    }

    @Test
    fun `a step FX runs the same phase at every tick of two cycles before and after`() {
        loadOldDatabase()
        val before = rows()
        val desk = startDesk()
        val after = rows()
        val palettes = PaletteRegistry { loadPaletteSnapshot(desk.database, it) }
        var compared = 0
        for ((key, was) in before) {
            if (registry.steps(was.fxType) != true) continue
            val now = after.getValue(key)
            val effect = registry.createFxWithPalettes(palettes, was.fxType, decode(was.parameters), was.attribute, fixtures = null)
            val old = FxInstance(effect, ColourTarget("hex"), FxTiming(was.cycle, cycleUnit = CycleUnit.stored(was.unit)))
            val new = FxInstance(effect, ColourTarget("hex"), FxTiming(now.cycle, cycleUnit = CycleUnit.stored(now.unit)))
            val timing = was.timing?.let(Timing::valueOf) ?: effect.defaultTiming
            for (groupSize in listOf(1, 4)) {
                val dynamics = FxDynamics(timing = timing)
                val oldDivision = FxPhase.memberDivision(old.runCycle, dynamics, groupSize, old.runsPerStep)
                val newDivision = FxPhase.memberDivision(new.runCycle, dynamics, groupSize, new.runsPerStep)
                for (offset in listOf(0.0, 0.25)) {
                    if (was.ownBpm == null) {
                        val cycleTicks = FxPhase.beatCycleTicks(oldDivision)
                        assertEquals(cycleTicks, FxPhase.beatCycleTicks(newDivision), "$key: the cycle is the same ticks")
                        for (tick in FxPhase.ORIGIN_TICK..FxPhase.ORIGIN_TICK + 2 * cycleTicks) {
                            val a = FxPhase.beatPhaseAt(tick, 0L, oldDivision, groupSize, dynamics, offset)
                            val b = FxPhase.beatPhaseAt(tick, 0L, newDivision, groupSize, dynamics, offset)
                            assertEquals(a, b, "$key at tick $tick, $groupSize heads, offset $offset")
                        }
                    } else {
                        // Own tempo runs the cycle on a double, so a cycle ÷ steps × steps may differ by its rounding.
                        val cycleMs = FxPhase.wallClockCycleMs(oldDivision)
                        var ms = 0.0
                        while (ms <= 2 * cycleMs) {
                            val a = FxPhase.wallClockPhaseAt(ms, 0.0, oldDivision, groupSize, dynamics, offset)
                            val b = FxPhase.wallClockPhaseAt(ms, 0.0, newDivision, groupSize, dynamics, offset)
                            assertTrue(abs(a - b) < 1e-9, "$key at $ms ms, $groupSize heads, offset $offset: $a against $b")
                            ms += 20.0
                        }
                    }
                }
            }
            compared++
        }
        assertEquals(14, compared, "every stored step FX is compared")
    }

    @Test
    fun `a database with no step FX lacking a unit is only marked`() {
        loadOldDatabase { s ->
            for (table in listOf("look_fx", "cue_ad_hoc_fx", "palette_fx")) s.execute("UPDATE $table SET cycle_unit = 'CYCLE'")
        }
        val before = rows()
        startDesk()
        assertEquals(LEGACY_COLOUR_USER_VERSION, userVersion())
        assertEquals(emptyList(), backups())
        assertEquals(before, rows())
    }

    @Test
    fun `an FX whose type its project's FX definitions take keeps its null`() {
        loadOldDatabase { s ->
            s.execute(
                "INSERT INTO fx_definitions (project_id, fx_id, name, family, output_type, script, uuid) " +
                    "VALUES (1, 'colour cycle', 'Colour Cycle', 'colour', 'COLOUR', '', X'77777777777747778777777777777777')",
            )
        }
        startDesk()
        val after = rows()
        assertEquals(null, after.getValue("look_fx#1").unit, "the show's own Colour Cycle runs instead, with no steps")
        assertEquals("STEP", after.getValue("cue_ad_hoc_fx#1").unit, "the show's other step FX still move")
        assertEquals("STEP", after.getValue("palette_fx#2").unit, "the venue version has no such definition")
    }

    @Test
    fun `a Palette Steps FX counts the palette of a shared uuid the engine reads, the first by id`() {
        loadOldDatabase { s ->
            s.execute("INSERT INTO palettes VALUES(6,2,'Empty copy',NULL,NULL,X'55555555555545558555555555555555',NULL)")
            s.execute("INSERT INTO palette_rows VALUES(3,6,'deferred','','rgbColour','#00ff00',0,X'A1A1A1A1A1A14A1A8A1A1A1A1A1A1A1A')")
        }
        val desk = startDesk()
        val engineReads = loadPaletteSnapshot(desk.database, java.util.UUID.fromString("55555555-5555-4555-8555-555555555555"))
        assertEquals(3, engineReads?.paletteId, "the engine reads the empty palette, which is no step")
        assertEquals(2.0 to "STEP", rows().getValue("cue_ad_hoc_fx#1").let { it.cycle to it.unit }, "two steps, not three")
    }

    private fun decode(json: String): Map<String, String> =
        kotlinx.serialization.json.Json.decodeFromString<Map<String, String>>(json)

    companion object {
        val registry: FxRegistry by lazy {
            FxRegistry().also { FxFileLoader(FxScriptCompiler()).loadBuiltInFx(it) }
        }
    }
}
