package uk.me.cormack.lighting7.models

import org.jetbrains.exposed.v1.dao.IntEntity
import org.jetbrains.exposed.v1.dao.IntEntityClass
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.java.javaUUID

/**
 * One conflicting record inside a [DaoSyncSession]. Today `conflictKind` is always
 * `"EDIT_EDIT"`; `EDIT_DELETE` / `DELETE_EDIT` arrive with tombstone support later.
 *
 * `localJson` / `remoteJson` / `baseJson` snapshot the canonical-JSON contents at
 * the session's `localSha` / `remoteSha` / `baseSha`, so resolution remains stable even if the
 * working tree moves underneath us — the three-pane diff renders straight from these columns. An
 * apply that asks again replaces the rows.
 *
 * `manualValueJson` carries the user-edited replacement payload when `resolution =
 * MANUAL`; the apply path overlays it verbatim onto the working tree. Single-file
 * records only — multi-file records (scripts) reject MANUAL at the route layer.
 *
 * Machine-local — never serialised.
 */
object DaoSyncSessionConflicts : IntIdTable("sync_session_conflict") {
    val session = reference("session_id", DaoSyncSessions)
    // `targetTable` rather than `tableName` to avoid shadowing `Table.tableName` —
    // same workaround as `syncState.kt` / `machineOverrides.kt`.
    val targetTable = varchar("table_name", 64)
    val recordUuid = javaUUID("record_uuid")
    /** `EDIT_EDIT` only in Phase 5. */
    val conflictKind = varchar("conflict_kind", 32)
    /** `LOCAL`, `REMOTE`, `MANUAL`, or null (unresolved). */
    val resolution = varchar("resolution", 16).nullable()
    val localJson = text("local_json").nullable()
    val remoteJson = text("remote_json").nullable()
    val baseJson = text("base_json").nullable()
    /** User-edited replacement content. Required when `resolution = MANUAL`; null otherwise. */
    val manualValueJson = text("manual_value_json").nullable()

    init {
        uniqueIndex(session, targetTable, recordUuid)
    }
}

class DaoSyncSessionConflict(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<DaoSyncSessionConflict>(DaoSyncSessionConflicts)

    var session by DaoSyncSession referencedOn DaoSyncSessionConflicts.session
    var tableName by DaoSyncSessionConflicts.targetTable
    var recordUuid by DaoSyncSessionConflicts.recordUuid
    var conflictKind by DaoSyncSessionConflicts.conflictKind
    var resolution by DaoSyncSessionConflicts.resolution
    var localJson by DaoSyncSessionConflicts.localJson
    var remoteJson by DaoSyncSessionConflicts.remoteJson
    var baseJson by DaoSyncSessionConflicts.baseJson
    var manualValueJson by DaoSyncSessionConflicts.manualValueJson
}
