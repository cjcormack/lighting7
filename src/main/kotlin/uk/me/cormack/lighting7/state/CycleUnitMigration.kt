package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fx.CycleUnit
import uk.me.cormack.lighting7.state.CycleUnitConversion.applyRewrites
import uk.me.cormack.lighting7.state.CycleUnitConversion.plan
import java.nio.file.Path
import java.time.Instant
import javax.sql.DataSource

private val logger = LoggerFactory.getLogger("CycleUnitMigration")

/** `PRAGMA user_version` once [CycleUnitMigration] has run, the step after [GITHUB_RETIREMENT_USER_VERSION]. */
internal const val CYCLE_UNIT_USER_VERSION = 19

/**
 * Database step 19 (beat-timing plan D13, P1): every Look, cue and palette step FX with no unit gets one
 * from [CycleUnitConversion]. A chase over three colours at a 4-beat cycle becomes `STEP` at 4/3 of a
 * beat and runs the same ticks; one on *One cycle for: Each head*, or with no step, becomes `CYCLE` at
 * its cycle. A published venue version's rows are rewritten too, so a chase has one spelling.
 *
 * A database with no such FX (a fresh one among them) is only marked; one that holds some is backed up
 * first to `<db>.pre-cycle-unit-<utc>.db`, then rewritten and marked in one transaction.
 */
internal object CycleUnitMigration {
    /** What the step did: the backup taken, if any, and every FX it rewrote. */
    data class Outcome(val backup: Path?, val rewritten: List<CycleUnitConversion.Rewrite>)

    /**
     * Run the step if the database is below [CYCLE_UNIT_USER_VERSION]. [dbPath] is the database file,
     * the backup's directory and stem; null skips the backup. Answers null when the database was
     * already marked.
     */
    fun runIfNeeded(dataSource: DataSource, database: Database, dbPath: String?, now: Instant = Instant.now()): Outcome? {
        val pending = transaction(database) {
            val version = userVersion()
            if (version >= CYCLE_UNIT_USER_VERSION) return@transaction null
            check(version >= GITHUB_RETIREMENT_USER_VERSION) { "Cycle unit: step 18 has not run (user_version $version)" }
            plan()
        } ?: return null
        if (pending.isEmpty()) {
            transaction(database) { mark() }
            return Outcome(backup = null, rewritten = emptyList())
        }
        val backup = dbPath?.let { backUpDatabase(dataSource, it, "pre-cycle-unit", now) }
        val rewritten = transaction(database) {
            val fresh = plan()
            applyRewrites(fresh)
            mark()
            fresh
        }
        CycleUnitConversion.log(rewritten, logger, "Cycle unit")
        logger.info(
            "Cycle unit: {} step FX now count per step, {} kept as the whole cycle; backup {}",
            rewritten.count { it.unit == CycleUnit.STEP }, rewritten.count { it.unit == CycleUnit.CYCLE }, backup ?: "skipped",
        )
        return Outcome(backup, rewritten)
    }

    private fun JdbcTransaction.mark() {
        exec("PRAGMA user_version = $CYCLE_UNIT_USER_VERSION", explicitStatementType = StatementType.OTHER)
    }
}
