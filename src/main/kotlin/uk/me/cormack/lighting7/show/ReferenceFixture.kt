package uk.me.cormack.lighting7.show

import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.TargetRef

/**
 * The fixture a target is read through — for a property's attribute family, or a factory's
 * reflective lookup: a fixture or cell itself, a group's first member. Null when it does not resolve.
 */
fun Fixtures.referenceFixtureFor(target: TargetRef): GroupableFixture? = try {
    when (target) {
        is TargetRef.Group -> untypedGroup(target.key).fixtures.firstOrNull()
        is TargetRef.Fixture -> untypedGroupableFixture(target.key)
    }
} catch (_: Exception) {
    null
}

/** A selection's reference fixture is its first item's that resolves. */
fun Fixtures.referenceFixtureFor(target: FxTargetsRef): GroupableFixture? =
    target.items.firstNotNullOfOrNull { referenceFixtureFor(it) }

/**
 * The first head [target] reaches that declares [attribute], else [referenceFixtureFor]'s. What an
 * effect's target factory reflects on to tell a slider from a setting: a selection or group whose
 * first head lacks the property must still resolve the kind the heads that have it carry.
 */
fun Fixtures.referenceFixtureFor(target: FxTargetsRef, attribute: String): GroupableFixture? =
    target.items.asSequence()
        .flatMap { headsOf(it) }
        .firstOrNull { it.takesAttribute(attribute) }
        ?: referenceFixtureFor(target)

/** [referenceFixtureFor] for a stored row: a group's members may differ, so its first that has [attribute]. */
fun Fixtures.referenceFixtureFor(target: TargetRef, attribute: String): GroupableFixture? =
    referenceFixtureFor(FxTargetsRef.Single(target), attribute)

/**
 * The fixtures of [groupKey] a group row on [attribute] lands on: the members that have it. Empty
 * for a group that does not resolve.
 */
fun Fixtures.membersTaking(groupKey: String, attribute: String): List<Fixture> =
    headsOf(TargetRef.Group(groupKey)).filterIsInstance<Fixture>().filter { it.takesAttribute(attribute) }.toList()

private fun Fixtures.headsOf(target: TargetRef): Sequence<GroupableFixture> = try {
    when (target) {
        is TargetRef.Group -> untypedGroup(target.key).fixtures.asSequence()
        is TargetRef.Fixture -> sequenceOf(untypedGroupableFixture(target.key))
    }
} catch (_: Exception) {
    emptySequence()
}

/** Whether this head itself has [attribute], by any of its names: `position` where it has a pan or a tilt. */
fun GroupableFixture.takesAttribute(attribute: String): Boolean {
    val byName = FixtureAttributeCatalogue.of(this::class).byName
    val canonical = canonicalAttributeName(attribute)
    return if (canonical.equals("position", ignoreCase = true)) "pan" in byName || "tilt" in byName else canonical in byName
}
