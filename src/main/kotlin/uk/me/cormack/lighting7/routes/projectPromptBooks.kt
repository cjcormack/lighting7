package uk.me.cormack.lighting7.routes

import io.ktor.http.*
import io.ktor.resources.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.resources.*
import io.ktor.server.resources.post
import io.ktor.server.resources.put
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.history.historyLabel
import uk.me.cormack.lighting7.promptbook.BookmarkMarkers
import uk.me.cormack.lighting7.promptbook.BookmarkSections
import uk.me.cormack.lighting7.promptbook.ScriptTextState
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.RecordHasher
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists

// ─── Script PDF storage ─────────────────────────────────────────────────
//
// PDFs are stored content-addressed on the backend's disk, outside the DB and
// outside git sync (which is JSON-only by design). The hash is the identity;
// re-importing identical bytes re-attaches cleanly, and the store is immutable
// so serve responses can be cached forever.

private val SCRIPT_HASH_REGEX = Regex("^[0-9a-f]{64}$")

/** Upload cap: far above any real script PDF, small enough that a mistake can't OOM the JVM. */
private const val MAX_SCRIPT_BYTES = 100 * 1024 * 1024

internal fun promptScriptPath(state: State, projectUuid: String, hash: String): Path =
    state.promptScriptPath(projectUuid, hash)

/**
 * Outcome of a transaction block that can fail with a client error. Lets handlers
 * validate against DB state (page counts, uniqueness) inside the transaction and
 * respond with the right status outside it — one mechanism for every endpoint here.
 */
private sealed interface RouteResult<out T> {
    data class Ok<T>(val value: T) : RouteResult<T>
    data class Error(val status: HttpStatusCode, val message: String) : RouteResult<Nothing>
}

private suspend inline fun <reified T : Any> RoutingContext.respondRouteResult(result: RouteResult<T>) {
    when (result) {
        is RouteResult.Ok -> call.respond(result.value)
        is RouteResult.Error -> call.respond(result.status, ErrorResponse(result.message))
    }
}

internal fun Route.routeApiRestProjectPromptBooks(state: State) {
    // GET /{projectId}/cue-locations - Per-cue reading positions from the project's
    // prompt book, each reduced to {cueId, entryId, page, y}. Project-scoped and book-agnostic —
    // it resolves the project's single prompt book. Empty when the project has no book.
    // The human phrasing ("top of p. 9") is derived on the frontend from these coordinates.
    // A follower has no position of its own: it reads at its sequence's head, whatever anchor it holds.
    get<ProjectCueLocationsResource> { resource ->
        withProject(state, resource.projectId) { project ->
            val locations = transaction(state.database) {
                val book = project.promptBook
                    ?: return@transaction emptyList<CueLocationDto>()
                val anchors = book.anchors.toList()
                val cueByEntry = anchorCueIds(anchors)
                val earliestByEntry = anchors.mapNotNull { anchor ->
                    anchor.region.minWithOrNull(compareBy({ it.page }, { it.y }))?.let { anchor.entryId to it }
                }.toMap()
                val lists = project.cueStacks.map { entriesOf(it) }
                val heads = followHeads(lists)
                val anchored = earliestByEntry.mapNotNull { (entryId, earliest) ->
                    // A location is a cue's: a marker's anchor has none to report.
                    val cueId = cueByEntry[entryId] ?: return@mapNotNull null
                    if (entryId in heads) return@mapNotNull null
                    CueLocationDto(cueId = cueId, entryId = entryId, page = earliest.page, y = earliest.y)
                }
                val followers = lists.flatten().mapNotNull { entry ->
                    val earliest = heads[entry.id.value]?.let { earliestByEntry[it] } ?: return@mapNotNull null
                    val cueId = entry.cueId ?: return@mapNotNull null
                    CueLocationDto(cueId = cueId, entryId = entry.id.value, page = earliest.page, y = earliest.y)
                }
                anchored + followers
            }
            call.respond(locations)
        }
    }

    // GET /{projectId}/prompt-book - The project's prompt book with anchors + annotations
    get<ProjectPromptBookResource> { resource ->
        withProject(state, resource.projectId) { project ->
            val isCurrentProject = state.isCurrentProject(project)
            val details = transaction(state.database) {
                project.promptBook?.toDetails(isCurrentProject)
            }

            if (details != null) {
                call.respond(details)
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Prompt book not found"))
            }
        }
    }

    // PUT /{projectId}/prompt-book - Create or replace the project's prompt book.
    // Idempotent: updates the existing book's script in place (anchors kept — the
    // re-anchor flow), or creates the one book if the show doesn't have one yet.
    put<ProjectPromptBookResource> { resource ->
        withCurrentProject(
            state,
            resource.projectId,
            { p -> "Cannot modify prompt books in project '${p.name}' - only the current project can be modified" },
        ) { project ->
            val input = call.receive<NewPromptBook>()
            val error = validatePromptBookInput(input)
            if (error != null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(error))
                return@withCurrentProject
            }

            val (details, created) = transaction(state.database) {
                val existing = project.promptBook
                if (existing != null) {
                    existing.scriptHash = input.scriptHash
                    existing.scriptFileName = input.scriptFileName
                    existing.pageCount = input.pageCount
                    existing.coverPages = input.coverPages
                    // A shorter script keeps each bookmark past its end, on its last page.
                    existing.bookmarks.filter { it.page >= input.pageCount }.forEach { it.page = input.pageCount - 1 }
                    existing.toDetails(isCurrentProject = true) to false
                } else {
                    DaoPromptBook.new {
                        this.project = project
                        scriptHash = input.scriptHash
                        scriptFileName = input.scriptFileName
                        pageCount = input.pageCount
                        coverPages = input.coverPages
                    }.toDetails(isCurrentProject = true) to true
                }
            }

            state.scriptText.request(project.uuid.toString(), input.scriptHash)
            state.show.fixtures.promptBookChanged()
            call.respond(if (created) HttpStatusCode.Created else HttpStatusCode.OK, details)
        }
    }

    // DELETE /{projectId}/prompt-book
    delete<ProjectPromptBookResource> { resource ->
        withCurrentProject(
            state,
            resource.projectId,
            { p -> "Cannot delete prompt books in project '${p.name}' - only the current project can be modified" },
        ) { project ->
            val found = transaction(state.database) {
                val book = project.promptBook ?: return@transaction false
                DaoPromptBookAnchors.deleteWhere { DaoPromptBookAnchors.promptBook eq book.id }
                DaoPromptBookAnnotations.deleteWhere { DaoPromptBookAnnotations.promptBook eq book.id }
                DaoPromptBookBookmarks.deleteWhere { DaoPromptBookBookmarks.promptBook eq book.id }
                book.delete()
                true
            }

            if (found) {
                state.show.fixtures.promptBookChanged()
                call.respond(HttpStatusCode.NoContent)
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Prompt book not found"))
            }
        }
    }

    // PUT /{projectId}/prompt-book/anchors/{entryId} - Upsert the anchor on a cue's entry (cue model plan D4)
    put<PromptBookAnchorResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.projectId,
            "Cannot modify prompt book anchors - not current project",
        ) { project ->
            val input = call.receive<UpsertAnchorRequest>()

            val result: RouteResult<PromptBookAnchorDto> = transaction(state.database) {
                val book = project.promptBook
                    ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Prompt book not found")
                checkPromptBookRegion(input.region, book.pageCount, allowLine = true)?.let {
                    return@transaction RouteResult.Error(HttpStatusCode.BadRequest, it)
                }
                // A shared cue has a place, and an anchor, in each stack that holds it.
                val entry = cueEntryOf(project, resource.entryId)
                    ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Entry not found")
                val cue = entry.cue!!

                val existing = DaoPromptBookAnchor.find {
                    (DaoPromptBookAnchors.promptBook eq book.id) and (DaoPromptBookAnchors.entry eq entry.id)
                }.firstOrNull()

                val anchor = if (existing != null) {
                    existing.region = input.region
                    existing.label = input.label
                    existing
                } else {
                    DaoPromptBookAnchor.new {
                        promptBook = book
                        this.entry = entry
                        region = input.region
                        label = input.label
                    }
                }
                RouteResult.Ok(anchor.toDto(cue.id.value))
            }

            if (result is RouteResult.Ok) state.show.fixtures.promptBookChanged()
            respondRouteResult(result)
        }
    }

    // DELETE /{projectId}/prompt-book/anchors/{entryId}
    delete<PromptBookAnchorResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.projectId,
            "Cannot modify prompt book anchors - not current project",
        ) { project ->
            val found = transaction(state.database) {
                val book = project.promptBook ?: return@transaction false
                val entry = cueEntryOf(project, resource.entryId) ?: return@transaction false
                val anchor = DaoPromptBookAnchor.find {
                    (DaoPromptBookAnchors.promptBook eq book.id) and
                        (DaoPromptBookAnchors.entry eq entry.id)
                }.firstOrNull() ?: return@transaction false
                anchor.delete()
                true
            }

            if (found) {
                state.show.fixtures.promptBookChanged()
                call.respond(HttpStatusCode.NoContent)
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Anchor not found"))
            }
        }
    }

    // POST /{projectId}/prompt-book/annotations - Create annotation
    post<PromptBookAnnotationsResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.projectId,
            "Cannot modify prompt book annotations - not current project",
        ) { project ->
            val input = call.receive<AnnotationRequest>()

            val result: RouteResult<PromptBookAnnotationDto> = transaction(state.database) {
                val book = project.promptBook
                    ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Prompt book not found")
                validateAnnotationInput(input, book.pageCount)?.let {
                    return@transaction RouteResult.Error(HttpStatusCode.BadRequest, it)
                }
                RouteResult.Ok(
                    DaoPromptBookAnnotation.new {
                        promptBook = book
                        kind = input.kind
                        region = input.region
                        text = input.text
                        color = input.color
                        tone = input.tone
                    }.toDto()
                )
            }

            if (result is RouteResult.Ok) {
                state.show.fixtures.promptBookChanged()
                call.respond(HttpStatusCode.Created, result.value)
            } else {
                respondRouteResult(result)
            }
        }
    }

    // PUT /{projectId}/prompt-book/annotations/{annotationId} - Update annotation
    put<PromptBookAnnotationResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.parent.projectId,
            "Cannot modify prompt book annotations - not current project",
        ) { project ->
            val input = call.receive<AnnotationRequest>()

            val result: RouteResult<PromptBookAnnotationDto> = transaction(state.database) {
                val book = project.promptBook
                    ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Prompt book not found")
                validateAnnotationInput(input, book.pageCount)?.let {
                    return@transaction RouteResult.Error(HttpStatusCode.BadRequest, it)
                }
                val annotation = DaoPromptBookAnnotation.findById(resource.annotationId)
                    ?.takeIf { it.promptBook.id == book.id }
                    ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Annotation not found")

                annotation.kind = input.kind
                annotation.region = input.region
                annotation.text = input.text
                annotation.color = input.color
                annotation.tone = input.tone
                RouteResult.Ok(annotation.toDto())
            }

            if (result is RouteResult.Ok) state.show.fixtures.promptBookChanged()
            respondRouteResult(result)
        }
    }

    // DELETE /{projectId}/prompt-book/annotations/{annotationId}
    delete<PromptBookAnnotationResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.parent.projectId,
            "Cannot modify prompt book annotations - not current project",
        ) { project ->
            val found = transaction(state.database) {
                val book = project.promptBook ?: return@transaction false
                val annotation = DaoPromptBookAnnotation.findById(resource.annotationId)
                    ?.takeIf { it.promptBook.id == book.id }
                    ?: return@transaction false
                annotation.delete()
                true
            }

            if (found) {
                state.show.fixtures.promptBookChanged()
                call.respond(HttpStatusCode.NoContent)
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Annotation not found"))
            }
        }
    }

    // POST /{projectId}/prompt-book/bookmarks - Add a bookmark
    post<PromptBookBookmarksResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.projectId,
            "Cannot modify prompt book bookmarks - not current project",
        ) { project ->
            val input = call.receive<BookmarkRequest>().tidy()
            val result: RouteResult<PromptBookBookmarkDto> = transaction(state.database) {
                val book = project.promptBook
                    ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Prompt book not found")
                input.check(book.pageCount)?.let { return@transaction RouteResult.Error(HttpStatusCode.BadRequest, it) }
                RouteResult.Ok(DaoPromptBookBookmark.new { promptBook = book; write(input) }.toDto())
            }
            if (result is RouteResult.Ok) {
                state.show.fixtures.promptBookChanged()
                call.respond(HttpStatusCode.Created, result.value)
            } else {
                respondRouteResult(result)
            }
        }
    }

    // PUT /{projectId}/prompt-book/bookmarks - The whole outline in one write: a row naming an id
    // updates that bookmark, any other is added, and every bookmark not named goes.
    put<PromptBookBookmarksResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.projectId,
            "Cannot modify prompt book bookmarks - not current project",
        ) { project ->
            val request = call.receive<ReplaceBookmarksRequest>()
            val rows = request.bookmarks.map { it.tidy() }
            val result: RouteResult<List<PromptBookBookmarkDto>> = transaction(state.database) {
                val book = project.promptBook
                    ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Prompt book not found")
                if (request.ifEmpty && !book.bookmarks.empty()) {
                    return@transaction RouteResult.Error(HttpStatusCode.Conflict, "The prompt book already has bookmarks")
                }
                rows.withIndex().firstNotNullOfOrNull { (i, row) -> row.check(book.pageCount)?.let { "bookmarks[$i]: $it" } }
                    ?.let { return@transaction RouteResult.Error(HttpStatusCode.BadRequest, it) }
                val existing = book.bookmarks.associateBy { it.id.value }
                rows.mapNotNull { it.id }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.firstOrNull()?.let {
                    return@transaction RouteResult.Error(HttpStatusCode.BadRequest, "bookmark $it is named twice")
                }
                rows.mapNotNull { it.id }.firstOrNull { it !in existing }?.let {
                    return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Bookmark $it not found")
                }
                val kept = rows.mapNotNull { it.id }.toSet()
                existing.values.filter { it.id.value !in kept }.forEach { it.delete() }
                rows.forEach { row ->
                    row.id?.let { existing.getValue(it).write(row) } ?: DaoPromptBookBookmark.new { promptBook = book; write(row) }
                }
                historyLabel(if (rows.isEmpty()) "Bookmarks cleared" else "Bookmarks set (${rows.size})")
                RouteResult.Ok(bookmarksOf(book))
            }
            if (result is RouteResult.Ok) state.show.fixtures.promptBookChanged()
            respondRouteResult(result)
        }
    }

    // PUT /{projectId}/prompt-book/bookmarks/{bookmarkId} - Rename, re-kind, relabel or move a bookmark
    put<PromptBookBookmarkResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.parent.projectId,
            "Cannot modify prompt book bookmarks - not current project",
        ) { project ->
            val input = call.receive<BookmarkRequest>().tidy()
            val result: RouteResult<PromptBookBookmarkDto> = transaction(state.database) {
                val book = project.promptBook
                    ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Prompt book not found")
                input.check(book.pageCount)?.let { return@transaction RouteResult.Error(HttpStatusCode.BadRequest, it) }
                val bookmark = DaoPromptBookBookmark.findById(resource.bookmarkId)?.takeIf { it.promptBook.id == book.id }
                    ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Bookmark not found")
                val moved = bookmark.page != input.page || bookmark.y != input.y
                val renamed = bookmark.title != input.title || bookmark.kind != input.kind || bookmark.label != input.label
                if (moved && !renamed) historyLabel("Bookmark “${bookmark.title}” moved")
                bookmark.write(input)
                RouteResult.Ok(bookmark.toDto())
            }
            if (result is RouteResult.Ok) state.show.fixtures.promptBookChanged()
            respondRouteResult(result)
        }
    }

    // DELETE /{projectId}/prompt-book/bookmarks/{bookmarkId}
    delete<PromptBookBookmarkResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.parent.projectId,
            "Cannot modify prompt book bookmarks - not current project",
        ) { project ->
            val found = transaction(state.database) {
                val book = project.promptBook ?: return@transaction false
                val bookmark = DaoPromptBookBookmark.findById(resource.bookmarkId)?.takeIf { it.promptBook.id == book.id }
                    ?: return@transaction false
                bookmark.delete()
                true
            }
            if (found) {
                state.show.fixtures.promptBookChanged()
                call.respond(HttpStatusCode.NoContent)
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Bookmark not found"))
            }
        }
    }

    // POST /{projectId}/prompt-book/bookmarks/{bookmarkId}/marker - *Add as stack marker* (prompt-book
    // navigation plan D4): 201 with the marker added, 200 with the one already there, 409 with no cue after.
    post<PromptBookBookmarkMarkerResource> { resource ->
        val bookmarkId = resource.parent.bookmarkId
        withCurrentProject(
            state,
            resource.parent.parent.parent.projectId,
            "Cannot add stack markers - not current project",
        ) { project ->
            val request = call.receive<BookmarkMarkerRequest>()
            val outcomes = when (val result = placeBookmarkMarkers(state, project, listOf(bookmarkId), request.stackId)) {
                is RouteResult.Error -> return@withCurrentProject call.respond(result.status, ErrorResponse(result.message))
                is RouteResult.Ok -> result.value
            }
            when (val outcome = outcomes.single()) {
                is BookmarkMarkers.Placed ->
                    call.respond(if (outcome.added) HttpStatusCode.Created else HttpStatusCode.OK, outcome.toDto())
                is BookmarkMarkers.NoCueAfter ->
                    call.respond(HttpStatusCode.Conflict, ErrorResponse(outcome.refusal()))
            }
        }
    }

    // POST /{projectId}/prompt-book/bookmarks/markers - *Add as stack marker* for several bookmarks in one
    // write, as Contents does for a kind: each placed, found already there, or named as having no cue after.
    post<PromptBookBookmarkMarkersResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.parent.projectId,
            "Cannot add stack markers - not current project",
        ) { project ->
            val request = call.receive<BookmarkMarkersRequest>()
            if (request.bookmarkIds.isEmpty()) {
                return@withCurrentProject call.respond(HttpStatusCode.BadRequest, ErrorResponse("bookmarkIds is empty"))
            }
            val outcomes = when (val result = placeBookmarkMarkers(state, project, request.bookmarkIds.distinct(), request.stackId)) {
                is RouteResult.Error -> return@withCurrentProject call.respond(result.status, ErrorResponse(result.message))
                is RouteResult.Ok -> result.value
            }
            call.respond(
                BookmarkMarkersResponse(
                    markers = outcomes.filterIsInstance<BookmarkMarkers.Placed>().map { it.toDto() },
                    noCueAfter = outcomes.filterIsInstance<BookmarkMarkers.NoCueAfter>()
                        .map { BookmarkMarkerMissDto(it.bookmarkId, it.title, it.refusal()) },
                ),
            )
        }
    }

    // GET /{projectId}/prompt-book/text - The book's script as the desk read it (prompt-book
    // navigation plan D1), or why not yet: never waits for extraction, and asking starts it.
    get<PromptBookTextResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val book = transaction(state.database) { project.promptBook?.let { it.scriptHash to it.pageCount } }
            if (book == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Prompt book not found"))
                return@withProject
            }
            val (hash, pageCount) = book
            when (val text = state.scriptText.state(project.uuid.toString(), hash, pageCount)) {
                is ScriptTextState.Ready -> {
                    val etag = "\"text-v${text.index.version}-$hash\""
                    // The URL names no hash, so the answer is revalidated rather than kept.
                    call.response.header(HttpHeaders.CacheControl, "no-cache")
                    call.response.header(HttpHeaders.ETag, etag)
                    if (matchesIfNoneMatch(call.request.headers.getAll(HttpHeaders.IfNoneMatch), etag)) {
                        call.respond(HttpStatusCode.NotModified)
                        return@withProject
                    }
                    // The index is served as stored, inside its envelope, never decoded and re-encoded.
                    val body = """{"state":"READY","scriptHash":"$hash","index":""" + Files.readString(text.file) + "}"
                    call.respondText(body, ContentType.Application.Json)
                }
                ScriptTextState.Building -> {
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    call.response.header(HttpHeaders.RetryAfter, "2")
                    call.respond(HttpStatusCode.Accepted, PromptBookTextStatusDto(text.wire, hash, "Reading the script…"))
                }
                ScriptTextState.ScriptMissing -> {
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    call.respond(PromptBookTextStatusDto(text.wire, hash, "The script PDF is not on this desk"))
                }
                is ScriptTextState.Unreadable -> {
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    call.respond(PromptBookTextStatusDto(text.wire, hash, "The desk could not read the script's text: ${text.reason}"))
                }
            }
        }
    }

    // POST /{projectId}/prompt-book/scripts - Upload a script PDF (raw bytes)
    post<PromptBookScriptsResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.projectId,
            "Cannot upload prompt book scripts - not current project",
        ) { project ->
            // Bounded read: never buffer more than the cap + 1 sentinel byte.
            val bytes = call.receiveChannel().readBuffer(MAX_SCRIPT_BYTES + 1L).readByteArray()
            if (bytes.isEmpty()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Empty upload"))
                return@withCurrentProject
            }
            if (bytes.size > MAX_SCRIPT_BYTES) {
                call.respond(
                    HttpStatusCode.PayloadTooLarge,
                    ErrorResponse("Script PDF exceeds the ${MAX_SCRIPT_BYTES / (1024 * 1024)}MB limit"),
                )
                return@withCurrentProject
            }
            // Magic-byte check, not extension: identity is content, and users upload
            // renamed/exported files. "%PDF-" is the required PDF header.
            if (bytes.size < 5 || !bytes.copyOfRange(0, 5).contentEquals("%PDF-".toByteArray())) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Not a PDF file"))
                return@withCurrentProject
            }

            val hash = RecordHasher.sha256Hex(bytes)
            val path = promptScriptPath(state, project.uuid.toString(), hash)
            if (!path.exists()) {
                Files.createDirectories(path.parent)
                // Write via temp + atomic move so a crash mid-write can't leave a
                // truncated file answering to a valid content hash.
                val tmp = Files.createTempFile(path.parent, ".upload-", ".tmp")
                try {
                    Files.write(tmp, bytes)
                    Files.move(tmp, path, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                } finally {
                    Files.deleteIfExists(tmp)
                }
            }

            state.scriptText.request(project.uuid.toString(), hash)
            call.respond(HttpStatusCode.Created, ScriptUploadResponse(hash, bytes.size.toLong()))
        }
    }

    // GET /{projectId}/prompt-book/scripts/{hash} - Serve a script PDF
    get<PromptBookScriptResource> { resource ->
        withProject(state, resource.parent.parent.projectId) { project ->
            if (!SCRIPT_HASH_REGEX.matches(resource.hash)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid script hash"))
                return@withProject
            }
            val path = promptScriptPath(state, project.uuid.toString(), resource.hash)
            if (!path.exists()) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Script not found"))
                return@withProject
            }
            // Content-addressed: the bytes for a hash can never change.
            call.response.header(HttpHeaders.CacheControl, "public, max-age=31536000, immutable")
            call.respondFile(path.toFile())
        }
    }
}

private fun validatePromptBookInput(input: NewPromptBook): String? {
    if (!SCRIPT_HASH_REGEX.matches(input.scriptHash)) return "scriptHash must be 64 lowercase hex characters (SHA-256)"
    if (input.pageCount < 1) return "pageCount must be at least 1"
    if (input.coverPages < 0 || input.coverPages >= input.pageCount) {
        return "coverPages must be between 0 and pageCount - 1"
    }
    return null
}

private fun validateAnnotationInput(input: AnnotationRequest, pageCount: Int): String? {
    if (PromptBookAnnotationKind.entries.none { it.name == input.kind }) {
        return "kind must be one of ${PromptBookAnnotationKind.entries.joinToString { it.name }}"
    }
    if (input.tone != null && PromptBookNoteTone.entries.none { it.name == input.tone }) {
        return "tone must be one of ${PromptBookNoteTone.entries.joinToString { it.name }}"
    }
    return checkPromptBookRegion(input.region, pageCount)
}

private fun DaoPromptBook.toDetails(isCurrentProject: Boolean): PromptBookDetails {
    val anchors = anchors.toList()
    val cueByEntry = anchorCueIds(anchors)
    return PromptBookDetails(
        scriptHash = scriptHash,
        scriptFileName = scriptFileName,
        pageCount = pageCount,
        coverPages = coverPages,
        // A marker's anchor has no cue to name, so the book lists cue entries' anchors only.
        anchors = anchors.mapNotNull { anchor -> cueByEntry[anchor.entryId]?.let { anchor.toDto(it) } },
        annotations = annotations.map { it.toDto() },
        bookmarks = bookmarksOf(this),
        canEdit = isCurrentProject,
    )
}

/**
 * [bookmarkIds]' stack markers in [project], in one transaction and one show-history entry; the stacks
 * a marker joined are told and their holds restamped. Refused whole when a bookmark or the stack is not
 * the book's.
 */
private fun placeBookmarkMarkers(
    state: State,
    project: DaoProject,
    bookmarkIds: List<Int>,
    stackId: Int?,
): RouteResult<List<BookmarkMarkers.Outcome>> {
    val result = transaction(state.database) {
        val book = project.promptBook
            ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Prompt book not found")
        val byId = book.bookmarks.associateBy { it.id.value }
        val bookmarks = bookmarkIds.map {
            byId[it] ?: return@transaction RouteResult.Error(HttpStatusCode.NotFound, "Bookmark $it not found")
        }
        val placed = try {
            BookmarkMarkers.place(book, bookmarks, stackId)
        } catch (e: BookmarkMarkers.StackRefused) {
            return@transaction RouteResult.Error(HttpStatusCode.BadRequest, e.message)
        }
        BookmarkMarkers.label(placed.outcomes)?.let(::historyLabel)
        RouteResult.Ok(placed)
    }
    val placed = when (result) {
        is RouteResult.Error -> return result
        is RouteResult.Ok -> result.value
    }
    if (placed.positions.isNotEmpty()) {
        state.show.cueStackManager.holds.restampEntries(placed.positions)
        state.show.fixtures.cueStackListChanged()
    }
    return RouteResult.Ok(placed.outcomes)
}

private fun BookmarkMarkers.Placed.toDto() =
    BookmarkMarkerDto(bookmarkId, title, added, stackId, stackName, markerEntryId, beforeEntryId)

private fun BookmarkMarkers.NoCueAfter.refusal(): String =
    "No cue is anchored after “$title”" + (stackName?.let { " in $it" } ?: "") + ", so there is nowhere to put its marker"

/** [book]'s bookmarks in script order. Inside a transaction. */
internal fun bookmarksOf(book: DaoPromptBook): List<PromptBookBookmarkDto> {
    val all = book.bookmarks.toList()
    val byId = all.associateBy { it.id.value }
    return BookmarkSections.ordered(all.map { it.mark() }).map { byId.getValue(it.id).toDto() }
}

internal fun DaoPromptBookBookmark.mark() =
    BookmarkSections.Mark(id.value, PromptBookBookmarkKind.valueOf(kind), page, y)

private fun DaoPromptBookBookmark.toDto() = PromptBookBookmarkDto(
    id = id.value,
    kind = kind,
    title = title,
    label = label,
    page = page,
    y = y,
)

private fun DaoPromptBookBookmark.write(input: BookmarkRequest) {
    kind = input.kind
    title = input.title
    label = input.label
    page = input.page
    y = input.y
}

/** The title and label trimmed, an empty label none, the kind upper-case. */
private fun BookmarkRequest.tidy() =
    copy(kind = kind.trim().uppercase(), title = title.trim(), label = label?.trim()?.takeIf { it.isNotEmpty() })

private fun BookmarkRequest.check(pageCount: Int): String? = checkPromptBookBookmark(kind, title, label, page, y, pageCount)

/**
 * Each anchor's entry's cue, keyed by entry id, in one query rather than an entry load per anchor.
 * A marker's entry has no cue and is absent.
 */
private fun anchorCueIds(anchors: List<DaoPromptBookAnchor>): Map<Int, Int> {
    val entryIds = anchors.map { it.entryId }.distinct()
    if (entryIds.isEmpty()) return emptyMap()
    return DaoCueStackEntries.select(DaoCueStackEntries.id, DaoCueStackEntries.cue)
        .where { DaoCueStackEntries.id inList entryIds }
        .mapNotNull { row -> row[DaoCueStackEntries.cue]?.let { row[DaoCueStackEntries.id].value to it.value } }
        .toMap()
}

/** Cue entry [entryId] of a stack of [project] — never a marker's — or null. Inside a transaction. */
private fun cueEntryOf(project: DaoProject, entryId: Int): DaoCueStackEntry? =
    DaoCueStackEntry.findById(entryId)?.takeIf { !it.isMarker && it.cueId != null && it.stack.project.id == project.id }

private fun DaoPromptBookAnchor.toDto(cueId: Int) = PromptBookAnchorDto(
    cueId = cueId,
    entryId = entryId,
    region = region,
    label = label,
)

private fun DaoPromptBookAnnotation.toDto() = PromptBookAnnotationDto(
    id = id.value,
    kind = kind,
    region = region,
    text = text,
    color = color,
    tone = tone,
)

// ─── Resources ──────────────────────────────────────────────────────────

@Resource("/{projectId}/prompt-book")
data class ProjectPromptBookResource(val projectId: String)

@Resource("/{projectId}/cue-locations")
data class ProjectCueLocationsResource(val projectId: String)

@Resource("/anchors/{entryId}")
data class PromptBookAnchorResource(val parent: ProjectPromptBookResource, val entryId: Int)

@Resource("/annotations")
data class PromptBookAnnotationsResource(val parent: ProjectPromptBookResource)

@Resource("/{annotationId}")
data class PromptBookAnnotationResource(val parent: PromptBookAnnotationsResource, val annotationId: Int)

@Resource("/bookmarks")
data class PromptBookBookmarksResource(val parent: ProjectPromptBookResource)

@Resource("/{bookmarkId}")
data class PromptBookBookmarkResource(val parent: PromptBookBookmarksResource, val bookmarkId: Int)

@Resource("/marker")
data class PromptBookBookmarkMarkerResource(val parent: PromptBookBookmarkResource)

@Resource("/markers")
data class PromptBookBookmarkMarkersResource(val parent: PromptBookBookmarksResource)

@Resource("/text")
data class PromptBookTextResource(val parent: ProjectPromptBookResource)

@Resource("/scripts")
data class PromptBookScriptsResource(val parent: ProjectPromptBookResource)

@Resource("/{hash}")
data class PromptBookScriptResource(val parent: PromptBookScriptsResource, val hash: String)

// ─── DTOs ──────────────────────────────────────────────────────────────

@Serializable
data class NewPromptBook(
    val scriptHash: String,
    val pageCount: Int,
    val scriptFileName: String? = null,
    /** Leading front-matter (cover/title) pages before the script's printed page 1. */
    val coverPages: Int = 0,
)

@Serializable
data class PromptBookDetails(
    val scriptHash: String,
    val scriptFileName: String?,
    val pageCount: Int,
    /** Leading front-matter (cover/title) pages before the script's printed page 1. */
    val coverPages: Int,
    val anchors: List<PromptBookAnchorDto>,
    val annotations: List<PromptBookAnnotationDto>,
    /** In script order. */
    val bookmarks: List<PromptBookBookmarkDto> = emptyList(),
    val canEdit: Boolean,
)

/** A point on the script naming an act, scene or number. `page` counts from 0, as a rect's. */
@Serializable
data class PromptBookBookmarkDto(
    val id: Int,
    val kind: String,
    val title: String,
    val label: String? = null,
    val page: Int,
    val y: Double,
)

@Serializable
data class BookmarkRequest(
    val kind: String,
    val title: String,
    val label: String? = null,
    val page: Int,
    val y: Double,
    /** On the whole-outline write only: the bookmark this row updates. */
    val id: Int? = null,
)

@Serializable
data class ReplaceBookmarksRequest(
    val bookmarks: List<BookmarkRequest>,
    /** Refuse the write (409) when the book has any bookmark: an import that must delete none. */
    val ifEmpty: Boolean = false,
)

@Serializable
data class BookmarkMarkerRequest(
    /** The stack to put the marker in; absent, the stack of the first cue anchored after the bookmark. */
    val stackId: Int? = null,
)

@Serializable
data class BookmarkMarkersRequest(
    val bookmarkIds: List<Int>,
    val stackId: Int? = null,
)

/** A bookmark's stack marker: [added] now, or already directly before [beforeEntryId]. */
@Serializable
data class BookmarkMarkerDto(
    val bookmarkId: Int,
    val title: String,
    val added: Boolean,
    val stackId: Int,
    val stackName: String,
    val markerEntryId: Int,
    val beforeEntryId: Int,
)

@Serializable
data class BookmarkMarkerMissDto(val bookmarkId: Int, val title: String, val message: String)

@Serializable
data class BookmarkMarkersResponse(
    val markers: List<BookmarkMarkerDto>,
    /** The bookmarks with no cue anchored after them, which have no marker. */
    val noCueAfter: List<BookmarkMarkerMissDto>,
)

@Serializable
data class PromptBookAnchorDto(
    val cueId: Int,
    /** The stack entry the anchor marks (cue model plan D4) — what the anchor routes name. */
    val entryId: Int,
    val region: List<PromptBookRectDto>,
    val label: String? = null,
)

/**
 * A cue's reading position in the project's prompt book, reduced from its anchor (a
 * follower's, its head's) to the earliest rect (topmost on the lowest page). Consumed by the Run view;
 * the frontend formats these coordinates into "top of p. 9"-style labels.
 */
@Serializable
data class CueLocationDto(
    val cueId: Int,
    /** The entry at this position: an anchored one, or a follower at its head's. A shared cue has one per place. */
    val entryId: Int,
    val page: Int,
    val y: Double,
)

@Serializable
data class PromptBookAnnotationDto(
    val id: Int,
    val kind: String,
    val region: List<PromptBookRectDto>,
    val text: String? = null,
    val color: String? = null,
    val tone: String? = null,
)

@Serializable
data class UpsertAnchorRequest(
    val region: List<PromptBookRectDto>,
    val label: String? = null,
)

@Serializable
data class AnnotationRequest(
    val kind: String,
    val region: List<PromptBookRectDto>,
    val text: String? = null,
    val color: String? = null,
    val tone: String? = null,
)

/**
 * `GET …/prompt-book/text` when the index is not ready: `BUILDING` (202), `SCRIPT_MISSING` or
 * `UNREADABLE`. A ready answer is `{state: "READY", scriptHash, index}`, the index as stored.
 */
@Serializable
data class PromptBookTextStatusDto(
    val state: String,
    val scriptHash: String,
    val message: String,
)

@Serializable
data class ScriptUploadResponse(
    val scriptHash: String,
    val sizeBytes: Long,
)

/** Whether an `If-None-Match` header names [etag]: a list, a weak `W/` tag or `*` (RFC 9110 §13.1.2). */
internal fun matchesIfNoneMatch(headers: List<String>?, etag: String): Boolean =
    headers.orEmpty().flatMap { it.split(',') }.map { it.trim() }.any { it == "*" || it.removePrefix("W/") == etag.removePrefix("W/") }
