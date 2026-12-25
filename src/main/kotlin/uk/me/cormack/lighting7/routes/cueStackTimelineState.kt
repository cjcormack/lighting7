package uk.me.cormack.lighting7.routes

import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.FixtureTypeRegistry
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.CueApplyData
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.ExtendedColour
import uk.me.cormack.lighting7.fx.HeadIntensity
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.fx.family
import uk.me.cormack.lighting7.fx.fixtureCategoryFor
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.referenceFixtureFor
import uk.me.cormack.lighting7.show.takesAttribute
import java.awt.Color
import java.util.UUID

/**
 * A Timeline **state copy** (timeline-rig plan §3.3, D11–D13): what one cue lands a fixture or group
 * in, made the state another cue lands a target of the same type in, with the fewest own rows. Both
 * cues are cooked as the rig read cooks them (`rigCueCook`, a cue alone), so a paste writes exactly
 * what the cell drew. The rows are planned here and written by the Timeline batch; the FX half, which
 * writes rows of its own, is the batch's.
 */

/** One head a copy maps: the source's cooked key and the destination's. */
internal data class CopyPair(val from: String, val to: String)

/**
 * What a copy maps: every head pair, the destination's [direct] keys — those one row on the target
 * reaches, a group's members or the fixture itself — and the two targets.
 */
internal class CopyMap(val from: TargetRef, val to: TargetRef, val pairs: List<CopyPair>, val direct: List<String>)

internal sealed interface CopyMapping {
    data class Mapped(val map: CopyMap) : CopyMapping
    data class Refused(val message: String) : CopyMapping
}

/** A resolved target on the running rig: a fixture or a head, or a group's members. */
private sealed interface RigTarget {
    val name: String

    class One(val head: GroupableFixture) : RigTarget {
        override val name: String get() = head.displayName
    }

    class Many(override val name: String, val members: List<GroupableFixture>) : RigTarget
}

private fun resolve(fixtures: Fixtures, target: TargetRef): RigTarget? = when (target) {
    is TargetRef.Fixture -> runCatching { fixtures.untypedGroupableFixture(target.key) }.getOrNull()?.let(RigTarget::One)
    is TargetRef.Group -> runCatching { fixtures.untypedGroup(target.key) }.getOrNull()?.let { RigTarget.Many(target.key, it.fixtures) }
}

/** A head's type for D13: a fixture's type key, a head's class. */
private fun typeIdOf(head: GroupableFixture): String = when (head) {
    is Fixture -> "type:${head.typeKey}"
    is FixtureElement<*> -> "head:${head::class.qualifiedName}"
    else -> "other:${head::class.qualifiedName}"
}

private fun typeWordsOf(head: GroupableFixture): String = when (head) {
    is Fixture -> FixtureTypeRegistry.typeInfoForKey(head.typeKey)?.let { "${it.manufacturer} ${it.model}".trim() } ?: head.typeKey
    is FixtureElement<*> -> "head of a ${typeWordsOf(head.parentFixture)}"
    else -> head.displayName
}

private fun cellsOf(head: GroupableFixture): List<GroupableFixture> = (head as? MultiElementFixture<*>)?.elements.orEmpty()

/** [head] and its cells, paired with [other] and its: the two are the same type, so their cells line up. */
private fun headPairs(head: GroupableFixture, other: GroupableFixture): List<CopyPair> =
    listOf(CopyPair(head.targetKey, other.targetKey)) + cellsOf(head).zip(cellsOf(other)) { a, b -> CopyPair(a.targetKey, b.targetKey) }

/**
 * How [from]'s heads map onto [to]'s (D13): a fixture onto a fixture of its type, a head onto a head of
 * its type, a group onto a group whose members are the same types in the same order. Anything else is
 * refused by name.
 */
internal fun copyMapOf(fixtures: Fixtures, from: TargetRef, to: TargetRef): CopyMapping {
    val source = resolve(fixtures, from) ?: return CopyMapping.Refused("this rig has no ${from.discriminator} '${from.key}' to copy from")
    val dest = resolve(fixtures, to) ?: return CopyMapping.Refused("this rig has no ${to.discriminator} '${to.key}' to paste onto")
    return when {
        source is RigTarget.One && dest is RigTarget.One -> {
            val a = source.head
            val b = dest.head
            when {
                (a is FixtureElement<*>) != (b is FixtureElement<*>) ->
                    CopyMapping.Refused("${a.displayName} and ${b.displayName}: a head's state pastes onto a head, a fixture's onto a fixture")
                typeIdOf(a) != typeIdOf(b) ->
                    CopyMapping.Refused("${a.displayName} is a ${typeWordsOf(a)} and ${b.displayName} a ${typeWordsOf(b)}: a state pastes onto the same fixture type")
                else -> CopyMapping.Mapped(CopyMap(from, to, headPairs(a, b), listOf(b.targetKey)))
            }
        }
        source is RigTarget.Many && dest is RigTarget.Many -> {
            val same = source.members.size == dest.members.size &&
                source.members.zip(dest.members).all { (a, b) -> typeIdOf(a) == typeIdOf(b) }
            if (!same) {
                CopyMapping.Refused(
                    "${source.name} and ${dest.name} do not hold the same fixture types in the same order: a group's state pastes onto a group that does",
                )
            } else {
                val pairs = source.members.zip(dest.members).flatMap { (a, b) -> headPairs(a, b) }
                CopyMapping.Mapped(CopyMap(from, to, pairs, dest.members.map { it.targetKey }))
            }
        }
        else -> CopyMapping.Refused("${source.name} and ${dest.name}: a fixture's state pastes onto a fixture, a group's onto a group")
    }
}

/** What a planned copy leaves the destination cue holding, and what its toast says. */
internal class StateCopyPlan(
    /** The destination cue's own rows after the copy, in order: rows it keeps stay where they were. */
    val rows: List<CueAttributeAssignmentDto>,
    val written: Int,
    val removed: Int,
    val kept: List<TimelineStateKeptDto>,
    val notCopied: List<TimelineStateFxDto>,
)

/** A cooked value as a copy compares it: a reference compares by its palette, a literal by its value. */
private data class Landed(val value: AttributeValue, val reference: UUID?) {
    fun sameAs(other: Assignment?): Boolean =
        other != null && if (reference != null) other.reference == reference else other.value == value

    val stored: String get() = reference?.let(PaletteReferences::valueOf) ?: value.serialize()
    val literal: String get() = value.serialize()
}

internal fun Assignment.copyFamily(): AttributeFamily =
    if (attribute.equals("position", ignoreCase = true)) AttributeFamily.POSITION else category.family()

private fun RigCueCook.at(key: String, attribute: String): Assignment? = rows[key]?.firstOrNull { it.attribute == attribute }

/**
 * Plans §3.3's steps 1–3 for one copy: the destination's own rows for [families] dropped, the
 * destination cooked again, and a row written for each head and attribute where it then differs from
 * the source — one on the target where every head it lands on wants the same, a `pal:` reference kept
 * as one. A head dark in the source and lit here is written dark. Each plan is cooked and checked,
 * and a head the rows do not land is given a literal row of its own.
 */
internal class StateCopyPlanner(
    private val fixtures: Fixtures,
    private val intensity: () -> Map<String, HeadIntensity>,
    private val cook: (CueApplyData) -> RigCueCook,
) {
    fun plan(map: CopyMap, families: Set<AttributeFamily>?, source: CueApplyData, dest: CueApplyData): StateCopyPlan {
        fun inMask(family: AttributeFamily?) = families == null || family in families
        val sourceCook = cook(source)
        val ownTargets = buildSet {
            add(map.to.discriminator to map.to.key)
            for (pair in map.pairs) add(TargetRef.Fixture.TYPE to pair.to)
        }
        val stored = dest.attributeAssignments
        val dropped = stored.filter { (it.targetType to it.targetKey) in ownTargets && (families == null || rowFamily(it) in families) }
        val keptRows = stored - dropped.toSet()
        val base = cook(dest.copy(attributeAssignments = keptRows))

        val desired = LinkedHashMap<Pair<String, String>, Landed>()
        for (pair in map.pairs) {
            for (row in sourceCook.rows[pair.from].orEmpty()) {
                if (inMask(row.copyFamily())) desired[pair.to to row.attribute] = Landed(row.value, row.reference)
            }
        }

        val added = LinkedHashMap<CueRowKey, CueAttributeAssignmentDto>()
        fun add(type: String, key: String, attribute: String, value: String) {
            added[cueRowKey(type, key, attribute)] = CueAttributeAssignmentDto(type, key, attribute, value)
        }
        for (attribute in desired.keys.map { it.second }.distinct()) {
            // A group's literal lands on the members with the attribute; a reference can land on any under another.
            val reached = if (map.direct.any { desired[it to attribute]?.reference != null }) map.direct
                else map.direct.filter { headTakes(it, attribute) }
            val wants = reached.map { desired[it to attribute] }
            val oneRow = map.to is TargetRef.Group && wants.isNotEmpty() && wants.all { it != null } && wants.distinct().size == 1
            if (oneRow && reached.any { !desired.getValue(it to attribute).sameAs(base.at(it, attribute)) }) {
                add(map.to.discriminator, map.to.key, attribute, wants.first()!!.stored)
            }
            for (pair in map.pairs) {
                if (oneRow && pair.to in reached) continue
                val want = desired[pair.to to attribute] ?: continue
                if (!want.sameAs(base.at(pair.to, attribute))) add(TargetRef.Fixture.TYPE, pair.to, attribute, want.stored)
            }
        }

        var rows = merged(stored, dropped.toSet(), added)
        var landed = cook(dest.copy(attributeAssignments = rows))
        for (pass in 0 until 2) {
            val missed = desired.filter { (at, want) -> !want.sameAs(landed.at(at.first, at.second)) }
            if (missed.isEmpty()) break
            for ((at, want) in missed) add(TargetRef.Fixture.TYPE, at.first, at.second, if (pass == 0) want.stored else want.literal)
            rows = merged(stored, dropped.toSet(), added)
            landed = cook(dest.copy(attributeAssignments = rows))
        }

        val darkened = HashSet<Pair<String, String>>()
        if (inMask(AttributeFamily.INTENSITY)) {
            val heads = intensity()
            for (pair in map.pairs) {
                val from = heads[pair.from] ?: continue
                val to = heads[pair.to] ?: continue
                if (levelOf(sourceCook, from) != 0 || (levelOf(landed, to) ?: 0) == 0) continue
                for ((attribute, value) in darkRowsOf(landed, to)) {
                    add(TargetRef.Fixture.TYPE, pair.to, attribute, value)
                    darkened += pair.to to attribute
                }
            }
            if (darkened.isNotEmpty()) {
                rows = merged(stored, dropped.toSet(), added)
                landed = cook(dest.copy(attributeAssignments = rows))
            }
        }

        val kept = LinkedHashSet<TimelineStateKeptDto>()
        for (pair in map.pairs) {
            for (row in landed.rows[pair.to].orEmpty()) {
                if (!inMask(row.copyFamily()) || (pair.to to row.attribute) in desired || (pair.to to row.attribute) in darkened) continue
                val from = row.layerWinner?.source?.let { TimelineRigSourceDto(it.kind.name, it.name) }
                    ?: (row.sourceTarget as? TargetRef.Group)?.takeIf { it != map.to }?.let { TimelineRigSourceDto("GROUP", it.key) }
                    ?: continue
                kept += TimelineStateKeptDto(row.copyFamily().name, from)
            }
        }

        val sourceKeys = map.pairs.mapTo(HashSet()) { it.from }
        val destKeys = map.pairs.mapTo(HashSet()) { it.to }
        val notCopied = sourceCook.fx
            .filter { reach -> reach.heads.any(sourceKeys::contains) && !(reach.via == null && reach.targets == FxTargetsRef.Single(map.from)) }
            .filter { reach -> inMask(reach.heads.filter(sourceKeys::contains).firstNotNullOfOrNull { fxFamilyOf(reach.attribute, it) }) }
            .filter { reach ->
                landed.fx.none { it.fxType == reach.fxType && it.attribute == reach.attribute && it.via == reach.via && it.heads.any(destKeys::contains) }
            }
            .map { TimelineStateFxDto(it.fxType, it.attribute, targetsWords(it.targets), it.via) }
            .distinct()

        val before = stored.associateBy { it.rowKey }
        val after = rows.associateBy { it.rowKey }
        return StateCopyPlan(
            rows = rows,
            written = after.count { (key, row) -> before[key]?.value != row.value },
            removed = before.keys.count { it !in after },
            kept = kept.toList(),
            notCopied = notCopied,
        )
    }

    private fun headTakes(headKey: String, attribute: String): Boolean =
        runCatching { fixtures.untypedGroupableFixture(headKey).takesAttribute(attribute) }.getOrDefault(false)

    /** An FX's family on [headKey], by its attribute; null where the rig cannot say. */
    fun fxFamilyOf(attribute: String?, headKey: String?): AttributeFamily? {
        if (attribute == null || headKey == null) return null
        if (attribute.equals("position", ignoreCase = true)) return AttributeFamily.POSITION
        val head = runCatching { fixtures.untypedGroupableFixture(headKey) }.getOrNull() ?: return null
        return fixtureCategoryFor(head, attribute)?.first?.family()
    }

    /** A stored effect's family, by its attribute on its target's first head with it, else by the family it names. */
    fun fxFamilyOf(effect: CueAdHocFxDto): AttributeFamily? {
        val headKey = when (effect.targetType) {
            TargetRef.Group.TYPE -> effect.attribute?.let { fixtures.referenceFixtureFor(TargetRef.Group(effect.targetKey), it) }?.targetKey
            else -> effect.targetKey
        }
        return fxFamilyOf(effect.attribute, headKey)
            ?: AttributeFamily.entries.firstOrNull { it.name.equals(effect.family, ignoreCase = true) }
    }

    /** A stored row's family, read off its target's first head with the attribute; null where the rig cannot say. */
    fun rowFamily(row: CueAttributeAssignmentDto): AttributeFamily? {
        if (canonicalAttributeName(row.attribute).equals("position", ignoreCase = true)) return AttributeFamily.POSITION
        val head = fixtures.referenceFixtureFor(row.target, row.attribute) ?: return null
        return fixtureCategoryFor(head, row.attribute)?.first?.family()
    }

    /**
     * A head's level as the cue alone lands it, `0..255`, read as [HeadIntensity] reads a head: its own
     * dimmers, else its parent's, else on a dimmerless head its colour mix. A level nothing sets is 0,
     * since nothing else lights a cue composed alone. Null for a head with no level at all.
     */
    private fun levelOf(cook: RigCueCook, head: HeadIntensity): Int? {
        val fixture = runCatching { fixtures.untypedGroupableFixture(head.headKey) }.getOrNull() ?: return null
        val own = dimmersOf(fixture)
        if (own.isNotEmpty()) return own.maxOf { sliderOf(cook.at(head.headKey, it)) }
        val parentKey = head.parentKey
        if (parentKey != null) {
            val parent = runCatching { fixtures.untypedGroupableFixture(parentKey) }.getOrNull()
            val dimmers = parent?.let(::dimmersOf).orEmpty()
            if (dimmers.isNotEmpty()) return dimmers.maxOf { sliderOf(cook.at(parentKey, it)) }
        }
        if (!head.colourIsIntensity) return null
        return cook.rows[head.headKey].orEmpty().maxOfOrNull(::emitted) ?: 0
    }

    /**
     * The rows that write [head] dark (D11): its dimmers at 0 where it has one, else on a dimmerless
     * head each lit emitter of its colour mix at black. A head lit only by its parent's dimmer is
     * darkened by the parent's own pair, where the copy carries the parent.
     */
    private fun darkRowsOf(cook: RigCueCook, head: HeadIntensity): List<Pair<String, String>> {
        val fixture = runCatching { fixtures.untypedGroupableFixture(head.headKey) }.getOrNull() ?: return emptyList()
        val own = dimmersOf(fixture)
        if (own.isNotEmpty()) return own.filter { sliderOf(cook.at(head.headKey, it)) > 0 }.map { it to "0" }
        if (!head.colourIsIntensity) return emptyList()
        return cook.rows[head.headKey].orEmpty().filter { emitted(it) > 0 }.mapNotNull { row ->
            when (row.value) {
                is AttributeValue.Colour -> row.attribute to BLACK.serialize()
                is AttributeValue.Slider -> row.attribute to "0"
                else -> null
            }
        }
    }

    private fun dimmersOf(head: GroupableFixture): List<String> =
        FixtureAttributeCatalogue.of(head::class).all.filter { it.category == AttributeCategory.DIMMER }.map { canonicalAttributeName(it.name) }

    private fun sliderOf(row: Assignment?): Int = (row?.value as? AttributeValue.Slider)?.value?.toInt() ?: 0

    /** How much a colour-mix row emits: a colour's brightest emitter, a white, amber or UV slider's level. */
    private fun emitted(row: Assignment): Int = when (val value = row.value) {
        is AttributeValue.Colour -> with(value.value) { maxOf(color.red, color.green, color.blue, white.toInt(), amber.toInt(), uv.toInt()) }
        is AttributeValue.Slider ->
            if (row.category == AttributeCategory.WHITE || row.category == AttributeCategory.AMBER || row.category == AttributeCategory.UV) value.value.toInt() else 0
        else -> 0
    }

    private fun targetsWords(targets: FxTargetsRef): String = when (targets) {
        is FxTargetsRef.Single -> when (val target = targets.target) {
            is TargetRef.Group -> target.key
            is TargetRef.Fixture -> runCatching { fixtures.untypedGroupableFixture(target.key).displayName }.getOrDefault(target.key)
        }
        else -> "a selection"
    }

    private companion object {
        val BLACK = AttributeValue.Colour(ExtendedColour(Color.BLACK))
    }
}

/**
 * [stored] with [dropped] taken out and [added] put in: a row [added] keys as one of [stored]'s takes
 * that row's place, and the rest follow in order after the last.
 */
private fun merged(
    stored: List<CueAttributeAssignmentDto>,
    dropped: Set<CueAttributeAssignmentDto>,
    added: Map<CueRowKey, CueAttributeAssignmentDto>,
): List<CueAttributeAssignmentDto> {
    val left = LinkedHashMap(added)
    val out = ArrayList<CueAttributeAssignmentDto>()
    for (row in stored) {
        val replacement = left.remove(row.rowKey)
        when {
            replacement != null -> out += row.copy(value = replacement.value)
            row !in dropped -> out += row
        }
    }
    var next = (stored.maxOfOrNull { it.sortOrder } ?: -1) + 1
    for (row in left.values) out += row.copy(sortOrder = next++)
    return out
}

@Serializable
internal data class StateRefDto(val cueId: Int, val target: CueTargetDto)

@Serializable
internal data class StateCopyOp(
    val from: StateRefDto,
    val to: StateRefDto,
    /** `AttributeFamily` names; absent or empty copies every family. */
    val families: List<String>? = null,
)

/** One `stateCopy`'s outcome, for its toast: rows and FX written and removed, what it left, and what it did not copy. */
@Serializable
internal data class TimelineStateDto(
    val op: Int,
    val written: Int,
    val removed: Int,
    /** A family the source sets nothing for that still arrives here from a Look, a palette or a group. */
    val kept: List<TimelineStateKeptDto> = emptyList(),
    /** An FX reaching the source through a group, a selection or a Look: not copied (D12). */
    val notCopied: List<TimelineStateFxDto> = emptyList(),
)

@Serializable
internal data class TimelineStateKeptDto(val family: String, val source: TimelineRigSourceDto)

@Serializable
internal data class TimelineStateFxDto(val fxType: String, val attribute: String? = null, val over: String, val via: String? = null)

/** §3.4: one own row of [target] in a cue; a null [value] takes it away. */
@Serializable
internal data class StateSetOp(val cueId: Int, val target: CueTargetDto, val attribute: String, val value: String?)

/** §3.4's *Clear own rows*: [target]'s own rows for [families] (`AttributeFamily` names), all when absent. */
@Serializable
internal data class StateClearOp(val cueId: Int, val target: CueTargetDto, val families: List<String>? = null)
