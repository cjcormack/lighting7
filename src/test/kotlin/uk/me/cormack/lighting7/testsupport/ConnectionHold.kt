package uk.me.cormack.lighting7.testsupport

import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertTrue

/** [database]'s one writer connection, held on a thread of its own from [take] until [release]. */
class ConnectionHold(private val database: Database) {
    private val held = CountDownLatch(1)
    private val released = CountDownLatch(1)
    private var holder: Thread? = null

    fun take() {
        holder = thread(name = "hold-connection") {
            transaction(database) {
                exec("SELECT 1")
                held.countDown()
                released.await()
            }
        }
        assertTrue(held.await(10, TimeUnit.SECONDS), "the connection is held")
    }

    fun release() {
        released.countDown()
        holder?.join(10_000)
    }
}
