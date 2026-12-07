package uk.me.cormack.lighting7.dmx

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import org.slf4j.LoggerFactory
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Nothing the Art-Net output logs is logged on a transmit thread: a log call can start Sentry's
 * threads, and they would inherit the transmit thread's raised priority.
 */
class ArtNetLogThreadTest {

    private data class Logged(val level: Level, val message: String, val thread: String, val priority: Int)

    private class Recorder : AppenderBase<ILoggingEvent>() {
        val logged = LinkedBlockingQueue<Logged>()

        override fun append(event: ILoggingEvent) {
            val t = Thread.currentThread()
            logged += Logged(event.level, event.formattedMessage, t.name.substringBefore(" @"), t.priority)
        }
    }

    private fun <T> recording(loggerClass: Class<*>, block: (Recorder) -> T): T {
        val logger = LoggerFactory.getLogger(loggerClass) as Logger
        val recorder = Recorder().apply { start() }
        logger.addAppender(recorder)
        try {
            return block(recorder)
        } finally {
            logger.detachAppender(recorder)
            recorder.stop()
        }
    }

    private fun Recorder.next(): Logged = checkNotNull(logged.poll(5, TimeUnit.SECONDS)) { "nothing logged in 5 s" }

    private fun Logged.where() = thread to priority

    private val logThread = ArtNetLogThread.NAME to Thread.NORM_PRIORITY

    @Test
    fun `a transport's failure is logged off the transmit thread`() = recording(DefaultArtNetTransport::class.java) { recorder ->
        val controller = ArtNetController(Universe(0, 3), address = "[unresolvable", transport = DefaultArtNetTransport(bindPort = 0))
        try {
            val failed = recorder.next()
            assertEquals(Level.WARN, failed.level)
            assertEquals("Art-Net output to [unresolvable failed; dropping frames until it recovers", failed.message)
            assertEquals(logThread, failed.where())
        } finally {
            controller.close()
            controller.awaitClosed(5_000)
        }
    }

    @Test
    fun `failure then recovery are logged in order, off the sending thread`() = recording(DefaultArtNetTransport::class.java) { recorder ->
        DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { rx ->
            val sending = DefaultArtNetTransport(bindPort = 0, destinationPort = rx.localPort)
            try {
                sending.start()
                thread(name = "ArtNetThread-test", priority = Thread.MAX_PRIORITY) {
                    sending.unicastDmx("[unresolvable", 0, 0, ByteArray(2))
                    sending.unicastDmx(InetAddress.getLoopbackAddress().hostAddress, 0, 0, ByteArray(2))
                }.join()
                rx.soTimeout = 2_000
                rx.receive(DatagramPacket(ByteArray(64), 64))

                val failed = recorder.next()
                val resumed = recorder.next()
                assertEquals(Level.WARN to logThread, failed.level to failed.where())
                assertEquals(Level.INFO, resumed.level)
                assertEquals("Art-Net output to ${InetAddress.getLoopbackAddress().hostAddress} resumed", resumed.message)
                assertEquals(logThread, resumed.where())
            } finally {
                sending.stop()
            }
        }
    }

    @Test
    fun `a transmit loop that bails out is logged off the transmit thread`() = recording(ArtNetController::class.java) { recorder ->
        val failing = object : ArtNetTransport {
            override fun start() {}
            override fun stop() {}
            override fun broadcastDmx(subnet: Int, universe: Int, dmxData: ByteArray) = throw IllegalStateException("test send failure")
            override fun unicastDmx(address: String, subnet: Int, universe: Int, dmxData: ByteArray) =
                throw IllegalStateException("test send failure")
        }
        val controller = ArtNetController(Universe(0, 4), transport = failing)
        try {
            val stopped = recorder.next()
            assertEquals(Level.ERROR, stopped.level)
            assertEquals("ArtNet 0:4 stopped transmitting", stopped.message)
            assertEquals(logThread, stopped.where())
        } finally {
            controller.close()
        }
    }
}
