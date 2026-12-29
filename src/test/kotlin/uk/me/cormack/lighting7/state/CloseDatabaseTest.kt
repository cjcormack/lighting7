package uk.me.cormack.lighting7.state

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.SpeedMasterSource
import uk.me.cormack.lighting7.testsupport.ConnectionHold
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import java.sql.ResultSet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A quit's [State.closeDatabase]: one file left, nothing lost, and never a hang. */
class CloseDatabaseTest : RouteIntegrationTest() {
    private val path: Path get() = Path.of(IntegrationTestDb.path)

    @Before
    fun createMarks() {
        write("CREATE TABLE marks (n INTEGER)")
    }

    private fun sidecar(suffix: String): Path = path.resolveSibling("${path.fileName}$suffix")

    private fun write(sql: String) = transaction(state.database) { exec(sql) }

    /** Read on a connection of its own, from a copy of the one file. */
    private fun <T> inCopy(sql: String, read: (ResultSet) -> T): T {
        val copy = Files.createTempFile("close-database-", ".db")
        try {
            Files.copy(path, copy, StandardCopyOption.REPLACE_EXISTING)
            DriverManager.getConnection("jdbc:sqlite:$copy").use { c ->
                return c.createStatement().use { s -> s.executeQuery(sql).use { it.next(); read(it) } }
            }
        } finally {
            Files.deleteIfExists(copy)
        }
    }

    private fun marksInCopy(): Int = inCopy("SELECT count(*) FROM marks") { it.getInt(1) }

    @Test
    fun `closing leaves the one file, holding the last write`() {
        write("INSERT INTO marks VALUES (1)")
        runBlocking { withContext(DbLane.screenRead()) { transaction(state.database) { exec("SELECT 1") } } }
        DbLane.syncRead { transaction(state.database) { exec("SELECT 1") } }
        DbLane.showRead { transaction(state.database) { exec("SELECT 1") } }
        assertTrue(Files.exists(sidecar("-wal")), "a running desk has a WAL")

        assertTrue(state.closeDatabase())

        assertFalse(Files.exists(sidecar("-wal")))
        assertFalse(Files.exists(sidecar("-shm")))
        assertEquals(1, marksInCopy())
    }

    @Test
    fun `a grand master and a tempo moved just before the quit are kept`() {
        state.show.globalScalerState.setGrandMasterLevel(25.0)
        state.show.speedMasterBank.setBpm(null, 133.0, SpeedMasterSource.MANUAL)

        assertTrue(state.closeDatabase())

        assertEquals(25.0, inCopy("SELECT grand_master_level FROM project_scaler_states") { it.getDouble(1) })
        assertEquals(1, inCopy("SELECT count(*) FROM speed_masters WHERE bpm = 133.0") { it.getInt(1) })
    }

    @Test
    fun `a write under way, and one queued behind it, both land before it closes`() {
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = thread {
            transaction(state.database) {
                exec("INSERT INTO marks VALUES (1)")
                writing.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        assertTrue(writing.await(5, TimeUnit.SECONDS))
        val second = thread { write("INSERT INTO marks VALUES (2)") }
        awaitBlocked(second)

        var closed = false
        val closer = thread { closed = state.closeDatabase(20.seconds) }
        Thread.sleep(200)
        assertTrue(closer.isAlive, "the close waits for the write")
        release.countDown()
        listOf(first, second, closer).forEach { it.join(20_000) }

        assertTrue(closed)
        assertFalse(Files.exists(sidecar("-wal")))
        assertEquals(2, marksInCopy())
    }

    @Test
    fun `a query still running does not hold the quit past its limit`() {
        write("INSERT INTO marks VALUES (1)")
        val hold = ConnectionHold(state.database)
        hold.take()
        try {
            val started = System.nanoTime()
            assertFalse(state.closeDatabase(300.milliseconds))
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5), "the quit hung on the query")
            assertTrue(Files.exists(sidecar("-wal")), "the WAL is left for the next start")
        } finally {
            hold.release()
        }
    }

    @Test
    fun `work begun after the close is refused at once`() {
        assertTrue(state.closeDatabase())
        val started = System.nanoTime()
        assertFails { write("INSERT INTO marks VALUES (1)") }
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5))
    }

    private fun awaitBlocked(thread: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (thread.state != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals(Thread.State.TIMED_WAITING, thread.state, "the second write queues for the connection")
    }
}
