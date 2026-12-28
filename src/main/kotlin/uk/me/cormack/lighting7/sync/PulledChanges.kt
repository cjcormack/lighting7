package uk.me.cormack.lighting7.sync

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.history.HistoryService
import uk.me.cormack.lighting7.models.CueStackEntryKind
import uk.me.cormack.lighting7.models.ProjectKind
import uk.me.cormack.lighting7.routes.canonicalCueNumber
import uk.me.cormack.lighting7.sync.dto.CueStackEntryJson
import uk.me.cormack.lighting7.sync.dto.ProjectJson
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * What a pulled or merged tree changes in the show this desk last committed: [targets] is each record that
 * differs as the tree holds it, null for one it takes away, `project.json` among them. Empty where the tree
 * holds only this desk's own work.
 */
internal class PulledChanges private constructor(val targets: Map<RecordKey, RecordImage?>) {

    /** The uuids it takes away. */
    val leaving: Set<UUID> = targets.filterValues { it == null }.keys.mapTo(HashSet()) { it.uuid }

    /** Whether [json], a record of [folder], names one it takes away, or sits in a prompt book it takes away. */
    fun leavesDangling(folder: String, json: String): Boolean = when {
        leaving.isEmpty() || folder !in HistoryService.LINKING_FOLDERS -> false
        folder in RecordFolders.PROMPT_BOOK_CHILDREN && targets.any { (key, image) -> key.tableName == RecordFolders.PROMPT_BOOKS && image == null } -> true
        else -> UUIDS.findAll(json).any { runCatching { UUID.fromString(it.value) }.getOrNull() in leaving }
    }

    companion object {
        private val log = LoggerFactory.getLogger(PulledChanges::class.java)

        private val UUIDS = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

        /**
         * The changes from [then] to the tree in [incoming], or null where they cannot go in record by record
         * and the whole tree must be imported: [incomingFormat], the format the other desk wrote, is not
         * this desk's; the project is not a show, or its pin or origin moved; or a record the tree keeps
         * names one it takes away.
         */
        fun between(then: CommittedShow, incoming: Path, incomingFormat: Int?): PulledChanges? {
            fun whole(why: String): PulledChanges? {
                log.info("The pulled changes need the whole show imported: {}", why)
                return null
            }
            if (incomingFormat != SUPPORTED_FORMAT_VERSION) return whole("they were written in format v$incomingFormat")
            val was = then.projectJson?.let { canonicalDecode(ProjectJson.serializer(), it) } ?: return whole("this desk's commit has no project.json")
            val projectFile = incoming.resolve("project.json")
            if (!Files.exists(projectFile)) return whole("they hold no project.json")
            val now = canonicalDecode(ProjectJson.serializer(), Files.readString(projectFile))
            if (now.kind != ProjectKind.SHOW || now.fxLibrary != null) return whole("the project is not a show in today's words")
            if (now.rigIdentity() != was.rigIdentity()) return whole("the show's venue moved")

            val records = RecordHasher.fromDir(incoming).filterValues { !it.isDeleted }
            val targets = HashMap<RecordKey, RecordImage?>()
            for (key in then.records.keys + records.keys) {
                if (then.records[key] != records[key]?.hash) targets[key] = records[key]?.let(::imageOf)
            }
            if (now != was) {
                val json = canonicalEncode(ProjectJson.serializer(), now)
                targets[RecordKey(SyncDispositions.PROJECT_FOLDER, UUID.fromString(now.uuid))] = RecordImage(json, NO_ROW, RecordHasher.sha256Hex(json))
            }
            if (targets.keys.any { it.tableName == RecordFolders.CUE_STACK_ENTRIES }) {
                for (key in clashingEntries(records)) targets.getOrPut(key) { imageOf(records.getValue(key)) }
            }
            targets.keys.firstOrNull { it.tableName !in PULLABLE_FOLDERS }?.let { return whole("this desk has no ${it.tableName} records") }

            val changes = PulledChanges(targets)
            records.values.firstOrNull { record -> record.files.values.any { changes.leavesDangling(record.key.tableName, it) } }
                ?.let { return whole("${it.key} names a record they take away") }
            return changes
        }

        private fun ProjectJson.rigIdentity() =
            listOf(uuid, kind, venueUuid, venueVersion, venueRepo, detachedFromVenueUuid, detachedFromVersion)

        /** Every entry sharing an explicit cue number with another in its stack, which the import must see together to settle. */
        private fun clashingEntries(records: Map<RecordKey, RecordSnapshot>): List<RecordKey> =
            records.values.filter { it.key.tableName == RecordFolders.CUE_STACK_ENTRIES }
                .mapNotNull { record ->
                    val entry = canonicalDecode(CueStackEntryJson.serializer(), imageOf(record).json)
                    val number = entry.cueNumber?.takeIf { it.isNotEmpty() && entry.kind != CueStackEntryKind.MARKER.name }?.let(::canonicalCueNumber)
                    number?.let { (entry.cueStackUuid to it) to record.key }
                }
                .groupBy({ it.first }, { it.second }).values.filter { it.size > 1 }.flatten()

        /** [record] as [MapSink] would hold it, in today's words; it has no row of its own. */
        internal fun imageOf(record: RecordSnapshot): RecordImage {
            val folder = record.key.tableName
            if (!RecordHasher.isMultiFileTable(folder)) {
                return RecordImage(LegacyNames.record(folder, record.files.values.single()), NO_ROW, record.hash)
            }
            val meta = canonicalJson.parseToJsonElement(record.files.entries.single { it.key.endsWith(".meta.json") }.value).jsonObject
            val body = record.files.entries.single { it.key.endsWith(".kts") }.value
            return RecordImage(canonicalEncode(JsonElement.serializer(), JsonObject(meta + ("body" to JsonPrimitive(body)))), NO_ROW, record.hash)
        }

        private const val NO_ROW = -1
    }
}
