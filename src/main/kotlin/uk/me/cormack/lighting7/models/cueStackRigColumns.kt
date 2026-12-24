package uk.me.cormack.lighting7.models

import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.dao.IntEntity
import org.jetbrains.exposed.v1.dao.IntEntityClass
import org.jetbrains.exposed.v1.jdbc.deleteWhere

/**
 * A stack's **rig columns** (timeline-rig plan §3.1, D5, D9): the fixtures and groups its Timeline
 * draws a column for, in the operator's order. One cell per cue in each, the state that cue lands
 * the target in, which the desk cooks on read (`routes/cueStackTimelineRig.kt`); nothing per cue is
 * stored here.
 *
 * Exactly one of [patch] and [group] is set, as on a busk rig tile, and for the same reason there is
 * no `ReferenceOption`: SQLite runs with foreign keys off, so every path that deletes a patch, a group
 * or a stack sweeps its columns by hand ([deleteRigColumnsReferencing], [deleteStackRigColumns]). A
 * column is an enrichment, never a guard (P7): it never stops a delete, and never stops a show hiding
 * the venue record it names (`ShowHides` skips these links). A column on a hidden record is kept and
 * draws no cells.
 */
object DaoCueStackRigColumns : IntIdTable("cue_stack_rig_columns") {
    val stack = reference("cue_stack_id", DaoCueStacks)
    val patch = reference("patch_id", DaoFixturePatches).nullable()
    val group = reference("group_id", DaoFixtureGroups).nullable()

    /** A multi-head fixture's (or a group's) column drawn as a cell per head. */
    val showHeads = bool("show_heads").default(false)

    /** Position among the stack's columns, dense from zero; renumbered by every write. */
    val sortOrder = integer("sort_order").default(0)
    val uuid = javaUUID("uuid").autoGenerate()

    init {
        check("cue_stack_rig_column_exactly_one_ref") {
            (group.isNotNull() and patch.isNull()) or (group.isNull() and patch.isNotNull())
        }
    }
}

class DaoCueStackRigColumn(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<DaoCueStackRigColumn>(DaoCueStackRigColumns)

    var stack by DaoCueStack referencedOn DaoCueStackRigColumns.stack
    var patch by DaoFixturePatch optionalReferencedOn DaoCueStackRigColumns.patch
    var group by DaoFixtureGroup optionalReferencedOn DaoCueStackRigColumns.group
    var showHeads by DaoCueStackRigColumns.showHeads
    var sortOrder by DaoCueStackRigColumns.sortOrder
    var uuid by DaoCueStackRigColumns.uuid

    /** Which arm is set, or null for a malformed row every reader treats as absent. */
    val kind: BuskRigTileKind?
        get() = buskRigTileKind(readValues[DaoCueStackRigColumns.group], readValues[DaoCueStackRigColumns.patch])

    /** The patch it names, or null for a group column or one whose patch is gone. */
    val patchRow: DaoFixturePatch?
        get() = readValues[DaoCueStackRigColumns.patch]?.let { DaoFixturePatch.findById(it) }

    val groupRow: DaoFixtureGroup?
        get() = readValues[DaoCueStackRigColumns.group]?.let { DaoFixtureGroup.findById(it) }
}

/** [stackId]'s columns in order, malformed rows and rows naming a record that is gone left out. */
fun rigColumnsOf(stackId: EntityID<Int>): List<DaoCueStackRigColumn> =
    DaoCueStackRigColumn.find { DaoCueStackRigColumns.stack eq stackId }.toList().drawable()

/** These columns of one stack as [rigColumnsOf] lists them. */
internal fun List<DaoCueStackRigColumn>.drawable(): List<DaoCueStackRigColumn> =
    filter { it.kind != null && (it.patchRow != null || it.groupRow != null) }
        .sortedWith(compareBy({ it.sortOrder }, { it.id.value }))

/** Every column naming [patchId] or [groupId] (exactly one), in any stack; answers how many went. */
fun deleteRigColumnsReferencing(patchId: Int? = null, groupId: Int? = null): Int {
    require(listOfNotNull(groupId, patchId).size == 1) { "exactly one record id" }
    return if (patchId != null) {
        DaoCueStackRigColumns.deleteWhere { DaoCueStackRigColumns.patch eq patchId }
    } else {
        DaoCueStackRigColumns.deleteWhere { DaoCueStackRigColumns.group eq groupId!! }
    }
}

fun deleteStackRigColumns(stackId: EntityID<Int>): Int = DaoCueStackRigColumns.deleteWhere { DaoCueStackRigColumns.stack eq stackId }
