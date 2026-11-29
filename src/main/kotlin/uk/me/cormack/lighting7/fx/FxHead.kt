package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.show.AimAxis
import uk.me.cormack.lighting7.show.AimPlacement
import uk.me.cormack.lighting7.show.AimSolution
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.SignedAim
import uk.me.cormack.lighting7.show.StagePoint
import uk.me.cormack.lighting7.show.aimAt
import uk.me.cormack.lighting7.show.exactToTravel
import uk.me.cormack.lighting7.show.travelToDmx
import java.util.concurrent.ConcurrentHashMap

/**
 * A pan and tilt as an FX writes them ([FxOutput.Position.exact]): each exact in coarse-DMX units, a
 * fine step being 1/256 of a coarse one. `FxOutput.Position.exact(aim.pan, aim.tilt)` paints it.
 */
data class FxAim(val pan: Double, val tilt: Double) {
    /** This aim as an FX's output. */
    fun toPosition(): FxOutput.Position = FxOutput.Position.exact(pan, tilt)
}

/**
 * The head an FX is calculating for: its fixture, the element when the FX paints a fixture's cells one
 * by one, and a way to aim it at a point on the stage. A fixture under [ElementMode.WHOLE] aims only
 * where the fixture itself has pan and tilt; one whose pan and tilt are on its elements holds.
 */
class FxHead internal constructor(
    /** The fixture's key. */
    val fixtureKey: String,
    /** The element's key where the FX paints elements one by one; null for a whole fixture. */
    val elementKey: String?,
    private val aimer: HeadAimer?,
    private val memory: AimMemory,
) {
    /** What a per-head table in a stateful FX is keyed by: the element's key, else the fixture's. */
    val key: String get() = elementKey ?: fixtureKey

    /**
     * The pan and tilt that point this head at ([x], [y], [z]), stage metres (+x audience right, +y
     * upstage, +z up), as `aim_fixtures` would write it; null where no pan and tilt in its travel
     * reaches the point, or the head has no placement or degree ranges. Of a head's solutions it
     * takes the one nearest [near], else nearest its previous answer in this FX's run, else nearest
     * where the head is now, so a path never flips half a turn part way.
     */
    fun aimAt(x: Double, y: Double, z: Double, near: FxAim? = null): FxAim? {
        val outcome = aimer?.aim(StagePoint(x, y, z), near ?: memory.last(key)) ?: return null
        memory.record(key, outcome)
        return (outcome as? AimOutcome.Aimed)?.aim
    }

    /** This head answering from [memory] instead: a preview's, which must not move the stage's. */
    internal fun rebound(memory: AimMemory): FxHead = FxHead(fixtureKey, elementKey, aimer, memory)

    /** This head aiming through [aimerFor]'s rig, answering from [memory]. */
    internal fun rebound(aimerFor: (String) -> HeadAimer, memory: AimMemory): FxHead =
        FxHead(fixtureKey, elementKey, aimer?.let { aimerFor(fixtureKey) }, memory)

    override fun equals(other: Any?): Boolean =
        other is FxHead && other.fixtureKey == fixtureKey && other.elementKey == elementKey &&
            (other.aimer == null) == (aimer == null)

    override fun hashCode(): Int = 31 * fixtureKey.hashCode() + (elementKey?.hashCode() ?: 0)

    override fun toString(): String = "FxHead($key)"
}

/** This context with its head answering [FxHead.aimAt] from [memory]. */
internal fun FxContext.aimingFrom(memory: AimMemory): FxContext =
    if (head == null) this else copy(head = head.rebound(memory))

/** Each head's last answer to [FxHead.aimAt], for one FX instance or one preview of it. */
internal class AimMemory {
    private val last = ConcurrentHashMap<String, FxAim>()

    /** Whether any ask found the point outside a head's travel. */
    @Volatile
    var outOfReach: Boolean = false
        private set

    fun last(key: String): FxAim? = last[key]

    fun record(key: String, outcome: AimOutcome) {
        when (outcome) {
            is AimOutcome.Aimed -> last[key] = outcome.aim
            AimOutcome.OutOfReach -> outOfReach = true
            AimOutcome.Unaimable -> {}
        }
    }
}

/** What one [HeadAimer.aim] found. */
internal sealed interface AimOutcome {
    data class Aimed(val aim: FxAim) : AimOutcome

    /** The head can be aimed, but not at this point. */
    data object OutOfReach : AimOutcome

    /** The head cannot be aimed at all: gone, unplaced, or without pan and tilt in degrees. */
    data object Unaimable : AimOutcome
}

/** Where each patched fixture hangs, read from memory: the tick reads no database. */
fun interface HeadPlacements {
    fun placementOf(fixtureKey: String): AimPlacement?

    companion object {
        val NONE = HeadPlacements { null }
    }
}

/**
 * How [FxHead.aimAt] solves for one fixture. The fixture is read through [rigs], never held, so a
 * paused FX does not pin a rig the register has replaced ([MemberSlot]'s reason).
 */
internal class HeadAimer(
    private val fixtureKey: String,
    private val fixtures: Fixtures,
    private val placements: HeadPlacements,
    private val rigs: AimRigs = AimRigs(fixtures),
) {
    fun aim(point: StagePoint, near: FxAim?): AimOutcome {
        val rig = rigs.of(fixtureKey) ?: return AimOutcome.Unaimable
        val placement = placements.placementOf(fixtureKey) ?: return AimOutcome.Unaimable
        val from = placement.world ?: return AimOutcome.Unaimable
        val solution = aimAt(
            from, placement.baseYawDeg, placement.basePitchDeg, point, rig.panAxis, rig.tiltAxis,
            placement.baseRollDeg, rig.signed(near ?: rig.current(fixtures)),
        )
        return if (solution is AimSolution.Aimed) AimOutcome.Aimed(rig.exactOf(solution)) else AimOutcome.OutOfReach
    }
}

/** Each key's [AimRig], kept until the register is rebuilt: one per engine, shared by its aimers. */
internal class AimRigs(private val fixtures: Fixtures) {
    @Volatile private var version = Long.MIN_VALUE
    private val byKey = ConcurrentHashMap<String, Any>()
    private val noRig = Any()

    fun of(key: String): AimRig? {
        // Read the version before the lookups it stamps — see [Fixtures.structureVersion].
        val now = fixtures.structureVersion
        if (now != version) {
            byKey.clear()
            version = now
        }
        val rig = byKey.getOrPut(key) {
            fixtures.fixtureOrNull(key)?.let { AimRig.of(it) as? AimRig } ?: noRig
        }
        return rig as? AimRig
    }
}

/** A head [aimAt] can solve for: its axes and their DMX, from the fixture alone. */
internal class AimRig(
    val head: Fixture,
    val pan: Fixture.Attribute,
    val tilt: Fixture.Attribute,
    val panSlider: DmxSlider,
    val tiltSlider: DmxSlider,
    val panAxis: AimAxis,
    val tiltAxis: AimAxis,
    /** The fine channels by property name, each null where the head has none. */
    val panFine: Pair<String, DmxSlider>?,
    val tiltFine: Pair<String, DmxSlider>?,
) : AimRigOf {
    /** [solution] as exact coarse-DMX axes, split to the fine step exactly as an aim writes it. */
    fun exactOf(solution: AimSolution.Aimed): FxAim {
        val panDmx = travelToDmx(solution.panDeg, pan, panSlider, panFine?.second)
        val tiltDmx = travelToDmx(solution.tiltDeg, tilt, tiltSlider, tiltFine?.second)
        return FxAim(
            FxOutput.Position.axisOf(panDmx.coarse, panDmx.fine),
            FxOutput.Position.axisOf(tiltDmx.coarse, tiltDmx.fine),
        )
    }

    /** [aim] as signed degrees about each axis's zero. */
    fun signed(aim: FxAim): SignedAim = SignedAim(
        exactToTravel(aim.pan, pan, panSlider) - panAxis.zeroDeg,
        exactToTravel(aim.tilt, tilt, tiltSlider) - tiltAxis.zeroDeg,
    )

    /** Where the head is now: what its channels hold on [fixtures]' controllers. */
    fun current(fixtures: Fixtures): FxAim {
        fun read(slider: DmxSlider?): UByte? = slider?.let { fixtures.controllerOrNull(it.universe)?.getValue(it.channelNo) }
        return FxAim(
            FxOutput.Position.axisOf(read(panSlider) ?: CENTRE, read(panFine?.second)),
            FxOutput.Position.axisOf(read(tiltSlider) ?: CENTRE, read(tiltFine?.second)),
        )
    }

    /** Why a head cannot be aimed. */
    data class Unaimable(val reason: String) : AimRigOf

    companion object {
        private const val CENTRE: UByte = 128u

        /** [head]'s axes, or why it has none to aim. */
        fun of(head: GroupableFixture): AimRigOf {
            if (head is FixtureElement<*>) return Unaimable("an element has no placement of its own — aim its fixture")
            if (head !is Fixture || head !is WithPosition) return Unaimable("fixed head — no pan or tilt")
            val catalogue = head.fixtureAttributes
            val pan = catalogue.firstOrNull { it.category == AttributeCategory.PAN }
            val tilt = catalogue.firstOrNull { it.category == AttributeCategory.TILT }
            val panSlider = head.pan as? DmxSlider
            val tiltSlider = head.tilt as? DmxSlider
            if (pan == null || tilt == null || panSlider == null || tiltSlider == null) {
                return Unaimable("position is not DMX-backed")
            }
            val panAxis = axisOf(pan) ?: return Unaimable("pan has no degree range annotated")
            val tiltAxis = axisOf(tilt) ?: return Unaimable("tilt has no degree range annotated")
            return AimRig(
                head, pan, tilt, panSlider, tiltSlider, panAxis, tiltAxis,
                fineOf(head, AttributeCategory.PAN_FINE), fineOf(head, AttributeCategory.TILT_FINE),
            )
        }

        private fun axisOf(attribute: Fixture.Attribute): AimAxis? {
            val min = attribute.degMin ?: return null
            val max = attribute.degMax ?: return null
            return if (min == max) null else AimAxis(min, max, attribute.forwardDeg)
        }

        private fun fineOf(head: Fixture, category: AttributeCategory): Pair<String, DmxSlider>? {
            val attribute = head.fixtureAttributes.firstOrNull { it.category == category } ?: return null
            val slider = AttributeChannelWriter.resolveAttribute(head, attribute.name)?.value as? DmxSlider ?: return null
            return attribute.name to slider
        }
    }
}

/** [AimRig.of]'s answer: the rig, or why there is none. */
internal sealed interface AimRigOf
