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

/** The screen-read lane: its reads never wait for the writer, and never write. */
class DbLanesTest {
    private lateinit var dir: Path
    private val pools = mutableListOf<AutoCloseable>()
    private lateinit var database: Database

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("db-lanes-")
        val path = dir.resolve("lanes.db").toString()
        val writer = DbPools.writer(path).also(pools::add)
        val reader = DbPools.reader(path).also(pools::add)
        database = Database.connect(LanedDataSource(writer, reader))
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
}
