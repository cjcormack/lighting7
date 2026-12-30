package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.*
import io.ktor.server.resources.*
import io.ktor.server.resources.post
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.dmx.ArtNetController
import uk.me.cormack.lighting7.midi.MidiDeviceRegistry
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.perf.LatencyHistogramSnapshot
import uk.me.cormack.lighting7.perf.MidiLatencySnapshot
import uk.me.cormack.lighting7.state.State
import java.lang.management.ManagementFactory

internal fun Route.routeApiRestPerf(state: State) {
    route("/perf") {
        get<ArtNetRates> {
            val universes = state.show.fixtures.controllers
                .filterIsInstance<ArtNetController>()
                .map {
                    UniversePacketStats(
                        subnet = it.universe.subnet,
                        universe = it.universe.universe,
                        packetsPerSec = it.packetsPerSecond,
                        totalPackets = it.totalPacketsSent,
                    )
                }
            call.respond(ArtNetRatesResponse(windowSeconds = 30, universes = universes))
        }
        get<MidiLatency> {
            call.respond(
                MidiLatencyResponse(
                    windowSeconds = 30,
                    histograms = state.midiLatencyTracker.snapshot(),
                    ports = state.midiRegistry.portCcRates(),
                ),
            )
        }
        get<DeskPerf> {
            val metrics = DeskMetrics.global
            val histograms = buildMap {
                put("dmx.apply.wait", metrics.dmxApplyWait.snapshot())
                put("db.connection.wait", metrics.dbConnectionWait.snapshot())
                put("midi.queue_wait", metrics.midiQueueWait.snapshot())
                put("artnet.frame.compose", metrics.artNetFrame.compose.snapshot())
                put("artnet.frame.send", metrics.artNetFrame.send.snapshot())
                put("artnet.frame.notify", metrics.artNetFrame.notify.snapshot())
                for (frames in metrics.artNetUniverses) {
                    put("artnet.frame.lateness:${frames.universe.subnet}:${frames.universe.universe}", frames.lateness.snapshot())
                }
                for (loop in DeskMetrics.FxLoop.entries) put("fx.tick.duration:${loop.tag}", metrics.fxTick(loop).snapshot())
                for (kind in DeskMetrics.GcKind.entries) put("jvm.gc.pause:${kind.tag}", metrics.gcPause(kind).snapshot())
                for ((stage, snapshot) in state.midiLatencyTracker.snapshot().buckets) put("midi.latency:$stage", snapshot)
            }
            call.respond(
                DeskPerfResponse(
                    histograms = histograms,
                    midiBacklog = metrics.midiBacklog.get(),
                    counts = mapOf(
                        "surface.presses" to metrics.surfacePresses.get(),
                        "surface.press.writer_takes" to metrics.surfacePressWriterTakes.get(),
                    ),
                    wsClients = metrics.wsClients.get(),
                    heapUsedBytes = ManagementFactory.getMemoryMXBean().heapMemoryUsage.used,
                    threads = ManagementFactory.getThreadMXBean().threadCount,
                    syncRuns = metrics.recentSyncRuns(),
                ),
            )
        }
        post<MidiLatencyReset> {
            state.midiLatencyTracker.reset()
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

@Resource("/artnet-rates")
data object ArtNetRates

@Resource("/midi-latency")
data object MidiLatency

@Resource("/midi-latency/reset")
data object MidiLatencyReset

@Resource("/desk")
data object DeskPerf

@Serializable
data class UniversePacketStats(
    val subnet: Int,
    val universe: Int,
    val packetsPerSec: Double,
    val totalPackets: Long,
)

@Serializable
data class ArtNetRatesResponse(
    val windowSeconds: Int,
    val universes: List<UniversePacketStats>,
)

@Serializable
data class MidiLatencyResponse(
    val windowSeconds: Int,
    val histograms: MidiLatencySnapshot,
    val ports: List<MidiDeviceRegistry.PortCcRates>,
)

/**
 * The desk's own recorders as they stand, for the soak harness to diff between two reads: every
 * histogram is cumulative (`MetricsReporter` windows them without resetting), apart from the MIDI
 * stages, which `POST /perf/midi-latency/reset` clears.
 */
@Serializable
data class DeskPerfResponse(
    val histograms: Map<String, LatencyHistogramSnapshot>,
    /** Cumulative while telemetry is off; `MetricsReporter` drains it every window while on. */
    val midiBacklog: Long,
    /**
     * Running totals since the desk started, never reset: surface presses that reached a binding, and
     * the writer connections they took on their own thread.
     */
    val counts: Map<String, Long>,
    val wsClients: Int,
    val heapUsedBytes: Long,
    val threads: Int,
    val syncRuns: List<DeskMetrics.SyncRunTiming>,
)
