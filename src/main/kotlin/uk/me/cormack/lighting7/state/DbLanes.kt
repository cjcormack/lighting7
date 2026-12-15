package uk.me.cormack.lighting7.state

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.metrics.MetricsTrackerFactory
import kotlinx.coroutines.asContextElement
import org.sqlite.SQLiteConfig
import java.sql.Connection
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
    private val writer: DataSource,
    private val reader: DataSource,
) : DataSource by writer {
    override fun getConnection(): Connection = pick().connection

    override fun getConnection(username: String?, password: String?): Connection = pick().getConnection(username, password)

    private fun pick(): DataSource = if (DbLane.isScreenRead) reader else writer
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
