package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uk.me.cormack.lighting7.history.WriteOrigin
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The serial lane: every surface's undo, redo, Record and Update, one at a time in press order, off
 * the input's thread, since each opens transactions or reloads.
 *
 * One per desk, so a job still waiting on a closed desk's database holds up no other desk's presses.
 */
class SurfaceLane {
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val mutex = Mutex()

    /** Run [block] once every earlier press has finished, under the caller's [WriteOrigin]. */
    @OptIn(DelicateCoroutinesApi::class)
    fun launch(block: suspend () -> Unit): Job =
        GlobalScope.launch(dispatcher + (WriteOrigin.current() ?: EmptyCoroutineContext)) {
            mutex.withLock { block() }
        }
}
