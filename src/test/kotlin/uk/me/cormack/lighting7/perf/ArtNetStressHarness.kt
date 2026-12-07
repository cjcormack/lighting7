package uk.me.cormack.lighting7.perf

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Assume
import uk.me.cormack.lighting7.dmx.ChannelChange
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.BlendMode
import uk.me.cormack.lighting7.fx.CycleLength
import uk.me.cormack.lighting7.fx.FxOutputType
import uk.me.cormack.lighting7.midi.KtMidiController
import uk.me.cormack.lighting7.midi.MidiDeviceHandle
import uk.me.cormack.lighting7.midi.MidiDevicePort
import uk.me.cormack.lighting7.midi.MidiFeedbackMessage
import uk.me.cormack.lighting7.midi.MidiSendTarget
import uk.me.cormack.lighting7.midi.PortDirection
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoUniverseConfig
import uk.me.cormack.lighting7.models.UserRole
import uk.me.cormack.lighting7.moduleWithState
import uk.me.cormack.lighting7.routes.AddFxRequest
import uk.me.cormack.lighting7.routes.LoginRequest
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.Overrides
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.TEST_PASSWORD
import uk.me.cormack.lighting7.testsupport.TestJson
import uk.me.cormack.lighting7.testsupport.seedUser
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.function.LongConsumer
import kotlin.random.Random
import kotlin.test.Test

/**
 * Art-Net output under load, for comparing two builds back to back. It uses only long-standing desk
 * API, so the same file runs on an older build from a second worktree.
 *
 * It boots a whole desk in this JVM — a [State] on a scratch database, a show with four ARTNET
 * universes unicast to 127.0.0.1, a real Netty server on a loopback port — and binds a UDP receiver
 * on 127.0.0.1:6454 first, so the show's shared Art-Net socket falls back to an ephemeral port and
 * every frame it sends lands here. Frame timing is therefore the receiver's view, send included.
 *
 * Loads, each optional: a storm of short `delay`s on `Dispatchers.Default` and periodic blocks of
 * kotlinx's shared `DefaultExecutor` thread (the two ways that thread runs late), CPU hogs in other
 * processes (`stress-ng`, or shell busy-loops), all 4 × 512 channels fading, persistent FX and FX
 * add/remove churn through REST, and REST and WebSocket probes. `--lifecycle-rounds` instead switches
 * projects with scripts sitting in `delay` loops and MIDI controllers opening and closing, counting
 * threads by name each round. `--stall-dump-ms=N` dumps the transmit threads' and the shared timer's
 * stacks whenever no frame has arrived for N ms.
 *
 * Raw samples go to CSV under `--out` (default `build/artnet-stress/<label>/<scenario>`).
 *
 * Skipped unless `-Dartnet.stress=true`:
 *
 * ```
 * LC_ALL=C.UTF-8 ./gradlew :test --tests uk.me.cormack.lighting7.perf.ArtNetStressHarness \
 *     -x buildFrontend -x copyFrontend -Dartnet.stress=true \
 *     -Dartnet.stress.jvmArgs="-Dkotlinx.coroutines.debug=off -Xmx2g" \
 *     -Dartnet.stress.args="--label=branch --scenario=timer-block --duration-sec=120 --timer-block=5000:150:600"
 * ```
 */
class ArtNetStressHarness {
    @Test
    fun `stress art-net output`() {
        Assume.assumeTrue("Set -D$FLAG=true to run the Art-Net stress harness", System.getProperty(FLAG) == "true")
        val raw = System.getProperty(ARGS_FLAG, "")
        runArtNetStress(if (raw.isBlank()) emptyArray() else raw.trim().split(Regex("\\s+")).toTypedArray())
    }

    private companion object {
        const val FLAG = "artnet.stress"
        const val ARGS_FLAG = "artnet.stress.args"
    }
}

internal data class StressArgs(
    val label: String = "build",
    val scenario: String = "baseline",
    val durationSec: Int = 60,
    val settleSec: Int = 5,
    val universes: Int = 4,
    val fixturesPerUniverse: Int = 64,
    val timerStorm: Int = 0,
    val timerStormSpinUs: Int = 0,
    val timerBlock: Triple<Long, Long, Long>? = null,
    val cpuHogs: Int = 0,
    val fades: Boolean = false,
    val fadeMs: Long = 2_000,
    val fadeEveryMs: Long = 2_500,
    val fx: Int = 0,
    val fxChurn: Int = 0,
    val uiProbeMs: Long = 0,
    val lifecycleRounds: Int = 0,
    val lifecycleScripts: Int = 2,
    val lifecycleBlockingScript: Boolean = false,
    val lifecycleMidi: Int = 3,
    val stallDumpMs: Long = 0,
    val out: File? = null,
) {
    val outDir: File get() = out ?: File("build/artnet-stress/$label/$scenario")

    companion object {
        fun parse(args: Array<String>): StressArgs {
            var a = StressArgs()
            for (arg in args) {
                val (k, v) = arg.removePrefix("--").split("=", limit = 2).let { it[0] to it.getOrElse(1) { "true" } }
                a = when (k) {
                    "label" -> a.copy(label = v)
                    "scenario" -> a.copy(scenario = v)
                    "duration-sec" -> a.copy(durationSec = v.toInt())
                    "settle-sec" -> a.copy(settleSec = v.toInt())
                    "universes" -> a.copy(universes = v.toInt())
                    "fixtures-per-universe" -> a.copy(fixturesPerUniverse = v.toInt())
                    "timer-storm" -> a.copy(timerStorm = v.toInt())
                    "timer-storm-spin-us" -> a.copy(timerStormSpinUs = v.toInt())
                    "timer-block" -> v.split(":").map { it.toLong() }.let { a.copy(timerBlock = Triple(it[0], it[1], it[2])) }
                    "cpu-hogs" -> a.copy(cpuHogs = v.toInt())
                    "fades" -> a.copy(fades = v.toBoolean())
                    "fade-ms" -> a.copy(fadeMs = v.toLong())
                    "fade-every-ms" -> a.copy(fadeEveryMs = v.toLong())
                    "fx" -> a.copy(fx = v.toInt())
                    "fx-churn" -> a.copy(fxChurn = v.toInt())
                    "ui-probe-ms" -> a.copy(uiProbeMs = v.toLong())
                    "lifecycle-rounds" -> a.copy(lifecycleRounds = v.toInt())
                    "lifecycle-scripts" -> a.copy(lifecycleScripts = v.toInt())
                    "lifecycle-blocking-script" -> a.copy(lifecycleBlockingScript = v.toBoolean())
                    "lifecycle-midi" -> a.copy(lifecycleMidi = v.toInt())
                    "stall-dump-ms" -> a.copy(stallDumpMs = v.toLong())
                    "out" -> a.copy(out = File(v))
                    else -> error("unknown argument --$k")
                }
            }
            return a
        }
    }
}

/** Columns of growable primitive storage, written by one thread and read after it stops. */
private class FrameLog {
    var size = 0
        private set
    private var t = LongArray(1 shl 16)
    private var uni = IntArray(1 shl 16)
    private var seq = IntArray(1 shl 16)
    private var c1 = IntArray(1 shl 16)
    private var c300 = IntArray(1 shl 16)
    private var c512 = IntArray(1 shl 16)

    fun add(nanos: Long, universe: Int, sequence: Int, v1: Int, v300: Int, v512: Int) {
        if (size == t.size) {
            val n = size * 2
            t = t.copyOf(n); uni = uni.copyOf(n); seq = seq.copyOf(n)
            c1 = c1.copyOf(n); c300 = c300.copyOf(n); c512 = c512.copyOf(n)
        }
        t[size] = nanos; uni[size] = universe; seq[size] = sequence
        c1[size] = v1; c300[size] = v300; c512[size] = v512
        size++
    }

    fun time(i: Int) = t[i]
    fun universe(i: Int) = uni[i]

    fun writeCsv(file: File, origin: Long) = file.bufferedWriter().use { w ->
        w.write("t_ms,universe,seq,ch1,ch300,ch512\n")
        for (i in 0 until size) {
            w.write("%.4f,%d,%d,%d,%d,%d\n".format((t[i] - origin) / 1e6, uni[i], seq[i], c1[i], c300[i], c512[i]))
        }
    }
}

/** Receives ArtDMX on 127.0.0.1:[port]; binding it first is what diverts the show's output here. */
private class FrameReceiver(port: Int) : Thread("stress-receiver") {
    val socket = DatagramSocket(null).apply {
        reuseAddress = false
        receiveBufferSize = 4 shl 20
        bind(InetSocketAddress(InetAddress.getLoopbackAddress(), port))
    }
    val log = FrameLog()
    @Volatile var otherPackets = 0L
    @Volatile var lastFrameNanos = 0L

    init { isDaemon = true }

    override fun run() {
        val buf = ByteArray(1024)
        val packet = DatagramPacket(buf, buf.size)
        while (!socket.isClosed) {
            try {
                socket.receive(packet)
            } catch (_: SocketException) {
                break
            }
            val now = System.nanoTime()
            val len = packet.length
            val isDmx = len >= 18 && buf[0] == 'A'.code.toByte() && buf[8] == 0x00.toByte() && buf[9] == 0x50.toByte()
            if (!isDmx) { otherPackets++; continue }
            val portAddress = (buf[14].toInt() and 0xFF) or ((buf[15].toInt() and 0xFF) shl 8)
            fun ch(n: Int) = if (18 + n - 1 < len) buf[18 + n - 1].toInt() and 0xFF else -1
            lastFrameNanos = now
            synchronized(log) { log.add(now, portAddress, buf[12].toInt() and 0xFF, ch(1), ch(300), ch(512)) }
        }
    }
}

/** Timestamped rows from any thread, written out at the end. */
private class Rows(private val header: String) {
    private val q = ConcurrentLinkedQueue<String>()
    fun add(row: String) { q.add(row) }
    val size: Int get() = q.size
    fun write(file: File) = file.bufferedWriter().use { w -> w.write(header + "\n"); q.forEach { w.write(it + "\n") } }
}

private fun ms(nanos: Long, origin: Long) = "%.4f".format((nanos - origin) / 1e6)

private fun log(msg: String) = println("[artnet-stress] $msg")

internal fun runArtNetStress(argv: Array<String>) {
    val args = StressArgs.parse(argv)
    val out = args.outDir.apply { deleteRecursively(); mkdirs() }
    log("args=$args out=${out.absolutePath}")

    val receiver = FrameReceiver(6454).also { it.start() }
    IntegrationTestDb.reset()
    val state = State(testAppConfig())
    val projectA = seedProject(state, "Stress A", args.universes, args.fixturesPerUniverse, current = true)
    val projectB = if (args.lifecycleRounds > 0) seedProject(state, "Stress B", args.universes, 8, current = false) else 0
    state.initializeShow()
    state.show.start()
    seedUser(state, "stress", UserRole.ADMIN)

    File(out, "env.txt").writeText(
        buildString {
            appendLine("label=${args.label}")
            appendLine("args=${argv.joinToString(" ")}")
            appendLine("java.version=${System.getProperty("java.version")}")
            appendLine("java.vm=${System.getProperty("java.vm.name")} ${System.getProperty("java.vm.version")}")
            appendLine("os=${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")}")
            appendLine("cores=${Runtime.getRuntime().availableProcessors()}")
            appendLine("kotlinx.coroutines.jar=${kotlinx.coroutines.Job::class.java.protectionDomain.codeSource?.location}")
            appendLine("jvmArgs=${java.lang.management.ManagementFactory.getRuntimeMXBean().inputArguments.joinToString(" ")}")
        },
    )

    try {
        if (args.lifecycleRounds > 0) {
            runLifecycle(state, args, out, projectA, projectB)
        } else {
            runLoad(state, args, out, receiver)
        }
    } finally {
        runCatching { state.shutdown() }
        receiver.socket.close()
    }
    log("done — wrote ${out.absolutePath}")
}

private fun seedProject(state: State, name: String, universes: Int, fixturesPerUniverse: Int, current: Boolean): Int =
    transaction(state.database) {
        val project = DaoProject.new {
            this.name = name
            description = "artnet stress"
            isCurrent = current
        }
        for (u in 0 until universes) {
            val config = DaoUniverseConfig.new {
                this.project = project
                subnet = 0
                universe = u
                controllerType = "ARTNET"
            }
            // The controller's address is machine-local: an override row, not the column.
            Overrides.setUniverseAddress(project.id.value, config.uuid, "127.0.0.1")
            for (f in 1..fixturesPerUniverse) {
                DaoFixturePatch.new {
                    this.project = project
                    universeConfig = config
                    fixtureTypeKey = "generic-dimmer"
                    key = "dim-$u-$f"
                    displayName = "Dim $u.$f"
                    startChannel = f
                    sortOrder = u * 1000 + f
                }
            }
        }
        project.id.value
    }

private class DeskServer(state: State) : AutoCloseable {
    private val server = embeddedServer(
        Netty,
        environment = applicationEnvironment { config = testAppConfig() },
        configure = { connector { host = "127.0.0.1"; port = 0 } },
    ) { moduleWithState(state) }.start(wait = false)

    val port: Int = runBlocking { server.engine.resolvedConnectors().first().port }
    val base = "http://127.0.0.1:$port"

    val client = HttpClient(CIO) {
        install(ContentNegotiation) { json(TestJson) }
        install(HttpCookies)
        install(WebSockets)
    }

    suspend fun login() {
        val r = client.post("$base/api/rest/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest("stress", TEST_PASSWORD))
        }
        check(r.status.isSuccess()) { "login: ${r.status} ${r.bodyAsText()}" }
    }

    override fun close() {
        runCatching { client.close() }
        runCatching { server.stop(100, 1_000) }
    }
}

private fun startCpuHogs(n: Int): List<Process> {
    if (n <= 0) return emptyList()
    val stressNg = listOf("/usr/bin/stress-ng", "/usr/local/bin/stress-ng").firstOrNull { File(it).canExecute() }
    return if (stressNg != null) {
        log("cpu hogs: stress-ng --cpu $n")
        listOf(ProcessBuilder(stressNg, "--cpu", n.toString(), "--quiet").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start())
    } else {
        log("cpu hogs: $n shell busy-loops")
        (1..n).map { ProcessBuilder("sh", "-c", "while :; do :; done").start() }
    }
}

private fun stopCpuHogs(hogs: List<Process>) {
    hogs.forEach { p -> p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly() }
    hogs.forEach { it.waitFor(5, TimeUnit.SECONDS) }
}

private fun spinMicros(us: Int) {
    if (us <= 0) return
    val until = System.nanoTime() + us * 1_000L
    while (System.nanoTime() < until) Thread.onSpinWait()
}

@OptIn(DelicateCoroutinesApi::class)
private fun runLoad(state: State, args: StressArgs, out: File, receiver: FrameReceiver) {
    val show = state.show
    val controllers = show.fixtures.controllers.sortedBy { it.universe.universe }
    log("controllers: ${controllers.map { "${it.universe} ${it::class.simpleName}" }}")
    val server = DeskServer(state)
    val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val loadThreads = mutableListOf<Thread>()
    var hogs = emptyList<Process>()

    val timerLag = Rows("t_ms,overshoot_ms")
    val blocks = Rows("t_ms,block_ms")
    val fadeRows = Rows("t_ms,universe,target,fade_ms,set_values_ms")
    val uiRows = Rows("t_ms,kind,latency_ms,ok")
    val fxRows = Rows("t_ms,op,latency_ms,status")
    val windowRows = Rows("t_ms,series,window_max_ms")

    try {
        runBlocking { server.login() }

        val effects = if (args.fx > 0 || args.fxChurn > 0) runBlocking { sliderEffects(server) } else emptyList()
        val fixtureKeys = (0 until args.universes).flatMap { u -> (1..args.fixturesPerUniverse).map { "dim-$u-$it" } }
        if (args.fx > 0) runBlocking {
            repeat(args.fx) { i ->
                val r = addFx(server, effects[i % effects.size], fixtureKeys[i % fixtureKeys.size])
                check(r.first in 200..299) { "adding FX ${effects[i % effects.size]}: ${r.first}" }
            }
            log("added ${args.fx} FX (${effects.size} dimmer effects in the library)")
        }
        Thread.sleep(args.settleSec * 1_000L)

        val metrics = DeskMetrics.global
        val universes = controllers.map { it.universe }
        universes.forEach { metrics.artNet(it).lateness.reset() }
        DeskMetrics.FxLoop.entries.forEach { metrics.fxTick(it).reset() }
        metrics.artNetFrame.compose.reset(); metrics.artNetFrame.send.reset(); metrics.artNetFrame.notify.reset()
        val overrunsBefore = universes.associateWith { overruns(metrics, it) }
        val origin = System.nanoTime()
        File(out, "uptime-at-origin.txt").writeText("${java.lang.management.ManagementFactory.getRuntimeMXBean().uptime}\n")
        val end = origin + args.durationSec * 1_000_000_000L
        File(out, "threads-start.csv").writeText(threadTable())

        // Always on: how late kotlinx's shared timer thread resumes a 10 ms delay (Unconfined
        // resumes on that thread), so every run shows whether the load reached it.
        loadScope.launch(Dispatchers.Unconfined) {
            while (isActive && System.nanoTime() < end) {
                val t = System.nanoTime()
                delay(10)
                val now = System.nanoTime()
                timerLag.add("${ms(now, origin)},${"%.3f".format((now - t - 10_000_000) / 1e6)}")
            }
        }

        // Once a second, the window maxima of the desk's own histograms.
        loadScope.launch {
            while (isActive && System.nanoTime() < end) {
                delay(1_000)
                val now = System.nanoTime()
                universes.forEach { u ->
                    windowRows.add("${ms(now, origin)},lateness-${u.universe},${"%.3f".format(metrics.artNet(u).lateness.takeWindowMaxNanos() / 1e6)}")
                }
                DeskMetrics.FxLoop.entries.forEach { l ->
                    windowRows.add("${ms(now, origin)},fx-${l.tag},${"%.3f".format(metrics.fxTick(l).takeWindowMaxNanos() / 1e6)}")
                }
            }
        }

        // Any thread outside the JVM's own at priority 9 or 10 that is not a transmit thread, when first seen.
        val priorityRows = Rows("t_ms,name,priority")
        val jvmOwn = setOf("Reference Handler", "Signal Dispatcher", "Notification Thread", "process reaper", "Attach Listener")
        loadScope.launch {
            val seen = HashSet<Long>()
            try { while (isActive && System.nanoTime() < end) {
                for (t in Thread.getAllStackTraces().keys) {
                    if (t.priority >= 9 && t.name !in jvmOwn && !t.name.startsWith("ArtNetThread-") && seen.add(t.threadId())) {
                        priorityRows.add("${ms(System.nanoTime(), origin)},\"${t.name.substringBefore(" @")}\",${t.priority}")
                    }
                }
                delay(1_000)
            } } finally { priorityRows.write(File(out, "priority-watch.csv")) }
        }

        // When no universe has sent for --stall-dump-ms, the transmit threads' and the shared timer's stacks, once per stall.
        if (args.stallDumpMs > 0) Thread({
            val stallDumps = StringBuilder()
            var inStall = false
            while (System.nanoTime() < end) {
                val silent = System.nanoTime() - receiver.lastFrameNanos
                if (silent > args.stallDumpMs * 1_000_000L && !inStall) {
                    inStall = true
                    val now = System.nanoTime()
                    synchronized(stallDumps) {
                        stallDumps.append("=== stall at t=${ms(now, origin)} ms, silent ${silent / 1_000_000} ms\n")
                        for ((t, st) in Thread.getAllStackTraces()) {
                            if (t.name.startsWith("ArtNetThread-") || t.name.startsWith("kotlinx.coroutines.DefaultExecutor")) {
                                stallDumps.append("\"${t.name}\" ${t.state}\n")
                                st.take(14).forEach { stallDumps.append("    at $it\n") }
                            }
                        }
                    }
                } else if (silent < 50_000_000L && inStall) {
                    inStall = false
                    synchronized(stallDumps) { stallDumps.append("=== resumed at t=${ms(System.nanoTime(), origin)} ms\n") }
                }
                Thread.sleep(5)
            }
            synchronized(stallDumps) { File(out, "stall-dumps.txt").writeText(stallDumps.toString()) }
        }, "stress-stall-recorder").apply { isDaemon = true; start() }

        if (args.timerStorm > 0) {
            log("timer storm: ${args.timerStorm} coroutines, delay 1-3 ms, spin ${args.timerStormSpinUs} µs")
            repeat(args.timerStorm) { i ->
                loadScope.launch {
                    val rng = Random(i)
                    while (isActive && System.nanoTime() < end) {
                        delay(1L + rng.nextInt(3))
                        spinMicros(args.timerStormSpinUs)
                    }
                }
            }
        }

        args.timerBlock?.let { (periodMs, minMs, maxMs) ->
            log("timer block: every ~$periodMs ms, $minMs-$maxMs ms")
            loadScope.launch {
                val rng = Random(42)
                while (isActive && System.nanoTime() < end) {
                    delay(periodMs / 2 + rng.nextLong(periodMs))
                    val blockMs = rng.nextLong(minMs, maxMs + 1)
                    // An Unconfined coroutine resumes on the thread that timed its delay: DefaultExecutor.
                    GlobalScope.launch(Dispatchers.Unconfined) {
                        delay(1)
                        blocks.add("${ms(System.nanoTime(), origin)},$blockMs")
                        Thread.sleep(blockMs)
                    }
                }
            }
        }

        hogs = startCpuHogs(args.cpuHogs)

        if (args.fades) {
            log("fades: ${controllers.size} × 512 channels, ${args.fadeMs} ms, every ${args.fadeEveryMs} ms")
            loadThreads += Thread({
                var n = 0
                var next = System.nanoTime()
                while (System.nanoTime() < end) {
                    val target = if (n++ % 2 == 0) 255 else 0
                    for (c in controllers) {
                        val changes = (1..512).map { it to ChannelChange(target.toUByte(), args.fadeMs) }
                        val t = System.nanoTime()
                        c.setValues(changes)
                        val took = System.nanoTime() - t
                        fadeRows.add("${ms(t, origin)},${c.universe.universe},$target,${args.fadeMs},${"%.3f".format(took / 1e6)}")
                    }
                    next += args.fadeEveryMs * 1_000_000L
                    val sleep = (next - System.nanoTime()) / 1_000_000
                    if (sleep > 0) Thread.sleep(sleep)
                }
            }, "stress-fades").apply { isDaemon = true; start() }
        }

        if (args.fxChurn > 0) {
            log("fx churn: ${args.fxChurn} add/remove per second")
            loadScope.launch {
                val rng = Random(7)
                val periodNs = 1_000_000_000L / args.fxChurn
                var next = System.nanoTime()
                while (isActive && System.nanoTime() < end) {
                    launch {
                        val t = System.nanoTime()
                        val (status, id) = addFx(server, effects[rng.nextInt(effects.size)], fixtureKeys[rng.nextInt(fixtureKeys.size)])
                        fxRows.add("${ms(t, origin)},add,${"%.3f".format((System.nanoTime() - t) / 1e6)},$status")
                        if (id != null) {
                            delay(rng.nextLong(50, 200))
                            val t2 = System.nanoTime()
                            val s = runCatching { server.client.delete("${server.base}/api/rest/fx/$id").also { it.bodyAsText() }.status.value }.getOrDefault(-1)
                            fxRows.add("${ms(t2, origin)},remove,${"%.3f".format((System.nanoTime() - t2) / 1e6)},$s")
                        }
                    }
                    next += periodNs
                    val wait = (next - System.nanoTime()) / 1_000_000
                    if (wait > 0) delay(wait)
                }
            }
        }

        if (args.uiProbeMs > 0) {
            log("ui probes every ${args.uiProbeMs} ms")
            loadScope.launch { restProbe(server, args.uiProbeMs, end, origin, uiRows) }
            loadScope.launch { wsProbe(server, args.uiProbeMs, end, origin, uiRows) }
        }

        while (System.nanoTime() < end) Thread.sleep(200)

        File(out, "threads-load.csv").writeText(threadTable())
        File(out, "native-threads-load.csv").writeText(nativeThreadTable())
        writeDeskMetrics(File(out, "desk-metrics.csv"), metrics, universes, overrunsBefore)
        val loadEnd = System.nanoTime()

        stopCpuHogs(hogs); hogs = emptyList()
        runBlocking { loadScope.coroutineContext[Job]!!.cancelAndJoin() }
        loadThreads.forEach { it.join(10_000) }

        synchronized(receiver.log) {
            receiver.log.writeCsv(File(out, "frames.csv"), origin)
            summariseFrames(receiver.log, origin, loadEnd, File(out, "summary.txt"))
        }
        File(out, "window.csv").let { windowRows.write(it) }
        timerLag.write(File(out, "timer-lag.csv"))
        blocks.write(File(out, "blocks.csv"))
        fadeRows.write(File(out, "fades.csv"))
        uiRows.write(File(out, "ui.csv"))
        fxRows.write(File(out, "fx-churn.csv"))
        File(out, "meta.txt").writeText("origin_ns=$origin\nload_end_ms=${(loadEnd - origin) / 1e6}\nreceiver_other_packets=${receiver.otherPackets}\n")
    } finally {
        stopCpuHogs(hogs)
        loadScope.coroutineContext[Job]?.cancel()
        server.close()
    }
}

private fun overruns(metrics: DeskMetrics, u: Universe): Long =
    // `overruns` is internal to the main source set's module, which this test source set shares.
    metrics.artNet(u).overruns.get()

private suspend fun sliderEffects(server: DeskServer): List<String> {
    val r = server.client.get("${server.base}/api/rest/fx/library")
    check(r.status.isSuccess()) { "GET /fx/library: ${r.status}" }
    val lib = TestJson.parseToJsonElement(r.bodyAsText()).jsonArray.map { it.jsonObject }
    return lib.filter { e ->
        e["outputType"]?.jsonPrimitive?.content == FxOutputType.SLIDER.name &&
            e["compatibleAttributes"]?.jsonArray?.any { it.jsonPrimitive.content == "dimmer" } == true
    }.map { it.getValue("name").jsonPrimitive.content }
        .also { check(it.isNotEmpty()) { "no dimmer effects in the library" } }
}

private suspend fun addFx(server: DeskServer, fxType: String, fixtureKey: String): Pair<Int, Long?> = try {
    val r = server.client.post("${server.base}/api/rest/fx/add") {
        contentType(ContentType.Application.Json)
        setBody(AddFxRequest(fxType = fxType, fixtureKey = fixtureKey, attribute = "dimmer", cycle = CycleLength.HALF_BEAT, blendMode = BlendMode.OVERRIDE.name))
    }
    if (r.status.isSuccess()) r.status.value to TestJson.parseToJsonElement(r.bodyAsText()).jsonObject["fxId"]?.jsonPrimitive?.longOrNull else r.status.value.also { r.bodyAsText() } to null
} catch (e: Exception) {
    -1 to null
}

private suspend fun restProbe(server: DeskServer, everyMs: Long, end: Long, origin: Long, rows: Rows) {
    while (System.nanoTime() < end) {
        val t = System.nanoTime()
        val ok = runCatching { server.client.get("${server.base}/api/rest/fx/library").also { it.bodyAsText() }.status.isSuccess() }.getOrDefault(false)
        rows.add("${ms(t, origin)},rest,${"%.3f".format((System.nanoTime() - t) / 1e6)},$ok")
        delay(everyMs)
    }
}

/** A `channelMappingState` request and its reply, on a socket that is also carrying every channel update. */
private suspend fun wsProbe(server: DeskServer, everyMs: Long, end: Long, origin: Long, rows: Rows) {
    val session = server.client.webSocketSession("ws://127.0.0.1:${server.port}/api")
    var pending: CompletableDeferred<Unit>? = null
    val reader = CoroutineScope(Dispatchers.Default).launch {
        for (frame in session.incoming) {
            if (frame is Frame.Text && frame.readText().contains("\"channelMappingState\"")) pending?.complete(Unit)
        }
    }
    try {
        while (System.nanoTime() < end) {
            val done = CompletableDeferred<Unit>()
            pending = done
            val t = System.nanoTime()
            session.send("""{"type":"channelMappingState"}""")
            val ok = withTimeoutOrNull(10_000) { done.await() } != null
            rows.add("${ms(t, origin)},ws,${"%.3f".format((System.nanoTime() - t) / 1e6)},$ok")
            delay(everyMs)
        }
    } finally {
        reader.cancel()
        runCatching { session.close() }
    }
}

private fun summariseFrames(log: FrameLog, origin: Long, loadEnd: Long, file: File) {
    val byUniverse = HashMap<Int, MutableList<Long>>()
    val last = HashMap<Int, Long>()
    for (i in 0 until log.size) {
        val t = log.time(i)
        val u = log.universe(i)
        val prev = last.put(u, t)
        if (prev != null && prev >= origin && t <= loadEnd) byUniverse.getOrPut(u) { mutableListOf() }.add(t - prev)
    }
    val text = buildString {
        appendLine("universe,frames,p50_ms,p99_ms,p999_ms,max_ms,over50,over100")
        for ((u, gaps) in byUniverse.toSortedMap()) {
            val s = gaps.sorted()
            fun p(q: Double) = s[((s.size - 1) * q).toInt()] / 1e6
            appendLine("$u,${s.size},%.2f,%.2f,%.2f,%.2f,%d,%d".format(p(0.5), p(0.99), p(0.999), s.last() / 1e6, s.count { it > 50_000_000 }, s.count { it > 100_000_000 }))
        }
    }
    file.writeText(text)
    log("frame gaps:\n$text")
}

private fun writeDeskMetrics(file: File, metrics: DeskMetrics, universes: List<Universe>, overrunsBefore: Map<Universe, Long>) {
    fun row(name: String, h: LatencyHistogram) =
        "$name,${h.count},%.3f,%.3f,%.3f,%.3f".format(h.percentileNanos(50.0) / 1e6, h.percentileNanos(99.0) / 1e6, h.percentileNanos(99.9) / 1e6, h.maxNanos / 1e6)
    file.writeText(
        buildString {
            appendLine("series,count,p50_ms,p99_ms,p999_ms,max_ms")
            universes.forEach { appendLine(row("artnet.frame.lateness[${it.universe}]", metrics.artNet(it).lateness)) }
            DeskMetrics.FxLoop.entries.forEach { appendLine(row("fx.tick.duration[${it.tag}]", metrics.fxTick(it))) }
            appendLine(row("artnet.frame.compose", metrics.artNetFrame.compose))
            appendLine(row("artnet.frame.send", metrics.artNetFrame.send))
            appendLine(row("artnet.frame.notify", metrics.artNetFrame.notify))
            universes.forEach { appendLine("artnet.frame.overrun[${it.universe}],${overruns(metrics, it) - (overrunsBefore[it] ?: 0)},,,,") }
        },
    )
}

/** Every live Java thread: name (without debug mode's coroutine suffix), priority, daemon, state. */
private fun threadTable(): String = buildString {
    appendLine("name,priority,daemon,state")
    Thread.getAllStackTraces().keys.sortedBy { it.name }.forEach {
        appendLine("\"${it.name.substringBefore(" @")}\",${it.priority},${it.isDaemon},${it.state}")
    }
}

/** Every native thread of this process from /proc: its (15-character) name and nice value. */
private fun nativeThreadTable(): String = buildString {
    appendLine("tid,comm,nice")
    File("/proc/self/task").listFiles()?.sortedBy { it.name.toInt() }?.forEach { task ->
        runCatching {
            val stat = File(task, "stat").readText()
            val comm = stat.substring(stat.indexOf('(') + 1, stat.lastIndexOf(')'))
            val fields = stat.substring(stat.lastIndexOf(')') + 2).split(' ')
            appendLine("${task.name},\"$comm\",${fields[16]}")
        }
    }
}

private val COUNTED_PREFIXES = listOf(
    "lighting-running-pool", "MidiThread-", "ArtNet-fade-timer-", "ArtNet-log", "fx-timer",
    "ArtNetThread-", "ArtNet-changer-", "DefaultDispatcher-worker", "kotlinx.coroutines.DefaultExecutor",
)

private fun threadCounts(): Map<String, Int> {
    val names = Thread.getAllStackTraces().keys.filter { it.isAlive }.map { it.name.substringBefore(" @") }
    return COUNTED_PREFIXES.associateWith { p -> names.count { it.startsWith(p) } } + ("total" to names.size)
}

@OptIn(DelicateCoroutinesApi::class)
private fun runLifecycle(state: State, args: StressArgs, out: File, projectA: Int, projectB: Int) {
    val ticks = ConcurrentLinkedQueue<LongArray>()
    System.getProperties()["artnet.stress.probe"] = LongConsumer { tag -> ticks.add(longArrayOf(tag, System.nanoTime())) }
    val childScript = """
        val probe = System.getProperties()["artnet.stress.probe"] as java.util.function.LongConsumer
        val tag = System.identityHashCode(fxEngine).toLong()
        coroutineScope.launch { while (true) { kotlinx.coroutines.delay(20); probe.accept(tag) } }
    """.trimIndent()
    val blockingScript = """
        val probe = System.getProperties()["artnet.stress.probe"] as java.util.function.LongConsumer
        val tag = System.identityHashCode(fxEngine).toLong()
        while (true) { delay(20); probe.accept(-tag) }
    """.trimIndent()
    val handle = { i: Int ->
        MidiDeviceHandle(
            displayKey = "stress-$i", displayName = "Stress $i", inputPort = null,
            outputPort = MidiDevicePort("out-$i", "Stress Out $i", "Stress", PortDirection.OUTPUT),
        )
    }
    val sink = object : MidiSendTarget { override fun send(bytes: ByteArray) {} }

    val origin = System.nanoTime()
    val rounds = Rows(
        "round,t_ms,from_show,ticks_while_live,blocking_ticks_while_live,ticks_after_close,blocking_ticks_after_close,last_tick_after_close_ms,switch_ms," +
            COUNTED_PREFIXES.joinToString(",") + ",total",
    )
    File(out, "threads-start.csv").writeText(threadTable())
    log("lifecycle: ${args.lifecycleRounds} rounds, ${args.lifecycleScripts} scripts" + if (args.lifecycleBlockingScript) " + a runBlocking script" else "")
    var other = projectB
    var current = projectA
    for (round in 1..args.lifecycleRounds) {
        val show = state.show
        val tag = System.identityHashCode(show.fxEngine).toLong()
        if (round == 1) {
            listOf(childScript, blockingScript).forEach { text ->
                val reports = show.compileLiteralScript(text).compileResult.reports
                    .filter { it.severity >= kotlin.script.experimental.api.ScriptDiagnostic.Severity.WARNING }
                if (reports.isNotEmpty()) log("compile: " + reports.joinToString("; ") { "${it.severity} ${it.message} @${it.location?.start?.line}" })
            }
        }
        val started = CountDownLatch(args.lifecycleScripts)
        repeat(args.lifecycleScripts) {
            Thread({ started.countDown(); runCatching { show.runLiteralScript(childScript) }.onFailure { e -> log("script failed: $e") } }, "stress-script").apply { isDaemon = true; start() }
        }
        if (args.lifecycleBlockingScript) {
            Thread({ runCatching { show.runLiteralScript(blockingScript) } }, "stress-script-blocking").apply { isDaemon = true; start() }
        }
        started.await()
        // Long enough for the compile and some ticks.
        val liveDeadline = System.nanoTime() + 15_000_000_000L
        while (ticks.none { it[0] == tag } && System.nanoTime() < liveDeadline) Thread.sleep(50)
        Thread.sleep(500)

        val midi = (1..args.lifecycleMidi).map { i ->
            KtMidiController(handle(round * 100 + i), sink, null, 10, GlobalScope).also {
                it.sendFeedback(MidiFeedbackMessage.ControlChangeFeedback(0, 7, 64u))
            }
        }
        Thread.sleep(200)
        midi.forEach { it.close() }

        val live = ticks.count { it[0] == tag }
        val liveBlocking = ticks.count { it[0] == -tag }
        val switchStart = System.nanoTime()
        runBlocking { state.projectManager.switchProject(other) }
        val closedAt = System.nanoTime()
        other = current.also { current = other }
        Thread.sleep(1_500)
        System.gc()
        Thread.sleep(200)

        val after = ticks.filter { it[0] == tag && it[1] > closedAt }
        val afterBlocking = ticks.filter { it[0] == -tag && it[1] > closedAt }
        val lastAfter = (after + afterBlocking).maxOfOrNull { it[1] }?.let { "%.1f".format((it - closedAt) / 1e6) } ?: ""
        val counts = threadCounts()
        rounds.add(
            "$round,${ms(closedAt, origin)},$tag,$live,$liveBlocking,${after.size},${afterBlocking.size},$lastAfter,${"%.1f".format((closedAt - switchStart) / 1e6)}," +
                COUNTED_PREFIXES.joinToString(",") { counts.getValue(it).toString() } + ",${counts.getValue("total")}",
        )
        log("round $round: live=$live/$liveBlocking after-close=${after.size}/${afterBlocking.size} threads=$counts")
    }
    rounds.write(File(out, "lifecycle.csv"))
    File(out, "threads-end.csv").writeText(threadTable())
    File(out, "native-threads-end.csv").writeText(nativeThreadTable())
}
