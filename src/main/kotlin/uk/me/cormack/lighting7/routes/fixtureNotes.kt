package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.delete
import io.ktor.server.resources.get
import io.ktor.server.resources.post
import io.ktor.server.resources.put
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import uk.me.cormack.lighting7.auth.authenticatedUserOrNull
import uk.me.cormack.lighting7.models.DaoFixtureNotes
import uk.me.cormack.lighting7.models.FIXTURE_NOTE_BY_MAX
import uk.me.cormack.lighting7.models.FIXTURE_NOTE_LABEL_MAX
import uk.me.cormack.lighting7.models.FIXTURE_NOTE_TEXT_MAX
import uk.me.cormack.lighting7.models.FixtureNoteKind
import uk.me.cormack.lighting7.models.nowUtc
import uk.me.cormack.lighting7.models.toIsoUtc
import uk.me.cormack.lighting7.plugins.FixtureNotesChangedOutMessage
import uk.me.cormack.lighting7.state.State
import java.util.UUID

/**
 * Notes against fixtures (phone-views plan §3, D22 to D24): this desk's, keyed by the patch's uuid,
 * never synced. Desk-level, with no project in the path, and both roles (D26): a note runs nothing and
 * stores nothing of the show's. Each write sends `fixtureNotes.changed` to every socket.
 *
 * - `GET /fixture-notes` — every note, open and done, oldest first.
 * - `POST /fixture-notes {patchUuid, fixtureLabel, kind, text?}` — a new open note.
 * - `PUT /fixture-notes/{id} {kind?, text?, resolved?}` — change the reason or the text (`""` clears
 *   it), tick it off or reopen it.
 * - `DELETE /fixture-notes/{id}`.
 *
 * 400 `FIXTURE_NOTE_INVALID` for a body that does not decode or does not hold, 404 `FIXTURE_NOTE_NOT_FOUND` for an id
 * that names no note.
 */
internal fun Route.routeApiRestFixtureNotes(state: State) {
    get<FixtureNotesResource> {
        call.respond(transaction(state.database) {
            DaoFixtureNotes.selectAll().orderBy(DaoFixtureNotes.id to SortOrder.ASC).map { it.toFixtureNoteDto() }
        })
    }

    post<FixtureNotesResource> {
        val request = receiveOrNull<CreateFixtureNoteRequest>() ?: return@post refuseBody()
        val patchUuid = runCatching { UUID.fromString(request.patchUuid) }.getOrNull()
            ?: return@post refuse("patchUuid is not a uuid")
        val label = request.fixtureLabel.trim().take(FIXTURE_NOTE_LABEL_MAX)
        if (label.isEmpty()) return@post refuse("fixtureLabel is empty")
        val text = noteText(request.text) ?: return@post refuseText()
        val by = caller()
        val note = transaction(state.database) {
            val id = DaoFixtureNotes.insertAndGetId {
                it[DaoFixtureNotes.patchUuid] = patchUuid
                it[fixtureLabel] = label
                it[kind] = request.kind
                it[DaoFixtureNotes.text] = text.value
                it[createdAt] = nowUtc()
                it[createdBy] = by
            }
            DaoFixtureNotes.selectAll().where { DaoFixtureNotes.id eq id }.single().toFixtureNoteDto()
        }
        state.emitMachineEvent(FixtureNotesChangedOutMessage)
        call.respond(HttpStatusCode.Created, note)
    }

    put<FixtureNoteResource> { resource ->
        val request = receiveOrNull<UpdateFixtureNoteRequest>() ?: return@put refuseBody()
        val text = request.text?.let { noteText(it) ?: return@put refuseText() }
        val by = caller()
        val note = transaction(state.database) {
            val row = DaoFixtureNotes.selectAll().where { DaoFixtureNotes.id eq resource.id }.singleOrNull()
                ?: return@transaction null
            val resolve = request.resolved?.takeIf { it != (row[DaoFixtureNotes.resolvedAt] != null) }
            if (request.kind != null || text != null || resolve != null) {
                DaoFixtureNotes.update({ DaoFixtureNotes.id eq resource.id }) {
                    request.kind?.let { kind -> it[DaoFixtureNotes.kind] = kind }
                    if (text != null) it[DaoFixtureNotes.text] = text.value
                    if (resolve != null) {
                        it[resolvedAt] = if (resolve) nowUtc() else null
                        it[resolvedBy] = if (resolve) by else null
                    }
                }
            }
            DaoFixtureNotes.selectAll().where { DaoFixtureNotes.id eq resource.id }.single().toFixtureNoteDto()
        } ?: return@put notFound()
        state.emitMachineEvent(FixtureNotesChangedOutMessage)
        call.respond(note)
    }

    delete<FixtureNoteResource> { resource ->
        val deleted = transaction(state.database) { DaoFixtureNotes.deleteWhere { DaoFixtureNotes.id eq resource.id } }
        if (deleted == 0) return@delete notFound()
        state.emitMachineEvent(FixtureNotesChangedOutMessage)
        call.respond(HttpStatusCode.NoContent)
    }
}

/** A note's text as stored: trimmed, null when blank. Null itself when it is too long. */
private class NoteText(val value: String?)

private fun noteText(raw: String?): NoteText? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return NoteText(null)
    return if (trimmed.length > FIXTURE_NOTE_TEXT_MAX) null else NoteText(trimmed)
}

/** The body, or null when it does not decode, so the refusal carries this route's own code. */
private suspend inline fun <reified T : Any> RoutingContext.receiveOrNull(): T? =
    runCatching { call.receive<T>() }.getOrElse { e ->
        if (e is CancellationException) throw e
        null
    }

private fun RoutingContext.caller(): String =
    (call.authenticatedUserOrNull?.displayName ?: "Desk").take(FIXTURE_NOTE_BY_MAX)

private suspend fun RoutingContext.refuse(message: String) {
    call.respond(HttpStatusCode.BadRequest, ErrorResponse(message, FIXTURE_NOTE_INVALID))
}

private suspend fun RoutingContext.refuseBody() = refuse("The body is not a note; kind is one of ${FixtureNoteKind.entries.joinToString()}")

private suspend fun RoutingContext.refuseText() = refuse("A note's text is at most $FIXTURE_NOTE_TEXT_MAX characters")

private suspend fun RoutingContext.notFound() {
    call.respond(HttpStatusCode.NotFound, ErrorResponse("No such note", FIXTURE_NOTE_NOT_FOUND))
}

private fun ResultRow.toFixtureNoteDto() = FixtureNoteDto(
    id = this[DaoFixtureNotes.id].value,
    patchUuid = this[DaoFixtureNotes.patchUuid].toString(),
    fixtureLabel = this[DaoFixtureNotes.fixtureLabel],
    kind = this[DaoFixtureNotes.kind],
    text = this[DaoFixtureNotes.text],
    createdAt = this[DaoFixtureNotes.createdAt].toIsoUtc(),
    createdBy = this[DaoFixtureNotes.createdBy],
    resolvedAt = this[DaoFixtureNotes.resolvedAt]?.toIsoUtc(),
    resolvedBy = this[DaoFixtureNotes.resolvedBy],
)

@Resource("/fixture-notes")
data object FixtureNotesResource

@Resource("/fixture-notes/{id}")
data class FixtureNoteResource(val id: Int)

@Serializable
data class FixtureNoteDto(
    val id: Int,
    val patchUuid: String,
    val fixtureLabel: String,
    val kind: FixtureNoteKind,
    val text: String? = null,
    val createdAt: String,
    val createdBy: String,
    /** Null while the note is open. */
    val resolvedAt: String? = null,
    val resolvedBy: String? = null,
)

@Serializable
data class CreateFixtureNoteRequest(
    val patchUuid: String,
    val fixtureLabel: String,
    val kind: FixtureNoteKind,
    val text: String? = null,
)

@Serializable
data class UpdateFixtureNoteRequest(
    val kind: FixtureNoteKind? = null,
    /** The new text; `""` clears it, and absent leaves it. */
    val text: String? = null,
    /** True ticks the note off, false reopens it; absent leaves it. */
    val resolved: Boolean? = null,
)

internal const val FIXTURE_NOTE_INVALID = "FIXTURE_NOTE_INVALID"
internal const val FIXTURE_NOTE_NOT_FOUND = "FIXTURE_NOTE_NOT_FOUND"
