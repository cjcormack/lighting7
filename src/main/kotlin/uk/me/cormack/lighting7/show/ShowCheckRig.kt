package uk.me.cormack.lighting7.show

import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.dmx.DmxColour
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.dmx.DmxWhiteMixColour
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.fx.AttributeChannelWriter
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.ExtendedColour
import uk.me.cormack.lighting7.fx.HeadIntensity
import uk.me.cormack.lighting7.fx.LocateValueResolver
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.ProgrammerWriter
import uk.me.cormack.lighting7.fx.ProgrammerWriter.Publishability
import java.awt.Color
import kotlin.math.roundToInt

/**
 * The [CheckRig] of a live [Show]: what Check asserts on its fixtures, and the one publish it makes.
 *
 * **Up** is [LocateValueResolver]'s values for the fixture and its heads, each DIMMER at the check's
 * level (phone-views plan D11); on a head whose colour is its intensity ([HeadIntensity]), its colour
 * mix and its WHITE, AMBER and UV are scaled to the level instead, and every pan and tilt unit is moved
 * by the pad's nudge (D21), fine channels included. **Alone** takes every other head out by *Make rig safe*'s blackout
 * rule, which is [HeadIntensity]'s: every DIMMER and UV to its bottom, and on a head with no dimmer
 * (nor a parent's) its colour mix to black and its WHITE and AMBER to 0 (D12). An infrastructure
 * fixture is left alone either way: out, a power dimmer would take what it feeds with it. Only writes
 * whose property the publish would reach are made, as Locate's are.
 */
internal class ShowCheckRig(private val show: Show) : CheckRig {
    private val fixtures get() = show.fixtures
    private val writer get() = show.fxEngine.programmer

    override val blind: Boolean get() = show.programmerStore.blind

    override fun has(key: String): Boolean = fixtureOrNull(key) != null

    override fun assertion(current: String, level: Int, alone: Boolean, nudge: CheckNudge?): List<ProgrammerWriter.AttributeWrite> {
        val fixture = fixtureOrNull(current) ?: return emptyList()
        val heads = HeadIntensity.classify(fixtures)
        val up = nudged(upAssignments(fixture), nudge).filter { publishable(it) == Publishability.PUBLISHABLE }
            .map { atLevel(it, level, heads[it.fixture.targetKey]?.colourIsIntensity == true) }
        if (!alone) return up
        val upKeys = up.mapTo(HashSet()) { it.fixture.targetKey } + headKeysOf(fixture)
        val infrastructure = fixtures.infrastructureKeys()
        val out = heads.values.asSequence()
            .filter { it.headKey !in upKeys && (it.parentKey ?: it.headKey) !in infrastructure }
            .flatMap { head -> fixtureOrNull(head.headKey)?.let { darkWrites(it, head.colourIsIntensity) }.orEmpty() }
            .filter { publishable(it) == Publishability.PUBLISHABLE }
        return up + out
    }

    override fun pad(key: String): CheckPad? {
        val writes = fixtureOrNull(key)?.let(::upAssignments) ?: return null
        return writes.firstNotNullOfOrNull { write ->
            val position = write.value as? CueAssignmentResolver.AttributeValue.Position ?: return@firstNotNullOfOrNull null
            if (write.attribute != POSITION || publishable(write) != Publishability.PUBLISHABLE) return@firstNotNullOfOrNull null
            val axes = LocateValueResolver.axesOf(write.fixture) ?: return@firstNotNullOfOrNull null
            fun axis(coarse: UByte, slider: DmxSlider, fine: Pair<String, DmxSlider>?) = CheckAxis(
                locate = coarse.toInt() + fineOf(writes, write.fixture, fine) / 256.0,
                min = slider.min.toDouble(),
                max = slider.max.toDouble(),
                centre = ((slider.min.toInt() + slider.max.toInt() + 1) / 2).toDouble(),
            )
            CheckPad(axis(position.pan, axes.pan, axes.panFine), axis(position.tilt, axes.tilt, axes.tiltFine))
        }
    }

    /**
     * What a check does with [key]: steps to an operator fixture Locate can write something on, parked or
     * not, and lists one it can write nothing on apart. An infrastructure fixture, or a key that is not a
     * fixture, is never in the check.
     */
    fun fit(key: String): CheckFit {
        if (fixtures.isInfrastructure(key)) return CheckFit.NEVER
        val fixture = fixtureOrNull(key) ?: return CheckFit.NEVER
        return if (upAssignments(fixture).any { publishable(it) != Publishability.UNRESOLVED }) CheckFit.STEP else CheckFit.APART
    }

    /** Over an unpark's hand-down too, which would otherwise light a fixture *Alone* holds out. */
    override fun assert(writes: List<ProgrammerWriter.AttributeWrite>) {
        writer.assertOwner(ProgrammerOwner.CHECK, writes, touched = false, over = setOf(ProgrammerOwner.UNPARK))
    }

    /** Why the fixture up does not show as the check asks, widest first, read live. */
    fun reasons(state: CheckState): List<CheckReason> {
        if (!state.active) return emptyList()
        val projectId = show.project.id.value
        val reasons = ArrayList<CheckReason>()
        if (show.state.venueHold.status.value.let { it.held && it.projectId == projectId }) reasons += CheckReason.VENUE_HOLD
        if (show.state.safeBlackoutHeld(projectId)) reasons += CheckReason.RIG_SAFE
        if (show.globalScalerState.blackoutEnabled.value) reasons += CheckReason.BLACKOUT
        if (show.globalScalerState.grandMasterLevel.value <= 0.0) reasons += CheckReason.GRAND_MASTER
        if (blind) reasons += CheckReason.BLIND
        val current = state.current?.let(::fixtureOrNull)
        if (current != null) {
            val assignments = upAssignments(current)
            val parked = assignments.filter { publishable(it) == Publishability.PARK_MASKED }
            val dimmerParked = parked.any { categoryOf(it.fixture, it.attribute) == AttributeCategory.DIMMER }
            if (parked.isNotEmpty() && (dimmerParked || assignments.none { publishable(it) == Publishability.PUBLISHABLE })) {
                reasons += CheckReason.PARKED
            }
        }
        return reasons
    }

    private fun fixtureOrNull(key: String): GroupableFixture? =
        runCatching { fixtures.untypedGroupableFixture(key) }.getOrNull()

    private fun headKeysOf(fixture: GroupableFixture): Set<String> =
        setOf(fixture.targetKey) + ((fixture as? MultiElementFixture<*>)?.elements?.map { it.elementKey }.orEmpty())

    private fun upAssignments(fixture: GroupableFixture): List<ProgrammerWriter.AttributeWrite> =
        LocateValueResolver.resolve(
            fixture,
            fixtures.fittedMediaFor(fixture.targetKey),
            fixtures.storedLocateFor(patchKeyOf(fixture)),
        ).map { ProgrammerWriter.AttributeWrite(it.target, it.attribute, it.value) }

    /**
     * [writes] with every pan and tilt unit moved [nudge] off where they put it, each kept inside its
     * range: the coarse bytes in the unit's position, and the fine where it has fine channels.
     */
    private fun nudged(writes: List<ProgrammerWriter.AttributeWrite>, nudge: CheckNudge?): List<ProgrammerWriter.AttributeWrite> {
        if (nudge == null) return writes
        val moved = HashMap<Pair<String, String>, CueAssignmentResolver.AttributeValue>()
        val added = ArrayList<ProgrammerWriter.AttributeWrite>()
        for (write in writes) {
            val position = write.value as? CueAssignmentResolver.AttributeValue.Position ?: continue
            if (write.attribute != POSITION) continue
            val axes = LocateValueResolver.axesOf(write.fixture) ?: continue
            val key = write.fixture.targetKey
            val pan = axisAt(position.pan.toInt() + fineOf(writes, write.fixture, axes.panFine) / 256.0 + nudge.pan, axes.pan, axes.panFine?.second)
            val tilt = axisAt(position.tilt.toInt() + fineOf(writes, write.fixture, axes.tiltFine) / 256.0 + nudge.tilt, axes.tilt, axes.tiltFine?.second)
            moved[key to POSITION] = CueAssignmentResolver.AttributeValue.Position(pan.coarse, tilt.coarse)
            for ((fine, value) in listOf(axes.panFine to pan.fine, axes.tiltFine to tilt.fine)) {
                if (fine == null || value == null) continue
                val written = slider(value)
                if (writes.any { it.fixture.targetKey == key && it.attribute == fine.first }) moved[key to fine.first] = written
                else added += ProgrammerWriter.AttributeWrite(write.fixture, fine.first, written)
            }
        }
        return writes.map { write -> moved[write.fixture.targetKey to write.attribute]?.let { write.copy(value = it) } ?: write } + added
    }

    private fun fineOf(writes: List<ProgrammerWriter.AttributeWrite>, unit: GroupableFixture, fine: Pair<String, DmxSlider>?): Int {
        if (fine == null) return 0
        val write = writes.firstOrNull { it.fixture.targetKey == unit.targetKey && it.attribute == fine.first }
        return (write?.value as? CueAssignmentResolver.AttributeValue.Slider)?.value?.toInt() ?: 0
    }

    private fun publishable(write: ProgrammerWriter.AttributeWrite): Publishability =
        writer.publishability(write.fixture, write.attribute)

    private fun categoryOf(fixture: GroupableFixture, attribute: String): AttributeCategory? =
        AttributeChannelWriter.resolvedAttributes(fixture).firstOrNull { it.name == attribute }?.category

    /**
     * [write] at [level]: a DIMMER's full replaced by [level] of its range, and where [colourIsIntensity]
     * a colour mix's components and a WHITE, AMBER or UV slider's value scaled by it.
     */
    private fun atLevel(write: ProgrammerWriter.AttributeWrite, level: Int, colourIsIntensity: Boolean): ProgrammerWriter.AttributeWrite {
        val attribute = AttributeChannelWriter.resolvedAttributes(write.fixture).firstOrNull { it.name == write.attribute } ?: return write
        val value = write.value
        val scaled = when (attribute.category) {
            AttributeCategory.DIMMER -> (attribute.value as? DmxSlider)?.let { slider(scaled(it, level)) }
            AttributeCategory.WHITE, AttributeCategory.AMBER, AttributeCategory.UV ->
                if (colourIsIntensity && value is CueAssignmentResolver.AttributeValue.Slider) slider(times(value.value, level)) else null
            AttributeCategory.COLOUR ->
                if (colourIsIntensity && value is CueAssignmentResolver.AttributeValue.Colour) colourAt(value.value, level) else null
            else -> null
        } ?: return write
        return write.copy(value = scaled)
    }

    private fun darkWrites(head: GroupableFixture, colourIsIntensity: Boolean): List<ProgrammerWriter.AttributeWrite> =
        AttributeChannelWriter.resolvedAttributes(head).mapNotNull { attribute ->
            val value = when (attribute.category) {
                AttributeCategory.DIMMER, AttributeCategory.UV -> (attribute.value as? DmxSlider)?.let { slider(it.min) }
                AttributeCategory.WHITE, AttributeCategory.AMBER ->
                    if (colourIsIntensity) (attribute.value as? DmxSlider)?.let { slider(0u) } else null
                AttributeCategory.COLOUR ->
                    if (colourIsIntensity && (attribute.value is DmxColour || attribute.value is DmxWhiteMixColour)) BLACK else null
                else -> null
            } ?: return@mapNotNull null
            ProgrammerWriter.AttributeWrite(head, attribute.name, value)
        }

    private fun slider(value: UByte) = CueAssignmentResolver.AttributeValue.Slider(value)

    private companion object {
        const val POSITION = "position"

        val BLACK = CueAssignmentResolver.AttributeValue.Colour(ExtendedColour(Color.BLACK))

        fun times(value: UByte, level: Int): UByte = (value.toInt() * level / 255.0).roundToInt().coerceIn(0, 255).toUByte()

        fun colourAt(colour: ExtendedColour, level: Int) = CueAssignmentResolver.AttributeValue.Colour(
            ExtendedColour(
                Color(times(colour.color.red.toUByte(), level).toInt(), times(colour.color.green.toUByte(), level).toInt(), times(colour.color.blue.toUByte(), level).toInt()),
                times(colour.white, level),
                times(colour.amber, level),
                times(colour.uv, level),
            ),
        )

        /**
         * An exact coarse-DMX position to [coarse]'s byte and, with [fine], the fine byte, kept inside
         * the coarse range as [travelToDmx] keeps it.
         */
        fun axisAt(exact: Double, coarse: DmxSlider, fine: DmxSlider?): AxisDmx {
            val min = coarse.min.toInt()
            val max = coarse.max.toInt()
            if (fine == null) return AxisDmx(exact.roundToInt().coerceIn(min, max).toUByte(), null)
            val sixteen = (exact * 256).roundToInt().coerceIn(min * 256, max * 256)
            return AxisDmx((sixteen / 256).toUByte(), (sixteen % 256).coerceIn(fine.min.toInt(), fine.max.toInt()).toUByte())
        }

        fun scaled(slider: DmxSlider, level: Int): UByte {
            val min = slider.min.toInt()
            val max = slider.max.toInt()
            return (min + (max - min) * level / 255.0).roundToInt().coerceIn(0, 255).toUByte()
        }
    }
}
