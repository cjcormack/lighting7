package uk.me.cormack.lighting7.state

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The read lanes: their reads never wait for the writer or for each other, and never write. */
class DbLanesTest {
    private lateinit var dir: Path
    private val pools = mutableListOf<AutoCloseable>()
    private lateinit var database: Database

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("db-lanes-")
        val path = dir.resolve("lanes.db").toString()
        val writer = DbPools.writer(path).also(pools::add)
        val readers = DbPools.readers(path).onEach { pools.add(it.value) }
        database = Database.connect(LanedDataSource(writer, readers))
        transaction(database) {
            exec("CREATE TABLE marks (n INTEGER)")
            exec("INSERT INTO marks VALUES (1)")
        }
    }

    @After
    fun tearDown() {
        pools.reversed().forEach { runCatching { it.close() } }
        dir.toFile().deleteRecursively()
    }

    private fun count(): Int = transaction(database) {
        exec("SELECT count(*) FROM marks") { rs -> rs.next(); rs.getInt(1) }!!
    }

    @Test
    fun `the file is in WAL mode`() {
        val mode = transaction(database) { exec("PRAGMA journal_mode") { rs -> rs.next(); rs.getString(1) } }
        assertEquals("wal", mode)
    }

    @Test
    fun `a screen read runs while the writer is held mid-write, and sees what was committed`() {
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            transaction(database) {
                exec("INSERT INTO marks VALUES (2)")
                writing.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        try {
            assertTrue(writing.await(5, TimeUnit.SECONDS))
            val started = System.nanoTime()
            val seen = runBlocking { withContext(DbLane.screenRead()) { count() } }
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(2), "the read waited for the writer")
            assertEquals(1, seen)
        } finally {
            release.countDown()
            holder.join()
        }
        assertEquals(2, count())
    }

    @Test
    fun `a write on the screen-read lane is refused`() {
        runBlocking {
            withContext(DbLane.screenRead()) {
                assertFailsWith<Exception> { transaction(database) { exec("INSERT INTO marks VALUES (3)") } }
            }
        }
        assertEquals(1, count())
    }

    @Test
    fun `a sync read runs while the writer and every screen read are held, and cannot write`() {
        val held = CountDownLatch(1 + ReadLane.SCREENS.connections)
        val release = CountDownLatch(1)
        fun hold() = transaction(database) {
            exec("SELECT count(*) FROM marks") { it.next() }
            held.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val holders = listOf(thread { hold() }) +
            List(ReadLane.SCREENS.connections) { thread { runBlocking { withContext(DbLane.screenRead()) { hold() } } } }
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS))
            val started = System.nanoTime()
            assertEquals(1, DbLane.syncRead { count() })
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(2), "the read waited for another lane")
            assertFailsWith<Exception> { DbLane.syncRead { transaction(database) { exec("INSERT INTO marks VALUES (3)") } } }
        } finally {
            release.countDown()
            holders.forEach { it.join() }
        }
        assertEquals(1, count())
    }

    @Test
    fun `a show read runs while the writer and every other lane are held, and cannot write`() {
        val held = CountDownLatch(1 + ReadLane.SCREENS.connections + ReadLane.SYNC.connections)
        val release = CountDownLatch(1)
        fun hold() = transaction(database) {
            exec("SELECT count(*) FROM marks") { it.next() }
            held.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val holders = listOf(thread { hold() }, thread { DbLane.syncRead { hold() } }) +
            List(ReadLane.SCREENS.connections) { thread { runBlocking { withContext(DbLane.screenRead()) { hold() } } } }
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS))
            val started = System.nanoTime()
            assertEquals(1, DbLane.showRead { count() })
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(2), "the read waited for another lane")
            assertFailsWith<Exception> { DbLane.showRead { transaction(database) { exec("INSERT INTO marks VALUES (3)") } } }
        } finally {
            release.countDown()
            holders.forEach { it.join() }
        }
        assertEquals(1, count())
    }

    @Test
    fun `a show read inside a transaction already open on the writer sees its uncommitted write`() {
        transaction(database) {
            exec("INSERT INTO marks VALUES (2)")
            assertEquals(2, DbLane.showRead { count() })
            rollback()
        }
        assertEquals(1, count())
    }

    @Test
    fun `an operation's holds of the writer are timed by phase, and its reads on a lane are not`() {
        val holds = WriterHolds()
        runBlocking {
            WriterHolds.measure(holds, "first") {
                transaction(database) { exec("SELECT 1"); Thread.sleep(30) }
                count()
                DbLane.syncRead { transaction(database) { exec("SELECT 1"); Thread.sleep(200) } }
                WriterHolds.phaseSuspending("second") { count() }
                WriterHolds.phase("third") { DbLane.syncRead { count() } }
            }
            count()
        }
        assertEquals(setOf("first", "second"), holds.longest.keys)
        assertTrue(holds.longest.getValue("first").inWholeMilliseconds in 30..199, "the longest one, not their sum or the lane's: ${holds.longest}")
    }
}
