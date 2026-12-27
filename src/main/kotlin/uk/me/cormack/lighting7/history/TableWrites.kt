package uk.me.cormack.lighting7.history

import org.jetbrains.exposed.v1.core.Table

/**
 * Which tables the database's commits have written, counted commit by commit: a sync run takes a [mark]
 * before it reads the show and asks [since] it before an import writes over that reading. Fed by the
 * [JournalInterceptor] while each commit still holds the one writer connection, so a transaction that has
 * begun on it sees every commit before it. Runtime only.
 */
class TableWrites {
    private var count = 0L
    private val lastWrite = HashMap<Table, Long>()

    @Synchronized
    fun mark(): Long = count

    @Synchronized
    fun since(mark: Long): Set<Table> = lastWrite.filterValues { it > mark }.keys

    @Synchronized
    internal fun wrote(tables: Set<Table>) {
        count++
        tables.forEach { lastWrite[it] = count }
    }
}
