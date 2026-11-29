package uk.me.cormack.lighting7.show

import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fx.HeadPlacements
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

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
 * register change.
 */
class RigPlacements(private val read: () -> Map<String, AimPlacement>) : HeadPlacements {
    @Volatile
    private var placements: Map<String, AimPlacement> = emptyMap()

    private val pending = AtomicBoolean(false)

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
        placements = readOrKeep()
    }

    /** Read every placement again on the worker; changes that arrive while one is queued share it. */
    fun refresh() {
        if (!pending.compareAndSet(false, true)) return
        try {
            worker.execute {
                pending.set(false)
                placements = readOrKeep()
            }
        } catch (_: RejectedExecutionException) {
            pending.set(false)
        }
    }

    fun close() {
        worker.shutdownNow()
    }

    private fun readOrKeep(): Map<String, AimPlacement> = try {
        read()
    } catch (e: Exception) {
        log.warn("Could not read the rig's placements; FX aim from the last ones read", e)
        placements
    }

    private companion object {
        private val log = LoggerFactory.getLogger(RigPlacements::class.java)
    }
}
