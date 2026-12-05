package uk.me.cormack.lighting7.show

import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.DaoRigging
import uk.me.cormack.lighting7.models.EffectivePatch
import uk.me.cormack.lighting7.models.RigScope
import kotlin.math.abs

/**
 * A check's list *By bar* (phone-views plan D14): the riggings in their order, each one's patches
 * along it from stage left, then the patches on no rigging in patch order. The rig is [RigScope]'s, so
 * a venue patch the show hides is not in it; [steppable] leaves out what a check cannot bring up.
 */
internal fun checkListByBar(database: Database, projectId: Int, steppable: (String) -> Boolean): List<String> =
    transaction(database) {
        val rig = RigScope.of(projectId)
        val riggings = rig.riggings().sortedWith(compareBy({ it.sortOrder }, { it.id.value }))
        val patches = rig.effective(rig.patches().orderBy(DaoFixturePatches.sortOrder to SortOrder.ASC).toList())
        val byRigging = patches.groupBy { it.rigging?.id?.value }
        val placed = riggings.flatMap { rigging -> alongBar(rigging, byRigging[rigging.id.value].orEmpty()) }
        val riggingIds = riggings.mapTo(HashSet()) { it.id.value }
        val loose = patches.filter { it.rigging?.id?.value !in riggingIds }
        (placed + loose).map { it.row.key }.distinct().filter(steppable)
    }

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
