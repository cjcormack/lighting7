package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LayerSourceKind
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.testsupport.WindowedSlider
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Engine-level tests for the PROGRAMMER layer's half-(b) behaviours: the blind gate
 * (enter/exit republish, state preservation, writes-while-blind), fades on clear/set
 * (uncovered keys ramp; effect-covered keys settle next tick and snap), and provenance
 * winner transitions across layer events.
 */
class ProgrammerLayerTest {

    private val universe = Universe(0, 0)

    private data class Rig(
        val controller: MockDmxController,
        val fixtures: Fixtures,
        val engine: FxEngine,
        val programmerStore: ProgrammerStore,
    )

    private fun newRig(firstChannel: Int = 1): Rig {
        val controller = MockDmxController(universe)
        val fixtures = Fixtures()
        fixtures.register {
            addController(controller)
            addFixture(HexFixture(universe, "hex-a", "Hex A", firstChannel))
        }
        val programmerStore = ProgrammerStore()
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = SpeedMasterBank(),
            programmerStore = programmerStore,
            layerResolver = LayerResolver(CueAssignmentResolver(), programmerStore),
        )
        return Rig(controller, fixtures, engine, programmerStore)
    }

    private fun Rig.hex(): HexFixture = fixtures.fixture("hex-a")

    private fun dimmerAssignment(
        cueId: Int,
        value: UByte,
        layerWinner: CookWinner? = null,
    ) = CueAssignmentResolver.Assignment(
        cueId = cueId,
        priority = 1,
        fadeWeight = 1.0,
        targetKey = "hex-a",
        targetIsGroup = false,
        attribute = "dimmer",
        category = AttributeCategory.DIMMER,
        value = CueAssignmentResolver.AttributeValue.Slider(value),
        layerWinner = layerWinner,
    )

    private val warmWashUuid: UUID = UUID.nameUUIDFromBytes("warm-wash".toByteArray())

    private fun warmLayer(layerId: Int, sortOrder: Int) = ProgrammerLayer(
        layerId = layerId,
        source = LayerSource.look(7, warmWashUuid, "Warm Wash"),
        sortOrder = sortOrder,
    )

    private fun tick(n: Long) = MasterClock.ClockTick(
        tickNumber = n, beatNumber = 0, tickInBeat = n.toInt(), phase = 0.0,
        timestampMs = 1_000_000L + n * 20L,
    )

    // ─── Blind ───────────────────────────────────────────────────────────────

    @Test
    fun `blind enter reveals the cue value and exit restores the programmer value`() {
        val rig = newRig()
        rig.engine.cueLayer.setAssignments(10, listOf(dimmerAssignment(10, 100u)))
        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(180u),
        )
        assertEquals(180u.toUByte(), rig.controller.currentValues[1], "programmer over cue")

        rig.engine.programmer.setBlind(true)
        assertEquals(100u.toUByte(), rig.controller.currentValues[1], "blind reveals the cue value")

        // The stored state is untouched — entry present, touched preserved.
        val slot = rig.programmerStore.get("hex-a", "dimmer")!!
        assertEquals(ProgrammerOwner.WEB, slot.owner)
        assertTrue(slot.touched, "blind must not clear the touched flag")

        rig.engine.programmer.setBlind(false)
        assertEquals(180u.toUByte(), rig.controller.currentValues[1], "exit restores the staged value")
    }

    @Test
    fun `writes while blind stage silently and land on exit`() {
        val rig = newRig()
        rig.engine.cueLayer.setAssignments(10, listOf(dimmerAssignment(10, 100u)))
        rig.engine.programmer.setBlind(true)

        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(222u),
        )
        assertEquals(
            100u.toUByte(), rig.controller.currentValues[1],
            "a write while blind must not reach the stage",
        )

        rig.engine.programmer.setBlind(false)
        assertEquals(222u.toUByte(), rig.controller.currentValues[1], "staged value lands on exit")
    }

    @Test
    fun `blind gates effect suppression too`() {
        val rig = newRig()
        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(180u),
        )
        val effect = FxInstance(
            effect = WindowedSlider(60u),
            target = SliderTarget("hex-a", "dimmer"),
            timing = FxTiming(cycle = CycleLength.ONE_BEAT),
            blendMode = BlendMode.OVERRIDE,
        )
        rig.engine.addFx(effect)

        rig.engine.processBeatTick(tick(0))
        assertEquals(180u.toUByte(), rig.controller.currentValues[1], "effect suppressed under programmer")

        rig.engine.programmer.setBlind(true)
        rig.engine.processBeatTick(tick(1))
        assertEquals(60u.toUByte(), rig.controller.currentValues[1], "blind releases the suppression")

        rig.engine.programmer.setBlind(false)
        rig.engine.processBeatTick(tick(2))
        assertEquals(180u.toUByte(), rig.controller.currentValues[1], "suppression resumes on exit")
    }

    // ─── Fades ───────────────────────────────────────────────────────────────

    @Test
    fun `clearing an uncovered key with fadeMs requests a ramp back to the cue value`() {
        val rig = newRig()
        rig.engine.cueLayer.setAssignments(10, listOf(dimmerAssignment(10, 100u)))
        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(180u),
        )

        rig.engine.programmer.clearAttribute(ProgrammerOwner.WEB, rig.hex(), "dimmer", fadeMs = 1000)

        val last = rig.controller.changesTo(1).last()
        assertEquals(100u.toUByte(), last.newValue, "release target is the cue value")
        assertEquals(1000L, last.fadeMs, "the release rides the DmxController ramp")
    }

    @Test
    fun `setting a value with fadeMs requests a fade-to-value`() {
        val rig = newRig()
        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(200u), fadeMs = 500,
        )
        val last = rig.controller.changesTo(1).last()
        assertEquals(200u.toUByte(), last.newValue)
        assertEquals(500L, last.fadeMs)
    }

    @Test
    fun `clearing an effect-covered key snaps on the next tick instead of fading`() {
        val rig = newRig()
        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(180u),
        )
        val effect = FxInstance(
            effect = WindowedSlider(60u),
            target = SliderTarget("hex-a", "dimmer"),
            timing = FxTiming(cycle = CycleLength.ONE_BEAT),
            blendMode = BlendMode.OVERRIDE,
        )
        rig.engine.addFx(effect)
        rig.engine.processBeatTick(tick(0))
        assertEquals(180u.toUByte(), rig.controller.currentValues[1])

        // The publish skips effect-covered keys entirely — no faded write appears.
        val changesBefore = rig.controller.changesTo(1).size
        rig.engine.programmer.clearAttribute(ProgrammerOwner.WEB, rig.hex(), "dimmer", fadeMs = 1000)
        assertEquals(changesBefore, rig.controller.changesTo(1).size, "covered key publish is skipped")

        // The next tick settles the channel: the effect resumes painting (snap).
        rig.engine.processBeatTick(tick(1))
        assertEquals(60u.toUByte(), rig.controller.currentValues[1], "effect resumes on the next tick")
        assertEquals(0L, rig.controller.changesTo(1).last().fadeMs, "tick writes snap")
    }

    // ─── Provenance ──────────────────────────────────────────────────────────

    @Test
    fun `provenance follows the winner across programmer, effect, and cue transitions`() {
        val rig = newRig()

        fun sourceOf(attribute: String = "dimmer"): ProvenanceSource? =
            rig.engine.provenance.compute()
                .firstOrNull { it.targetKey == "hex-a" && it.attribute == attribute }?.source

        assertNull(sourceOf(), "nothing contributes — baseline is omitted")

        rig.engine.cueLayer.setAssignments(10, listOf(dimmerAssignment(10, 100u)))
        assertEquals(ProvenanceSource.CUE, sourceOf())
        assertEquals(
            10,
            rig.engine.provenance.compute().first { it.attribute == "dimmer" }.cueId,
            "the winning cue is named",
        )

        val fxId = rig.engine.addFx(
            FxInstance(
                effect = WindowedSlider(60u),
                target = SliderTarget("hex-a", "dimmer"),
                timing = FxTiming(cycle = CycleLength.ONE_BEAT),
                blendMode = BlendMode.OVERRIDE,
            )
        )
        assertEquals(ProvenanceSource.FX, sourceOf())
        assertEquals(
            fxId,
            rig.engine.provenance.compute().first { it.attribute == "dimmer" }.fxId,
        )

        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(180u),
        )
        assertEquals(
            ProvenanceSource.PROGRAMMER, sourceOf(),
            "a programmer entry suppresses the effect and owns the value",
        )

        rig.engine.programmer.setBlind(true)
        assertEquals(ProvenanceSource.FX, sourceOf(), "blind hands the win back")
        rig.engine.programmer.setBlind(false)

        rig.engine.removeFx(fxId)
        rig.engine.programmer.clearAttribute(ProgrammerOwner.WEB, rig.hex(), "dimmer")
        assertEquals(ProvenanceSource.CUE, sourceOf(), "back to the cue after both release")

        rig.engine.cueLayer.removeAssignments(10)
        assertNull(sourceOf(), "everything released — baseline again")
    }

    @Test
    fun `a stomped layer's effect loses provenance to the cue it is stomped by`() {
        // What is painting and what provenance reports come off one helper for exactly this case.
        // Left apart, a stomped effect would still be named the winner, and the operator asking
        // "why is this fixture this colour?" would be pointed at an effect nobody can see.
        val rig = newRig()
        val fxId = rig.engine.addFx(
            FxInstance(
                effect = WindowedSlider(60u),
                target = SliderTarget("hex-a", "dimmer"),
                timing = FxTiming(cycle = CycleLength.ONE_BEAT),
                blendMode = BlendMode.OVERRIDE,
            ).also { it.cueId = 10; it.cueLayerId = 4 }
        )

        rig.engine.cueLayer.setAssignments(10, listOf(dimmerAssignment(10, 100u)))
        assertEquals(
            ProvenanceSource.FX,
            rig.engine.provenance.compute().first { it.attribute == "dimmer" }.source,
            "unstomped, the effect sits above the cue's value and owns it",
        )

        rig.engine.cueLayer.setAssignments(
            10, listOf(dimmerAssignment(10, 100u)),
            stompSuppression = mapOf(4 to mapOf("hex-a" to setOf("dimmer"))),
        )
        val stomped = rig.engine.provenance.compute().first { it.attribute == "dimmer" }
        assertEquals(ProvenanceSource.CUE, stomped.source)
        assertNull(stomped.fxId, "and it does not name the effect it stopped reporting")

        // Still running, so clearing the stomp hands provenance straight back.
        rig.engine.cueLayer.setAssignments(10, listOf(dimmerAssignment(10, 100u)))
        assertEquals(
            fxId,
            rig.engine.provenance.compute().first { it.attribute == "dimmer" }.fxId,
        )
    }

    @Test
    fun `a programmer-band effect wins provenance over the programmer value it rides`() {
        val rig = newRig()
        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(180u),
        )
        rig.engine.addFx(
            FxInstance(
                effect = WindowedSlider(30u),
                target = SliderTarget("hex-a", "dimmer"),
                timing = FxTiming(cycle = CycleLength.ONE_BEAT),
                blendMode = BlendMode.ADDITIVE,
            ).also { it.priority = FxEngine.PROGRAMMER_FX_PRIORITY_BASE }
        )
        val entry = rig.engine.provenance.compute().first { it.attribute == "dimmer" }
        assertEquals(ProvenanceSource.FX, entry.source, "band effects modulate on top")
    }

    @Test
    fun `a CUE provenance entry names the stack of the cue's highest hold`() {
        // `FU-PROG-PROVENANCE-STACKID`: the cue layer is keyed by cue alone, so this used to be
        // permanently null while EFFECT sources carried it — the asymmetry Update's Mode B
        // checklist needs closed in order to group overridden cues by stack. Since a cue can be live
        // in several places (cue model plan D3) the stack is the hold registry's answer, which
        // `CueHolds` installs as `holdStackOf`; this engine-only rig stands one in.
        val rig = newRig()
        val holds = mutableMapOf(10 to 7)
        rig.engine.cueLayer.holdStackOf = { holds[it] }
        rig.engine.cueLayer.setAssignments(10, listOf(dimmerAssignment(10, 100u)))

        val entry = rig.engine.provenance.compute().first { it.attribute == "dimmer" }
        assertEquals(ProvenanceSource.CUE, entry.source)
        assertEquals(10, entry.cueId)
        assertEquals(7, entry.cueStackId)
        assertEquals(7, rig.engine.cueLayer.cueStackIdFor(10))

        holds.remove(10)
        assertNull(rig.engine.cueLayer.cueStackIdFor(10), "the answer follows the holds, not the publish")
    }

    @Test
    fun `a CUE provenance entry names the Look layer that won, when a layer did`() {
        // The operator-facing payoff of the cook step knowing its winner: "why is this fixture this
        // colour?" can answer *Warm Wash* rather than *cue 10*. Carried as extra fields on a CUE
        // entry rather than a new ProvenanceSource, so a client that ignores them is unaffected.
        val rig = newRig()
        rig.engine.cueLayer.setAssignments(
            10,
            listOf(dimmerAssignment(10, 100u, CookWinner(index = 1, layerId = 42, source = LayerSource.look(7, warmWashUuid, "Warm Wash")))),
        )

        val entry = rig.engine.provenance.compute().first { it.attribute == "dimmer" }
        assertEquals(ProvenanceSource.CUE, entry.source, "the source is still the cue")
        assertEquals(42, entry.layerId)
        assertEquals(7, entry.layerSource?.id)
        assertEquals("Warm Wash", entry.layerSource?.name)
        assertEquals(LayerSourceKind.LOOK, entry.layerSource?.kind)
    }

    @Test
    fun `a PROGRAMMER provenance entry names the Look layer that won`() {
        // The programmer half of the entry above, and it was missing until session 4: the branch
        // built a bare PROGRAMMER entry, so a cell lit by a busking pad answered "the programmer"
        // and the layer-aware hover the redesign exists for never appeared. Found on a desk, not by
        // a test — which is why this one exists. The rank is decoded from the reserved seq band, so
        // this also pins that ProgrammerStore.layerWinnerRankByKey and putLayerSlots agree.
        val rig = newRig()
        rig.programmerStore.mutateLayers { listOf(warmLayer(layerId = 9, sortOrder = 0)) to Unit }
        rig.programmerStore.putLayerSlots(
            listOf(ProgrammerStore.LayerSlotWrite("hex-a", "dimmer", CueAssignmentResolver.AttributeValue.Slider(200u), layerIndex = 0, pressSeq = 0L)),
        )

        val entry = rig.engine.provenance.compute().first { it.attribute == "dimmer" }
        assertEquals(ProvenanceSource.PROGRAMMER, entry.source, "the source is still the programmer")
        assertEquals(9, entry.layerId)
        assertEquals(7, entry.layerSource?.id)
        assertEquals("Warm Wash", entry.layerSource?.name)
    }

    @Test
    fun `a layer that contributes nothing does not shift the name of the one that won`() {
        val rig = newRig()
        val off = warmLayer(layerId = 8, sortOrder = 0).copy(enabled = false, source = LayerSource.look(6, UUID.randomUUID(), "Off"))
        rig.programmerStore.mutateLayers { listOf(off, warmLayer(layerId = 9, sortOrder = 1)) to Unit }
        rig.programmerStore.putLayerSlots(
            listOf(ProgrammerStore.LayerSlotWrite("hex-a", "dimmer", CueAssignmentResolver.AttributeValue.Slider(200u), layerIndex = 0, pressSeq = 0L)),
        )

        assertEquals("Warm Wash", rig.engine.provenance.compute().first { it.attribute == "dimmer" }.layerSource?.name)
    }

    @Test
    fun `a local busk over a layer reports no layer, because the layer did not win`() {
        // The restriction that makes the entry above trustworthy. A layer slot sits at the tail of
        // its stack, so an operator's own write outranks it — and naming the Look there would tell
        // them their value came from a Look when it came from their hand.
        val rig = newRig()
        rig.programmerStore.mutateLayers { listOf(warmLayer(layerId = 9, sortOrder = 0)) to Unit }
        rig.programmerStore.putLayerSlots(
            listOf(ProgrammerStore.LayerSlotWrite("hex-a", "dimmer", CueAssignmentResolver.AttributeValue.Slider(200u), layerIndex = 0, pressSeq = 0L)),
        )
        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(10u),
        )

        val entry = rig.engine.provenance.compute().first { it.attribute == "dimmer" }
        assertEquals(ProvenanceSource.PROGRAMMER, entry.source)
        assertNull(entry.layerId, "the operator's own write won, so no layer is named")
        assertNull(entry.layerSource)
    }

    @Test
    fun `a cue's local row reports no layer at all`() {
        // Absence, not a null-valued entry: a local row is not attributable to a layer, and the
        // desk must not render an empty layer chip for one.
        val rig = newRig()
        rig.engine.cueLayer.setAssignments(10, listOf(dimmerAssignment(10, 100u)))

        val entry = rig.engine.provenance.compute().first { it.attribute == "dimmer" }
        assertEquals(ProvenanceSource.CUE, entry.source)
        assertNull(entry.layerId)
        assertNull(entry.layerSource)
    }

    @Test
    fun `underlyingSources names the cue beneath an active programmer entry`() {
        // This is exactly what computeProvenance deliberately does *not* report: with the
        // programmer on top, provenance says PROGRAMMER (correctly), so Mode B needs the
        // programmer-independent Layer 4 winner map instead.
        val rig = newRig()
        rig.engine.cueLayer.holdStackOf = { if (it == 10) 7 else null }
        rig.engine.cueLayer.setAssignments(10, listOf(dimmerAssignment(10, 100u)))
        rig.engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, rig.hex(), "dimmer", CueAssignmentResolver.AttributeValue.Slider(180u),
        )

        assertEquals(
            ProvenanceSource.PROGRAMMER,
            rig.engine.provenance.compute().first { it.attribute == "dimmer" }.source,
        )

        val key = CueAssignmentResolver.Key.fixture("hex-a", "dimmer")
        val source = rig.engine.provenance.underlyingSources(listOf(key)).single()
        assertEquals(10, source.cueId, "the cue underneath, not the programmer on top")
        assertEquals(7, source.cueStackId)
        assertNull(source.viaFxId)
    }

    @Test
    fun `underlyingSources falls back to a cue-owned effect, and ignores band effects`() {
        val rig = newRig()
        val key = CueAssignmentResolver.Key.fixture("hex-a", "dimmer")

        val cueEffect = FxInstance(
            effect = WindowedSlider(60u),
            target = SliderTarget("hex-a", "dimmer"),
            timing = FxTiming(cycle = CycleLength.ONE_BEAT),
            blendMode = BlendMode.OVERRIDE,
        ).also { it.cueId = 42; it.cueStackId = 5 }
        val cueFxId = rig.engine.addFx(cueEffect)

        val viaFx = rig.engine.provenance.underlyingSources(listOf(key)).single()
        assertEquals(42, viaFx.cueId, "a cue driving the property through an FX still counts")
        assertEquals(5, viaFx.cueStackId)
        assertEquals(cueFxId, viaFx.viaFxId)

        rig.engine.removeFx(cueFxId)
        rig.engine.addFx(
            FxInstance(
                effect = WindowedSlider(30u),
                target = SliderTarget("hex-a", "dimmer"),
                timing = FxTiming(cycle = CycleLength.ONE_BEAT),
                blendMode = BlendMode.OVERRIDE,
            ).also { it.priority = FxEngine.PROGRAMMER_FX_PRIORITY_BASE },
        )
        val bandOnly = rig.engine.provenance.underlyingSources(listOf(key)).single()
        assertNull(
            bandOnly.cueId,
            "a programmer-band effect is part of the busk being written back, not something under it",
        )
    }

    @Test
    fun `a band effect does not hide the cue effect underneath it`() {
        // Band effects outrank every cue-derived priority, so a "highest priority per key" scan
        // that included them would only ever surface the band one — and filtering it out
        // afterwards would report the key as unattributed even though a cue is driving it.
        val rig = newRig()
        val key = CueAssignmentResolver.Key.fixture("hex-a", "dimmer")

        val cueFxId = rig.engine.addFx(
            FxInstance(
                effect = WindowedSlider(60u),
                target = SliderTarget("hex-a", "dimmer"),
                timing = FxTiming(cycle = CycleLength.ONE_BEAT),
                blendMode = BlendMode.OVERRIDE,
            ).also { it.cueId = 42; it.cueStackId = 5 },
        )
        rig.engine.addFx(
            FxInstance(
                effect = WindowedSlider(30u),
                target = SliderTarget("hex-a", "dimmer"),
                timing = FxTiming(cycle = CycleLength.ONE_BEAT),
                blendMode = BlendMode.ADDITIVE,
            ).also { it.priority = FxEngine.PROGRAMMER_FX_PRIORITY_BASE },
        )

        val source = rig.engine.provenance.underlyingSources(listOf(key)).single()
        assertEquals(42, source.cueId, "the cue's own effect is still what's underneath")
        assertEquals(5, source.cueStackId)
        assertEquals(cueFxId, source.viaFxId)
    }
}
