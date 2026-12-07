package uk.me.cormack.lighting7.dmx

import java.util.concurrent.Executors

/**
 * Runs the Art-Net output's logging, in order, on one daemon thread at normal priority. A thread
 * inherits its creator's priority and a log call can start threads (Sentry's log batcher and its
 * transport), so logging on a transmit thread would leave them running at its raised priority.
 */
internal object ArtNetLogThread {
    const val NAME = "ArtNet-log"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, NAME).apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }

    fun log(block: () -> Unit) = executor.execute(block)
}
