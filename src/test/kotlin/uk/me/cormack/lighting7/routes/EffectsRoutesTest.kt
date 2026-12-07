package uk.me.cormack.lighting7.routes

import uk.me.cormack.lighting7.testsupport.entryIdOf
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.fixture.FixtureTriggers
import uk.me.cormack.lighting7.fixture.TriggerNotStorableException
import uk.me.cormack.lighting7.midi.Binding
import uk.me.cormack.lighting7.midi.Does
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoEffectCartridges
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.ProjectKind
import uk.me.cormack.lighting7.models.stripTriggerRows
import uk.me.cormack.lighting7.models.CueEventDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.plugins.CartridgeDto
import uk.me.cormack.lighting7.plugins.ProgrammerErrorOutMessage
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.plugins.UpdateChannelInMessage
import uk.me.cormack.lighting7.plugins.handleUpdateChannel
import uk.me.cormack.lighting7.state.EffectsService
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.SHORT_FIRES
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.time.Duration

/**
 * One-shot triggers, cue events and the arm (stage-view plan session 9), end to end over a real
 * desk with a patched Twin Shot on a MOCK universe: the write boundaries that refuse a trigger by
 * name, the trigger output that owns its channels, arm / fire / cartridges over REST, and cue events
 * on GO — unarmed, armed, GO TO, GO BACK, blind and the AI's `apply_cue`.
 */
class EffectsRoutesTest : RouteIntegrationTest() {

    /** Universe 0, channels 1 (tube A), 2 (tube B), 3 (master). */
    private suspend fun cannon(client: HttpClient, key: String = "cannon", start: Int = 1): Int {
        val resp = client.post("/api/rest/projects/$projectId/patches") {
            contentType(ContentType.Application.Json)
            setBody(CreatePatchRequest(universe = 0, fixtureTypeKey = "equinox-twin-shot-mkii", key = key, name = "Cannon $key", startChannel = start))
        }
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return resp.body<FixturePatchDto>().id
    }

    private suspend fun stack(client: HttpClient, name: String): Int =
        client.post("/api/rest/projects/$projectId/cue-stacks") {
            contentType(ContentType.Application.Json)
            setBody(NewCueStack(name = name))
        }.body<CueStackDetails>().id

    private suspend fun cue(client: HttpClient, stackId: Int, number: String): Int =
        client.post("/api/rest/projects/$projectId/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = "Q$number", cueStackId = stackId, cueNumber = number))
        }.body<CueDetails>().id

    private suspend fun json(client: HttpClient, path: String, body: String, put: Boolean = false): HttpResponse {
        val block: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        return if (put) client.put("/api/rest/projects/$projectId/$path", block) else client.post("/api/rest/projects/$projectId/$path", block)
    }

    /**
     * Switch a cartridge on or off over REST, waiting out the desk's read of the stored cartridges,
     * which a cannon patched a moment ago may still be behind.
     */
    private suspend fun cartridge(client: HttpClient, patchId: Int, fitted: Boolean = true, trigger: String? = null): EffectsStateDto {
        val body = buildJsonObject { trigger?.let { put("trigger", it) }; put("fitted", fitted) }.toString()
        return withTimeout(3_000) {
            var resp = json(client, "patches/$patchId/cartridges", body, put = true)
            while (resp.status == HttpStatusCode.Conflict && resp.code() == "CARTRIDGES_NOT_READ") {
                delay(10)
                resp = json(client, "patches/$patchId/cartridges", body, put = true)
            }
            assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
            resp.body<EffectsStateDto>()
        }
    }

    private fun HttpResponse.code(): String? = runBlocking {
        Json.parseToJsonElement(bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content
    }

    /** What the cannon's channel puts out: the trigger output's held value over the buffer, as transmit reads it. */
    private fun out(channel: Int): Int =
        (state.show.outputSource.getParkedValue(0, channel) ?: state.show.fixtures.controllers.first().getValue(channel)).toInt()

    private fun awaitOut(channel: Int, value: Int) = runBlocking {
        withTimeout(3_000) { while (out(channel) != value) delay(10) }
    }

    @Test
    fun `the cannon's outputs are triggers and its master their arm, owned by the desk and idle`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        cannon(client)

        val fixture = state.show.fixtures.untypedFixture("cannon")
        assertTrue(fixture.fixtureAttributes.isEmpty(), "no trigger or arm is a @FixtureAttribute")
        assertEquals(listOf("output1", "output2"), FixtureTriggers.of(fixture).map { it.name })
        assertEquals(listOf(0, 0, 0), (1..3).map { out(it) })

        // A raw channel write on a trigger or its arm is dropped, not parked in the sideband.
        handleUpdateChannel(state, UpdateChannelInMessage(universe = 0, id = 1, level = 255u, fadeTime = 0))
        handleUpdateChannel(state, UpdateChannelInMessage(universe = 0, id = 3, level = 255u, fadeTime = 0))
        assertTrue(state.show.programmerStore.channelEntries().isEmpty())
        assertEquals(listOf(0, 0, 0), (1..3).map { out(it) })

        // A park at a firing level would be a held fire; below it, a lock-out, which is allowed.
        assertNotNull(state.show.triggerOutput.parkRefusal(0, 1, 255u))
        assertNotNull(state.show.triggerOutput.parkRefusal(0, 3, 51u))
        assertNull(state.show.triggerOutput.parkRefusal(0, 1, 0u))
        assertNull(state.show.triggerOutput.parkRefusal(0, 4, 255u))
    }

    @Test
    fun `extending a held arm keeps the events scheduled under it, and a disarm drops them`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        cartridge(client, cannon(client), trigger = "A")
        val svc = state.effectsService
        svc.arm(30)
        runBlocking {
            val fires = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { svc.fired.first() } }
            svc.onCueGo(1, "Q1", listOf(EffectsService.CueEventFire("cannon", "output1", 300)))
            svc.arm(60) // an extension, not a drop
            assertEquals("output1", fires.await().trigger)
        }
        runBlocking {
            val skips = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { svc.skipped.first() } }
            svc.onCueGo(1, "Q1", listOf(EffectsService.CueEventFire("cannon", "output1", 300)))
            svc.disarm("test")
            svc.arm(60) // armed again, but the arm the event was scheduled under has dropped
            assertEquals(EffectsService.SkipReason.ARM_DROPPED, skips.await().reason)
        }
        svc.disarm("test")
    }

    @Test
    fun `a park at a firing level that never met the live check is passed over and dropped`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        // Stored before the channels were a cannon's — what a pre-session-9 row, an import or a
        // clone looks like: a held fire on tube A, a held arm, and a lock-out on tube B.
        runBlocking {
            state.show.parkManager.park(0, 1, 255u)
            state.show.parkManager.park(0, 3, 255u)
            state.show.parkManager.park(0, 2, 0u)
        }
        cannon(client)

        // The output passes the two firing-level parks over; the lock-out stands.
        assertEquals(listOf(0, 0, 0), (1..3).map { out(it) })
        assertFalse(state.show.outputSource.isParked(0, 1))
        assertTrue(state.show.outputSource.isParked(0, 2))

        // And the start-of-show pass drops the stored rows, leaving the lock-out.
        state.show.dropRefusedParks()
        assertEquals(listOf(2), state.show.parkManager.getAllParked().filter { it.universe == 0 && it.channel <= 3 }.map { it.channel })
    }

    @Test
    fun `no Look, cue, effect, programmer value or binding can hold a trigger`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        cannon(client)
        val s = stack(client, "Act 1")

        val look = json(client, "looks", """{"name":"Bang","rows":[
            {"targetType":"fixture","targetKey":"cannon","attribute":"output1","value":"255"},
            {"targetType":"fixture","targetKey":"cannon","attribute":"master","value":"255"}]}""")
        assertEquals(HttpStatusCode.BadRequest, look.status, look.bodyAsText())
        assertEquals(TriggerNotStorableException.CODE, look.code())
        val text = look.bodyAsText()
        assertTrue("rows[0]: 'output1'" in text && "rows[1]: 'master'" in text, text)
        assertEquals(0L, transaction(state.database) { DaoLook.count() })

        val cueRefused = client.post("/api/rest/projects/$projectId/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = "Q9", cueStackId = s, attributeAssignments = listOf(
                uk.me.cormack.lighting7.models.CueAttributeAssignmentDto(targetType = "fixture", targetKey = "cannon", attribute = "output2", value = "255"),
            )))
        }
        assertEquals(HttpStatusCode.BadRequest, cueRefused.status, cueRefused.bodyAsText())
        assertTrue("attributeAssignments[0]: 'output2'" in cueRefused.bodyAsText())
        assertEquals(0L, transaction(state.database) { DaoCue.count() })

        val template = json(client, "palettes", """{"name":"T","rows":[{"targetType":"deferred","targetKey":"","attribute":"output1","value":"255"}]}""")
        assertEquals(HttpStatusCode.BadRequest, template.status, template.bodyAsText())
        // Named as a trigger, not as a slotted property a recorded Look could hold.
        assertTrue("one-shot trigger" in template.bodyAsText(), template.bodyAsText())
        assertEquals("TRIGGER_NOT_STORABLE", template.code())

        val effect = client.post("/api/rest/fx/add") {
            contentType(ContentType.Application.Json)
            setBody("""{"fxType":"Wave","fixtureKey":"cannon","attribute":"output1","cycle":1.0}""")
        }
        assertEquals(HttpStatusCode.BadRequest, effect.status, effect.bodyAsText())
        assertTrue("one-shot trigger" in effect.bodyAsText(), effect.bodyAsText())

        val programmer = ProgrammerHandler.set(state, TargetRef.Fixture("cannon"), "output1", "255", 0)
        assertTrue(programmer is ProgrammerErrorOutMessage && "one-shot trigger" in programmer.message, "$programmer")

        for ((on, attribute) in listOf(Subject.Fixture("cannon") to "output1", Subject.Selection to "output2")) {
            val refused = assertFailsWith<uk.me.cormack.lighting7.midi.BindingRefused> {
                state.controlSurfaceBindingService.create(
                    projectId = projectId, deviceTypeKey = "x-touch-compact-standard", controlId = "fader-1", bank = null,
                    binding = Binding(Does.Level(attribute), on),
                )
            }
            assertEquals(TriggerNotStorableException.CODE, refused.code)
        }
        // The surface's door to a tube is FireTrigger, a button.
        val fire = state.controlSurfaceBindingService.create(
            projectId = projectId, deviceTypeKey = "x-touch-compact-standard", controlId = "btn-1", bank = null,
            binding = Binding(Does.Fire("A"), Subject.Fixture("cannon")),
        )
        assertEquals(uk.me.cormack.lighting7.models.AssignmentHealth.Ok, fire.health)
    }

    @Test
    fun `arm leaves the master idle, an empty tube sends nothing, a cartridge fires again and again, and switching it off empties it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)

        val unarmed = json(client, "patches/$patchId/fire", """{"trigger":"output1"}""")
        assertEquals(HttpStatusCode.Conflict, unarmed.status)
        assertEquals("TRIGGER_NOT_ARMED", unarmed.code())
        assertEquals(0, out(1))

        val armed = json(client, "effects/arm", """{"on":true,"seconds":30}""")
        assertEquals(HttpStatusCode.OK, armed.status, armed.bodyAsText())
        assertTrue(armed.body<EffectsStateDto>().armed)
        assertEquals(listOf(0, 0, 0), (1..3).map { out(it) }, "armed, every channel is idle until a fire")

        // A new cannon's tubes are empty: armed, a fire still sends nothing.
        val empty = json(client, "patches/$patchId/fire", """{"trigger":"A"}""")
        assertEquals(HttpStatusCode.Conflict, empty.status)
        assertEquals("TRIGGER_NO_CARTRIDGE", empty.code())
        assertEquals(0, out(1))

        val fitted = cartridge(client, patchId, trigger = "A")
        assertEquals(listOf(CartridgeDto("cannon", "output1")), fitted.tubes)
        awaitCartridgeRows(1)

        val fired = json(client, "patches/$patchId/fire", """{"trigger":"A"}""")
        assertEquals(HttpStatusCode.OK, fired.status, fired.bodyAsText())
        assertEquals("output1", fired.body<FireResponse>().fired.trigger)
        assertEquals(255, out(1))
        awaitOut(1, 0)
        assertEquals(0, out(2))
        val first = assertNotNull(state.effectsService.armed.value.tubes.single().lastFiredAt)
        awaitFiredAt(first)

        // The cartridge stays: the tube fires again, and its fired time moves.
        delay(5)
        val again = json(client, "patches/$patchId/fire", """{"trigger":"output1"}""")
        assertEquals(HttpStatusCode.OK, again.status, again.bodyAsText())
        assertEquals(255, out(1))
        awaitOut(1, 0)
        val second = assertNotNull(state.effectsService.armed.value.tubes.single().lastFiredAt)
        assertTrue(second > first, "$second after $first")
        awaitFiredAt(second)

        // Switching it on again leaves a tube with a cartridge as it is.
        assertEquals(second, cartridge(client, patchId, trigger = "output1").tubes.single().lastFiredAt?.let { java.time.Instant.parse(it) })

        val unknown = json(client, "patches/$patchId/fire", """{"trigger":"output9"}""")
        assertEquals(HttpStatusCode.BadRequest, unknown.status)
        val unknownCartridge = json(client, "patches/$patchId/cartridges", """{"trigger":"output9","fitted":true}""", put = true)
        assertEquals(HttpStatusCode.BadRequest, unknownCartridge.status)
        assertEquals("TRIGGER_UNKNOWN", unknownCartridge.code())

        // Off empties it, and on again is a fresh cartridge with no fired time.
        assertTrue(cartridge(client, patchId, fitted = false, trigger = "A").tubes.isEmpty())
        awaitCartridgeRows(0)
        val refused = json(client, "patches/$patchId/fire", """{"trigger":"A"}""")
        assertEquals("TRIGGER_NO_CARTRIDGE", refused.code())
        assertEquals(0, out(1))
        assertEquals(listOf(CartridgeDto("cannon", "output1")), cartridge(client, patchId, trigger = "A").tubes)
        awaitCartridgeRows(1)
        assertNull(transaction(state.database) { DaoEffectCartridges.selectAll().single()[DaoEffectCartridges.lastFiredAt] })

        // No trigger is every tube of the cannon.
        assertEquals(listOf("output1", "output2"), cartridge(client, patchId).tubes.map { it.trigger })
        awaitCartridgeRows(2)
        assertTrue(cartridge(client, patchId, fitted = false).tubes.isEmpty())
        awaitCartridgeRows(0)

        val off = json(client, "effects/arm", """{"on":false}""")
        assertFalse(off.body<EffectsStateDto>().armed)
        assertEquals(0, out(3))
    }

    @Test
    fun `the cartridge route is the current project's, and a patch it does not have is not found`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        val other = transaction(state.database) { DaoProject.new { name = "Other"; isCurrent = false } }.id.value
        val elsewhere = client.put("/api/rest/projects/$other/patches/$patchId/cartridges") {
            contentType(ContentType.Application.Json)
            setBody("""{"fitted":true}""")
        }
        assertEquals(HttpStatusCode.Conflict, elsewhere.status, elsewhere.bodyAsText())
        val missing = json(client, "patches/99999/cartridges", """{"fitted":true}""", put = true)
        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertTrue(state.effectsService.armed.value.tubes.isEmpty())
    }

    @Test
    fun `an operator may fire and switch a cartridge on a venue`() {
        for (gesture in listOf("fire", "cartridges")) {
            assertNull(projectWriteRefusal(ProjectKind.VENUE, isAdmin = false, rest = listOf("patches", "1", gesture)), gesture)
        }
    }

    @Test
    fun `a fire inside the tube's pulse is refused unstamped and unannounced, and of two at once only one fires`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        cartridge(client, patchId)
        val svc = state.effectsService
        svc.arm(30)

        runBlocking {
            val first = assertIs<EffectsService.FireOutcome.Done>(svc.fire("cannon", "output1", EffectsService.Source.PANEL))
            val announced = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(200) { svc.fired.first() } }
            val inside = json(client, "patches/$patchId/fire", """{"trigger":"A"}""")
            assertEquals(HttpStatusCode.Conflict, inside.status, inside.bodyAsText())
            assertEquals("TRIGGER_STILL_FIRING", inside.code())
            assertNull(announced.await(), "a refused fire is not announced")
            assertEquals(first.fired.at, svc.armed.value.tubes.single { it.trigger == "output1" }.lastFiredAt)
            awaitOut(1, 0)
        }

        repeat(5) {
            val start = java.util.concurrent.CountDownLatch(1)
            val outcomes = listOf("output1", "output1", "output2").map { trigger ->
                java.util.concurrent.CompletableFuture.supplyAsync {
                    start.await()
                    svc.fire("cannon", trigger, EffectsService.Source.PANEL)
                }
            }
            start.countDown()
            val results = outcomes.map { it.get(3, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1, results.take(2).count { it == EffectsService.FireOutcome.StillFiring })
            val fired = results.filterIsInstance<EffectsService.FireOutcome.Done>().map { it.fired }
            val tubes = svc.armed.value.tubes.associate { it.trigger to it.lastFiredAt }
            assertEquals(fired.single { it.trigger == "output1" }.at, tubes["output1"])
            assertEquals(fired.single { it.trigger == "output2" }.at, tubes["output2"])
            assertEquals(255, out(1))
            assertEquals(255, out(2))
            awaitOut(1, 0)
            awaitOut(2, 0)
        }
        val latest = svc.armed.value.tubes.associate { it.trigger to it.lastFiredAt }
        runBlocking {
            withTimeout(3_000) {
                while (transaction(state.database) {
                        DaoEffectCartridges.selectAll().associate { it[DaoEffectCartridges.trigger] to it[DaoEffectCartridges.lastFiredAt] }
                    } != latest) delay(10)
            }
        }
        svc.disarm("test")
    }

    @Test
    fun `a stored row read before a switch's write lands never undoes the switch`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        cartridge(client, patchId, trigger = "A")
        awaitCartridgeRows(1)
        val uuid = transaction(state.database) { DaoEffectCartridges.selectAll().single()[DaoEffectCartridges.patchUuid] }
        val svc = state.effectsService
        assertTrue(cartridge(client, patchId, fitted = false, trigger = "A").tubes.isEmpty())

        // The row as a read that ran before the worker's delete would have seen it, and an untouched tube's.
        svc.adoptStored(listOf(EffectsService.StoredRow(uuid, "output1", null), EffectsService.StoredRow(uuid, "output2", null)))
        svc.arm(30)
        assertEquals(EffectsService.FireOutcome.NoCartridge, svc.fire("cannon", "output1", EffectsService.Source.PANEL))
        assertIs<EffectsService.FireOutcome.Done>(svc.fire("cannon", "output2", EffectsService.Source.PANEL))
        assertEquals(listOf("output2"), svc.armed.value.tubes.map { it.trigger })
        awaitOut(2, 0)
        svc.disarm("test")
    }

    @Test
    fun `switching a cartridge with no show running is refused as not read`() {
        val idle = EffectsService(state)
        try {
            assertEquals(EffectsService.CartridgeOutcome.NotRunning, idle.setCartridge("cannon", null, true))
        } finally {
            idle.close()
        }
    }

    @Test
    fun `fire all loaded pulses every cartridge under one arm check, and with none loaded sends nothing and says so once`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val left = cannon(client, "left", start = 1)
        val right = cannon(client, "right", start = 4)
        val svc = state.effectsService

        val unarmed = json(client, "effects/fire-loaded", "{}")
        assertEquals(HttpStatusCode.Conflict, unarmed.status)
        assertEquals("TRIGGER_NOT_ARMED", unarmed.code())

        cartridge(client, left, fitted = false)
        svc.arm(30)
        runBlocking {
            val skips = mutableListOf<EffectsService.Skipped>()
            val collecting = launch(start = CoroutineStart.UNDISPATCHED) { svc.skipped.collect { skips += it } }
            val none = json(client, "effects/fire-loaded", "{}")
            assertEquals(HttpStatusCode.Conflict, none.status)
            assertEquals("TRIGGER_NO_CARTRIDGE", none.code())
            delay(200)
            collecting.cancel()
            assertEquals(listOf(EffectsService.SkipReason.NO_CARTRIDGE), skips.map { it.reason })
            assertEquals(0, listOf(1, 2, 4, 5).sumOf { out(it) })
        }

        cartridge(client, left)
        cartridge(client, right, trigger = "B")
        runBlocking {
            val announced = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { svc.fired.take(3).toList() } }
            val fired = json(client, "effects/fire-loaded", "")
            assertEquals(HttpStatusCode.OK, fired.status, fired.bodyAsText())
            val body = fired.body<FireLoadedResponse>().fired
            assertEquals(listOf("left" to "output1", "left" to "output2", "right" to "output2"), body.map { it.fixture to it.trigger })
            assertTrue(body.none { it.rehearsed })
            assertEquals(body.map { it.fixture to it.trigger }, announced.await().map { it.fixtureKey to it.trigger })
            val at = svc.armed.value.tubes.map { it.lastFiredAt }
            assertEquals(3, at.size)
            assertEquals(1, at.distinct().size, "one fire, one time: $at")
        }
        awaitOut(1, 0)
        awaitOut(2, 0)
        awaitOut(5, 0)

        // The cartridges stay, so the tubes fire again. What is checked inside the pulse is checked
        // only when the pulse cannot have ended: its timer starts after `began` and never runs early.
        val began = System.nanoTime()
        val again = assertIs<EffectsService.FireLoadedOutcome.Done>(svc.fireLoaded(EffectsService.Source.PANEL))
        val outs = listOf(out(1), out(2), out(4), out(5))
        val stamped = svc.armed.value.tubes.map { it.lastFiredAt }
        val inside = svc.fireLoaded(EffectsService.Source.PANEL)
        val withinPulse = System.nanoTime() - began < SHORT_FIRES.minimumFire.toNanos()
        assertEquals(3, again.fired.size)
        assertEquals(0, outs[2])
        if (withinPulse) {
            assertEquals(listOf(255, 255, 0, 255), outs)
            assertEquals(EffectsService.FireLoadedOutcome.StillFiring, inside)
            assertEquals(stamped, svc.armed.value.tubes.map { it.lastFiredAt })
        }
        awaitOut(1, 0)
        awaitOut(2, 0)
        awaitOut(5, 0)
        svc.disarm("test")
    }

    @Test
    fun `a rehearsed fire all loaded draws every tube of every cannon, sends nothing and needs no arm`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val empty = json(client, "effects/fire-loaded", """{"rehearse":true}""")
        assertEquals("TRIGGER_NO_CARTRIDGE", empty.code())
        val left = cannon(client, "left", start = 1)
        cannon(client, "right", start = 4)
        cartridge(client, left, trigger = "A")

        val asked = json(client, "effects/fire-loaded", """{"rehearse":true}""")
        assertEquals(HttpStatusCode.OK, asked.status, asked.bodyAsText())
        val drawn = asked.body<FireLoadedResponse>().fired
        assertEquals(listOf("left", "left", "right", "right"), drawn.map { it.fixture })
        assertTrue(drawn.all { it.rehearsed })

        state.show.fxEngine.programmer.setBlind(true)
        state.effectsService.onBlindChanged()
        state.effectsService.arm(30)
        val blind = json(client, "effects/fire-loaded", "{}")
        assertEquals(4, blind.body<FireLoadedResponse>().fired.count { it.rehearsed })
        assertEquals(0, (1..6).sumOf { out(it) })
        assertNull(state.effectsService.armed.value.tubes.single().lastFiredAt)
        state.show.fxEngine.programmer.setBlind(false)
        state.effectsService.onBlindChanged()
        state.effectsService.disarm("test")
    }

    @Test
    fun `a stack stop and the lapse both drop the arm`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        cannon(client)
        val s = stack(client, "Act 1")
        cue(client, s, "1")
        state.effectsService.arm(30)
        state.show.cueStackManager.activateAtFirstCue(state, s)
        assertTrue(state.effectsService.armed.value.armed)
        state.show.cueStackManager.deactivateStack(s, state)
        assertFalse(state.effectsService.armed.value.armed)
        assertEquals(0, out(3))

        state.effectsService.arm(5)
        assertTrue(state.effectsService.armed.value.armed)
        // The minimum arm is five seconds; the clamp means a shorter ask still holds for five.
        assertTrue((state.effectsService.armed.value.armedUntilMs ?: 0) - System.currentTimeMillis() in 3_000..5_000)
    }

    @Test
    fun `cue events are a whole-list write, every problem at once`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        val other = client.post("/api/rest/projects/$projectId/patches") {
            contentType(ContentType.Application.Json)
            setBody(CreatePatchRequest(universe = 0, fixtureTypeKey = "generic-dimmer", key = "dim", name = "Dim", startChannel = 10))
        }.body<FixturePatchDto>().id
        val s = stack(client, "Act 1")
        val q5 = cue(client, s, "5")

        val refused = json(client, "cues/$q5/events", """{"events":[
            {"patchId":$patchId,"trigger":"output3","offsetMs":0},
            {"patchId":$other,"trigger":"output1"},
            {"patchId":99999,"trigger":"A"},
            {"patchId":$patchId,"trigger":"A","offsetMs":-1},
            {"patchId":$patchId,"trigger":"B"},
            {"patchId":$patchId,"trigger":"output2"}]}""", put = true)
        assertEquals(HttpStatusCode.BadRequest, refused.status)
        val text = refused.bodyAsText()
        for (expected in listOf("is not one of its triggers", "has no one-shot trigger", "names no patch", "offsetMs must be between", "fires B twice")) {
            assertTrue(expected in text, "'$expected' in $text")
        }

        val ok = json(client, "cues/$q5/events", """{"events":[{"patchId":$patchId,"trigger":"A","offsetMs":600},{"patchId":$patchId,"trigger":"output2","offsetMs":750}]}""", put = true)
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        val events = ok.body<List<CueEventDto>>()
        assertEquals(listOf("output1" to 600L, "output2" to 750L), events.map { it.trigger to it.offsetMs })
        assertEquals(listOf("A", "B"), events.map { it.triggerLabel })

        // Re-saving the same list keeps each row's uuid, so an unchanged save is no sync change.
        val again = json(client, "cues/$q5/events", """{"events":[{"patchId":$patchId,"trigger":"A","offsetMs":600},{"patchId":$patchId,"trigger":"output2","offsetMs":750}]}""", put = true)
        assertEquals(events.map { it.uuid }, again.body<List<CueEventDto>>().map { it.uuid })

        // Deleting the patch sweeps them.
        client.delete("/api/rest/projects/$projectId/patches/$patchId")
        assertEquals(0, transaction(state.database) { uk.me.cormack.lighting7.models.cueEventsOf(DaoCue[q5].id).size })
    }

    @Test
    fun `all loaded tubes is one event a cue, naming no tube, and only on a rig with a trigger`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val s = stack(client, "Act 1")
        val q5 = cue(client, s, "5")

        val noCannon = json(client, "cues/$q5/events", """{"events":[{"patchId":null,"offsetMs":0}]}""", put = true)
        assertEquals(HttpStatusCode.BadRequest, noCannon.status)
        assertTrue("no fixture in this rig has a one-shot trigger" in noCannon.bodyAsText(), noCannon.bodyAsText())

        val patchId = cannon(client)
        val refused = json(client, "cues/$q5/events", """{"events":[
            {"patchId":null,"trigger":"A"},
            {"offsetMs":0},
            {"patchId":null,"all":false},
            {"patchId":$patchId,"trigger":"A","all":true},
            {"all":true,"offsetMs":100},
            {"patchId":null,"offsetMs":200}]}""", put = true)
        assertEquals(HttpStatusCode.BadRequest, refused.status)
        val text = refused.bodyAsText()
        for (expected in listOf("names no trigger", "patchId is required", "all is false", "is not all loaded tubes", "a cue fires all loaded tubes once")) {
            assertTrue(expected in text, "'$expected' in $text")
        }

        val ok = json(client, "cues/$q5/events", """{"events":[{"patchId":$patchId,"trigger":"A"},{"patchId":null,"offsetMs":1500}]}""", put = true)
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        val events = ok.body<List<CueEventDto>>()
        assertEquals(listOf(false, true), events.map { it.all })
        val all = events[1]
        assertEquals(listOf(null, null, null, null, null, null), listOf(all.patchId, all.patchUuid, all.fixtureKey, all.fixtureName, all.trigger, all.triggerLabel))
        assertEquals(1500L, all.offsetMs)

        // The DTO sent back as it came is the same list, and keeps every uuid.
        val again = json(client, "cues/$q5/events", Json.encodeToString(mapOf("events" to events)), put = true)
        assertEquals(HttpStatusCode.OK, again.status, again.bodyAsText())
        assertEquals(events.map { it.uuid }, again.body<List<CueEventDto>>().map { it.uuid })

        // The tool's shape: {all: true}, with nothing naming a tube beside it.
        val ai = AiTools(state)
        val bad = ai.executeTool("set_cue_events", buildJsonObject {
            put("cueId", q5)
            put("events", Json.parseToJsonElement("""[{"all":true,"fixture":"cannon"},{"all":"yes"}]"""))
        })
        assertFalse(bad.success)
        assertTrue("all loaded tubes names no fixture" in bad.description && "all must be true or false" in bad.description, bad.description)
        assertFalse("fixture is required" in bad.description, bad.description)
        val set = ai.executeTool("set_cue_events", buildJsonObject {
            put("cueId", q5)
            put("events", Json.parseToJsonElement("""[{"all":true,"offsetSeconds":0.25}]"""))
        })
        assertTrue(set.success, set.description)
        val stored = transaction(state.database) { uk.me.cormack.lighting7.models.cueEventsOf(DaoCue[q5].id).map { it.allLoaded to it.offset.toMillis() } }
        assertEquals(listOf(true to 250L), stored)

        // Deleting the cannon leaves it: it names no patch.
        client.delete("/api/rest/projects/$projectId/patches/$patchId")
        assertEquals(1, transaction(state.database) { uk.me.cormack.lighting7.models.cueEventsOf(DaoCue[q5].id).size })

        // With no cannon left, the cue's list still re-saves, but no other cue may gain one.
        val resave = json(client, "cues/$q5/events", """{"events":[{"patchId":null,"offsetMs":400}]}""", put = true)
        assertEquals(HttpStatusCode.OK, resave.status, resave.bodyAsText())
        val resaveTool = ai.executeTool("set_cue_events", buildJsonObject {
            put("cueId", q5)
            put("events", Json.parseToJsonElement("""[{"all":true,"offsetSeconds":0.5}]"""))
        })
        assertTrue(resaveTool.success, resaveTool.description)
        val q6 = cue(client, s, "6")
        val fresh = json(client, "cues/$q6/events", """{"events":[{"patchId":null,"offsetMs":0}]}""", put = true)
        assertEquals(HttpStatusCode.BadRequest, fresh.status)
        assertTrue("no fixture in this rig has a one-shot trigger" in fresh.bodyAsText(), fresh.bodyAsText())
    }

    @Test
    fun `an event naming half a tube fires nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val left = cannon(client, "left", start = 1)
        cartridge(client, left, trigger = "A")
        val svc = state.effectsService
        svc.arm(30)
        val fires = mutableListOf<EffectsService.Fired>()
        runBlocking {
            val collecting = launch(start = CoroutineStart.UNDISPATCHED) { svc.fired.collect { fires += it } }
            val skip = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { svc.skipped.first() } }
            svc.onCueGo(7, "Q7", listOf(EffectsService.CueEventFire("left", null, 0)))
            assertEquals(EffectsService.SkipReason.UNKNOWN_TRIGGER, skip.await().reason)
            delay(400)
            assertTrue(fires.isEmpty(), "$fires")
            assertEquals(0, out(1))
            collecting.cancelAndJoin()
        }
        svc.disarm("test")
    }

    @Test
    fun `a cue's all loaded tubes event survives an extension, is dropped with the arm, and says so when none is loaded`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val left = cannon(client, "left", start = 1)
        cannon(client, "right", start = 4)
        val svc = state.effectsService
        svc.arm(30)
        runBlocking {
            val skip = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { svc.skipped.first() } }
            svc.onCueGo(7, "Q7", listOf(EffectsService.CueEventFire.allLoaded(0)))
            val none = skip.await()
            assertEquals(EffectsService.SkipReason.NO_CARTRIDGE to "Q7", none.reason to none.cueLabel)
            assertTrue(none.message.startsWith("Q7: "), none.message)
        }
        cartridge(client, left, trigger = "B")
        runBlocking {
            val fires = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { svc.fired.first() } }
            svc.onCueGo(7, "Q7", listOf(EffectsService.CueEventFire.allLoaded(300)))
            svc.arm(60) // an extension, not a drop
            val fired = fires.await()
            assertEquals(Triple("left", "output2", 7), Triple(fired.fixtureKey, fired.trigger, fired.cueId))
            assertFalse(fired.rehearsed)
        }
        awaitOut(2, 0)
        runBlocking {
            val skips = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { svc.skipped.first() } }
            svc.onCueGo(7, "Q7", listOf(EffectsService.CueEventFire.allLoaded(300)))
            svc.disarm("test")
            svc.arm(60) // armed again, but the arm the event was scheduled under has dropped
            val dropped = skips.await()
            assertEquals(EffectsService.SkipReason.ARM_DROPPED, dropped.reason)
            assertTrue(dropped.tubes.isEmpty())
            delay(400)
            assertEquals(0, out(2))
        }
        svc.disarm("test")
    }

    @Test
    fun `an unarmed GO skips and announces its events, an armed one fires each tube once at its offset`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        val s = stack(client, "Act 1")
        val q4 = cue(client, s, "4")
        val q5 = cue(client, s, "5")
        val q6 = cue(client, s, "6")
        json(client, "cues/$q5/events", """{"events":[{"patchId":$patchId,"trigger":"A","offsetMs":50},{"patchId":$patchId,"trigger":"B","offsetMs":250}]}""", put = true)
        cartridge(client, patchId)

        runBlocking {
            // Unarmed: one announcement for the whole cue, nothing sent, nothing recorded.
            val skipped = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { state.effectsService.skipped.first() } }
            state.show.cueStackManager.goToEntry(state, s, state.entryIdOf(q5))
            val skip = skipped.await()
            assertEquals(EffectsService.SkipReason.UNARMED, skip.reason)
            assertEquals("Q5", skip.cueLabel)
            assertEquals(2, skip.tubes.size)
            delay(400)
            assertEquals(listOf(0, 0), listOf(out(1), out(2)))
            assertTrue(state.effectsService.armed.value.tubes.all { it.lastFiredAt == null })

            // Arming afterwards does not bring them back: never queued.
            state.effectsService.arm(30)
            delay(400)
            assertTrue(state.effectsService.armed.value.tubes.all { it.lastFiredAt == null })

            // GO TO a later cue fires nothing (events never track); GO BACK into Q5 fires nothing.
            state.show.cueStackManager.goToEntry(state, s, state.entryIdOf(q6))
            state.show.cueStackManager.advanceStack(state, s, uk.me.cormack.lighting7.fx.CueStackManager.AdvanceDirection.BACKWARD)
            delay(400)
            assertTrue(state.effectsService.armed.value.tubes.all { it.lastFiredAt == null })

            // Armed GO into Q5 from Q4: both tubes, in order, once each.
            state.show.cueStackManager.goToEntry(state, s, state.entryIdOf(q4))
            val fires = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { state.effectsService.fired.take(2).toList() } }
            state.show.cueStackManager.go(state, s)
            val fired = fires.await()
            assertEquals(listOf("output1", "output2"), fired.map { it.trigger })
            assertTrue(fired.none { it.rehearsed })
            assertTrue(fired.all { it.cueId == q5 })
            awaitOut(1, 0)
            awaitOut(2, 0)
            assertTrue(state.effectsService.armed.value.tubes.all { it.lastFiredAt != null })

            // The same GO again with tube B emptied: A fires again, B is announced and sends nothing.
            cartridge(client, patchId, fitted = false, trigger = "B")
            state.show.cueStackManager.goToEntry(state, s, state.entryIdOf(q4))
            val again = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { state.effectsService.fired.first() } }
            val empty = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { state.effectsService.skipped.first() } }
            state.show.cueStackManager.go(state, s)
            assertEquals("output1", again.await().trigger)
            val emptied = empty.await()
            assertEquals(EffectsService.SkipReason.NO_CARTRIDGE, emptied.reason)
            assertEquals(listOf("cannon" to "output2"), emptied.tubes)
            awaitOut(1, 0)
            assertEquals(0, out(2))
        }
    }

    @Test
    fun `in blind a fire is rehearsed - announced, never sent, nothing recorded, no arm or cartridge needed`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "1")
        json(client, "cues/$q1/events", """{"events":[{"patchId":$patchId,"trigger":"A"}]}""", put = true)
        state.show.fxEngine.programmer.setBlind(true)
        state.effectsService.onBlindChanged()
        assertTrue(state.effectsService.armed.value.rehearsal)

        runBlocking {
            val fires = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { state.effectsService.fired.first() } }
            state.show.cueStackManager.goToEntry(state, s, state.entryIdOf(q1))
            val fired = fires.await()
            assertTrue(fired.rehearsed)
            assertEquals(0, out(1))

            // Armed in blind: nothing reaches the cannon, and a panel fire rehearses too.
            state.effectsService.arm(30)
            assertEquals(0, out(3))
            val panel = json(client, "patches/$patchId/fire", """{"trigger":"A"}""")
            assertEquals(HttpStatusCode.OK, panel.status)
            assertTrue(panel.body<FireResponse>().fired.rehearsed)
            assertEquals(0, out(1))
            assertTrue(state.effectsService.armed.value.tubes.isEmpty())
        }

        // A window can ask for a rehearsal outside blind (a Programmer vis source).
        state.show.fxEngine.programmer.setBlind(false)
        state.effectsService.onBlindChanged()
        assertEquals(0, out(3), "the arm is a gate: the master rises only in a fire")
        val rehearsed = state.effectsService.fire("cannon", "output2", EffectsService.Source.PANEL, rehearse = true)
        assertTrue((rehearsed as EffectsService.FireOutcome.Done).fired.rehearsed)
        assertEquals(0, out(2))
    }

    @Test
    fun `the AI's apply_cue fires its events through the same hook, and set_cue_events authors them`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        val s = stack(client, "Act 1")
        val q5 = cue(client, s, "5")
        val ai = AiTools(state)
        val set = ai.executeTool("set_cue_events", buildJsonObject {
            put("cueId", q5)
            put("events", Json.parseToJsonElement("""[{"fixture":"cannon","trigger":"A","offsetSeconds":0.1}]"""))
        })
        assertTrue(set.success, set.description)
        cartridge(client, patchId, trigger = "A")
        state.effectsService.arm(30)
        runBlocking {
            val fires = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { state.effectsService.fired.first() } }
            val applied = ai.executeTool("apply_cue", buildJsonObject { put("cueId", q5) })
            assertTrue(applied.success, applied.description)
            assertEquals("output1", fires.await().trigger)
        }
        val bad = ai.executeTool("set_cue_events", buildJsonObject {
            put("cueId", q5)
            put("events", Json.parseToJsonElement("""[{"fixture":"nope","trigger":"A"}]"""))
        })
        assertFalse(bad.success)

        // create_look refuses an effect on the cannon naming its arm, as the REST write does.
        val looksBefore = transaction(state.database) { DaoLook.all().count() }
        val look = ai.executeTool("create_look", buildJsonObject {
            put("name", "Bang")
            put("fx", Json.parseToJsonElement(
                """[{"targetType":"fixture","targetKey":"cannon","fxType":"Wave","family":"intensity","attribute":"master","cycle":1.0,"blendMode":"OVERRIDE"}]""",
            ))
        })
        assertFalse(look.success, look.description)
        assertTrue("one-shot trigger" in look.description, look.description)
        assertEquals(looksBefore, transaction(state.database) { DaoLook.all().count() })
    }

    @Test
    fun `the strip pass removes stored rows naming a trigger and keeps the rest`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        cannon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "1")
        val stripped = transaction(state.database) {
            val project = DaoProject[projectId]
            val look = DaoLook.new { this.project = project; name = "Old" }
            DaoLookRow.new { this.look = look; targetType = "fixture"; targetKey = "cannon"; attribute = "output1"; value = "255" }
            DaoLookRow.new { this.look = look; targetType = "fixture"; targetKey = "cannon"; attribute = "master"; value = "255" }
            DaoLookRow.new { this.look = look; targetType = "fixture"; targetKey = "dimmer-x"; attribute = "dimmer"; value = "255" }
            DaoCueAttributeAssignment.new { cue = DaoCue[q1]; targetType = "fixture"; targetKey = "cannon"; attribute = "output2"; value = "255" }
            stripTriggerRows(project)
        }
        assertEquals(3, stripped)
        assertEquals(1L, transaction(state.database) { DaoLookRow.count() })
    }

    @Test
    fun `a fire selects the tube, then raises the master, and drops the master before the tube`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        cartridge(client, patchId, trigger = "A")
        val svc = state.effectsService
        svc.arm(30)

        val states = sample(1, 2, 3) { assertIs<EffectsService.FireOutcome.Done>(svc.fire("cannon", "output1", EffectsService.Source.PANEL)) }
        assertEquals(listOf(listOf(0, 0, 0), listOf(255, 0, 0), listOf(255, 0, 255), listOf(255, 0, 0), listOf(0, 0, 0)), states)
        svc.disarm("test")
    }

    @Test
    fun `fire all loaded selects both tubes in one frame, then fires them with the master`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        cartridge(client, patchId)
        val svc = state.effectsService
        svc.arm(30)

        val states = sample(1, 2, 3) { assertIs<EffectsService.FireLoadedOutcome.Done>(svc.fireLoaded(EffectsService.Source.PANEL)) }
        assertEquals(listOf(listOf(0, 0, 0), listOf(255, 255, 0), listOf(255, 255, 255), listOf(255, 255, 0), listOf(0, 0, 0)), states)
        svc.disarm("test")
    }

    @Test
    fun `a held fire stays open past its minimum until released, and a release is answered once`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        cartridge(client, patchId, trigger = "A")
        state.effectsService.arm(30)

        val fired = json(client, "patches/$patchId/fire", """{"trigger":"A","hold":true}""")
        assertEquals(HttpStatusCode.OK, fired.status, fired.bodyAsText())
        val holdId = assertNotNull(fired.body<FireResponse>().holdId)
        awaitOut(3, 255)
        delay(SHORT_FIRES.minimumFire.toMillis() + 200)
        assertEquals(listOf(255, 0, 255), (1..3).map { out(it) }, "held past the minimum, the fire is still open")

        val released = json(client, "effects/release", """{"holdId":$holdId}""")
        assertEquals(HttpStatusCode.OK, released.status, released.bodyAsText())
        assertTrue(released.body<ReleaseResponse>().released)
        awaitOut(3, 0)
        awaitOut(1, 0)
        assertFalse(json(client, "effects/release", """{"holdId":$holdId}""").body<ReleaseResponse>().released)

        // Unheld, a fire answers no hold id.
        assertNull(json(client, "patches/$patchId/fire", """{"trigger":"A"}""").body<FireResponse>().holdId)
        awaitOut(1, 0)
        state.effectsService.disarm("test")
    }

    @Test
    fun `a held fire never released ends at the cap, and a disarm ends one at once`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        cartridge(client, patchId)
        val svc = state.effectsService
        svc.timing = SHORT_FIRES.copy(maxHold = Duration.ofMillis(500))
        svc.arm(30)

        val capped = assertNotNull(assertIs<EffectsService.FireOutcome.Done>(svc.fire("cannon", "output1", EffectsService.Source.PANEL, hold = true)).holdId)
        awaitOut(3, 255)
        awaitOut(3, 0)
        awaitOut(1, 0)
        assertFalse(svc.release(capped), "the cap ended it")

        val stopped = assertNotNull(assertIs<EffectsService.FireLoadedOutcome.Done>(svc.fireLoaded(EffectsService.Source.PANEL, hold = true)).holdId)
        awaitOut(3, 255)
        svc.disarm("test")
        assertEquals(listOf(0, 0, 0), (1..3).map { out(it) })
        assertFalse(svc.release(stopped))
    }

    @Test
    fun `a tube fired while its partner holds the master joins that fire, and the master stays up for it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val patchId = cannon(client)
        cartridge(client, patchId)
        val svc = state.effectsService
        svc.timing = SHORT_FIRES.copy(minimumFire = Duration.ofMillis(400))
        svc.arm(30)

        assertIs<EffectsService.FireOutcome.Done>(svc.fire("cannon", "output1", EffectsService.Source.PANEL))
        awaitOut(3, 255)
        delay(150)
        assertIs<EffectsService.FireOutcome.Done>(svc.fire("cannon", "output2", EffectsService.Source.PANEL))
        assertEquals(listOf(255, 255, 255), (1..3).map { out(it) })
        awaitOut(1, 0)
        assertEquals(listOf(0, 255, 255), (1..3).map { out(it) }, "A's fire ended under B's")
        awaitOut(3, 0)
        awaitOut(2, 0)
        svc.disarm("test")
    }

    /**
     * Run [fire] and record every distinct state [channels] pass through until they are all idle
     * again, sampling far faster than [SHORT_FIRES]'s steps.
     */
    private fun sample(vararg channels: Int, fire: () -> Unit): List<List<Int>> {
        val seen = mutableListOf(channels.map { out(it) })
        fire()
        runBlocking {
            withTimeout(3_000) {
                while (true) {
                    val now = channels.map { out(it) }
                    if (now != seen.last()) seen += now
                    if (seen.size > 1 && now.all { it == 0 }) break
                    delay(1)
                }
            }
        }
        return seen
    }

    private fun awaitCartridgeRows(n: Int) = runBlocking {
        withTimeoutOrNull(3_000) {
            while (transaction(state.database) { DaoEffectCartridges.selectAll().count() } != n.toLong()) delay(10)
        } ?: error("effect_cartridges never held $n row(s)")
    }

    private fun awaitFiredAt(at: java.time.Instant) = runBlocking {
        withTimeoutOrNull(3_000) {
            while (transaction(state.database) { DaoEffectCartridges.selectAll().map { it[DaoEffectCartridges.lastFiredAt] } } != listOf(at)) delay(10)
        } ?: error("effect_cartridges never held one row fired at $at")
    }
}
