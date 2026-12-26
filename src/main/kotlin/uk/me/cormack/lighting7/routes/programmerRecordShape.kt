package uk.me.cormack.lighting7.routes

import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.membersTaking
import uk.me.cormack.lighting7.show.takesAttribute

/** The result of collapsing a recording into cue assignment rows. */
data class CollapsedAssignments(
    val rows: List<CueAttributeAssignmentDto>,
    /** How many of [rows] came out group-shaped — reported so the operator can see it happened. */
    val groupRows: Int,
    val skipped: List<RecordSkip>,
)

/**
 * Turn fixture-level programmer entries into cue property assignments, re-emitting a
 * group-shaped row wherever that is *provably* equivalent to the per-member rows.
 *
 * ## Why the group shape is earned rather than asserted
 *
 * [RecordEntry.sourceGroup] is a hint, not a fact. It reflects the winning slot only, and
 * several writers can't supply it at all. If Record trusted it, a stale hint would write a
 * group row asserting a value for members the operator never set — silently changing fixtures
 * that weren't part of the look.
 *
 * So a hint only nominates a candidate. The row is emitted group-shaped iff **every** member
 * of the named group that has the property holds an entry for it **and** they all carry the same
 * value. A member without it takes nothing of a group row, so it has no say. A palette reference
 * asks every member, since it can land on one under another property.
 * A missing or stale hint therefore degrades to per-fixture rows: more verbose, never wrong.
 *
 * This is the same uniformity test [captureCueAssignmentsFromSnapshot] applies to the stage
 * snapshot, so both record paths preserve operator-authored group shape identically.
 *
 * Pure: no DB, no engine, no [uk.me.cormack.lighting7.state.State] — the fixture patch is the
 * only input beyond the entries, which is what makes the rules above directly testable.
 */
internal fun collapseRecordingToAssignments(
    entries: List<RecordEntry>,
    fixtures: Fixtures,
): CollapsedAssignments {
    if (entries.isEmpty()) return CollapsedAssignments(emptyList(), 0, emptyList())

    val byKey = entries.associateBy { it.fixtureKey to it.attribute }
    val emitted = ArrayList<CueAttributeAssignmentDto>(entries.size)
    val covered = HashSet<Pair<String, String>>()
    var groupRows = 0

    // Sorted so the output is deterministic. The snapshot path inherits an order from the DB
    // rows it reads; a store walk has none, and a recording whose row order changed between
    // two identical Records would make cue diffs unreadable.
    val hints = entries
        .mapNotNull { entry -> entry.sourceGroup?.let { it to entry.attribute } }
        .distinct()
        .sortedWith(compareBy({ it.first }, { it.second }))

    for ((groupKey, attribute) in hints) {
        val members = try {
            fixtures.untypedGroup(groupKey).fixtures.filterIsInstance<Fixture>()
        } catch (_: IllegalStateException) {
            continue
        }
        val holdsReference = members.any { member ->
            byKey[member.key to attribute]?.let { PaletteReferences.isReference(it.storedValue()) } == true
        }
        val takers = if (holdsReference) members else members.filter { it.takesAttribute(attribute) }
        if (takers.isEmpty()) continue

        // Overlapping groups: if an earlier hint already spoke for these members, a second
        // group row would assert the same values twice. Harmless at compose time (the
        // specificity rule sorts it out) but it makes the cue card read as if two different
        // group decisions were made.
        if (takers.all { (it.key to attribute) in covered }) continue

        val first = byKey[takers.first().key to attribute] ?: continue
        // Value equality is the whole test now. It used to also compare palette identity, because
        // two members resolving to the same colour from *different* palettes were not uniform and
        // collapsing them would emit one group row referencing one of the two, silently rebinding
        // half the members. With the `ref:` grammar gone a row carries no identity beyond its value.
        val uniform = takers.all { member ->
            byKey[member.key to attribute]?.storedValue() == first.storedValue()
        }
        if (!uniform) continue

        emitted.add(
            CueAttributeAssignmentDto(
                targetType = TargetRef.Group.TYPE,
                targetKey = groupKey,
                attribute = attribute,
                value = first.storedValue(),
                sortOrder = emitted.size,
            )
        )
        groupRows++
        for (member in takers) covered.add(member.key to attribute)
    }

    for (entry in entries.sortedWith(compareBy({ it.fixtureKey }, { it.attribute }))) {
        if ((entry.fixtureKey to entry.attribute) in covered) continue
        emitted.add(
            CueAttributeAssignmentDto(
                targetType = TargetRef.Fixture.TYPE,
                targetKey = entry.fixtureKey,
                attribute = entry.attribute,
                value = entry.storedValue(),
                sortOrder = emitted.size,
            )
        )
    }

    return CollapsedAssignments(emitted, groupRows, emptyList())
}

/**
 * [rows] as they go into a cue or Look already holding [stored], a value by target and canonical
 * attribute. A group row on a mixed group would sit beside what [stored] says for the members taking
 * it, so where they have rows of their own those are written instead, and where the stored group row
 * is a palette reference the members taking the literal get rows of their own beside it: the
 * reference may land on the others under another attribute. A group whose members all have the
 * attribute keeps its group row whatever is stored.
 */
internal fun fitMixedGroupRows(
    rows: List<CueAttributeAssignmentDto>,
    stored: Map<Pair<TargetRef, String>, String>,
    fixtures: Fixtures,
): List<CueAttributeAssignmentDto> = renumber(
    rows.flatMap { row ->
        val group = row.target as? TargetRef.Group ?: return@flatMap listOf(row)
        val takers = fixtures.membersTaking(group.key, row.attribute)
        val mixed = takers.isNotEmpty() && takers.size < fixtures.untypedGroup(group.key).fixtures.filterIsInstance<Fixture>().size
        if (!mixed || PaletteReferences.isReference(row.value)) return@flatMap listOf(row)

        val attribute = canonicalAttributeName(row.attribute)
        val storedGroup = stored[group to attribute]
        val own = takers.filter { (TargetRef.Fixture(it.key) to attribute) in stored }
        fun rowsOf(members: List<Fixture>) =
            members.map { row.copy(targetType = TargetRef.Fixture.TYPE, targetKey = it.key) }
        when {
            storedGroup != null && PaletteReferences.isReference(storedGroup) -> rowsOf(takers)
            storedGroup != null -> listOf(row) + rowsOf(own)
            own.isNotEmpty() -> rowsOf(takers)
            else -> listOf(row)
        }
    }.distinctBy { it.target to canonicalAttributeName(it.attribute) },
)

// A recorded row stores the serialized literal, or the palette reference the programmer holds
// (palette-references plan D16): members referencing one palette collapse to one group row however
// they resolve, since the group row resolves per member again.
