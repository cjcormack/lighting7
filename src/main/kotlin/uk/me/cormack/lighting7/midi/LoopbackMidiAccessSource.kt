package uk.me.cormack.lighting7.midi

import io.ktor.server.config.ApplicationConfig
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.state.optionalString
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.net.SocketException

/**
 * The soak harness's pretend X-Touch Compact: one input and one output
 * port named like the real surface, so the show's own bindings answer it, fed over a UDP socket on
 * loopback instead of USB. Each datagram the harness sends is one MIDI message, handed to the input
 * listener on this source's own receive thread as a device's input thread would; each message the
 * desk sends back goes as one datagram to whoever sent last.
 *
 * Only `soak.surfacePort` builds one ([forConfig]), and then the desk opens no platform MIDI at all,
 * so a harness desk on the operator's machine never takes a real surface.
 */
class LoopbackMidiAccessSource(port: Int) : MidiAccessSource {
    private val socket = DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), port))

    @Volatile
    private var listener: ((ByteArray, Int, Int) -> Unit)? = null

    @Volatile
    private var peer: SocketAddress? = null

    /** The port it listens on: the one asked for, or the one the system gave for 0. */
    val port: Int get() = socket.localPort

    private val receiver = Thread(::receive, "midi-loopback-in").apply {
        isDaemon = true
        start()
    }

    override val name: String = "Loopback"

    override fun enumerateInputs(): List<MidiDevicePort> = listOf(INPUT)

    override fun enumerateOutputs(): List<MidiDevicePort> = listOf(OUTPUT)

    override suspend fun openInput(portId: String): MidiInputSource {
        require(portId == INPUT.id) { "No loopback input $portId" }
        return object : MidiInputSource {
            override fun setListener(listener: (ByteArray, Int, Int) -> Unit) {
                this@LoopbackMidiAccessSource.listener = listener
            }

            override fun close() {
                listener = null
            }
        }
    }

    override suspend fun openOutput(portId: String): MidiSendTarget {
        require(portId == OUTPUT.id) { "No loopback output $portId" }
        return MidiSendTarget { bytes ->
            val to = peer ?: return@MidiSendTarget
            socket.send(DatagramPacket(bytes, bytes.size, to))
        }
    }

    /** Ends the receive thread; the registry calls it only at shutdown, since nothing rebuilds this source. */
    override fun close() {
        socket.close()
        receiver.join(1_000)
    }

    private fun receive() {
        val buffer = ByteArray(MAX_MESSAGE)
        while (!socket.isClosed) {
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
            } catch (_: SocketException) {
                return
            }
            peer = packet.socketAddress
            try {
                listener?.invoke(buffer, 0, packet.length)
            } catch (t: Throwable) {
                logger.warn("Loopback MIDI input listener failed: {}", t.toString())
            }
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(LoopbackMidiAccessSource::class.java)

        /** Long enough for any surface's sysex; a channel message is three bytes. */
        private const val MAX_MESSAGE = 1024

        const val PORT_NAME = "X-Touch Compact (loopback)"

        private val INPUT = MidiDevicePort("loopback-in", PORT_NAME, "Lighting7 soak harness", PortDirection.INPUT)
        private val OUTPUT = MidiDevicePort("loopback-out", PORT_NAME, "Lighting7 soak harness", PortDirection.OUTPUT)

        /** The config key that turns it on, a UDP port on loopback. Absent, the desk opens platform MIDI as usual. */
        const val CONFIG_KEY = "soak.surfacePort"

        /** Built when [CONFIG_KEY] names a port, else null. */
        fun forConfig(config: ApplicationConfig): LoopbackMidiAccessSource? =
            config.optionalString(CONFIG_KEY)?.toInt()?.let(::LoopbackMidiAccessSource)
    }
}
