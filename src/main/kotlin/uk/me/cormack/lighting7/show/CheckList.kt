package uk.me.cormack.lighting7.show

import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import uk.me.cormack.lighting7.fx.TargetCoverage
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.DaoRigging
import uk.me.cormack.lighting7.models.EffectivePatch
import uk.me.cormack.lighting7.models.RigScope
import uk.me.cormack.lighting7.models.TargetRef
import kotlin.math.abs

/**
 * What a check does with a fixture its order names (phone-views plan D14): steps to it, lists it apart
 * because Locate can bring nothing up on it, or leaves it out (infrastructure, or not a fixture).
 */
enum class CheckFit { STEP, APART, NEVER }

/** The list for [order] on [show]'s rig, [group]'s member order for [CheckOrder.GROUP]. */
internal fun checkListing(show: Show, order: CheckOrder, group: String?): CheckListing {
    val fit = show.checkRig::fit
    return when (order) {
        CheckOrder.BAR -> checkListByBar(show.state.database, show.project.id.value, fit)
        CheckOrder.ADDRESS -> checkListByAddress(show.state.database, show.project.id.value, fit)
        CheckOrder.GROUP -> checkListByGroup(
            show.fixtures,
            group ?: throw CheckManager.Refused(CheckManager.CODE_GROUP_REQUIRED, "A check in a group's order names the group"),
            fit,
        )
        CheckOrder.SELECTION -> checkListBySelection(show.fixtures, show.state.deskSelection.state.value.targets, fit)
    }
}

/**
 * *By bar*: the riggings in their order, each one's patches along it from stage left, then the patches
 * on no rigging in patch order. The rig is [RigScope]'s, so a venue patch the show hides is not in it.
 */
internal fun checkListByBar(database: Database, projectId: Int, fit: (String) -> CheckFit): CheckListing =
    transaction(database) {
        val rig = RigScope.of(projectId)
        val riggings = rig.riggings().sortedWith(compareBy({ it.sortOrder }, { it.id.value }))
        val patches = rigPatches(rig)
        val byRigging = patches.groupBy { it.rigging?.id?.value }
        val placed = riggings.flatMap { rigging -> alongBar(rigging, byRigging[rigging.id.value].orEmpty()) }
        val riggingIds = riggings.mapTo(HashSet()) { it.id.value }
        val loose = patches.filter { it.rigging?.id?.value !in riggingIds }
        listing((placed + loose).map { it.row.key }, fit)
    }

/** *By address*: universe, then first channel, as [RigScope] patches them (a show's address override included). */
internal fun checkListByAddress(database: Database, projectId: Int, fit: (String) -> CheckFit): CheckListing =
    transaction(database) {
        val patches = rigPatches(RigScope.of(projectId))
            .sortedWith(compareBy({ it.universeConfig.subnet }, { it.universeConfig.universe }, { it.startChannel }))
        listing(patches.map { it.row.key }, fit)
    }

/**
 * *A group*: its members in the group's order, as `GET /groups/{name}` lists them, a head standing for
 * its fixture. Refused for a group the rig has not got.
 */
internal fun checkListByGroup(fixtures: Fixtures, group: String, fit: (String) -> CheckFit): CheckListing {
    val members = runCatching { fixtures.untypedGroup(group) }.getOrNull()?.allMembers
        ?: throw CheckManager.Refused(CheckManager.CODE_GROUP_UNKNOWN, "There is no group '$group'")
    return listing(members.map { member -> (member.fixture as? FixtureElement<*>)?.parentFixture?.key ?: member.key }, fit)
}

/**
 * *Selection*: the desk's selection as it stands, each group replaced by its members by
 * [TargetCoverage]'s rule and each head by its fixture, in the order selected.
 */
internal fun checkListBySelection(fixtures: Fixtures, targets: List<CueTargetDto>, fit: (String) -> CheckFit): CheckListing {
    val coverage = TargetCoverage { fixtures }
    val keys = coverage.expand(targets)
        .map { coverage.parentOf(it) ?: it }
        .filter { TargetRef.ofOrNull(it.type, it.key) is TargetRef.Fixture }
        .map { it.key }
    return listing(keys, fit)
}

private fun listing(keys: List<String>, fit: (String) -> CheckFit): CheckListing {
    val fits = keys.distinct().associateWith(fit)
    return CheckListing(
        list = fits.filterValues { it == CheckFit.STEP }.keys.toList(),
        apart = fits.filterValues { it == CheckFit.APART }.keys.toList(),
    )
}

private fun rigPatches(rig: RigScope): List<EffectivePatch> =
    rig.effective(rig.patches().orderBy(DaoFixturePatches.sortOrder to SortOrder.ASC).toList())

/**
 * [patches] in the order they hang along [rigging]: by their offset along its length (its local x),
 * from stage left — audience right, so from the end whose world x is greater. A bar running straight
 * up and down stage is read from downstage, and one standing on end from the bottom. A patch with no
 * offset follows the rest, in patch order.
 */
private fun alongBar(rigging: DaoRigging, patches: List<EffectivePatch>): List<EffectivePatch> {
    val pose = RiggingPose(0.0, 0.0, 0.0, rigging.yawDeg, rigging.pitchDeg, rigging.rollDeg)
    val axis = worldPosition(1.0, 0.0, 0.0, pose)!!
    val descending = when {
        abs(axis.x) > AXIS_EPSILON -> axis.x > 0
        abs(axis.y) > AXIS_EPSILON -> axis.y < 0
        else -> axis.z < 0
    }
    val (offset, none) = patches.partition { it.stageX != null }
    val sorted = offset.sortedBy { it.stageX!! }
    return (if (descending) sorted.reversed() else sorted) + none
}

private const val AXIS_EPSILON = 1e-6
