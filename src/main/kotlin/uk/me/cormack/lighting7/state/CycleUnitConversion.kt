package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.Logger
import uk.me.cormack.lighting7.fx.CycleUnit
import uk.me.cormack.lighting7.fx.StoredSteps
import uk.me.cormack.lighting7.fx.normalizeFxType
import uk.me.cormack.lighting7.models.DaoCueAdHocFx
import uk.me.cormack.lighting7.models.DaoCues
import uk.me.cormack.lighting7.models.DaoFxDefinitions
import uk.me.cormack.lighting7.models.DaoLookFx
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.models.DaoPaletteFx
import uk.me.cormack.lighting7.models.DaoPaletteRows
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.DaoProjects
import uk.me.cormack.lighting7.sync.LegacyNames
import java.util.UUID

/**
 * Gives every stored built-in step FX with no unit one (beat-timing plan D13), for database step 19
 * ([CycleUnitMigration]) and the importer: [LegacyNames.perStepCycle] over [StoredSteps]'s count, so
 * each runs the cycle it ran (P1).
 *
 * A Palette Steps FX counts its palettes as the engine finds them, by uuid in any project. An FX whose
 * type its project's FX definitions take, or a script registers, cannot be counted and keeps its null,
 * which runs as the whole cycle.
 */
internal object CycleUnitConversion {
    /** One FX the conversion rewrites, named by its home and owner, with the cycle and unit it takes. */
    data class Rewrite(
        val home: String,
        val id: Int,
        val owner: String,
        val project: String,
        val fxType: String,
        val steps: Int,
        val was: Double,
        val cycle: Double,
        val unit: CycleUnit,
    ) {
        override fun toString(): String = "$home '$owner' in '$project': $fxType over $steps step(s), " +
            if (unit == CycleUnit.STEP) "cycle $was now $cycle a step" else "cycle $was kept as the whole cycle"
    }

    /** Every stored step FX with no unit, in [projectIds] (every project when null), and what each becomes. */
    fun JdbcTransaction.plan(projectIds: Set<Int>? = null): List<Rewrite> {
        fun inProjects(project: Column<EntityID<Int>>): Op<Boolean> =
            if (projectIds == null) Op.TRUE else project inList projectIds.map { EntityID(it, DaoProjects) }
        val projects = DaoProjects.selectAll().where { inProjects(DaoProjects.id) }
            .associate { it[DaoProjects.id].value to it[DaoProjects.name] }
        val definitions = DaoFxDefinitions.selectAll().where { inProjects(DaoFxDefinitions.project) }
            .mapTo(HashSet()) { it[DaoFxDefinitions.project].value to normalizeFxType(it[DaoFxDefinitions.fxId]) }
        val palettes by lazy { palettes() }
        return HOMES.flatMap { home ->
            val owners = home.ownerTable.selectAll().where { inProjects(home.ownerProject) }
                .associate { it[home.ownerTable.id].value to (it[home.ownerName] to it[home.ownerProject].value) }
            val inScope = if (projectIds == null) {
                Op.TRUE
            } else {
                home.owner inSubQuery home.ownerTable.select(home.ownerTable.id).where { inProjects(home.ownerProject) }
            }
            home.table.selectAll().where { home.cycleUnit.isNull() and inScope }.orderBy(home.table.id).mapNotNull { row ->
                val fxType = row[home.fxType]
                val source = StoredSteps.sourceOf(fxType) ?: return@mapNotNull null
                val (owner, projectId) = owners[row[home.owner].value] ?: ("#${row[home.owner].value}, deleted" to null)
                if (projectId != null && (projectId to normalizeFxType(fxType)) in definitions) return@mapNotNull null
                val steps = StoredSteps.count(source, row[home.parameters], row[home.attribute]) { palettes[it] }
                val was = row[home.cycle]
                val (cycle, unit) = LegacyNames.perStepCycle(was, row[home.timing], steps)
                Rewrite(home.name, row[home.table.id].value, owner, projectId?.let { projects[it] } ?: "no project", fxType, steps, was, cycle, unit)
            }
        }
    }

    /** Write each of [rewrites]' cycle and unit. */
    fun JdbcTransaction.applyRewrites(rewrites: List<Rewrite>) {
        for (rewrite in rewrites) {
            val home = HOMES.first { it.name == rewrite.home }
            home.table.update({ home.table.id eq rewrite.id }) {
                it[home.cycle] = rewrite.cycle
                it[home.cycleUnit] = rewrite.unit.name
            }
        }
    }

    /** Log each of [rewrites], prefixed [prefix]. */
    fun log(rewrites: List<Rewrite>, logger: Logger, prefix: String) {
        for (rewrite in rewrites) logger.info("{}: {}", prefix, rewrite)
    }

    /**
     * Every palette in the database by uuid, as a Palette Steps step reads it: of palettes sharing a uuid,
     * the first by id, as `loadPaletteSnapshot` finds it.
     */
    private fun palettes(): Map<UUID, StoredSteps.Palette> {
        val holdsFx = DaoPaletteFx.selectAll().mapTo(HashSet()) { it[DaoPaletteFx.palette].value }
        val rows = DaoPaletteRows.selectAll().orderBy(DaoPaletteRows.sortOrder).groupBy(
            { it[DaoPaletteRows.palette].value },
            { Triple(it[DaoPaletteRows.targetType], it[DaoPaletteRows.targetKey], it[DaoPaletteRows.value]) },
        )
        val byUuid = HashMap<UUID, StoredSteps.Palette>()
        for (palette in DaoPalettes.selectAll().orderBy(DaoPalettes.id)) {
            val id = palette[DaoPalettes.id].value
            byUuid.putIfAbsent(palette[DaoPalettes.uuid], StoredSteps.Palette.of(id in holdsFx, rows[id].orEmpty()))
        }
        return byUuid
    }

    /** One FX home: its table, its owner's table and the columns the conversion reads and writes. */
    private class Home(
        val name: String,
        val table: IntIdTable,
        val owner: Column<EntityID<Int>>,
        val fxType: Column<String>,
        val attribute: Column<String?>,
        val parameters: Column<Map<String, String>>,
        val cycle: Column<Double>,
        val timing: Column<String?>,
        val cycleUnit: Column<String?>,
        val ownerTable: IntIdTable,
        val ownerName: Column<String>,
        val ownerProject: Column<EntityID<Int>>,
    )

    private val HOMES = listOf(
        Home(
            "Look", DaoLookFx, DaoLookFx.look, DaoLookFx.fxType, DaoLookFx.attribute, DaoLookFx.parameters, DaoLookFx.cycle, DaoLookFx.timing,
            DaoLookFx.cycleUnit, DaoLooks, DaoLooks.name, DaoLooks.project,
        ),
        Home(
            "Cue", DaoCueAdHocFx, DaoCueAdHocFx.cue, DaoCueAdHocFx.fxType, DaoCueAdHocFx.attribute, DaoCueAdHocFx.parameters, DaoCueAdHocFx.cycle,
            DaoCueAdHocFx.timing, DaoCueAdHocFx.cycleUnit, DaoCues, DaoCues.name, DaoCues.project,
        ),
        Home(
            "Palette", DaoPaletteFx, DaoPaletteFx.palette, DaoPaletteFx.fxType, DaoPaletteFx.attribute, DaoPaletteFx.parameters, DaoPaletteFx.cycle,
            DaoPaletteFx.timing, DaoPaletteFx.cycleUnit, DaoPalettes, DaoPalettes.name, DaoPalettes.project,
        ),
    )
}
