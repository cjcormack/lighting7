package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.vendors.currentDialectMetadata
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.time.Instant
import javax.sql.DataSource

private val logger = LoggerFactory.getLogger("CartridgesMigration")

/** `PRAGMA user_version` once [CartridgesMigration] has run, the step after [CYCLE_UNIT_USER_VERSION]. */
internal const val CARTRIDGES_USER_VERSION = 20

/**
 * Database step 20 (pyro plan D1): `effect_tube_state` goes. Its rows said which tubes were **spent**,
 * and a tube now says whether it holds a cartridge (`effect_cartridges`), so nothing carries over:
 * every tube is empty after the upgrade until the operator switches its cartridge on.
 *
 * A database whose table holds no row (a fresh one has no table) is only converted and marked; one
 * that holds some is backed up first to `<db>.pre-cartridges-<utc>.db`.
 */
internal object CartridgesMigration {
    /** What the step did: the backup taken, if any, and how many spent rows it dropped. */
    data class Outcome(val backup: Path?, val dropped: Int)

    private const val TABLE = "effect_tube_state"

    /**
     * Run the step if the database is below [CARTRIDGES_USER_VERSION]. [dbPath] is the database file,
     * the backup's directory and stem; null skips the backup. Answers null when the database was
     * already marked.
     */
    fun runIfNeeded(dataSource: DataSource, database: Database, dbPath: String?, now: Instant = Instant.now()): Outcome? {
        val found = transaction(database) {
            val version = userVersion()
            if (version >= CARTRIDGES_USER_VERSION) return@transaction null
            check(version >= CYCLE_UNIT_USER_VERSION) { "Cartridges: step 19 has not run (user_version $version)" }
            Found(table = tableExists(TABLE), rows = if (tableExists(TABLE)) rowCount(TABLE) else 0)
        } ?: return null
        val backup = if (found.rows > 0) dbPath?.let { backUpDatabase(dataSource, it, "pre-cartridges", now) } else null
        transaction(database) {
            if (found.table) {
                exec("DROP TABLE $TABLE")
                currentDialectMetadata.resetCaches()
            }
            exec("PRAGMA user_version = $CARTRIDGES_USER_VERSION", explicitStatementType = StatementType.OTHER)
        }
        if (found.rows > 0) logger.info("Cartridges: {} spent tube row(s) dropped; backup {}", found.rows, backup ?: "skipped")
        return Outcome(backup, found.rows)
    }

    private data class Found(val table: Boolean, val rows: Int)
}
