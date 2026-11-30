package uk.me.cormack.lighting7.show

import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fx.HeadPlacements
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Where a patched fixture is and how its body is turned. [world] is null when it is unplaced. */
data class AimPlacement(
    val world: StagePoint?,
    val baseYawDeg: Double?,
    val basePitchDeg: Double?,
    val baseRollDeg: Double?,
)

/**
 * Every patch's [AimPlacement] in the show's rig, held in memory for [FxHead.aimAt] so an FX tick
 * aims without a database read. Read again on a worker whenever the patch, its riggings or the
 * register change. A read is numbered when it calls the `observed` function it is given, which it
 * must do inside its database transaction once that holds its connection: the pool has one
 * connection, so transactions holding it run one at a time and number order is the order in which
 * reads saw the database. An older read's result
 * never replaces a newer one's, even when the newer read failed, so [load] and the worker store in
 * the order the reads observed. A read that never calls `observed` is numbered when it returns.
 */
class RigPlacements(private val read: (observed: () -> Unit) -> Map<String, AimPlacement>) : HeadPlacements {
    @Volatile
    private var placements: Map<String, AimPlacement> = emptyMap()

    private val readsStarted = AtomicLong()

    /** The number of the read [placements] came from; guarded by [storeLock]. */
    private var storedRead = 0L
    private val storeLock = Any()

    private val pending = AtomicBoolean(false)

    @Volatile
    private var closed = false

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "rig-placements").apply { isDaemon = true }
    }

    /** Follows [fixtures]' change signals. */
    val listener = object : FixturesChangeListener {
        override fun fixturesChanged() = refresh()
        override fun patchListChanged() = refresh()
        override fun riggingListChanged() = refresh()
    }

    override fun placementOf(fixtureKey: String): AimPlacement? = placements[fixtureKey]

    /** Read every placement now, on the calling thread. */
    fun load() {
        readAndStore()
    }

    /** Read every placement again on the worker; changes that arrive while one is queued share it. */
    fun refresh() {
        if (!pending.compareAndSet(false, true)) return
        try {
            worker.execute {
                pending.set(false)
                readAndStore()
            }
        } catch (_: RejectedExecutionException) {
            pending.set(false)
        }
    }

    fun close() {
        closed = true
        worker.shutdown()
    }

    private fun readAndStore() {
        var number = 0L
        val fresh = try {
            read { if (number == 0L) number = readsStarted.incrementAndGet() }
        } catch (e: Exception) {
            if (!closed) log.warn("Could not read the rig's placements; FX aim from the last ones read", e)
            if (number != 0L) synchronized(storeLock) { storedRead = maxOf(storedRead, number) }
            return
        }
        if (number == 0L) number = readsStarted.incrementAndGet()
        synchronized(storeLock) {
            if (number > storedRead) {
                storedRead = number
                placements = fresh
            }
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(RigPlacements::class.java)
    }
}
