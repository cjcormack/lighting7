package uk.me.cormack.lighting7.plugins

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import uk.me.cormack.lighting7.fx.CueHold
import uk.me.cormack.lighting7.fx.CueHolds
import uk.me.cormack.lighting7.fx.CueRunState
import uk.me.cormack.lighting7.midi.Binding
import uk.me.cormack.lighting7.midi.BindingJson
import uk.me.cormack.lighting7.midi.Does
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.midi.ColourAxis
import uk.me.cormack.lighting7.midi.ControlPart
import uk.me.cormack.lighting7.midi.EncoderBankSelection
import uk.me.cormack.lighting7.midi.ControlState
import uk.me.cormack.lighting7.midi.LedState
import uk.me.cormack.lighting7.midi.RingState
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.LayerSourceDto
import uk.me.cormack.lighting7.models.LayerValueDto
import uk.me.cormack.lighting7.models.RigOwner
import uk.me.cormack.lighting7.midi.SoftTakeoverStateMachine
import uk.me.cormack.lighting7.state.SelectionSource
import uk.me.cormack.lighting7.state.WindowRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Wire-format smoke tests for the nested sealed message hierarchy. Each domain owns a
 * sealed `XxxInMessage : InMessage()` (and / or `XxxOutMessage : OutMessage()`) under
 * which its leaves live. These tests verify two things per domain:
 *
 *  1. `decodeFromString<InMessage>` walks the nested tree and lands on the right leaf via
 *     the `@SerialName` discriminator.
 *  2. The decoded leaf is `is XxxInMessage` — catches the failure mode where a future
 *     message is added directly under `InMessage` instead of under its domain parent.
 *
 * Outbound messages get an encode-then-decode round-trip via `OutMessage` to confirm the
 * discriminator is emitted at the top level (kotlinx.serialization handles nested sealed
 * polymorphism transparently, but it's worth proving on the wire).
 *
 * One inbound + one outbound representative per domain; the goal is structural coverage,
 * not exhaustive per-leaf testing. Domain-specific field-level tests (e.g. programmer
 * setAttribute value parsing) live in the per-domain test file.
 */
class SocketMessageWireFormatTest {

    private val json = Json { ignoreUnknownKeys = true }

    // ─── Palettes ───────────────────────────────────────────────────────────

    @Test
    fun `palette domain — the list and press frames and the stored binding say palette`() {
        assertTrue(json.encodeToString<OutMessage>(PaletteListChangedOutMessage).contains(""""type":"paletteListChanged""""))
        val pressed = json.encodeToString<OutMessage>(PalettePressedOutMessage(paletteId = 3, lastPressedAt = "2026-10-15T10:00:00.000Z"))
        assertTrue(pressed.contains(""""type":"palettePressed""""), pressed)
        assertTrue(pressed.contains(""""paletteId":3"""), "field names keep the stored word: $pressed")
        // Stored in control_surface_bindings: a rename needs a database step and a LegacyNames entry.
        val uuid = java.util.UUID.randomUUID()
        val binding = BindingJson.encodeToString(Binding.serializer(), Binding(Does.Palette(uuid), Subject.Selection))
        assertTrue(binding.contains(""""type":"palette""""), binding)
        assertTrue(binding.contains(""""palette":"$uuid""""), binding)
    }

    // ─── Channel domain ─────────────────────────────────────────────────────

    @Test
    fun `channel domain — UpdateChannelInMessage routes via ChannelInMessage`() {
        val raw = """{"type":"updateChannel","universe":2,"id":17,"level":200,"fadeTime":150}"""
        val decoded = json.decodeFromString<InMessage>(raw)
        assertIs<ChannelInMessage>(decoded)
        val leaf = assertIs<UpdateChannelInMessage>(decoded)
        assertEquals(2, leaf.universe)
        assertEquals(17, leaf.id)
        assertEquals(200u.toUByte(), leaf.level)
        assertEquals(150L, leaf.fadeTime)
    }

    @Test
    fun `channel domain — ChannelStateOutMessage round-trips with discriminator`() {
        val out = ChannelStateOutMessage(listOf(ChannelState(0, 1, 128u)))
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"channelState""""))
        assertEquals(out, assertIs<ChannelStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `channel domain — a whole-buffer frame says so, a delta says nothing`() {
        val snapshot = json.encodeToString<OutMessage>(ChannelStateOutMessage(listOf(ChannelState(0, 1, 128u)), snapshot = true))
        assertTrue(snapshot.contains("\"snapshot\":true"), snapshot)
        val delta = json.encodeToString<OutMessage>(ChannelStateOutMessage(listOf(ChannelState(0, 1, 128u))))
        assertTrue(!delta.contains("snapshot"), "a delta's default is omitted: $delta")
    }

    // ─── Park domain ────────────────────────────────────────────────────────

    @Test
    fun `park domain — ParkChannelInMessage routes via ParkInMessage`() {
        val raw = """{"type":"parkChannel","universe":1,"channel":42,"value":255}"""
        val decoded = json.decodeFromString<InMessage>(raw)
        assertIs<ParkInMessage>(decoded)
        val leaf = assertIs<ParkChannelInMessage>(decoded)
        assertEquals(255u.toUByte(), leaf.value)
    }

    @Test
    fun `park domain — ParkStateOutMessage round-trips with discriminator`() {
        val out = ParkStateOutMessage(
            listOf(ParkedChannelState(0, 5, 100u, RigOwner.SHOW), ParkedChannelState(0, 6, 40u, RigOwner.SHOW, venueValue = 255u)),
            released = listOf(ReleasedParkState(1, 7, 90u)),
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"parkState""""))
        assertEquals(out, assertIs<ParkStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `park domain — owner and an empty released list are always on the wire`() {
        // The client reads `owner` to draw a venue park, and `released` to draw what the show freed: the
        // WS Json drops defaults, so neither may have one.
        val encoded = json.encodeToString<OutMessage>(
            ParkStateOutMessage(listOf(ParkedChannelState(0, 5, 100u, RigOwner.VENUE)), released = emptyList()),
        )
        assertTrue(encoded.contains(""""owner":"VENUE""""), encoded)
        assertTrue(encoded.contains(""""released":[]"""), encoded)
    }

    @Test
    fun `park domain — RestoreChannelParkInMessage routes via ParkInMessage`() {
        val decoded = json.decodeFromString<InMessage>("""{"type":"restoreChannelPark","universe":1,"channel":7}""")
        val leaf = assertIs<RestoreChannelParkInMessage>(decoded)
        assertEquals(7, leaf.channel)
    }

    // ─── FX domain ──────────────────────────────────────────────────────────

    @Test
    fun `fx domain — FxStateInMessage object decodes`() {
        val decoded = json.decodeFromString<InMessage>("""{"type":"fxState"}""")
        assertIs<FxInMessage>(decoded)
        assertIs<FxStateInMessage>(decoded)
    }

    // ─── Speed-master domain ────────────────────────────────────────────────
    // The `speedMasters.*` family is the whole tempo surface. It used to be the keyed
    // superset of an unkeyed master-1-only one (`setFxBpm`/`tapTempo`/`beatSync`, once
    // pinned here as a compatibility promise); that surface is retired, and `fxState`
    // carries no tempo at all any more.

    @Test
    fun `speedMasters domain — setBpm routes via SpeedMasterInMessage with an optional uuid`() {
        val keyed = json.decodeFromString<InMessage>(
            """{"type":"speedMasters.setBpm","bpm":90.0,"masterUuid":"7d444840-9dc0-11d1-b245-5ffdce74fad2"}"""
        )
        assertIs<SpeedMasterInMessage>(keyed)
        val leaf = assertIs<SpeedMastersSetBpmInMessage>(keyed)
        assertEquals(90.0, leaf.bpm)
        assertEquals("7d444840-9dc0-11d1-b245-5ffdce74fad2", leaf.masterUuid)

        // Omitted uuid → master 1, so the strip can address the global master uniformly.
        val unkeyed = assertIs<SpeedMastersSetBpmInMessage>(
            json.decodeFromString<InMessage>("""{"type":"speedMasters.setBpm","bpm":90.0}""")
        )
        assertEquals(null, unkeyed.masterUuid)
    }

    @Test
    fun `speedMasters domain — tap decodes with and without a uuid`() {
        val keyed = json.decodeFromString<InMessage>(
            """{"type":"speedMasters.tap","masterUuid":"7d444840-9dc0-11d1-b245-5ffdce74fad2"}"""
        )
        assertIs<SpeedMasterInMessage>(keyed)
        assertEquals("7d444840-9dc0-11d1-b245-5ffdce74fad2", assertIs<SpeedMastersTapInMessage>(keyed).masterUuid)
        assertEquals(null, assertIs<SpeedMastersTapInMessage>(
            json.decodeFromString<InMessage>("""{"type":"speedMasters.tap"}""")
        ).masterUuid)
    }

    @Test
    fun `speedMasters domain — resync decodes with and without a uuid`() {
        val keyed = json.decodeFromString<InMessage>(
            """{"type":"speedMasters.resync","masterUuid":"7d444840-9dc0-11d1-b245-5ffdce74fad2"}"""
        )
        assertIs<SpeedMasterInMessage>(keyed)
        assertEquals("7d444840-9dc0-11d1-b245-5ffdce74fad2", assertIs<SpeedMastersResyncInMessage>(keyed).masterUuid)
        assertEquals(null, assertIs<SpeedMastersResyncInMessage>(
            json.decodeFromString<InMessage>("""{"type":"speedMasters.resync"}""")
        ).masterUuid)
    }

    @Test
    fun `speedMasters domain — state request object decodes`() {
        val decoded = json.decodeFromString<InMessage>("""{"type":"speedMasters.state"}""")
        assertIs<SpeedMasterInMessage>(decoded)
        assertIs<SpeedMastersStateInMessage>(decoded)
    }

    @Test
    fun `speedMasters domain — state out message round-trips with discriminator`() {
        val out = SpeedMastersStateOutMessage(
            masters = listOf(
                SpeedMasterStateJson(
                    uuid = "7d444840-9dc0-11d1-b245-5ffdce74fad2",
                    index = 1, name = "Master 1", bpm = 128.0, isRunning = true, source = "TAP",
                ),
            ),
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"speedMasters.state""""))
        assertEquals(out, assertIs<SpeedMastersStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `speedMasters domain — state decodes with and without the routing fields`() {
        // The additive-with-null-defaults promise: a frame from a pre-usage/follow server (or
        // to a pre-usage/follow client) must decode as today's bank, untouched.
        val without = json.decodeFromString<OutMessage>(
            """{"type":"speedMasters.state","masters":[{"uuid":null,"index":1,"name":"Master 1",""" +
                """"bpm":120.0,"isRunning":false,"source":"MANUAL"}]}"""
        )
        val bare = assertIs<SpeedMastersStateOutMessage>(without).masters.single()
        assertEquals(null, bare.family)
        assertEquals(null, bare.followNum)
        assertEquals(null, bare.followDen)

        val with = json.decodeFromString<OutMessage>(
            """{"type":"speedMasters.state","masters":[{"uuid":null,"index":2,"name":"Movement",""" +
                """"bpm":60.0,"isRunning":true,"source":"MANUAL","family":"position",""" +
                """"followNum":1,"followDen":2}]}"""
        )
        val follower = assertIs<SpeedMastersStateOutMessage>(with).masters.single()
        assertEquals("position", follower.family)
        assertEquals(1, follower.followNum)
        assertEquals(2, follower.followDen)
    }

    @Test
    fun `speedMasters domain — error out message round-trips with discriminator`() {
        val out = SpeedMasterErrorOutMessage(
            masterUuid = "7d444840-9dc0-11d1-b245-5ffdce74fad2",
            code = "SPEED_MASTER_FOLLOWER",
            message = "Movement follows Master 1 at 1/2 — unlink it in the speed-master sheet to set its tempo",
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"speedMasters.error""""))
        assertEquals(out, assertIs<SpeedMasterErrorOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `speedMasters domain — changed out message round-trips with discriminator`() {
        val out = SpeedMasterChangedOutMessage(
            masterUuid = "7d444840-9dc0-11d1-b245-5ffdce74fad2",
            index = 2, bpm = 64.0, source = "MANUAL", timestampMs = 1_000_000L,
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"speedMasters.changed""""))
        assertEquals(out, assertIs<SpeedMasterChangedOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `speedMasters domain — beat out message round-trips with discriminator`() {
        val out = SpeedMasterBeatOutMessage(
            masterUuid = "7d444840-9dc0-11d1-b245-5ffdce74fad2",
            index = 2, beatNumber = 32L, bpm = 64.0, timestampMs = 1_000_000L,
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"speedMasters.beat""""))
        assertEquals(out, assertIs<SpeedMasterBeatOutMessage>(json.decodeFromString<OutMessage>(encoded)))

        // Master 1 rides the same stream. A null uuid is the pre-load master 1 — once the
        // bank has loaded, master 1's frames carry its real uuid like every other master's.
        val m1 = SpeedMasterBeatOutMessage(
            masterUuid = null, index = 1, beatNumber = 0L, bpm = 120.0, timestampMs = 1L,
        )
        assertEquals(m1, assertIs<SpeedMasterBeatOutMessage>(
            json.decodeFromString<OutMessage>(json.encodeToString<OutMessage>(m1))
        ))
    }

    @Test
    fun `speedMasters domain — requestBeat decodes with and without a uuid`() {
        val keyed = json.decodeFromString<InMessage>(
            """{"type":"speedMasters.requestBeat","masterUuid":"7d444840-9dc0-11d1-b245-5ffdce74fad2"}"""
        )
        assertIs<SpeedMasterInMessage>(keyed)
        assertEquals(
            "7d444840-9dc0-11d1-b245-5ffdce74fad2",
            assertIs<SpeedMastersRequestBeatInMessage>(keyed).masterUuid,
        )
        assertEquals(null, assertIs<SpeedMastersRequestBeatInMessage>(
            json.decodeFromString<InMessage>("""{"type":"speedMasters.requestBeat"}""")
        ).masterUuid)
    }

    // ─── FxChangeType enum (formerly stringly-typed) ────────────────────────

    @Test
    fun `FxChangedOutMessage encodes enum as kebab string`() {
        val encoded = json.encodeToString<OutMessage>(FxChangedOutMessage(FxChangeType.REMOVED, fxId = 7L))
        assertTrue(encoded.contains(""""changeType":"removed""""), "got: $encoded")
        assertTrue(encoded.contains(""""fxId":7"""))
    }

    @Test
    fun `FxChangedOutMessage round-trips every FxChangeType case`() {
        for (case in FxChangeType.entries) {
            val out = FxChangedOutMessage(case, fxId = if (case == FxChangeType.CLEARED) null else 1L)
            val encoded = json.encodeToString<OutMessage>(out)
            val decoded = assertIs<FxChangedOutMessage>(json.decodeFromString<OutMessage>(encoded))
            assertEquals(case, decoded.changeType)
        }
    }

    @Test
    fun `FxChangeType wire labels match historical strings`() {
        // Frontend code may still match on these strings; keep the wire format stable.
        val pairs = listOf(
            FxChangeType.ADDED to "added",
            FxChangeType.REMOVED to "removed",
            FxChangeType.UPDATED to "updated",
            FxChangeType.CLEARED to "cleared",
        )
        for ((case, expected) in pairs) {
            val encoded = json.encodeToString<OutMessage>(FxChangedOutMessage(case))
            assertTrue(
                encoded.contains(""""changeType":"$expected""""),
                "expected $expected in wire output, got: $encoded",
            )
        }
    }

    // ─── Surface domain ─────────────────────────────────────────────────────

    @Test
    fun `surface domain — the app has no frame that switches a device's layer`() {
        // Viewing a layer switches nothing; a layer moves by a binding or the device's own key.
        assertFails { json.decodeFromString<InMessage>("""{"type":"surfaceBank.set","displayKey":"akai-mini","bank":"A"}""") }
    }

    @Test
    fun `surface domain — surfaceEncoderBank set and state cross the wire`() {
        val raw = """{"type":"surfaceEncoderBank.set","displayKey":"akai-mini","attribute":"colour"}"""
        val decoded = json.decodeFromString<InMessage>(raw)
        assertIs<SurfaceInMessage>(decoded)
        val leaf = assertIs<SurfaceEncoderBankSetInMessage>(decoded)
        assertEquals("akai-mini", leaf.displayKey)
        assertEquals("colour", leaf.attribute)

        assertIs<SurfaceEncoderBankStateInMessage>(
            json.decodeFromString<InMessage>("""{"type":"surfaceEncoderBank.state"}"""),
        )

        val out: OutMessage = SurfaceEncoderBankStateOutMessage(
            mapOf("akai-mini" to EncoderBankSelection("colour"), "x-touch" to EncoderBankSelection("rgbColour", ColourAxis.SATURATION)),
        )
        val encoded = json.encodeToString(out)
        assertTrue(encoded.contains(""""type":"surfaceEncoderBank.state""""), encoded)
        // A hue selection carries no axis on the wire; another axis is spelled by its serial name.
        assertTrue(encoded.contains(""""akai-mini":{"attribute":"colour"}"""), encoded)
        assertTrue(encoded.contains(""""x-touch":{"attribute":"rgbColour","colourAxis":"saturation"}"""), encoded)
    }

    @Test
    fun `surface domain — surfaceEncoderBank set carries a colour axis, and defaults to none`() {
        val withAxis = json.decodeFromString<InMessage>(
            """{"type":"surfaceEncoderBank.set","displayKey":"x-touch","attribute":"rgbColour","colourAxis":"hueFine"}""",
        )
        assertEquals(ColourAxis.HUE_FINE, assertIs<SurfaceEncoderBankSetInMessage>(withAxis).colourAxis)
        val without = json.decodeFromString<InMessage>(
            """{"type":"surfaceEncoderBank.set","displayKey":"x-touch","attribute":"rgbColour"}""",
        )
        assertEquals(null, assertIs<SurfaceEncoderBankSetInMessage>(without).colourAxis)
    }

    @Test
    fun `surface domain — surfaceBank changed names the device and its profile`() {
        val encoded = json.encodeToString<OutMessage>(
            SurfaceBankChangedOutMessage(displayKey = "x-touch-2", deviceTypeKey = "x-touch-compact-standard", previousBank = null, newBank = "layer-b"),
        )
        assertTrue(encoded.contains(""""type":"surfaceBank.changed""""), encoded)
        assertTrue(encoded.contains(""""displayKey":"x-touch-2""""), encoded)
        assertTrue(encoded.contains(""""deviceTypeKey":"x-touch-compact-standard""""), encoded)
        assertTrue(encoded.contains(""""newBank":"layer-b""""), encoded)
    }

    @Test
    fun `surface domain — surfaceIdentify begin, state and captured cross the wire`() {
        val begin = assertIs<SurfaceIdentifyBeginInMessage>(
            json.decodeFromString<InMessage>("""{"type":"surfaceIdentify.begin","deviceTypeKey":"x-touch-compact-standard"}"""),
        )
        assertEquals("x-touch-compact-standard", begin.deviceTypeKey)
        assertEquals(
            "s-1",
            assertIs<SurfaceIdentifyCancelInMessage>(json.decodeFromString<InMessage>("""{"type":"surfaceIdentify.cancel","sessionId":"s-1"}""")).sessionId,
        )
        val captured = SurfaceIdentifyCapturedOutMessage("s-1", "x-touch-compact", "x-touch-1", "enc-1", ControlPart.PUSH)
        val encoded = json.encodeToString<OutMessage>(captured)
        assertTrue(encoded.contains(""""type":"surfaceIdentify.captured""""), encoded)
        assertTrue(encoded.contains(""""part":"PUSH""""), encoded)
        assertEquals(captured, assertIs<SurfaceIdentifyCapturedOutMessage>(json.decodeFromString<OutMessage>(encoded)))
        val waiting = json.encodeToString<OutMessage>(SurfaceIdentifyStateOutMessage("s-1", waiting = true, deadlineMs = 5, remainingMs = 30_000))
        assertTrue(waiting.contains(""""type":"surfaceIdentify.state""""), waiting)
        assertTrue(waiting.contains(""""waiting":true"""), waiting)
        assertTrue(waiting.contains(""""remainingMs":30000"""), waiting)
    }

    @Test
    fun `surface domain — surfaceMap state carries each part's function as its own type`() {
        val part = uk.me.cormack.lighting7.midi.ResolvedPart(
            from = uk.me.cormack.lighting7.midi.PartSource.DIRECT,
            bindingId = 3,
            does = Does.Level("dimmer"),
            on = Subject.Group("front"),
            entry = "level",
            label = "Dimmer · front",
        )
        val encoded = json.encodeToString<OutMessage>(SurfaceMapStateOutMessage(7, "x-touch-compact", mapOf("A" to mapOf("fader-1:MAIN" to part))))
        assertTrue(encoded.contains(""""type":"surfaceMap.state""""), encoded)
        assertTrue(encoded.contains(""""does":{"type":"level","attribute":"dimmer"}"""), encoded)
        assertTrue(encoded.contains(""""on":{"type":"group","key":"front"}"""), encoded)
        assertTrue(encoded.contains(""""from":"DIRECT""""), encoded)
    }

    @Test
    fun `surface domain — surfaceUses state carries each subject's parts`() {
        val use = uk.me.cormack.lighting7.midi.SurfaceUse(
            deviceTypeKey = "x-touch-compact-standard",
            deviceLabel = "X-Touch Compact",
            controlId = "btn-3",
            part = uk.me.cormack.lighting7.midi.ControlPart.MAIN,
            layer = "layer-a",
            label = "Button 3 · A",
            does = "GO · Act 1",
        )
        val out = SurfaceUsesStateOutMessage(7, mapOf("record:STACK:11111111-1111-4111-8111-111111111111" to listOf(use)))
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"surfaceUses.state""""), encoded)
        assertTrue(encoded.contains(""""label":"Button 3 · A""""), encoded)
        assertEquals(out, assertIs<SurfaceUsesStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `surface domain — SurfacePickupChangedOutMessage round-trips with discriminator`() {
        val out = SurfacePickupChangedOutMessage(
            displayKey = "akai:0",
            controlId = "fader1",
            state = SoftTakeoverStateMachine.State.AWAITING_PICKUP,
            target = 64,
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"surfacePickup.changed""""))
        assertEquals(out, assertIs<SurfacePickupChangedOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `surface domain — SurfaceControlsStateOutMessage and ChangedOutMessage round-trip`() {
        val controls = mapOf(
            "fader-1" to ControlState(value = 64, physical = 60, touched = true, led = LedState.NONE, ring = RingState.NONE),
            "enc-1" to ControlState(value = null, ring = RingState.OFF),
            "btn-1" to ControlState(led = LedState.ON),
        )
        val state = SurfaceControlsStateOutMessage("x-touch-compact", controls)
        val encodedState = json.encodeToString<OutMessage>(state)
        assertTrue(encodedState.contains(""""type":"surfaceControls.state""""))
        assertTrue(encodedState.contains(""""ring":"off""""))
        assertEquals(state, assertIs<SurfaceControlsStateOutMessage>(json.decodeFromString<OutMessage>(encodedState)))

        val changed = SurfaceControlsChangedOutMessage("x-touch-compact", controls.filterKeys { it == "fader-1" })
        val encodedChanged = json.encodeToString<OutMessage>(changed)
        assertTrue(encodedChanged.contains(""""type":"surfaceControls.changed""""))
        assertEquals(changed, assertIs<SurfaceControlsChangedOutMessage>(json.decodeFromString<OutMessage>(encodedChanged)))
    }

    // ─── Windows domain ─────────────────────────────────────────────────────

    @Test
    fun `windows domain — inbound messages route via WindowsInMessage`() {
        val announce = json.decodeFromString<InMessage>(
            """{"type":"windows.announce","windowId":"tab-1","name":"Screen 1","view":"/programmer"}""",
        )
        assertIs<WindowsInMessage>(announce)
        val leaf = assertIs<WindowsAnnounceInMessage>(announce)
        assertEquals("tab-1", leaf.windowId)
        assertEquals("Screen 1", leaf.name)
        assertEquals("/programmer", leaf.view)
        assertTrue(!leaf.fullscreen, "a window is not full screen unless it says so")
        assertTrue(leaf.follows, "and it follows the desk unless it says otherwise (D1)")

        val show = json.decodeFromString<InMessage>("""{"type":"windows.show","targetId":"sock-b","view":"/busk"}""")
        assertIs<WindowsInMessage>(show)
        assertEquals("sock-b", assertIs<WindowsShowInMessage>(show).targetId)
        assertEquals("/busk", assertIs<WindowsShowInMessage>(show).view)

        val rename = json.decodeFromString<InMessage>("""{"type":"windows.rename","targetId":"sock-b","name":"Screen 2"}""")
        assertEquals("Screen 2", assertIs<WindowsRenameInMessage>(rename).name)

        val fullscreen = json.decodeFromString<InMessage>("""{"type":"windows.fullscreen","targetId":"sock-b","on":true}""")
        assertTrue(assertIs<WindowsFullscreenInMessage>(fullscreen).on)

        val follow = json.decodeFromString<InMessage>("""{"type":"windows.follow","targetId":"sock-b","on":false}""")
        assertIs<WindowsInMessage>(follow)
        assertEquals(WindowsFollowInMessage("sock-b", on = false), assertIs<WindowsFollowInMessage>(follow))
    }

    @Test
    fun `windows domain — outbound messages round-trip with discriminator`() {
        val state = WindowsStateOutMessage(
            listOf(
                WindowRegistry.Window("sock-a", "tab-1", "Screen 1", "/programmer", user = "Chris"),
                WindowRegistry.Window("sock-b", "tab-2", "Screen 2", "/busk", fullscreen = true, follows = false),
            ),
        )
        val encodedState = json.encodeToString<OutMessage>(state)
        assertTrue(encodedState.contains(""""type":"windows.state""""), encodedState)
        assertEquals(state, assertIs<WindowsStateOutMessage>(json.decodeFromString<OutMessage>(encodedState)))

        // The five commands travel under the same names inbound and outbound: they are
        // rebroadcast as-is, and a second spelling would buy nothing (D11).
        val show = WindowsShowOutMessage("sock-b", "/busk")
        val encodedShow = json.encodeToString<OutMessage>(show)
        assertTrue(encodedShow.contains(""""type":"windows.show""""), encodedShow)
        assertEquals(show, assertIs<WindowsShowOutMessage>(json.decodeFromString<OutMessage>(encodedShow)))

        val rename = WindowsRenameOutMessage("sock-b", "Screen 2")
        val encodedRename = json.encodeToString<OutMessage>(rename)
        assertTrue(encodedRename.contains(""""type":"windows.rename""""), encodedRename)
        assertEquals(rename, assertIs<WindowsRenameOutMessage>(json.decodeFromString<OutMessage>(encodedRename)))

        val fullscreen = WindowsFullscreenOutMessage("sock-b", on = false)
        val encodedFullscreen = json.encodeToString<OutMessage>(fullscreen)
        assertTrue(encodedFullscreen.contains(""""type":"windows.fullscreen""""), encodedFullscreen)
        assertEquals(
            fullscreen,
            assertIs<WindowsFullscreenOutMessage>(json.decodeFromString<OutMessage>(encodedFullscreen)),
        )

        val follow = WindowsFollowOutMessage("sock-b", on = true)
        val encodedFollow = json.encodeToString<OutMessage>(follow)
        assertTrue(encodedFollow.contains(""""type":"windows.follow""""), encodedFollow)
        assertEquals(follow, assertIs<WindowsFollowOutMessage>(json.decodeFromString<OutMessage>(encodedFollow)))
    }

    // ─── Selection domain ───────────────────────────────────────────────────

    @Test
    fun `selection domain — inbound messages route via SelectionInMessage`() {
        val set = json.decodeFromString<InMessage>("""{"type":"selection.set","targets":[{"type":"group","key":"front-wash"}]}""")
        assertIs<SelectionInMessage>(set)
        assertEquals(listOf(CueTargetDto("group", "front-wash")), assertIs<SelectionSetInMessage>(set).targets)
        assertNull(assertIs<SelectionSetInMessage>(set).families, "absent families is every attribute")
        assertNull(assertIs<SelectionSetInMessage>(set).sourceName)
        val masked = json.decodeFromString<InMessage>(
            """{"type":"selection.set","targets":[],"families":["COLOUR","POSITION"],"sourceName":"Screen 1"}""",
        )
        assertEquals(listOf("COLOUR", "POSITION"), assertIs<SelectionSetInMessage>(masked).families)
        assertEquals("Screen 1", assertIs<SelectionSetInMessage>(masked).sourceName)
        val toggle = json.decodeFromString<InMessage>("""{"type":"selection.toggle","target":{"type":"fixture","key":"hex-1"}}""")
        assertEquals(CueTargetDto("fixture", "hex-1"), assertIs<SelectionToggleInMessage>(toggle).target)
        assertNull(assertIs<SelectionToggleInMessage>(toggle).sourceName)
        assertIs<SelectionClearInMessage>(json.decodeFromString<InMessage>("""{"type":"selection.clear"}"""))
        val remask = json.decodeFromString<InMessage>("""{"type":"selection.setFamilies","families":["BEAM"]}""")
        assertEquals(listOf("BEAM"), assertIs<SelectionSetFamiliesInMessage>(remask).families)
        assertNull(
            assertIs<SelectionSetFamiliesInMessage>(json.decodeFromString<InMessage>("""{"type":"selection.setFamilies"}""")).families,
            "absent families is every attribute",
        )
    }

    @Test
    fun `selection domain — SelectionStateOutMessage round-trips with discriminator`() {
        val out = SelectionStateOutMessage(listOf(CueTargetDto("fixture", "hex-1"), CueTargetDto("group", "front-wash")))
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"selection.state""""))
        assertEquals(out, assertIs<SelectionStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))

        val masked = SelectionStateOutMessage(
            listOf(CueTargetDto("fixture", "hex-1")),
            families = listOf("COLOUR"),
            source = SelectionSource.window("Screen 1"),
        )
        val encodedMasked = json.encodeToString<OutMessage>(masked)
        assertTrue(encodedMasked.contains(""""families":["COLOUR"]"""), encodedMasked)
        assertTrue(encodedMasked.contains(""""source":{"kind":"window","name":"Screen 1"}"""), encodedMasked)
        assertEquals(masked, assertIs<SelectionStateOutMessage>(json.decodeFromString<OutMessage>(encodedMasked)))
    }

    // ─── Recent values ──────────────────────────────────────────────────────

    @Test
    fun `recentValues domain — record routes via RecentValuesInMessage and state round-trips`() {
        val record = json.decodeFromString<InMessage>("""{"type":"recentValues.record","key":"colour","value":"#ff8800;w0"}""")
        assertIs<RecentValuesInMessage>(record)
        assertEquals(RecentValuesRecordInMessage("colour", "#ff8800;w0"), record)

        val out = RecentValuesStateOutMessage(3, mapOf("colour" to listOf("#ff8800;w0", "#000000"), "level:dimmer" to listOf("pct:62")))
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"recentValues.state""""), encoded)
        assertTrue(encoded.contains(""""lists":{"colour":["#ff8800;w0","#000000"],"level:dimmer":["pct:62"]}"""), encoded)
        assertEquals(out, assertIs<RecentValuesStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    // ─── Project domain ─────────────────────────────────────────────────────

    @Test
    fun `project domain — ProjectStateInMessage routes via ProjectInMessage`() {
        val decoded = json.decodeFromString<InMessage>("""{"type":"projectState"}""")
        assertIs<ProjectInMessage>(decoded)
        assertIs<ProjectStateInMessage>(decoded)
    }

    @Test
    fun `project domain — ProjectChangedOutMessage round-trips with discriminator`() {
        val out = ProjectChangedOutMessage(previousProjectId = 1, newProjectId = 2, newProjectName = "Stage")
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"projectChanged""""))
        assertEquals(out, assertIs<ProjectChangedOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    // ─── Programmer domain ──────────────────────────────────────────────────

    @Test
    fun `programmer domain — set routes via ProgrammerInMessage`() {
        val raw = """{"type":"programmer.set","targetType":"fixture","targetKey":"hex-1","attribute":"dimmer","value":"200"}"""
        val decoded = json.decodeFromString<InMessage>(raw)
        assertIs<ProgrammerInMessage>(decoded)
        val leaf = assertIs<ProgrammerSetInMessage>(decoded)
        assertEquals("hex-1", leaf.targetKey)
        assertEquals("200", leaf.value)
        assertEquals(null, leaf.fadeMs, "fadeMs is optional and defaults to null")
    }

    @Test
    fun `programmer domain — clearAll and setBlind parse with optional fadeMs`() {
        val clearAll = json.decodeFromString<InMessage>("""{"type":"programmer.clearAll","fadeMs":500}""")
        assertEquals(500L, assertIs<ProgrammerClearAllInMessage>(clearAll).fadeMs)

        val blind = json.decodeFromString<InMessage>("""{"type":"programmer.setBlind","blind":true}""")
        assertTrue(assertIs<ProgrammerSetBlindInMessage>(blind).blind)
    }

    @Test
    fun `programmer domain — provenanceState round-trips with discriminator`() {
        val out = ProvenanceStateOutMessage(
            entries = listOf(
                ProvenanceEntryDto("hex-1", "dimmer", source = "PROGRAMMER"),
                ProvenanceEntryDto("hex-2", "rgbColour", source = "CUE", cueId = 42),
            ),
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"provenanceState""""))
        assertEquals(out, assertIs<ProvenanceStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `programmer domain — provenanceState carries programmerRevision on the wire`() {
        // The refetch-suppression signal for crossfade weight ticks: the client refetches
        // programmer.state only when the revision moved. It must survive encoding — a client
        // that never sees it refetches ~10×/s for the whole fade, which is the regression
        // this field exists to prevent. (A frame omitting it — an older server, or the
        // pre-first-trigger default of 0 — makes the client refetch every frame: fail-safe.)
        val out = ProvenanceStateOutMessage(entries = emptyList(), programmerRevision = 7)
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""programmerRevision":7"""))
        assertEquals(out, assertIs<ProvenanceStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `programmer domain — set accepts an optional sourceGroup hint`() {
        // For clients that fan a group gesture out to members (group virtual dimmer, Highlight
        // release) rather than sending targetType=group. Optional, so existing senders are
        // unaffected.
        val withHint = json.decodeFromString<InMessage>(
            """{"type":"programmer.set","targetType":"fixture","targetKey":"hex-1","attribute":"dimmer","value":"200","sourceGroup":"front-wash"}"""
        )
        assertEquals("front-wash", assertIs<ProgrammerSetInMessage>(withHint).sourceGroup)

        val without = json.decodeFromString<InMessage>(
            """{"type":"programmer.set","targetType":"fixture","targetKey":"hex-1","attribute":"dimmer","value":"200"}"""
        )
        assertEquals(null, assertIs<ProgrammerSetInMessage>(without).sourceGroup)
    }

    @Test
    fun `programmer domain — the four cell writes decode an optional stepKey and stepLabel`() {
        val step = ""","stepKey":"set|2|abc","stepLabel":"Set 2 cells""""
        val bodies = listOf(
            """{"type":"programmer.set","targetType":"fixture","targetKey":"hex-1","attribute":"dimmer","value":"200"""",
            """{"type":"programmer.setColour","targetType":"fixture","targetKey":"hex-1","r":1,"g":2,"b":3""",
            """{"type":"programmer.setPosition","targetType":"fixture","targetKey":"spot-1","pan":1,"tilt":2""",
            """{"type":"programmer.clearEntry","targetType":"fixture","targetKey":"hex-1","attribute":"dimmer"""",
        )
        for (body in bodies) {
            val stepped = assertIs<SteppedProgrammerWrite>(json.decodeFromString<InMessage>("$body$step}"))
            assertEquals("set|2|abc", stepped.stepKey, body)
            assertEquals("Set 2 cells", stepped.stepLabel, body)
            val bare = assertIs<SteppedProgrammerWrite>(json.decodeFromString<InMessage>("$body}"))
            assertEquals(null, bare.stepKey, body)
            assertEquals(null, bare.stepLabel, body)
        }
    }

    @Test
    fun `programmer domain — includeTarget round-trips, including the cleared form`() {
        val set = ProgrammerIncludeTargetOutMessage(
            IncludedTargetDto(kind = "CUE", cueId = 42, cueStackId = 7, cueName = "Look 1", cueNumber = "1"),
        )
        val encoded = json.encodeToString<OutMessage>(set)
        assertTrue(encoded.contains(""""type":"programmer.includeTarget""""))
        assertEquals(set, assertIs<ProgrammerIncludeTargetOutMessage>(json.decodeFromString<OutMessage>(encoded)))

        // Clear sends a null target; the client must be able to tell "no target" from "no message".
        val cleared = ProgrammerIncludeTargetOutMessage(null)
        assertEquals(
            cleared,
            assertIs<ProgrammerIncludeTargetOutMessage>(
                json.decodeFromString<OutMessage>(json.encodeToString<OutMessage>(cleared)),
            ),
        )
    }

    @Test
    fun `programmer domain — state out message round-trips with discriminator`() {
        val out = ProgrammerStateOutMessage(
            blind = false,
            entries = listOf(
                ProgrammerEntryDto(
                    targetKey = "hex-1", attribute = "dimmer", value = "200",
                    owner = "web", touched = true, sourceGroup = null, owners = listOf("web"),
                    layer = LayerValueDto(3, LayerSourceDto("LOOK", 7, "u7", "Warm Wash"), "120"),
                    underCheck = ProgrammerUnderCheckDto(value = "140", owner = "web", touched = true),
                ),
            ),
            channels = listOf(ProgrammerChannelDto(0, 7, 55u, "unpark", touched = false)),
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"programmer.state""""))
        assertEquals(out, assertIs<ProgrammerStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    // ─── Broadcast domain (out-only) ────────────────────────────────────────

    @Test
    fun `broadcast domain — ShowChangedOutMessage round-trips with discriminator`() {
        val out = ShowChangedOutMessage(
            projectId = 3,
            activeStackId = 2,
            activeStackName = "Act 1",
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"showChanged""""))
        assertEquals(out, assertIs<ShowChangedOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `broadcast domain — CueRunStateChangedOutMessage round-trips with discriminator`() {
        val out = CueRunStateChangedOutMessage.of(
            CueRunState(
                projectId = 3,
                stackId = 4,
                activeCueId = 11,
                nextCueId = 12,
                activeEntryId = 21,
                nextEntryId = 22,
                standbyEntryId = 22,
                nextIsArmed = true,
                transition = true,
                fadeDurationMs = 2000,
                transitionDurationMs = 6000,
                fadeElapsedMs = 0,
                autoAdvance = false,
                autoAdvanceDelayMs = null,
                seq = 7,
            )
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"cueRunStateChanged""""))
        // The entries beside the cue ids (cue model plan P2): a cue twice in one stack is told apart only by them.
        assertTrue(encoded.contains(""""activeEntryId":21"""))
        assertTrue(encoded.contains(""""standbyEntryId":22"""))
        assertTrue(encoded.contains(""""fadeDurationMs":2000,"transitionDurationMs":6000"""))
        assertFalse(encoded.contains("seq"), "the gate's ordering key stays on the server")
        assertEquals(out, assertIs<CueRunStateChangedOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `broadcast domain — cueHolds state carries each live cue's holds`() {
        val out = CueHoldsStateOutMessage.of(
            CueHolds.Frame(
                projectId = 3,
                cues = listOf(
                    CueHolds.LiveCue(
                        cueId = 11,
                        priority = CueHolds.loosePriority(2),
                        holds = listOf(CueHold.Stack(stackId = 4, entryId = 21), CueHold.Loose(seq = 2)),
                        stackId = null,
                        edited = true,
                    ),
                    CueHolds.LiveCue(cueId = 12, priority = 4_000_001, holds = listOf(CueHold.Stack(4, 22)), stackId = 4),
                ),
            ),
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"cueHolds.state""""), encoded)
        assertTrue(encoded.contains("""{"kind":"STACK","stackId":4,"entryId":21}"""), encoded)
        assertTrue(encoded.contains("""{"kind":"LOOSE","seq":2}"""), encoded)
        // Edited since GO (show-cue-editing plan §3.5) is sent only while true.
        assertTrue(encoded.contains(""""edited":true"""), encoded)
        assertEquals(1, Regex(""""edited"""").findAll(encoded).count(), encoded)
        assertEquals(out, assertIs<CueHoldsStateOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }

    @Test
    fun `broadcast domain — list-changed objects emit the bare discriminator`() {
        val encoded = json.encodeToString<OutMessage>(LookListChangedOutMessage)
        assertEquals("""{"type":"lookListChanged"}""", encoded)
    }

    // ─── Machine domain (out-only) ──────────────────────────────────────────

    /**
     * All four are payload-free on purpose: these sockets are open to operators while
     * `/api/rest/users` is admin-only, so anything in the body would leak what that gate
     * withholds. An assertion on the *exact* encoding is therefore the point here, not just the
     * discriminator — a field added later fails this rather than shipping quietly.
     */
    @Test
    fun `machine domain — change objects emit the bare discriminator and nothing else`() {
        assertEquals(
            """{"type":"userListChanged"}""",
            json.encodeToString<OutMessage>(UserListChangedOutMessage),
        )
        assertEquals(
            """{"type":"ownAccountChanged"}""",
            json.encodeToString<OutMessage>(OwnAccountChangedOutMessage),
        )
        assertEquals(
            """{"type":"installChanged"}""",
            json.encodeToString<OutMessage>(InstallChangedOutMessage),
        )
        assertEquals(
            """{"type":"fixtureNotes.changed"}""",
            json.encodeToString<OutMessage>(FixtureNotesChangedOutMessage),
        )
    }

    @Test
    fun `machine domain — leaves decode back under MachineOutMessage`() {
        // Catches the mistake this file exists for: a leaf parented directly on `OutMessage`
        // instead of the domain's sealed subclass still serialises, but breaks the collector's
        // ability to treat the family as one thing.
        val decoded = json.decodeFromString<OutMessage>("""{"type":"userListChanged"}""")
        assertIs<MachineOutMessage>(decoded)
        assertIs<UserListChangedOutMessage>(decoded)
    }

    // ─── CloudSync domain (out-only) ────────────────────────────────────────

    @Test
    fun `cloudSync domain — CloudSyncDoneOutMessage round-trips with discriminator`() {
        val out = CloudSyncDoneOutMessage(
            projectId = 1,
            outcome = "ok",
            headSha = "abc123",
            pushed = 3,
            pulled = 0,
            replaced = 0,
            message = "synced",
        )
        val encoded = json.encodeToString<OutMessage>(out)
        assertTrue(encoded.contains(""""type":"cloudSyncDone""""))
        assertEquals(out, assertIs<CloudSyncDoneOutMessage>(json.decodeFromString<OutMessage>(encoded)))
    }
}
