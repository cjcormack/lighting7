package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.fx.TransitionPlan.Change
import uk.me.cormack.lighting7.fx.TransitionPlan.Slot
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.SettingsAt
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.TransitionKind.BEAM
import uk.me.cormack.lighting7.models.TransitionKind.COLOUR
import uk.me.cormack.lighting7.models.TransitionKind.DOWN
import uk.me.cormack.lighting7.models.TransitionKind.FX_IN
import uk.me.cormack.lighting7.models.TransitionKind.FX_OUT
import uk.me.cormack.lighting7.models.TransitionKind.POSITION
import uk.me.cormack.lighting7.models.TransitionKind.UP
import uk.me.cormack.lighting7.models.TransitionLaneDto
import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which lane times what, and how long a GO with lanes runs ([TransitionPlan]). The cue's own fade is 3 s. */
class TransitionPlanTest {

    /** Two groups with a head in both, and a bar with cells. */
    private val rig = object : TransitionPlan.Rig {
        override val fixtures: List<String> = listOf("a", "b", "c", "d", "e", "bar")

        override fun membersOf(group: String): Set<String> = when (group) {
            "front" -> setOf("a", "b")
            "side" -> setOf("b", "bar")
            "backwards" -> setOf("d", "c", "b")
            else -> emptySet()
        }

        override fun elementsOf(fixture: String): List<String> = if (fixture == "bar") (0..2).map { "bar.cell-$it" } else emptyList()

        override fun parentOf(key: String): String? = key.substringBefore('.').takeIf { it != key }
    }

    private fun row(cueId: Int, target: String, attribute: String, category: AttributeCategory, value: AttributeValue, isLevel: Boolean = false) =
        Assignment(
            cueId = cueId, priority = cueId, fadeWeight = 1.0, targetKey = target, targetIsGroup = false,
            attribute = attribute, category = category, value = value, colourIsIntensity = isLevel,
        )

    private fun dimmer(cueId: Int, target: String, level: Int) =
        row(cueId, target, "dimmer", AttributeCategory.DIMMER, AttributeValue.Slider(level.toUByte()))

    private fun colour(cueId: Int, target: String, colour: Color, isLevel: Boolean = false) =
        row(cueId, target, "rgbColour", AttributeCategory.COLOUR, AttributeValue.Colour(ExtendedColour(colour)), isLevel)

    private fun position(cueId: Int, target: String, pan: Int) =
        row(cueId, target, "position", AttributeCategory.PAN, AttributeValue.Position(pan.toUByte(), 0u))

    private fun gobo(cueId: Int, target: String, level: Int) =
        row(cueId, target, "gobo", AttributeCategory.GOBO, AttributeValue.Setting(level.toUByte()))

    private fun group(key: String) = CueTargetDto("group", key)

    private fun fixture(key: String) = CueTargetDto("fixture", key)

    private fun planOf(lanes: List<TransitionLaneDto>, change: Change, fadeMs: Long = 3_000): TransitionPlan? =
        TransitionPlan.compile(lanes, fadeMs, EasingCurve.LINEAR, change, rig)

    private fun plan(vararg lanes: TransitionLaneDto, change: Change, fadeMs: Long = 3_000): TransitionPlan =
        assertNotNull(planOf(lanes.toList(), change, fadeMs))

    /** Every head rises, turns red to blue, moves and changes gobo. */
    private fun everything(vararg heads: String) = Change(
        outgoing = heads.flatMap { listOf(dimmer(1, it, 10), colour(1, it, Color.RED), position(1, it, 0), gobo(1, it, 0)) },
        incoming = heads.flatMap { listOf(dimmer(2, it, 200), colour(2, it, Color.BLUE), position(2, it, 200), gobo(2, it, 40)) },
    )

    // ─── Which lane (P1, D2) ─────────────────────────────────────────────────────────────────

    @Test
    fun `no lane, a blank one or one with an order alone makes no plan`() {
        assertNull(planOf(emptyList(), everything("a")))
        assertNull(planOf(listOf(TransitionLaneDto(UP)), everything("a")))
        assertNull(planOf(listOf(TransitionLaneDto(UP, order = "REVERSE")), everything("a")), "an order with nothing between heads")
    }

    @Test
    fun `each field comes from the closest lane that sets it`() {
        val plan = plan(
            TransitionLaneDto(COLOUR, startMs = 1_000, timeMs = 5_000, curve = EasingCurve.SINE_IN, settingsAt = SettingsAt.END),
            TransitionLaneDto(COLOUR, group("front"), timeMs = 2_000, settingsAt = SettingsAt.START),
            TransitionLaneDto(COLOUR, fixture("a"), curve = EasingCurve.QUAD_OUT),
            change = everything("a", "b", "c"),
        )
        assertEquals(Slot(1_000, 2_000, EasingCurve.QUAD_OUT, SettingsAt.START), plan.slotOf("a", AttributeFamily.COLOUR))
        assertEquals(Slot(1_000, 2_000, EasingCurve.SINE_IN, SettingsAt.START), plan.slotOf("b", AttributeFamily.COLOUR))
        assertEquals(Slot(1_000, 5_000, EasingCurve.SINE_IN, SettingsAt.END), plan.slotOf("c", AttributeFamily.COLOUR))
        assertEquals(Slot(0, 3_000, EasingCurve.LINEAR), plan.slotOf("a", AttributeFamily.POSITION), "the cue's")
    }

    @Test
    fun `of two groups' lanes the later has a head in both, field by field`() {
        val front = TransitionLaneDto(POSITION, group("front"), startMs = 100, timeMs = 1_000)
        val side = TransitionLaneDto(POSITION, group("side"), timeMs = 2_000)
        val both = everything("a", "b", "bar")
        val plan = plan(front, side, change = both)
        assertEquals(Slot(100, 1_000, EasingCurve.LINEAR), plan.slotOf("a", AttributeFamily.POSITION))
        assertEquals(Slot(100, 2_000, EasingCurve.LINEAR), plan.slotOf("b", AttributeFamily.POSITION))
        assertEquals(Slot(0, 2_000, EasingCurve.LINEAR), plan.slotOf("bar", AttributeFamily.POSITION))
        assertEquals(1_000, plan(side, front, change = both).slotOf("b", AttributeFamily.POSITION).timeMs)
    }

    @Test
    fun `a cell takes its own lane, then its fixture's, then its fixture's group's`() {
        val plan = plan(
            TransitionLaneDto(COLOUR, group("side"), startMs = 300, timeMs = 300),
            TransitionLaneDto(COLOUR, fixture("bar"), timeMs = 200),
            TransitionLaneDto(COLOUR, fixture("bar.cell-1"), timeMs = 100),
            change = everything("bar.cell-0", "bar.cell-1"),
        )
        assertEquals(Slot(300, 200, EasingCurve.LINEAR), plan.slotOf("bar.cell-0", AttributeFamily.COLOUR))
        assertEquals(Slot(300, 100, EasingCurve.LINEAR), plan.slotOf("bar.cell-1", AttributeFamily.COLOUR))
    }

    @Test
    fun `a key no row had takes its kind's lane`() {
        val plan = plan(TransitionLaneDto(BEAM, timeMs = 700), TransitionLaneDto(UP, timeMs = 900), change = everything("a"))
        assertEquals(700, plan.slotOf("new", AttributeFamily.BEAM).timeMs)
        assertEquals(900, plan.slotOf("new", AttributeFamily.INTENSITY).timeMs)
    }

    // ─── Up and Down (P2) ────────────────────────────────────────────────────────────────────

    private val upAndDown = arrayOf(TransitionLaneDto(UP, timeMs = 6_000), TransitionLaneDto(DOWN, timeMs = 2_000), TransitionLaneDto(COLOUR, timeMs = 4_000))

    private fun levelTime(from: Int?, to: Int?): Long = plan(
        *upAndDown,
        change = Change(listOfNotNull(from?.let { dimmer(1, "a", it) }), listOfNotNull(to?.let { dimmer(2, "a", it) })),
    ).slotOf("a", AttributeFamily.INTENSITY).timeMs

    @Test
    fun `a head goes up or down by its own two levels`() {
        assertEquals(6_000, levelTime(10, 200))
        assertEquals(2_000, levelTime(200, 10))
        assertEquals(6_000, levelTime(200, 200), "held")
        assertEquals(2_000, levelTime(200, null), "a cue that sets none")
        assertEquals(6_000, levelTime(null, 200))
    }

    private fun mixTime(from: Color?, to: Color?): Long = plan(
        *upAndDown,
        change = Change(listOfNotNull(from?.let { colour(1, "a", it, isLevel = true) }), listOfNotNull(to?.let { colour(2, "a", it, isLevel = true) })),
    ).slotOf("a", AttributeFamily.COLOUR).timeMs

    @Test
    fun `a head with no dimmer has its colour for a level when either side is dark`() {
        assertEquals(6_000, mixTime(Color.BLACK, Color.RED))
        assertEquals(6_000, mixTime(null, Color.RED))
        assertEquals(2_000, mixTime(Color.RED, Color.BLACK))
        assertEquals(2_000, mixTime(Color.RED, null))
        assertEquals(4_000, mixTime(Color.RED, Color(0, 0, 40)), "lit in both")
    }

    // ─── The length (P5) ─────────────────────────────────────────────────────────────────────

    @Test
    fun `the length is the last used lane's end`() {
        val change = Change(
            outgoing = listOf(dimmer(1, "a", 200), dimmer(1, "b", 0)),
            incoming = listOf(dimmer(2, "a", 0), dimmer(2, "b", 200)),
        )
        val up = TransitionLaneDto(UP, startMs = 500, timeMs = 6_000)
        val down = TransitionLaneDto(DOWN, timeMs = 2_000)
        assertEquals(6_500, plan(up, down, change = change).lengthMs)
        assertEquals(2_000, plan(down, TransitionLaneDto(UP, timeMs = 500), change = change).lengthMs, "shorter than the cue's own fade")
        assertEquals(3_000, plan(down, change = change).lengthMs, "what no lane covers takes the cue's")
    }

    @Test
    fun `a lane nothing uses adds nothing`() {
        val change = Change(
            outgoing = listOf(dimmer(1, "a", 0), colour(1, "a", Color.RED), position(1, "a", 9)),
            incoming = listOf(dimmer(2, "a", 200), colour(2, "a", Color.RED), gobo(2, "a", 40)),
        )
        val long = 60_000L
        val lanes = arrayOf(
            TransitionLaneDto(UP, timeMs = 1_000), TransitionLaneDto(DOWN, timeMs = long), TransitionLaneDto(COLOUR, timeMs = long),
            TransitionLaneDto(BEAM, timeMs = long), TransitionLaneDto(POSITION, timeMs = long),
            TransitionLaneDto(UP, fixture("b"), timeMs = long),
        )
        assertEquals(1_000, plan(*lanes, change = change).lengthMs, "held colour, and a gobo and a position only one side sets")

        val beneath = listOf(position(3, "a", 100))
        assertEquals(long, plan(*lanes, change = Change(change.outgoing, change.incoming, beside = beneath)).lengthMs, "over another stack's position")
    }

    @Test
    fun `an unused lane is at its end once the GO is over`() {
        val plan = plan(TransitionLaneDto(UP, timeMs = 1_000), TransitionLaneDto(BEAM, startMs = 5_000, settingsAt = SettingsAt.END), change = Change(emptyList(), listOf(dimmer(2, "a", 200), gobo(2, "a", 40))))
        val beam = plan.lanesOf("a", AttributeFamily.BEAM).own
        assertEquals(1_000, plan.lengthMs)
        assertEquals(0.0, plan.at(999).progress(beam))
        assertEquals(1.0 to true, plan.at(1_000).run { progress(beam) to changed(beam) })
    }

    @Test
    fun `effects that come or go take the cue's own fade`() {
        val up = TransitionLaneDto(UP, timeMs = 1_000)
        val change = Change(emptyList(), listOf(dimmer(2, "a", 200)), arrivingFx = listOf(FxTargetRef.fixture("a")))
        assertEquals(3_000, plan(up, change = change).lengthMs)
    }

    @Test
    fun `an effects lane counts where an effect comes or goes by it`() {
        val late = TransitionLaneDto(FX_IN, group("front"), startMs = 4_000)
        val early = TransitionLaneDto(FX_OUT, timeMs = 500)
        fun length(vararg lanes: TransitionLaneDto, arriving: String? = null, leaving: String? = null) = plan(
            *lanes, fadeMs = 1_000,
            change = Change(emptyList(), emptyList(), arrivingFx = listOfNotNull(arriving).map(FxTargetRef::group), leavingFx = listOfNotNull(leaving).map(FxTargetRef::group)),
        ).lengthMs
        assertEquals(5_000, length(late, early, arriving = "front", leaving = "front"))
        assertEquals(1_000, length(late, early, arriving = "side", leaving = "front"), "on a group with no lane")
        assertEquals(500, length(late, early, leaving = "front"))
        assertEquals(1_000, length(late, early), "nothing moves")
    }

    // ─── An effect's lane (D10) ──────────────────────────────────────────────────────────────

    private fun fxTimes(vararg lanes: TransitionLaneDto) = TransitionPlan.FxTimes(lanes.toList(), 3_000, EasingCurve.LINEAR, rig)

    private fun selection(vararg items: TargetRef) = FxTargetRef.SelectionRef(FxTargetsRef.Selection(items.toList()))

    @Test
    fun `an effect goes by its own target's lane, field by field, then the kind's, then the cue`() {
        val times = fxTimes(
            TransitionLaneDto(FX_IN, startMs = 1_000, curve = EasingCurve.SINE_IN),
            TransitionLaneDto(FX_IN, group("front"), timeMs = 500),
            TransitionLaneDto(FX_IN, fixture("bar"), startMs = 0),
        )
        assertEquals(Slot(1_000, 500, EasingCurve.SINE_IN), times.arriving(FxTargetRef.group("front")))
        assertEquals(Slot(1_000, 500, EasingCurve.SINE_IN), times.arriving(FxTargetRef.fixture("a")), "a member's")
        assertEquals(Slot(0, 3_000, EasingCurve.SINE_IN), times.arriving(FxTargetRef.fixture("bar.cell-1")), "a cell's fixture's")
        assertEquals(Slot(1_000, 3_000, EasingCurve.SINE_IN), times.arriving(FxTargetRef.group("side")))
        assertEquals(Slot(0, 3_000, EasingCurve.LINEAR), times.leaving(FxTargetRef.group("front")), "no lane out")
    }

    @Test
    fun `an effect on a selection goes by the first of its targets with a lane`() {
        val times = fxTimes(
            TransitionLaneDto(FX_OUT, timeMs = 100), TransitionLaneDto(FX_OUT, group("side"), timeMs = 200), TransitionLaneDto(FX_OUT, fixture("a"), timeMs = 300),
        )
        val (c, side, a) = Triple(TargetRef.Fixture("c"), TargetRef.Group("side"), TargetRef.Fixture("a"))
        assertEquals(200, times.leaving(selection(c, side, a)).timeMs)
        assertEquals(300, times.leaving(selection(a, side)).timeMs)
        assertEquals(100, times.leaving(selection(c)).timeMs, "the kind's")
    }

    @Test
    fun `a released stack's effect goes on Down where no lane out says`() {
        val down = TransitionLaneDto(DOWN, startMs = 1_000, timeMs = 2_000)
        assertEquals(Slot(1_000, 2_000, EasingCurve.LINEAR), fxTimes(down).released(FxTargetRef.fixture("a")))
        assertEquals(Slot(1_000, 700, EasingCurve.LINEAR), fxTimes(down, TransitionLaneDto(FX_OUT, timeMs = 700)).released(FxTargetRef.fixture("a")))
        assertEquals(3_000, fxTimes(down).leaving(FxTargetRef.fixture("a")).timeMs)
        val front = fxTimes(down, TransitionLaneDto(DOWN, group("front"), timeMs = 6_000))
        assertEquals(Slot(1_000, 6_000, EasingCurve.LINEAR), front.released(FxTargetRef.group("front")), "its own target's Down")
        assertEquals(6_000, front.released(FxTargetRef.fixture("a")).timeMs, "a member's, as its lights go")
        assertEquals(2_000, front.released(FxTargetRef.group("side")).timeMs)
    }

    @Test
    fun `a snap cue takes its lanes' time where they cover it and snaps the rest`() {
        val plan = plan(TransitionLaneDto(COLOUR, startMs = 1_000, timeMs = 2_000), change = everything("a"), fadeMs = 0)
        assertEquals(Slot(0, 0, EasingCurve.LINEAR), plan.slotOf("a", AttributeFamily.INTENSITY))
        assertEquals(1.0, plan.at(0).progress(plan.lanesOf("a", AttributeFamily.INTENSITY).own))
        assertEquals(3_000, plan.lengthMs)
    }

    @Test
    fun `a value both sides hold still moves where the outgoing side is only part way in`() {
        val lanes = arrayOf(TransitionLaneDto(COLOUR, timeMs = 10_000))
        fun length(weight: Double, beneath: Color) = plan(
            *lanes, fadeMs = 2_000,
            change = Change(
                outgoing = listOf(colour(1, "a", Color.RED).copy(fadeWeight = weight), dimmer(1, "a", 10)),
                incoming = listOf(colour(2, "a", Color.RED), dimmer(2, "a", 200)),
                beside = listOf(colour(3, "a", beneath)),
            ),
        ).lengthMs
        assertEquals(10_000, length(0.6, Color.BLUE))
        assertEquals(2_000, length(1.0, Color.BLUE))
        assertEquals(2_000, length(0.6, Color.RED), "nothing else shows through")
    }

    @Test
    fun `a released level part way out counts its lane, whatever the cue coming in holds`() {
        val change = Change(
            outgoing = listOf(dimmer(1, "a", 200)), incoming = listOf(dimmer(2, "a", 200)),
            released = listOf(dimmer(9, "a", 200).copy(fadeWeight = 0.4)),
        )
        assertEquals(10_000, plan(TransitionLaneDto(UP, timeMs = 10_000), change = change).lengthMs)
    }

    @Test
    fun `a cue already up adds nothing to the length of what the GO releases`() {
        val change = Change(emptyList(), listOf(dimmer(2, "a", 200)), released = listOf(dimmer(9, "b", 100)), arrives = false)
        assertEquals(2_000, plan(*upAndDown, change = change).lengthMs)
    }

    // ─── A stack the GO releases (§3) ────────────────────────────────────────────────────────

    @Test
    fun `a released stack goes on the lanes of what replaces it, and on Down where nothing does`() {
        val plan = plan(
            *upAndDown,
            change = Change(
                outgoing = emptyList(),
                incoming = listOf(dimmer(2, "a", 200)),
                released = listOf(dimmer(9, "a", 100), dimmer(9, "b", 100), colour(9, "a", Color.RED)),
            ),
        )
        assertEquals(6_000, plan.releasedSlotOf("a", AttributeFamily.INTENSITY).timeMs)
        assertEquals(2_000, plan.releasedSlotOf("b", AttributeFamily.INTENSITY).timeMs)
        assertEquals(2_000, plan.releasedSlotOf("a", AttributeFamily.COLOUR).timeMs)
        assertEquals(6_000, plan.lengthMs)
    }

    // ─── One slot's clock ────────────────────────────────────────────────────────────────────

    @Test
    fun `a slot waits, runs on its curve and ends exactly at 1`() {
        val slot = Slot(1_000, 2_000, EasingCurve.SINE_IN)
        assertEquals(0.0, slot.progress(999))
        assertEquals(EasingCurve.SINE_IN.apply(0.5), slot.progress(2_000))
        assertEquals(1.0, slot.progress(3_000))
        assertEquals(listOf(0.0, 1.0), listOf(499L, 500L).map(Slot(500, 0, EasingCurve.LINEAR)::progress))
    }

    @Test
    fun `settings change at a slot's start or end whatever its curve`() {
        fun changes(at: SettingsAt) = listOf(999L, 1_000, 2_999, 3_000).map(Slot(1_000, 2_000, EasingCurve.STEP, at)::changed)
        assertEquals(listOf<Boolean?>(false, true, true, true), changes(SettingsAt.START))
        assertEquals(listOf<Boolean?>(false, false, false, true), changes(SettingsAt.END))
        assertEquals(listOf<Boolean?>(null, null, null, null), changes(SettingsAt.HALF))
    }

    // ─── The reading ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `the reading has the plan's length and slots, says which lane each came from, and reads a cue with none`() {
        val colour = TransitionLaneDto(COLOUR, startMs = 1_000)
        val front = TransitionLaneDto(COLOUR, group("front"), timeMs = 4_500)
        val lanes = listOf(colour, front)
        val reading = TransitionPlan.read(lanes, 3_000, EasingCurve.LINEAR, everything("a", "c"), rig)
        val plan = plan(colour, front, change = everything("a", "c"))
        assertEquals(plan.lengthMs, reading.lengthMs)
        for (changed in reading.changed) assertEquals(plan.slotOf(changed.target, MoveInDarkPlanner.familyOf(changed.to!!)), changed.times.slot)
        val a = reading.changed.single { it.target == "a" && it.kind == COLOUR }.times
        assertEquals(listOf(colour, front, null), listOf(a.start, a.time, a.curve))
        assertEquals(Slot(1_000, 4_500, EasingCurve.LINEAR), reading.times(COLOUR, group("front")).slot)
        assertEquals(Slot(1_000, 3_000, EasingCurve.LINEAR), reading.times(COLOUR).slot)

        val plain = TransitionPlan.read(emptyList(), 3_000, EasingCurve.LINEAR, everything("a"), rig)
        assertEquals(3_000, plain.lengthMs)
        assertEquals(4, plain.changed.size)
    }

    @Test
    fun `stepped settings change when the slot says`() {
        assertEquals(1_000, Slot(1_000, 2_000, EasingCurve.LINEAR, SettingsAt.START).changesMs)
        assertEquals(2_000, Slot(1_000, 2_000, EasingCurve.LINEAR).changesMs)
        assertEquals(3_000, Slot(1_000, 2_000, EasingCurve.STEP).changesMs)
        assertEquals(1_000, Slot(1_000, 0, EasingCurve.LINEAR).changesMs)
        val slow = Slot(1_000, 2_000, EasingCurve.QUAD_IN)
        assertTrue(slow.progress(slow.changesMs) >= 0.5 && slow.progress(slow.changesMs - 1) < 0.5)
    }

    // ─── Each head later by, and the colour path (D6, D7) ────────────────────────────────────

    /** When each of [heads] starts on Up. */
    private fun TransitionPlan.starts(vararg heads: String): List<Long> = heads.map { slotOf(it, AttributeFamily.INTENSITY).startMs }

    private fun rolled(order: String?, seed: Int = 7): List<Long> = assertNotNull(
        TransitionPlan.compile(
            listOf(TransitionLaneDto(UP, startMs = 1_000, perHeadMs = 100, order = order)), 3_000, EasingCurve.LINEAR,
            everything("e", "d", "c", "b", "a"), rig, seed,
        ),
    ).starts("a", "b", "c", "d", "e")

    @Test
    fun `a kind's heads start one after another in patch order, by each order`() {
        val normal = listOf<Long>(1_000, 1_100, 1_200, 1_300, 1_400)
        assertEquals(normal, rolled(null))
        assertEquals(normal, rolled("NORMAL"))
        assertEquals(normal, rolled("POSITIONAL"))
        assertEquals(normal.reversed(), rolled("REVERSE"))
        assertEquals(listOf<Long>(1_200, 1_100, 1_000, 1_100, 1_200), rolled("CENTRE_OUT"))
        assertEquals(listOf<Long>(1_000, 1_100, 1_200, 1_100, 1_000), rolled("CENTRE_IN"))
    }

    @Test
    fun `a random order is each head once, and the same every time for one cue`() {
        val drawn = rolled("RANDOM")
        assertEquals(listOf<Long>(1_000, 1_100, 1_200, 1_300, 1_400), drawn.sorted())
        assertEquals(drawn, rolled("RANDOM"))
        assertNotEquals(1, (1..5).map { rolled("RANDOM", seed = it) }.distinct().size, "each cue draws its own")
    }

    @Test
    fun `a group taking the kind's roll keeps its place in it, and one with its own rolls in its own order`() {
        val kind = TransitionLaneDto(UP, perHeadMs = 100)
        val heads = everything("a", "b", "c", "d", "e")
        val inheriting = plan(kind, TransitionLaneDto(UP, group("backwards"), timeMs = 500), change = heads)
        assertEquals(listOf<Long>(0, 100, 200, 300, 400), inheriting.starts("a", "b", "c", "d", "e"))
        assertEquals(500, inheriting.slotOf("c", AttributeFamily.INTENSITY).timeMs)
        val own = plan(kind, TransitionLaneDto(UP, group("backwards"), perHeadMs = 10), change = heads)
        assertEquals(listOf<Long>(20, 10, 0), own.starts("b", "c", "d"))
        assertEquals(listOf<Long>(0, 100), own.starts("a", "e"), "the rest close up")
    }

    @Test
    fun `a head the GO does not move leaves no gap`() {
        val change = Change(listOf(dimmer(1, "a", 0), dimmer(1, "b", 90), dimmer(1, "c", 0)), listOf(dimmer(2, "a", 90), dimmer(2, "b", 90), dimmer(2, "c", 90)))
        val plan = plan(TransitionLaneDto(UP, perHeadMs = 100), change = change)
        assertEquals(listOf<Long>(0, 100), plan.starts("a", "c"))
        assertEquals(3_100, plan.lengthMs)
    }

    @Test
    fun `a fixture's own roll goes across its cells, and its kind's or group's moves them together`() {
        val cells = arrayOf("bar.cell-0", "bar.cell-1", "bar.cell-2")
        val change = everything("b", *cells)
        val lane = TransitionLaneDto(UP, fixture("bar"), perHeadMs = 100)
        assertEquals(listOf<Long>(0, 100, 200), plan(lane, change = change).starts(*cells))
        assertEquals(listOf<Long>(100, 100, 100), plan(lane.copy(target = null), change = change).starts(*cells))
        assertEquals(listOf<Long>(100, 100, 100), plan(lane.copy(target = group("side")), change = change).starts(*cells))
    }

    @Test
    fun `the last head to start ends the transition, and a snap cue with only a roll takes its time`() {
        val lane = TransitionLaneDto(UP, perHeadMs = 250)
        assertEquals(3_500, plan(lane, change = everything("a", "b", "c")).lengthMs)
        val snap = plan(lane, change = everything("a", "b", "c"), fadeMs = 0)
        assertEquals(500, snap.lengthMs)
        assertTrue(TransitionPlan.takesTime(listOf(lane)))
    }

    @Test
    fun `what a released stack leaves rolls on Down`() {
        val released = listOf("a", "b", "c").map { dimmer(3, it, 200) }
        val plan = plan(TransitionLaneDto(DOWN, perHeadMs = 100), change = Change(emptyList(), emptyList(), released, released))
        val slots = plan.at(0).plan.let { p -> listOf("a", "b", "c").map { p.lanesOf(it, AttributeFamily.INTENSITY).released } }
        assertEquals(3, slots.distinct().size)
        assertEquals(3_200, plan.lengthMs)
    }

    @Test
    fun `the colour path comes from the closest lane that sets one`() {
        val plan = plan(
            TransitionLaneDto(COLOUR, colourPath = ColourPath.SHORT), TransitionLaneDto(COLOUR, fixture("a"), colourPath = ColourPath.LONG),
            change = everything("a", "b"),
        )
        assertEquals(ColourPath.LONG, plan.slotOf("a", AttributeFamily.COLOUR).colourPath)
        assertEquals(ColourPath.SHORT, plan.slotOf("b", AttributeFamily.COLOUR).colourPath)
        assertEquals(ColourPath.STRAIGHT, plan.slotOf("a", AttributeFamily.BEAM).colourPath)
    }

    @Test
    fun `a lane that sets only an order rolls its own heads in it, at the time between heads it inherits`() {
        val kind = TransitionLaneDto(UP, startMs = 1_000, perHeadMs = 100)
        val heads = everything("a", "b", "c", "d", "e")
        val ordered = plan(kind, TransitionLaneDto(UP, group("backwards"), order = "REVERSE"), change = heads)
        assertEquals(listOf<Long>(1_000, 1_100, 1_200), ordered.starts("b", "c", "d"), "d, c, b in the group, reversed")
        assertEquals(listOf<Long>(1_000, 1_100), ordered.starts("a", "e"), "the rest close up")

        val cells = arrayOf("bar.cell-0", "bar.cell-1", "bar.cell-2")
        val across = plan(kind, TransitionLaneDto(UP, fixture("bar"), order = "REVERSE"), change = everything("a", *cells))
        assertEquals(listOf<Long>(1_000, 1_200, 1_100, 1_000), across.starts("a", *cells))
    }

    @Test
    fun `a head Move in dark has in place or lands takes no step and adds no length`() {
        fun moving(cueId: Int, pan: Int) = listOf("a", "b", "c").map { position(cueId, it, pan) }
        fun change(vararg landed: String) = Change(
            moving(1, 0), moving(2, 200), beside = landed.map { position(-1, it, 200) }, landed = landed.mapTo(HashSet()) { it to "position" },
        )
        val lane = TransitionLaneDto(POSITION, perHeadMs = 100)
        fun startsOf(plan: TransitionPlan, vararg heads: String) = heads.map { plan.slotOf(it, AttributeFamily.POSITION).startMs }
        val middle = plan(lane, change = change("b"))
        assertEquals(listOf<Long>(0, 100), startsOf(middle, "a", "c"))
        assertEquals(3_100, middle.lengthMs)
        assertEquals(3_100, plan(lane, change = change("c")).lengthMs, "the last head")
        val read = TransitionPlan.read(listOf(lane), 3_000, EasingCurve.LINEAR, change("b"), rig)
        assertEquals(mapOf("a" to true, "b" to false, "c" to true), read.changed.associate { it.target to it.moves })
    }

    @Test
    fun `a group is asked for its members once, however many heads it has`() {
        var asked = 0
        val counting = object : TransitionPlan.Rig by rig {
            override fun membersOf(group: String): Set<String> = rig.membersOf(group).also { asked++ }
        }
        TransitionPlan.compile(listOf(TransitionLaneDto(UP, group("backwards"), perHeadMs = 100)), 3_000, EasingCurve.LINEAR, everything("b", "c", "d"), counting)
        assertEquals(1, asked)
    }
}
