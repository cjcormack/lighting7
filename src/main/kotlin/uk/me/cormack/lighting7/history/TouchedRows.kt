package uk.me.cormack.lighting7.history

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.Transaction
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.slf4j.LoggerFactory
import org.sqlite.SQLiteConnection
import uk.me.cormack.lighting7.sync.RecordFolders
import uk.me.cormack.lighting7.sync.SyncDispositions
import java.lang.ref.WeakReference
import java.sql.Connection

/**
 * Which records a transaction's writes can have changed, for [JournalInterceptor] to export instead of
 * whole folders. `TEMP` triggers on the writer's connection note, for every row a journaled table gains,
 * loses or changes, the row id of the record it is written into: its own, or its owner's for an embedded
 * row, before and after an update. SQLite runs them for every statement, so nothing depends on how a
 * write was made, and a rollback takes the notes back with the write.
 *
 * Anything that leaves a folder in doubt answers it whole: a trigger missing, an owner that is gone, a
 * record taken away that other folders' records can name, or too many rows to be worth picking out.
 */
internal class TouchedRows {
    private var connection = WeakReference<Any>(null)
    private val watched = mutableSetOf<Table>()

    /** Put the triggers on [tables], before a write to them. The pool replaces its connection now and then, and they go with it. */
    @Synchronized
    fun watch(transaction: Transaction, tables: Collection<Table>) {
        val jdbc = (transaction as JdbcTransaction).jdbc
        val current = jdbc.unwrap(SQLiteConnection::class.java)
        if (connection.get() !== current) {
            watched.clear()
            connection = WeakReference(current)
        }
        val missing = tables.filter { it !in watched && it in JOURNALED }
        if (missing.isEmpty()) return
        try {
            jdbc.createStatement().use { statement ->
                statement.execute("PRAGMA recursive_triggers = ON") // Without it, the row a REPLACE takes away goes unnoted.
                statement.execute("CREATE TEMP TABLE IF NOT EXISTS $NOTES (folder TEXT NOT NULL, record INTEGER, gone INTEGER NOT NULL)")
                missing.flatMap(::triggersFor).forEach(statement::execute)
            }
            watched += missing
        } catch (e: Exception) {
            log.warn("Could not watch {}; its folders are exported whole", missing.map { it.tableName }, e)
        }
    }

    /** Forget which triggers stand: a rollback takes away those made in the transaction. */
    @Synchronized
    fun forget() = watched.clear()

    /**
     * The records [transaction]'s writes to [tables] have touched. Clears the notes.
     */
    @Synchronized
    fun take(transaction: Transaction, tables: Set<Table>): Touched {
        val journaled = tables.filter { it in JOURNALED }
        if (journaled.isEmpty()) return Touched.NOTHING
        val jdbc = (transaction as JdbcTransaction).jdbc
        return try {
            jdbc.createStatement().use { statement ->
                val standing = statement.executeQuery("SELECT name FROM temp.sqlite_master WHERE type = 'trigger'").use { rows ->
                    buildSet { while (rows.next()) add(rows.getString(1)) }
                }
                val unwatched = journaled.filter { table -> EVENTS.any { triggerName(table, it) !in standing } }
                val whole = unwatched.mapTo(mutableSetOf(), ::folderOf)
                val ids = mutableMapOf<String, MutableSet<Int>>()
                var linkGone = false
                statement.executeQuery("SELECT DISTINCT folder, record, gone FROM $NOTES").use { rows ->
                    while (rows.next()) {
                        val folder = rows.getString(1)
                        val record = rows.getInt(2)
                        if (rows.wasNull()) whole += folder else ids.getOrPut(folder, ::mutableSetOf) += record
                        if (rows.getInt(3) != 0 && folder in SyncDispositions.linkedFolders) linkGone = true
                    }
                }
                statement.execute("DELETE FROM $NOTES")
                val rows = (ids.keys + whole).associateWith { folder ->
                    ids[folder]?.takeUnless { linkGone || folder in whole || folder in ALWAYS_WHOLE || it.size > MOST_ROWS }
                }
                Touched(rows, ids, unread = unwatched.isNotEmpty())
            }
        } catch (e: Exception) {
            log.warn("Could not read which rows a commit changed; exporting its folders whole", e)
            watched.clear()
            Touched(journaled.associate { folderOf(it) to null }, emptyMap(), unread = true)
        }
    }

    /**
     * The records a transaction touched: [rows] are the row ids to read in each journaled folder, null for a
     * folder to read whole, with no folder nothing in changed; [ids] every one noted, whole or not. [unread]
     * where a table's writes were not all noted.
     */
    class Touched(val rows: Map<String, Set<Int>?>, val ids: Map<String, Set<Int>>, val unread: Boolean) {
        companion object {
            val NOTHING = Touched(emptyMap(), emptyMap(), unread = false)
        }
    }

    companion object {
        private val log = LoggerFactory.getLogger(TouchedRows::class.java)

        private const val NOTES = "history_touched"

        /** Past this many rows of one folder, reading it whole costs no more. */
        private const val MOST_ROWS = 500

        private val EVENTS = listOf("INSERT", "UPDATE", "DELETE")

        private val JdbcTransaction.jdbc: Connection get() = connection.connection as Connection

        private fun triggerName(table: Table, event: String) = "history_${table.tableName}_${event.lowercase()}"

        /** `project.json` also names where its venue syncs, which a write to another project's row can move. */
        private val ALWAYS_WHOLE = setOf(SyncDispositions.PROJECT_FOLDER)

        /**
         * The tables whose rows are journaled: every record folder's but the logs, which the history never
         * sees (show-time plan D13).
         */
        internal val JOURNALED: Set<Table> =
            (SyncDispositions.folders - RecordFolders.LOGS).flatMapTo(mutableSetOf(), SyncDispositions::tablesOf)

        /** Whether a write to [table] can change a record the windows learn of through [RecordAnnouncements]. */
        internal fun isTold(table: Table): Boolean = table in JOURNALED && folderOf(table) !in HistoryService.TOLD_BY_THEIR_OWN

        private fun folderOf(table: Table): String = SyncDispositions.folderOf(table)!!

        /**
         * SQL for the id of the record [row] of [table] is written into: a record's own id, else its owner's,
         * found through the folder's other tables. It reads NULL where an owner on the way is gone, and
         * where the schema does not say who owns the row.
         */
        internal fun recordOf(table: Table, row: String): String {
            val folder = folderOf(table)
            val records = SyncDispositions.recordTableOf(folder)
            if (table == records) return "$row.id"
            val owner = table.columns.mapNotNull { column ->
                column.referee?.table?.takeIf { it != table && SyncDispositions.folderOf(it) == folder }?.let { column to it }
            }.singleOrNull() ?: return "NULL"
            val (column, parent) = owner
            if (parent == records) return "$row.${column.name}"
            return "(SELECT ${recordOf(parent, parent.tableName)} FROM ${parent.tableName} WHERE ${parent.tableName}.id = $row.${column.name})"
        }

        private fun triggersFor(table: Table): List<String> {
            val folder = folderOf(table)
            val gone = if (table == SyncDispositions.recordTableOf(folder)) 1 else 0
            fun note(row: String, gone: Int) = "INSERT INTO $NOTES VALUES ('$folder', ${recordOf(table, row)}, $gone);"
            return EVENTS.map { event ->
                val notes = when (event) {
                    "INSERT" -> note("NEW", 0)
                    "UPDATE" -> note("OLD", 0) + " " + note("NEW", 0)
                    else -> note("OLD", gone)
                }
                "CREATE TEMP TRIGGER IF NOT EXISTS ${triggerName(table, event)} AFTER $event ON main.${table.tableName} BEGIN $notes END"
            }
        }
    }
}
