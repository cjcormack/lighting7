package uk.me.cormack.lighting7.state

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.MetricsTrackerFactory
import kotlinx.coroutines.asContextElement
import org.sqlite.SQLiteConfig
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import kotlin.coroutines.CoroutineContext

/**
 * The desk's connection pools and the lane that picks between them.
 *
 * The **writer** is the one connection that may write, since SQLite has a single writer. Every
 * transaction runs on it unless it is on a [ReadLane], which takes a `query_only` connection from that
 * lane's own pool instead. In WAL mode a reader and the writer never wait for each other, and lanes do
 * not share connections, so one lane's reads never queue in front of a GO or of another lane's.
 *
 * A transaction on a read lane that writes fails with `SQLITE_READONLY`. One already open when a lane is
 * entered keeps the connection it has.
 */
object DbLane {
    private val lane = ThreadLocal<ReadLane?>()

    /** The coroutine context that puts every transaction under it on the screen-read lane. */
    fun screenRead(): CoroutineContext = lane.asContextElement(ReadLane.SCREENS)

    /** [block] with every transaction it begins on [ReadLane.SYNC]. */
    fun <T> syncRead(block: () -> T): T = on(ReadLane.SYNC, block)

    /** [block] with every transaction it begins on [ReadLane.SHOW]: a GO's reads, and what follows one. */
    fun <T> showRead(block: () -> T): T = on(ReadLane.SHOW, block)

    private inline fun <T> on(readLane: ReadLane, block: () -> T): T {
        val outer = lane.get()
        lane.set(readLane)
        try {
            return block()
        } finally {
            lane.set(outer)
        }
    }

    /** The lane this thread is on; null is the writer. */
    internal val current: ReadLane? get() = lane.get()
}

/** The read lanes, each with a pool of [connections] of its own. */
enum class ReadLane(internal val poolName: String, internal val connections: Int) {
    /** The screens' polled reads (`plugins/ScreenReadLane.kt`). */
    SCREENS("lighting7-screen-reads", 4),

    /** A sync run's whole-show reads: long, and one at a time. */
    SYNC("lighting7-sync-reads", 1),

    /**
     * A GO's reads before its light, and the reads of what follows a GO or an edit: run state, scenery,
     * Move in dark's plan, the run recorder, binding health, the surface's lights, and the palette and Look
     * snapshots. Never the screens', so tablets reloading cannot queue in front of a GO.
     */
    SHOW("lighting7-show-reads", 3),
}

/** Each connection from [writer], or from the [readers] of the lane the caller is on. */
internal class LanedDataSource(
    private val writer: HikariDataSource,
    private val readers: Map<ReadLane, HikariDataSource>,
) : DataSource by writer {
    /** Callers between asking for a connection and having one; read with [closing] by [closeWhenIdle]. */
    private val waiting = AtomicInteger()

    @Volatile private var closing = false

    override fun getConnection(): Connection = admit { it.connection }

    override fun getConnection(username: String?, password: String?): Connection = admit { it.getConnection(username, password) }

    private inline fun admit(connect: (DataSource) -> Connection): Connection {
        waiting.incrementAndGet()
        try {
            if (closing) throw SQLException("The database is closing")
            val lane = DbLane.current ?: return WriterHolds.metered(connect(writer))
            return connect(readers.getValue(lane))
        } finally {
            waiting.decrementAndGet()
        }
    }

    /**
     * Refuse new connections, wait for every one given out or already asked for to come back, then close
     * the pools. Waits as long as that takes, since closing a Hikari pool strands a connection in use
     * and SQLite folds the WAL in only when the last one closes.
     */
    fun closeWhenIdle() {
        closing = true
        while (waiting.get() > 0 || writer.inUse || readers.values.any { it.inUse }) Thread.sleep(IDLE_POLL_MS)
        closeNow()
    }

    /** Close the pools without waiting for the connections in use. */
    fun closeNow() {
        closing = true
        readers.values.forEach { runCatching { it.close() } }
        runCatching { writer.close() }
    }

    /** False once closed, when the pool has no bean to ask. */
    private val HikariDataSource.inUse: Boolean
        get() = !isClosed && (hikariPoolMXBean?.activeConnections ?: 0) > 0

    private companion object {
        const val IDLE_POLL_MS = 10L
    }
}

internal object DbPools {
    fun writer(path: String, metrics: MetricsTrackerFactory? = null): HikariDataSource = HikariDataSource(HikariConfig().apply {
        poolName = "lighting7-writer"
        base(path)
        // Persisted in the file once set, so the readers open it in WAL too.
        dataSourceProperties = SQLiteConfig().apply { setJournalMode(SQLiteConfig.JournalMode.WAL) }.toProperties()
        maximumPoolSize = 1
        metrics?.let { metricsTrackerFactory = it }
        validate()
    })

    /** A pool for every [ReadLane]. */
    fun readers(path: String): Map<ReadLane, HikariDataSource> {
        val opened = mutableMapOf<ReadLane, HikariDataSource>()
        try {
            return ReadLane.entries.associateWithTo(opened) { reader(path, it) }
        } catch (e: Throwable) {
            opened.values.forEach { it.close() }
            throw e
        }
    }

    private fun reader(path: String, lane: ReadLane): HikariDataSource = HikariDataSource(HikariConfig().apply {
        poolName = lane.poolName
        base(path)
        maximumPoolSize = lane.connections
        connectionInitSql = "PRAGMA query_only = 1"
        validate()
    })

    private fun HikariConfig.base(path: String) {
        driverClassName = "org.sqlite.JDBC"
        jdbcUrl = "jdbc:sqlite:$path"
        isAutoCommit = false
        transactionIsolation = "TRANSACTION_SERIALIZABLE"
    }
}
