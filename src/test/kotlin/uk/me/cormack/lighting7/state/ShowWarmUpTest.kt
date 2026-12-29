package uk.me.cormack.lighting7.state

import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.testsupport.ConnectionHold
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.entryIdOf
import uk.me.cormack.lighting7.testsupport.inStack
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The warm-up ahead of ready, the one behind a switch or a reload, and what a press or an edit finds before it. */
class ShowWarmUpTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private lateinit var state: State
    private var projectId = 0

    @Before
    fun setUp() {
        IntegrationTestDb.reset()
        state = State(testAppConfig())
        projectId = seedMinimalProject(state)
        state.initializeShow()
    }

    @After
    fun tearDown() {
        runCatching { state.shutdown() }
    }

    private fun start(warmUp: ShowWarmUp = state.warmUp) = state.show.start(warmUp = { warmUp.beforeReady(state.show) })

    /** A stack of [cues] cues, each putting hex-1's dimmer at 200. */
    private fun stack(name: String, order: Int, cues: Int, inRunningOrder: Boolean = true): Pair<Int, List<Int>> = transaction(state.database) {
        val inProject = DaoProject[projectId]
        val stack = DaoCueStack.new {
            project = inProject
            this.name = name; loop = false; type = CueStackType.STACK.name; sortOrder = order
            this.inRunningOrder = inRunningOrder
        }
        stack.id.value to List(cues) { index ->
            val cue = DaoCue.new { project = inProject; this.name = "$name $index" }.inStack(stack, sortOrder = index)
            DaoCueAttributeAssignment.new {
                this.cue = cue
                targetType = "fixture"; targetKey = "hex-1"; attribute = "dimmer"; value = "200"; sortOrder = 0
            }
            cue.id.value
        }
    }

    private fun mock() = state.show.fixtures.controller(Universe(0, 0)) as MockDmxController

    private fun until(what: String, condition: () -> Boolean) = runBlocking {
        withTimeoutOrNull(10_000) { while (!condition()) delay(10) } ?: throw AssertionError("Never: $what")
    }

    /** Run [block] with every history load of the warm-up's waiting behind it, as it waits behind a reload. */
    private fun <T> withLoadsHeld(block: () -> T): T {
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        CoroutineScope(Dispatchers.IO).launch {
            state.projectManager.betweenSwitches { held.countDown(); release.await(30, TimeUnit.SECONDS) }
        }
        assertTrue(held.await(10, TimeUnit.SECONDS))
        try {
            return block()
        } finally {
            release.countDown()
        }
    }

    private suspend fun HttpClient.send(path: String, body: String = "{}"): HttpResponse =
        post("/api/rest/projects/$projectId$path") { contentType(ContentType.Application.Json); setBody(body) }
            .also { assertTrue(it.status.value in 200..299, "$path: ${it.status} ${it.bodyAsText()}") }

    @Test
    fun `the history is loaded and the boot screen names the steps before the show is ready`() {
        val steps = CopyOnWriteArrayList<String>()
        val warmUp = ShowWarmUp(
            state,
            loadHistory = { state.history.ensure(it); steps += state.bootProgress.current.message },
            rehearseCue = { _, _ -> steps += state.bootProgress.current.message },
        )
        stack("Act 1", 0, cues = 1)
        state.show.start(warmUp = {
            warmUp.beforeReady(state.show)
            assertFalse(state.isShowReady, "still not ready as the warm-up ends")
            assertTrue(state.history.isJournaled(projectId))
        })
        assertTrue(state.isShowReady)
        assertEquals(listOf("Loading undo history…", "Rehearsing cues…"), steps.toList())
        assertEquals(BootPhase.CUE_PREWARM, state.bootProgress.current.phase)
    }

    @Test
    fun `a rehearsal changes no output, sends no message and writes nothing`() {
        state.show.start()
        LocateTestSupport.seedHex(state, projectId, "hex-1", startChannel = 1)
        val (stackId, cueIds) = stack("Act 1", 0, cues = 2)
        val show = state.show
        val rehearsed = CopyOnWriteArrayList<Int>()
        val warmUp = ShowWarmUp(state, rehearseCue = { live, cue ->
            ShowWarmUp.rehearse(state, live, cue)
            rehearsed += cue.cueId
        })
        state.history.ensure(projectId)
        val told = CopyOnWriteArrayList<String>()
        val listener = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(FixturesChangeListener::class.java)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args[0]
                "hashCode" -> System.identityHashCode(self)
                else -> null.also { told += method.name }
            }
        } as FixturesChangeListener
        show.fixtures.registerListener(listener)
        val writes = state.history.writes.mark()
        val revision = state.history.revision.value
        val scenery = state.sceneryService.frame.value
        val output = mock().writeLog

        warmUp.beforeReady(show)

        assertEquals(cueIds, rehearsed.toList(), "every cue was read whole")
        assertEquals(output, mock().writeLog)
        assertEquals(emptyList(), told.toList())
        assertEquals(emptySet(), state.history.writes.since(writes))
        assertEquals(revision, state.history.revision.value)
        assertSame(scenery, state.sceneryService.frame.value)
        assertNull(show.cueStackManager.getActiveCueId(stackId))
        assertEquals(0, show.fxEngine.activeFxCount)
        assertEquals(emptySet(), show.cueStackManager.runState.stacksWithRunState())
    }

    @Test
    fun `a cue that fails to read is passed over, and the show is ready`() {
        val (_, cueIds) = stack("Act 1", 0, cues = 3)
        val rehearsed = CopyOnWriteArrayList<Int>()
        start(ShowWarmUp(state, rehearseCue = { _, cue ->
            check(cue.cueId != cueIds[1]) { "unreadable" }
            rehearsed += cue.cueId
        }))
        assertTrue(state.isShowReady)
        assertEquals(listOf(cueIds[0], cueIds[2]), rehearsed.toList())
    }

    @Test
    fun `a history that fails to load leaves the show ready and is tried again a minute later`() {
        val lost = CopyOnWriteArrayList<Pair<Int, Duration>>()
        state.history.onLost = { project, wait -> lost += project to wait }
        transaction(state.database) { exec("ALTER TABLE looks RENAME TO looks_gone") }
        start()
        assertTrue(state.isShowReady)
        assertFalse(state.history.isJournaled(projectId))
        assertEquals(listOf(projectId to 60.seconds), lost.toList())
    }

    /** Run [block] while every history load fails. */
    private fun withLoadsFailing(block: () -> Unit) {
        transaction(state.database) { exec("ALTER TABLE looks RENAME TO looks_gone") }
        try {
            block()
        } finally {
            transaction(state.database) { exec("ALTER TABLE looks_gone RENAME TO looks") }
        }
    }

    @Test
    fun `a clear soon after a failed load still has the history loaded again`() {
        withLoadsFailing { start() }
        assertFalse(state.history.isJournaled(projectId))
        state.history.clear(projectId, "Pulled from GitHub")
        until("the history is loaded again") { state.history.isJournaled(projectId) }
    }

    @Test
    fun `a switch to a project whose load has just failed loads it again`() = runBlocking<Unit> {
        start()
        val other = seedMinimalProject(state, projectName = "Other show")
        withLoadsFailing { state.history.ensure(other) }
        assertFalse(state.history.isJournaled(other))
        state.projectManager.switchProject(other)
        until("the new project's history is loaded") { state.history.isJournaled(other) }
    }

    @Test
    fun `a switch whose caller is cancelled is still warmed`() = runBlocking<Unit> {
        start()
        val other = seedMinimalProject(state, projectName = "Other show")
        val returned = AtomicBoolean()
        val switch = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            state.projectManager.switchProject(other)
            returned.set(true)
        }
        val watcher = launch(Dispatchers.Unconfined) {
            state.projectManager.liveProject.first { it?.id == other }
            switch.cancel()
        }
        switch.join()
        watcher.join()
        assertFalse(returned.get(), "the switch did not return to its caller")
        assertEquals(other, state.projectManager.currentProject.id.value)
        until("the new project's history is loaded") { state.history.isJournaled(other) }
    }

    @Test
    fun `closing stops a rehearsal at the cue it is on`() {
        stack("Act 1", 0, cues = 3)
        val rehearsed = CopyOnWriteArrayList<Int>()
        lateinit var warmUp: ShowWarmUp
        warmUp = ShowWarmUp(state, rehearseCue = { _, cue ->
            rehearsed += cue.cueId
            warmUp.close()
            error("the database has closed")
        })
        warmUp.beforeReady(state.show)
        until("a cue is rehearsed") { rehearsed.isNotEmpty() }
        Thread.sleep(100)
        assertEquals(1, rehearsed.size)
    }

    @Test
    fun `an empty project is ready with its history loaded`() {
        start()
        assertTrue(state.isShowReady)
        assertTrue(state.history.isJournaled(projectId))
    }

    @Test
    fun `past its budget the rehearsal stops, having gone through the running order first`() {
        val busk = stack("Busk", 0, cues = 1, inRunningOrder = false).second
        val act2 = stack("Act 2", 2, cues = 2).second
        val act1 = stack("Act 1", 1, cues = 2).second
        val every = CopyOnWriteArrayList<Int>()
        ShowWarmUp(state, budget = 30.seconds, rehearseCue = { _, cue -> every += cue.cueId }).beforeReady(state.show)
        assertEquals(act1 + act2 + busk, every.toList())

        val some = CopyOnWriteArrayList<Int>()
        val stuck = CountDownLatch(1)
        start(ShowWarmUp(state, budget = 500.milliseconds, rehearseCue = { _, cue ->
            some += cue.cueId
            if (cue.cueId == act1[1]) stuck.await(30, TimeUnit.SECONDS)
        }))
        assertTrue(state.isShowReady, "ready though a cue is stuck")
        stuck.countDown()
        Thread.sleep(100)
        assertEquals(act1, some.toList(), "nothing more is rehearsed once the budget is spent")
    }

    @Test
    fun `a history still loading at the end of the budget does not hold up ready`() {
        val stuck = CountDownLatch(1)
        start(ShowWarmUp(state, budget = 100.milliseconds, loadHistory = { stuck.await(30, TimeUnit.SECONDS) }))
        assertTrue(state.isShowReady)
        stuck.countDown()
    }

    @Test
    fun `a project switch loads the new project's history behind the show`() = runBlocking<Unit> {
        start()
        val other = seedMinimalProject(state, projectName = "Other show")
        state.projectManager.switchProject(other)
        assertTrue(state.isShowReady)
        until("the new project's history is loaded") { state.history.isJournaled(other) }
    }

    @Test
    fun `a cleared history is loaded again with no door asking`() {
        start()
        state.history.clear(projectId, "Pulled from GitHub")
        assertFalse(state.history.isJournaled(projectId))
        until("the history is loaded again") { state.history.isJournaled(projectId) }
    }

    @Test
    fun `a reload lifts its freeze before anything is warmed`() = runBlocking<Unit> {
        start()
        val old = state.show
        val shows = CopyOnWriteArrayList<Any>()
        val frozen = CopyOnWriteArrayList<Any?>()
        val warmUp = ShowWarmUp(state, settle = Duration.ZERO, loadHistory = {
            shows += state.show
            frozen += mock().frozen
        })
        state.history.onLost = warmUp::historyLost
        val connection = ConnectionHold(state.database).apply { take() }
        val reload = async(Dispatchers.IO) { state.projectManager.switchProject(projectId, reload = true) }
        try {
            // The reload has begun, and waits here for the connection.
            delay(300)
            state.history.clear(projectId, "Pulled from GitHub")
            delay(300)
            assertEquals(emptyList(), shows.toList(), "nothing is loaded while the reload runs")
        } finally {
            connection.release()
        }
        reload.await()
        until("the history is loaded") { shows.isNotEmpty() }
        assertNotSame<Any>(old, shows.first())
        assertNull(frozen.first())
        warmUp.close()
    }

    @Test
    fun `a press or a GO after a pull acts while the history is still to load`() = testApplication {
        mountTestApp(state)
        start()
        LocateTestSupport.seedHex(state, projectId, "hex-1", startChannel = 1)
        val (act1, act1Cues) = stack("Act 1", 0, cues = 1)
        val (act2, act2Cues) = stack("Act 2", 1, cues = 1)
        val act1Uuid = transaction(state.database) { DaoCueStack[act1].uuid }
        val client = jsonClient()
        withLoadsHeld {
            state.history.clear(projectId, "Pulled from GitHub")
            DefaultSurfaceActions(state).cueStackGo(act1Uuid)
            assertEquals(act1Cues.single(), state.show.cueStackManager.getActiveCueId(act1))
            runBlocking { client.send("/cue-stacks/$act2/activate", """{"entryId":${state.entryIdOf(act2Cues.single())}}""") }
            assertEquals(act2Cues.single(), state.show.cueStackManager.getActiveCueId(act2))
            assertFalse(state.history.isJournaled(projectId), "neither loaded the history")
        }
        until("the history is loaded again") { state.history.isJournaled(projectId) }
    }

    @Test
    fun `an edit from a screen after a pull waits for the history, and undo takes it back`() = testApplication {
        mountTestApp(state)
        start()
        val client = jsonClient()
        withLoadsHeld {
            state.history.clear(projectId, "Pulled from GitHub")
            runBlocking {
                client.send("/looks", """{"name":"Warm wash","rows":[]}""")
                assertEquals("Look “Warm wash” added", state.history.entries(projectId).single().label)
                client.send("/history/undo")
            }
        }
        assertEquals(0, transaction(state.database) { DaoLook.count() })
    }
}
