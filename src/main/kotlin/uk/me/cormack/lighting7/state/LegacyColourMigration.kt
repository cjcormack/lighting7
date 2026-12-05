package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.state.LegacyColourConversion.apply
import uk.me.cormack.lighting7.state.LegacyColourConversion.plan
import java.nio.file.Path
import java.time.Instant
import javax.sql.DataSource

private val logger = LoggerFactory.getLogger("LegacyColourMigration")

/** `PRAGMA user_version` once [LegacyColourMigration] has run, the step after [CYCLE_UNIT_USER_VERSION]. */
internal const val LEGACY_COLOUR_USER_VERSION = 21

/**
 * Database step 21 (beats-everywhere plan D11, D12, P2): every Look, cue and palette Colour Fade and Colour
 * Wave that Colour Cycle plays within one DMX step becomes that Colour Cycle, counting per step, by
 * [LegacyColourConversion]; each other one stays on its legacy FX, logged with why. A published venue
 * version's rows move with the rest, as step 19's did.
 *
 * A database with no row to move (a fresh one among them) is only marked; one that holds some is backed up
 * first to `<db>.pre-legacy-colour-<utc>.db`, then rewritten and marked in one transaction.
 */
internal object LegacyColourMigration {
    /** What the step did: the backup taken, if any, and every legacy row it decided on. */
    data class Outcome(val backup: Path?, val decided: List<LegacyColourConversion.Decision>)

    /**
     * Run the step if the database is below [LEGACY_COLOUR_USER_VERSION]. [dbPath] is the database file,
     * the backup's directory and stem; null skips the backup. Answers null when the database was already marked.
     */
    fun runIfNeeded(dataSource: DataSource, database: Database, dbPath: String?, now: Instant = Instant.now()): Outcome? {
        val pending = transaction(database) {
            val version = userVersion()
            if (version >= LEGACY_COLOUR_USER_VERSION) return@transaction null
            check(version >= CYCLE_UNIT_USER_VERSION) { "Legacy colour: step 19 has not run (user_version $version)" }
            plan()
        } ?: return null
        if (pending.none { it.moves }) {
            transaction(database) { mark() }
            LegacyColourConversion.log(pending, logger, "Legacy colour")
            return Outcome(backup = null, decided = pending)
        }
        val backup = dbPath?.let { backUpDatabase(dataSource, it, "pre-legacy-colour", now) }
        val decided = transaction(database) {
            val fresh = plan()
            apply(fresh)
            mark()
            fresh
        }
        LegacyColourConversion.log(decided, logger, "Legacy colour")
        logger.info(
            "Legacy colour: {} now Colour Cycle, {} kept on their legacy FX; backup {}",
            decided.count { it.moves }, decided.count { !it.moves }, backup ?: "skipped",
        )
        return Outcome(backup, decided)
    }

    private fun JdbcTransaction.mark() {
        exec("PRAGMA user_version = $LEGACY_COLOUR_USER_VERSION", explicitStatementType = StatementType.OTHER)
    }
}
