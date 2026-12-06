package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.vendors.currentDialectMetadata
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.models.DaoBuskPads
import java.nio.file.Path
import java.time.Instant
import javax.sql.DataSource

private val logger = LoggerFactory.getLogger("BuskPadFunctionMigration")

/** `PRAGMA user_version` once [BuskPadFunctionMigration] has run, the step after [CUE_EVENT_ALL_USER_VERSION]. */
internal const val BUSK_PAD_FUNCTION_USER_VERSION = 23

/**
 * Database step 23 (pyro plan D9): a busk pad may be a desk function. The reconciliation adds
 * `busk_pads.desk_function`, but SQLite cannot alter a CHECK, so a row naming only a function would
 * fail the four-arm `busk_pad_exactly_one_ref`. While that CHECK does not name `desk_function`, the
 * table is rebuilt from the model, rows copied by id; a database whose CHECK already names it (a fresh
 * one, or one step 14 rebuilt) is only marked.
 *
 * Runs after step 22. A table holding pads is backed up first to `<db>.pre-busk-pad-function-<utc>.db`;
 * an empty one has nothing to lose. Never twice: below [BUSK_PAD_FUNCTION_USER_VERSION] is the only way in.
 */
internal object BuskPadFunctionMigration {
    private const val TABLE = "busk_pads"

    /** What the step did: whether it rebuilt the table, the pads it carried, and the backup taken. */
    data class Outcome(val rebuilt: Boolean, val pads: Int, val backup: Path?)

    /**
     * Run the step if the database is below [BUSK_PAD_FUNCTION_USER_VERSION]. [dbPath] is the database
     * file, the backup's directory and stem; null skips the backup. Answers null when the database was
     * already marked.
     */
    fun runIfNeeded(dataSource: DataSource, database: Database, dbPath: String?, now: Instant = Instant.now()): Outcome? {
        val found = transaction(database) {
            val version = userVersion()
            if (version >= BUSK_PAD_FUNCTION_USER_VERSION) return@transaction null
            check(version >= CUE_EVENT_ALL_USER_VERSION) { "Busk pad functions: step 22 has not run (user_version $version)" }
            val stale = BuskPadStackMigration.checkExpression(tableSql())?.let { "desk_function" !in it } ?: false
            stale to (if (stale) rowCount(TABLE) else 0)
        } ?: return null
        val (rebuild, pads) = found
        val backup = if (rebuild && pads > 0) dbPath?.let { backUpDatabase(dataSource, it, "pre-busk-pad-function", now) } else null
        transaction(database) {
            if (rebuild) {
                rebuildFromModel(TABLE, DaoBuskPads, "pre_busk_pad_function") { aside ->
                    val old = columnsOf(aside)
                    val list = DaoBuskPads.columns.map { it.name }.filter { it in old }.joinToString { "\"$it\"" }
                    exec("INSERT INTO $TABLE ($list) SELECT $list FROM $aside")
                }
                currentDialectMetadata.resetCaches()
            }
            exec("PRAGMA user_version = $BUSK_PAD_FUNCTION_USER_VERSION", explicitStatementType = StatementType.OTHER)
        }
        if (rebuild) logger.info("Busk pad functions: rebuilt {} with a five-arm CHECK, {} pads carried; backup {}", TABLE, pads, backup ?: "skipped")
        return Outcome(rebuild, pads, backup)
    }

    private fun JdbcTransaction.tableSql(): String? {
        var sql: String? = null
        exec("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ${sqlText(TABLE)}") { rs -> if (rs.next()) sql = rs.getString(1) }
        return sql
    }
}
