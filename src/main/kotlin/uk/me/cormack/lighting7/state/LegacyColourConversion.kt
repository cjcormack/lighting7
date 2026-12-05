package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.Logger
import uk.me.cormack.lighting7.fx.normalizeFxType
import uk.me.cormack.lighting7.models.DaoCueAdHocFx
import uk.me.cormack.lighting7.models.DaoCues
import uk.me.cormack.lighting7.models.DaoFxDefinitions
import uk.me.cormack.lighting7.models.DaoLookFx
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.models.DaoPaletteFx
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.DaoProjects
import uk.me.cormack.lighting7.sync.LegacyNames
import uk.me.cormack.lighting7.sync.LegacyNames.LegacyColourMove

/**
 * Moves every stored Colour Fade and Colour Wave that Colour Cycle plays within one DMX step onto Colour
 * Cycle (beats-everywhere plan D11, D12), for database step 21 ([LegacyColourMigration]) and the importer,
 * by [LegacyNames.legacyColourMove]. A row it cannot move stays on its legacy FX, which stays registered.
 *
 * An FX whose type its project's FX definitions take is the show's own and is left alone, and a row stays
 * where they take Colour Cycle's id, which would run the show's script in its place.
 */
internal object LegacyColourConversion {
    /** One legacy row, named by its home and owner, and what [LegacyNames.legacyColourMove] answers for it. */
    data class Decision(
        val home: String,
        val id: Int,
        val owner: String,
        val project: String,
        val was: LegacyNames.LegacyColourFx,
        val move: LegacyColourMove,
    ) {
        val moves: Boolean get() = move is LegacyColourMove.Moves

        override fun toString(): String = "$home '$owner' in '$project': ${was.fxType} " + when (move) {
            is LegacyColourMove.Moves -> move.fx.let { "is now Colour Cycle, ${it.cycle} a ${if (it.cycleUnit == "STEP") "step" else "cycle"}" }
            is LegacyColourMove.Stays -> "stays: ${move.why}"
        }
    }

    /** Every stored Colour Fade and Colour Wave in [projectIds] (every project when null), and what each becomes. */
    fun JdbcTransaction.plan(projectIds: Set<Int>? = null): List<Decision> {
        fun inProjects(project: Column<EntityID<Int>>): Op<Boolean> =
            if (projectIds == null) Op.TRUE else project inList projectIds.map { EntityID(it, DaoProjects) }
        val projects = DaoProjects.selectAll().where { inProjects(DaoProjects.id) }
            .associate { it[DaoProjects.id].value to it[DaoProjects.name] }
        val definitions = DaoFxDefinitions.selectAll().where { inProjects(DaoFxDefinitions.project) }
            .mapTo(HashSet()) { it[DaoFxDefinitions.project].value to normalizeFxType(it[DaoFxDefinitions.fxId]) }
        return HOMES.flatMap { home ->
            val owners = home.ownerTable.selectAll().where { inProjects(home.ownerProject) }
                .associate { it[home.ownerTable.id].value to (it[home.ownerName] to it[home.ownerProject].value) }
            val inScope = if (projectIds == null) {
                Op.TRUE
            } else {
                home.owner inSubQuery home.ownerTable.select(home.ownerTable.id).where { inProjects(home.ownerProject) }
            }
            home.table.selectAll().where { inScope }.orderBy(home.table.id).mapNotNull { row ->
                val (owner, projectId) = owners[row[home.owner].value] ?: ("#${row[home.owner].value}, deleted" to null)
                val fxType = row[home.fxType]
                if (projectId != null && (projectId to normalizeFxType(fxType)) in definitions) return@mapNotNull null
                val was = LegacyNames.LegacyColourFx(
                    fxType = fxType,
                    parameters = row[home.parameters],
                    cycle = row[home.cycle],
                    timing = row[home.timing],
                    cycleUnit = row[home.cycleUnit],
                    order = row[home.order],
                    phaseOffset = row[home.phaseOffset],
                    direction = row[home.direction],
                    runs = row[home.runs],
                    spread = row[home.spread],
                    spreadUnit = row[home.spreadUnit],
                )
                val answer = LegacyNames.legacyColourMove(was) ?: return@mapNotNull null
                val move = if (answer is LegacyColourMove.Moves && projectId != null && (projectId to COLOUR_CYCLE) in definitions) {
                    LegacyColourMove.Stays("its project's own FX takes the Colour Cycle id")
                } else {
                    answer
                }
                Decision(home.name, row[home.table.id].value, owner, projectId?.let { projects[it] } ?: "no project", was, move)
            }
        }
    }

    /** Write every moving decision of [decisions]; one that stays is left as it is. */
    fun JdbcTransaction.apply(decisions: List<Decision>) {
        for (decision in decisions) {
            val fx = (decision.move as? LegacyColourMove.Moves)?.fx ?: continue
            val home = HOMES.first { it.name == decision.home }
            home.table.update({ home.table.id eq decision.id }) {
                it[home.fxType] = fx.fxType
                it[home.parameters] = fx.parameters
                it[home.cycle] = fx.cycle
                it[home.timing] = fx.timing
                it[home.cycleUnit] = fx.cycleUnit
                it[home.phaseOffset] = fx.phaseOffset
                it[home.direction] = fx.direction
                it[home.runs] = fx.runs
                it[home.spread] = fx.spread
                it[home.spreadUnit] = fx.spreadUnit
            }
        }
    }

    /** Log each of [decisions], prefixed [prefix]; one that stays at debug where [staysAtDebug]. */
    fun log(decisions: List<Decision>, logger: Logger, prefix: String, staysAtDebug: Boolean = false) {
        for (decision in decisions) {
            if (staysAtDebug && !decision.moves) logger.debug("{}: {}", prefix, decision) else logger.info("{}: {}", prefix, decision)
        }
    }

    private val COLOUR_CYCLE = normalizeFxType("ColourCycle")

    /** One FX home: its table, its owner's table and the columns the conversion reads and writes. */
    private class Home(
        val name: String,
        val table: IntIdTable,
        val owner: Column<EntityID<Int>>,
        val fxType: Column<String>,
        val parameters: Column<Map<String, String>>,
        val cycle: Column<Double>,
        val timing: Column<String?>,
        val cycleUnit: Column<String?>,
        val order: Column<String>,
        val phaseOffset: Column<Double>,
        val direction: Column<String>,
        val runs: Column<Int?>,
        val spread: Column<Double>,
        val spreadUnit: Column<String?>,
        val ownerTable: IntIdTable,
        val ownerName: Column<String>,
        val ownerProject: Column<EntityID<Int>>,
    )

    private val HOMES = listOf(
        Home(
            "Look", DaoLookFx, DaoLookFx.look, DaoLookFx.fxType, DaoLookFx.parameters, DaoLookFx.cycle, DaoLookFx.timing, DaoLookFx.cycleUnit,
            DaoLookFx.order, DaoLookFx.phaseOffset, DaoLookFx.direction, DaoLookFx.runs, DaoLookFx.spread, DaoLookFx.spreadUnit,
            DaoLooks, DaoLooks.name, DaoLooks.project,
        ),
        Home(
            "Cue", DaoCueAdHocFx, DaoCueAdHocFx.cue, DaoCueAdHocFx.fxType, DaoCueAdHocFx.parameters, DaoCueAdHocFx.cycle, DaoCueAdHocFx.timing,
            DaoCueAdHocFx.cycleUnit, DaoCueAdHocFx.order, DaoCueAdHocFx.phaseOffset, DaoCueAdHocFx.direction, DaoCueAdHocFx.runs,
            DaoCueAdHocFx.spread, DaoCueAdHocFx.spreadUnit, DaoCues, DaoCues.name, DaoCues.project,
        ),
        Home(
            "Palette", DaoPaletteFx, DaoPaletteFx.palette, DaoPaletteFx.fxType, DaoPaletteFx.parameters, DaoPaletteFx.cycle, DaoPaletteFx.timing,
            DaoPaletteFx.cycleUnit, DaoPaletteFx.order, DaoPaletteFx.phaseOffset, DaoPaletteFx.direction, DaoPaletteFx.runs,
            DaoPaletteFx.spread, DaoPaletteFx.spreadUnit, DaoPalettes, DaoPalettes.name, DaoPalettes.project,
        ),
    )
}
