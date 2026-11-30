package uk.me.cormack.lighting7.show

import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RigPlacementsTest {

    private fun placedAt(x: Double) = AimPlacement(StagePoint(x, 0.0, 0.0), null, null, null)

    @Test
    fun `a worker read that started before load never replaces load's newer map`() {
        val older = mapOf("head" to placedAt(1.0))
        val newer = mapOf("head" to placedAt(2.0))
        var rig = older

        val workerRead = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val afterWorkerStore = CountDownLatch(1)
        var seenAfterWorkerStore: AimPlacement? = null
        val calls = AtomicInteger()
        lateinit var placements: RigPlacements

        placements = RigPlacements { observed ->
            observed()
            when (calls.incrementAndGet()) {
                1 -> {
                    val snapshot = rig
                    workerRead.countDown()
                    releaseWorker.await()
                    snapshot
                }
                2 -> rig
                else -> {
                    seenAfterWorkerStore = placements.placementOf("head")
                    afterWorkerStore.countDown()
                    rig
                }
            }
        }
        try {
            placements.refresh()
            assertTrue(workerRead.await(5, TimeUnit.SECONDS))

            rig = newer
            placements.load()
            assertEquals(newer["head"], placements.placementOf("head"))

            releaseWorker.countDown()
            placements.refresh()
            assertTrue(afterWorkerStore.await(5, TimeUnit.SECONDS))
            assertEquals(newer["head"], seenAfterWorkerStore)
        } finally {
            releaseWorker.countDown()
            placements.close()
        }
    }

    @Test
    fun `a failed newer read still stops an older read in flight from storing`() {
        val older = mapOf("head" to placedAt(1.0))
        val workerRead = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val workerStored = CountDownLatch(1)
        val calls = AtomicInteger()
        lateinit var placements: RigPlacements

        placements = RigPlacements { observed ->
            observed()
            when (calls.incrementAndGet()) {
                1 -> {
                    workerRead.countDown()
                    releaseWorker.await()
                    older
                }
                2 -> error("database unavailable")
                else -> {
                    workerStored.countDown()
                    emptyMap()
                }
            }
        }
        try {
            placements.refresh()
            assertTrue(workerRead.await(5, TimeUnit.SECONDS))

            placements.load()
            releaseWorker.countDown()
            placements.refresh()
            assertTrue(workerStored.await(5, TimeUnit.SECONDS))
            assertEquals(null, placements.placementOf("head"))
        } finally {
            releaseWorker.countDown()
            placements.close()
        }
    }
}
