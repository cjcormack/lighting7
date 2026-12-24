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
 * The desk's two connection pools and the lane that picks between them.
 *
 * The **writer** is the one connection that may write, since SQLite has a single writer. Every
 * transaction runs on it unless it is on the **screen-read lane** (`plugins/ScreenReadLane.kt`), which
 * takes a `query_only` connection from the **reader** pool instead. In WAL mode the readers and the
 * writer never wait for each other, so the screens' polled reads never queue in front of a GO.
 *
 * A transaction on the screen-read lane that writes fails with `SQLITE_READONLY`.
 */
object DbLane {
    private val screenRead = ThreadLocal.withInitial { false }

    /** The coroutine context that puts every transaction under it on the screen-read lane. */
    fun screenRead(): CoroutineContext = screenRead.asContextElement(true)

    internal val isScreenRead: Boolean get() = screenRead.get()
}

/** Each connection from [writer], or from [reader] on the screen-read lane. */
internal class LanedDataSource(
    private val writer: HikariDataSource,
    private val reader: HikariDataSource,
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
            return connect(if (DbLane.isScreenRead) reader else writer)
        } finally {
            waiting.decrementAndGet()
        }
    }

    /**
     * Refuse new connections, wait for every one given out or already asked for to come back, then close
     * both pools. Waits as long as that takes, since closing a Hikari pool strands a connection in use
     * and SQLite folds the WAL in only when the last one closes.
     */
    fun closeWhenIdle() {
        closing = true
        while (waiting.get() > 0 || writer.inUse || reader.inUse) Thread.sleep(IDLE_POLL_MS)
        closeNow()
    }

    /** Close both pools without waiting for the connections in use. */
    fun closeNow() {
        closing = true
        runCatching { reader.close() }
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
    const val READERS = 4

    fun writer(path: String, metrics: MetricsTrackerFactory? = null): HikariDataSource = HikariDataSource(HikariConfig().apply {
        poolName = "lighting7-writer"
        base(path)
        // Persisted in the file once set, so the readers open it in WAL too.
        dataSourceProperties = SQLiteConfig().apply { setJournalMode(SQLiteConfig.JournalMode.WAL) }.toProperties()
        maximumPoolSize = 1
        metrics?.let { metricsTrackerFactory = it }
        validate()
    })

    fun reader(path: String): HikariDataSource = HikariDataSource(HikariConfig().apply {
        poolName = "lighting7-screen-reads"
        base(path)
        maximumPoolSize = READERS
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
