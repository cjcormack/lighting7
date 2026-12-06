package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.vendors.currentDialectMetadata
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.models.DaoCueEvents
import java.nio.file.Path
import java.time.Instant
import javax.sql.DataSource

private val logger = LoggerFactory.getLogger("CueEventAllMigration")

/** `PRAGMA user_version` once [CueEventAllMigration] has run, the step after [LEGACY_COLOUR_USER_VERSION]. */
internal const val CUE_EVENT_ALL_USER_VERSION = 22

/**
 * Database step 22 (pyro plan D8): a cue event may name no tube, all loaded tubes, so
 * `cue_events.patch_id` and `trigger` become nullable, under the `cue_event_tube_or_all` CHECK. SQLite
 * alters neither, so while `patch_id` is NOT NULL the table is rebuilt from the model, rows copied by
 * id; a database whose column is already nullable (a fresh one) is only marked.
 *
 * Runs after step 21. A table holding events is backed up first to `<db>.pre-cue-event-all-<utc>.db`;
 * an empty one has nothing to lose. Never twice: below [CUE_EVENT_ALL_USER_VERSION] is the only way in.
 */
internal object CueEventAllMigration {
    private const val TABLE = "cue_events"

    /** What the step did: whether it rebuilt the table, the events it carried, and the backup taken. */
    data class Outcome(val rebuilt: Boolean, val events: Int, val backup: Path?)

    /**
     * Run the step if the database is below [CUE_EVENT_ALL_USER_VERSION]. [dbPath] is the database
     * file, the backup's directory and stem; null skips the backup. Answers null when the database was
     * already marked.
     */
    fun runIfNeeded(dataSource: DataSource, database: Database, dbPath: String?, now: Instant = Instant.now()): Outcome? {
        val found = transaction(database) {
            val version = userVersion()
            if (version >= CUE_EVENT_ALL_USER_VERSION) return@transaction null
            check(version >= LEGACY_COLOUR_USER_VERSION) { "Cue event all: step 21 has not run (user_version $version)" }
            val stale = patchRequired()
            stale to (if (stale) rowCount(TABLE) else 0)
        } ?: return null
        val (rebuild, events) = found
        val backup = if (rebuild && events > 0) dbPath?.let { backUpDatabase(dataSource, it, "pre-cue-event-all", now) } else null
        transaction(database) {
            if (rebuild) {
                rebuildFromModel(TABLE, DaoCueEvents, "pre_cue_event_all") { aside ->
                    val old = columnsOf(aside)
                    val list = DaoCueEvents.columns.map { it.name }.filter { it in old }.joinToString { "\"$it\"" }
                    exec("INSERT INTO $TABLE ($list) SELECT $list FROM $aside")
                }
                currentDialectMetadata.resetCaches()
            }
            exec("PRAGMA user_version = $CUE_EVENT_ALL_USER_VERSION", explicitStatementType = StatementType.OTHER)
        }
        if (rebuild) logger.info("Cue event all: rebuilt {} with patch and trigger nullable, {} events carried; backup {}", TABLE, events, backup ?: "skipped")
        return Outcome(rebuild, events, backup)
    }

    /** Whether `cue_events.patch_id` is still NOT NULL; false when the table does not exist. */
    private fun JdbcTransaction.patchRequired(): Boolean {
        var required = false
        exec("PRAGMA table_info($TABLE)") { rs ->
            while (rs.next()) if (rs.getString("name") == "patch_id") required = rs.getInt("notnull") == 1
        }
        return required
    }
}
