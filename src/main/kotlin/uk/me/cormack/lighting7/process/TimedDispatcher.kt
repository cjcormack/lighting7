package uk.me.cormack.lighting7.process

import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.atomic.AtomicInteger

/**
 * A coroutine dispatcher on its own daemon threads that times its own `delay`s, for the desk's
 * timing-critical loops. [threads] above one names them `name-1`, `name-2`, …; one thread is named
 * [name] alone. Closing it shuts the threads down and drops pending `delay`s: a coroutine waiting in
 * one never resumes on the closed threads, only when it is cancelled.
 *
 * Built on a [ScheduledThreadPoolExecutor] rather than `newSingleThreadContext` /
 * `newFixedThreadPoolContext`: those hide their executor behind a wrapper that is not a
 * `ScheduledExecutorService`, and kotlinx then times every `delay` on its one shared
 * `DefaultExecutor` thread.
 *
 * [priority] is honoured on Windows, where 9 and 10 run a thread at `THREAD_PRIORITY_HIGHEST`, ahead
 * of other processes' normal threads; macOS and Linux ignore it.
 */
fun timedDispatcher(name: String, threads: Int = 1, priority: Int = Thread.NORM_PRIORITY): ExecutorCoroutineDispatcher {
    require(threads >= 1) { "threads must be at least 1, was $threads" }
    val count = AtomicInteger()
    val executor = ScheduledThreadPoolExecutor(threads) { r ->
        Thread(r, if (threads == 1) name else "$name-${count.incrementAndGet()}").apply {
            isDaemon = true
            this.priority = priority
        }
    }
    executor.executeExistingDelayedTasksAfterShutdownPolicy = false
    return executor.asCoroutineDispatcher()
}
