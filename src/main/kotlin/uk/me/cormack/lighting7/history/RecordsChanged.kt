package uk.me.cormack.lighting7.history

import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.sync.RecordFolders
import uk.me.cormack.lighting7.sync.RecordImage
import uk.me.cormack.lighting7.sync.RecordKey
import uk.me.cormack.lighting7.sync.jsonObjectOrNull
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** One record a commit changed: [id] is its row, and [fields] the parts of a [Kind.CHANGED] one that moved. */
data class ChangedRecord(
    val folder: String,
    val id: Int,
    val uuid: UUID,
    val kind: Kind,
    val fields: Set<String> = emptySet(),
    /** The cue a layer, effect, row, trigger or entry belongs to. */
    val cueId: Int? = null,
    /** The stack an entry belongs to. */
    val stackId: Int? = null,
) {
    enum class Kind { ADDED, REMOVED, CHANGED }
}

/**
 * What a door's commits changed in one project. [everything] where that is too much to name, or the history
 * could not follow it; [projectId] is null where it cannot be told. [changeId] is the id [window] gave the
 * change, while the desk has yet to answer it.
 */
data class RecordsChanged(
    val projectId: Int?,
    val everything: Boolean,
    val records: List<ChangedRecord> = emptyList(),
    val window: String? = null,
    val changeId: String? = null,
)

/**
 * Tells the open windows what each commit changed. A commit made inside a door — a request, a frame, a tool
 * call, a surface input or an OSC message — is held until the door is done, so the rig, the Looks and the
 * palettes the desk keeps in memory have caught up when a window reads again, and one gesture's commits
 * are one message. A commit from anywhere else is told at once.
 */
class RecordAnnouncements {
    private val listeners = CopyOnWriteArrayList<(RecordsChanged) -> Unit>()

    /** Calls [listener] with every message from now on; the result stops it. */
    fun listen(listener: (RecordsChanged) -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    /** Runs [block], [origin]'s door, and tells what it changed once it ends, however it ends. */
    inline fun <T> whileOpen(origin: WriteOrigin, block: () -> T): T {
        open(origin)
        try {
            return block()
        } finally {
            close(origin)
        }
    }

    @PublishedApi
    internal fun open(origin: WriteOrigin) {
        origin.held = Held()
    }

    @PublishedApi
    internal fun close(origin: WriteOrigin) {
        origin.held?.let { send(origin, it.close(), answered = it.answered) }
    }

    /** Tells what [origin]'s door has changed so far, as its answer goes out. */
    fun answering(origin: WriteOrigin) {
        val held = origin.held ?: return
        send(origin, held.take(), answered = held.answered)
        held.answered = true
    }

    internal fun say(changed: RecordsChanged, origin: WriteOrigin?) {
        if (changed.records.isEmpty() && !changed.everything) return
        val door = generateSequence(origin) { it.outer }.firstOrNull { it.held?.add(changed) == true }
        if (door == null) tell(changed.copy(window = generateSequence(origin) { it.outer }.firstNotNullOfOrNull { it.window }))
    }

    private fun send(origin: WriteOrigin, changes: List<RecordsChanged>, answered: Boolean) {
        for (changed in merged(changes)) tell(changed.copy(window = origin.window, changeId = origin.changeId.takeUnless { answered }))
    }

    private fun tell(changed: RecordsChanged) {
        for (listener in listeners) {
            try {
                listener(changed)
            } catch (e: Exception) {
                log.warn("Could not tell a window what a commit changed", e)
            }
        }
    }

    /** The messages waiting for one door to finish. */
    internal class Held {
        private var waiting: MutableList<RecordsChanged>? = mutableListOf()

        @Volatile
        var answered = false

        /** False once the door is closed, for a commit by something it set off. */
        @Synchronized
        fun add(changed: RecordsChanged): Boolean = waiting?.add(changed) == true

        @Synchronized
        fun take(): List<RecordsChanged> = waiting.orEmpty().toList().also { waiting?.clear() }

        @Synchronized
        fun close(): List<RecordsChanged> = waiting.orEmpty().also { waiting = null }
    }

    companion object {
        private val log = LoggerFactory.getLogger(RecordAnnouncements::class.java)

        /** Past this many records, reading everything again costs a window no more. */
        const val MOST_RECORDS = 200

        /** [changes] as one message a project, each record once with what became of it over them all. */
        internal fun merged(changes: List<RecordsChanged>): List<RecordsChanged> {
            changes.firstOrNull { it.everything && it.projectId == null }?.let { return listOf(it) }
            return changes.groupBy { it.projectId }.mapNotNull { (projectId, all) ->
                val records = LinkedHashMap<Pair<String, UUID>, ChangedRecord>()
                for (next in all.flatMap { it.records }) {
                    val key = next.folder to next.uuid
                    val held = records[key]
                    val now = if (held == null) next else held.then(next)
                    if (now == null) records -= key else records[key] = now
                }
                if (all.any { it.everything } || records.size > MOST_RECORDS) return@mapNotNull RecordsChanged(projectId, everything = true)
                RecordsChanged(projectId, everything = false, records.values.toList()).takeIf { records.isNotEmpty() }
            }
        }

        /** This and then [next], of one record: null for one made and taken away. */
        private fun ChangedRecord.then(next: ChangedRecord): ChangedRecord? = when {
            kind == ChangedRecord.Kind.ADDED && next.kind == ChangedRecord.Kind.REMOVED -> null
            kind == ChangedRecord.Kind.ADDED -> next.copy(kind = ChangedRecord.Kind.ADDED, fields = emptySet())
            kind == ChangedRecord.Kind.REMOVED && next.kind == ChangedRecord.Kind.ADDED -> next.copy(kind = ChangedRecord.Kind.CHANGED)
            next.kind == ChangedRecord.Kind.CHANGED && (fields.isNotEmpty() && next.fields.isNotEmpty()) -> next.copy(fields = fields + next.fields)
            next.kind == ChangedRecord.Kind.CHANGED -> next.copy(fields = emptySet())
            else -> next
        }

        /** [changes] of [projectId] by name, the cues and stacks they belong to found in [records] as they stood. */
        internal fun of(projectId: Int, changes: List<Change>, records: Map<RecordKey, RecordImage>): RecordsChanged {
            if (changes.size > MOST_RECORDS) return RecordsChanged(projectId, everything = true)
            val written = changes.associateBy { it.key }
            fun rowOf(folder: String, uuid: String?): Int? {
                val key = RecordKey(folder, runCatching { UUID.fromString(uuid) }.getOrNull() ?: return null)
                return written[key]?.rowId ?: records[key]?.rowId
            }
            return RecordsChanged(
                projectId, everything = false,
                changes.map { change ->
                    val before = change.before?.jsonObjectOrNull()
                    val after = change.after?.jsonObjectOrNull()
                    val now = after ?: before
                    fun text(field: String) = (now?.get(field) as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ChangedRecord(
                        folder = change.key.tableName,
                        id = change.rowId,
                        uuid = change.key.uuid,
                        kind = when {
                            change.before == null -> ChangedRecord.Kind.ADDED
                            change.after == null -> ChangedRecord.Kind.REMOVED
                            else -> ChangedRecord.Kind.CHANGED
                        },
                        fields = if (before == null || after == null) emptySet()
                        else (before.keys + after.keys).filterTo(sortedSetOf()) { before[it] != after[it] },
                        cueId = rowOf(RecordFolders.CUES, text("cueUuid")),
                        stackId = rowOf(RecordFolders.CUE_STACKS, text("cueStackUuid")),
                    )
                },
            )
        }
    }
}
