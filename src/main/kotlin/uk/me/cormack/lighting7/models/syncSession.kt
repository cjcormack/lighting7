package uk.me.cormack.lighting7.models

import org.jetbrains.exposed.v1.dao.IntEntity
import org.jetbrains.exposed.v1.dao.IntEntityClass
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable

/**
 * Cloud-sync conflict session — created by [uk.me.cormack.lighting7.sync.RemoteSyncEngine]
 * when a `Diverged` history produces at least one EDIT_EDIT conflict that requires user
 * input. Survives across REST calls so the user can resolve conflicts at their own pace.
 *
 * `CONFLICTS_PENDING → APPLYING → DONE/FAILED/ABORTED`, with `APPLYING → CONFLICTS_PENDING` when an
 * apply has to ask again ([uk.me.cormack.lighting7.sync.ConflictSession.askAgain]) or fails before its
 * import. `FETCHING` is never written.
 *
 * Machine-local — never serialised.
 */
object DaoSyncSessions : IntIdTable("sync_session") {
    val project = reference("project_id", DaoProjects)
    val startedAt = utcInstant("started_at")
    /** One of `CONFLICTS_PENDING`, `APPLYING`, `DONE`, `FAILED`, `ABORTED`. */
    val state = varchar("state", 32)
    /** Local HEAD when the conflicts were last worked out: at open, or at the last re-ask. Used to spot stale `apply`s. */
    val localSha = varchar("local_sha", 64).nullable()
    /** Commit SHA `origin/{branch}` resolved to then. */
    val remoteSha = varchar("remote_sha", 64).nullable()
    /** Merge-base between local and remote then. */
    val baseSha = varchar("base_sha", 64).nullable()
    val errorMessage = text("error_message").nullable()
}

class DaoSyncSession(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<DaoSyncSession>(DaoSyncSessions)

    var project by DaoProject referencedOn DaoSyncSessions.project
    var startedAt by DaoSyncSessions.startedAt
    var state by DaoSyncSessions.state
    var localSha by DaoSyncSessions.localSha
    var remoteSha by DaoSyncSessions.remoteSha
    var baseSha by DaoSyncSessions.baseSha
    var errorMessage by DaoSyncSessions.errorMessage
    val conflicts by DaoSyncSessionConflict referrersOn DaoSyncSessionConflicts.session
}
