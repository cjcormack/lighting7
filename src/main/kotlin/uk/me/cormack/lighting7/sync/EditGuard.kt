package uk.me.cormack.lighting7.sync

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.eclipse.jgit.lib.Repository
import uk.me.cormack.lighting7.history.HistoryService
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.state.State
import java.nio.file.Files
import java.nio.file.Path

/** A show as one commit holds it — each live record's hash, and `project.json` — to compare the database with. */
internal class CommittedShow(val records: Map<RecordKey, String>, val projectJson: String?) {
    companion object {
        fun at(repo: Repository, sha: String): CommittedShow = of(repo, sha, RecordHasher.fromRef(repo, sha))

        /** As [at], for a caller that already holds the [snapshots] of [sha]. */
        fun of(repo: Repository, sha: String, snapshots: Map<RecordKey, RecordSnapshot>) = CommittedShow(
            records = snapshots.filterValues { !it.isDeleted }.mapValues { it.value.hash },
            projectJson = JGitClient.readBlob(repo, sha, "project.json"),
        )

        /**
         * [image]'s hash as git holds the record once committed: a script's body with its line endings as
         * the working tree's `eol=lf` stores them, which [RecordHasher] hashes. Every other record is JSON,
         * whose strings escape a carriage return, so its hash is the image's own.
         */
        fun hashOf(key: RecordKey, image: RecordImage): String {
            if (key.tableName != "scripts") return image.hash
            val obj = canonicalJson.parseToJsonElement(image.json).jsonObject
            val body = obj["body"]?.jsonPrimitive?.content ?: return image.hash
            if ('\r' !in body) return image.hash
            val meta = canonicalEncode(JsonElement.serializer(), JsonObject(obj - "body"))
            return RecordHasher.sha256Hex(meta + "\n" + body.replace("\r\n", "\n"))
        }
    }
}

/** The show was edited after the snapshot a sync is importing over; its import has changed nothing. */
internal class EditLanded : RuntimeException("The show was edited since the sync's snapshot")

/**
 * Keeps one sync run's imports from writing over an edit made while it runs. Each try calls [startTry]
 * before its snapshot reads the show, and each import calls [check] inside its own transaction. A try that
 * meets an edit starts again from a new snapshot, which holds the edit, until [metEdit] says to give up.
 *
 * It also says whether the run imports at all ([waits]): with [take] it does whatever is running, and with [expect]
 * only while what waits has that token ([WaitingChanges]).
 */
internal class EditGuard(
    private val state: State,
    private val projectId: Int,
    private val take: Boolean = false,
    expect: String? = null,
) {
    /** The token a take is held to; none without [take]. */
    val expect: String? = expect.takeIf { take }

    private val exporter = ProjectExporter(state)
    private var mark = 0L
    private var edits = 0

    /** Whether an import of this run has committed. */
    var imported = false

    /** Whether one of them replaced the whole show, which a running one must be reloaded for. */
    var importedWhole = false

    /** Whether other desks' changes wait, because a show is on and the run was not asked to take them. */
    fun waits(): Boolean = !take && state.showOn.isOn()

    fun startTry() {
        mark = state.history.writes.mark()
    }

    /** Count a try that met an edit; false once [MAX_TRIES] have. */
    fun metEdit(): Boolean = ++edits < MAX_TRIES

    /**
     * Throws [EditLanded] if the show no longer holds what [then], this try's snapshot, does. Only the
     * folders of the tables written since are read, so an undisturbed import reads nothing. What does not
     * sync (the playhead) reads as no difference.
     *
     * A log record ([RecordFolders.LOGS]) written since is no edit: it is laid over [incoming], the tree
     * about to be imported, so the import keeps it. Only one the tree changes too is an edit.
     *
     * A show that has started since is met as an edit is, so that the next try [waits].
     */
    fun check(then: CommittedShow, incoming: Path) {
        // The first statement takes the writer connection, after which every earlier commit is counted.
        val project = DaoProject.findById(projectId) ?: return
        if (waits()) throw EditLanded()
        val folders = state.history.writes.since(mark).mapNotNullTo(mutableSetOf()) { SyncDispositions.folderOf(it) }
        if (folders.isEmpty()) return
        val now = MapSink().also { exporter.exportKinds(projectId, folders, it) }.images

        val projectKey = RecordKey(SyncDispositions.PROJECT_FOLDER, project.uuid)
        now.remove(projectKey)?.let { if (it.json != then.projectJson) throw EditLanded() }
        val (logsNow, recordsNow) = now.entries.partition { it.key.tableName in RecordFolders.LOGS }
        val (logsThen, recordsThen) = then.records.entries.filter { it.key.tableName in folders }
            .partition { it.key.tableName in RecordFolders.LOGS }
        if (recordsNow.associate { it.key to CommittedShow.hashOf(it.key, it.value) } != recordsThen.associate { it.toPair() }) {
            throw EditLanded()
        }
        keepLogs(logsNow.associate { it.toPair() }, logsThen.associate { it.toPair() }, incoming)
    }

    /**
     * [check] for an import that writes only [changes], whose records stand as [now]: throws [EditLanded]
     * if one of them has been edited since [then], or a record saved since names one they take away. An
     * edit to any other record is left where it is, for the next snapshot to send.
     */
    fun check(then: CommittedShow, changes: PulledChanges, now: Map<RecordKey, RecordImage>) {
        if (waits()) throw EditLanded()
        val folders = state.history.writes.since(mark).mapNotNullTo(mutableSetOf()) { SyncDispositions.folderOf(it) }
        if (folders.isEmpty()) return
        for ((key, target) in changes.targets) {
            if (key.tableName !in folders) continue
            val held = now[key]?.let { CommittedShow.hashOf(key, it) }
            val was = if (key.tableName == SyncDispositions.PROJECT_FOLDER) then.projectJson?.let(RecordHasher::sha256Hex) else then.records[key]
            if (held != was && held != target?.hash) throw EditLanded()
        }
        val linking = folders intersect HistoryService.LINKING_FOLDERS
        if (changes.leaving.isEmpty() || linking.isEmpty()) return
        val standing = MapSink().also { exporter.exportKinds(projectId, linking, it) }.images
        if (standing.any { (key, image) -> key !in changes.targets && changes.leavesDangling(key.tableName, image.json) }) throw EditLanded()
    }

    private fun keepLogs(now: Map<RecordKey, RecordImage>, then: Map<RecordKey, String>, incoming: Path) {
        for (key in now.keys + then.keys) {
            val image = now[key]
            if (image?.hash == then[key]) continue
            val file = incoming.resolve(key.tableName).resolve("${key.uuid}.json")
            val theirs = if (Files.exists(file)) RecordHasher.recordHash(key.tableName, Files.readString(file)) else null
            if (theirs == image?.hash) continue
            if (theirs != then[key]) throw EditLanded()
            if (image == null) {
                Files.delete(file)
            } else {
                Files.createDirectories(file.parent)
                Files.writeString(file, image.json)
            }
        }
    }

    companion object {
        /** How many tries of one run may meet an edit before it gives up. */
        const val MAX_TRIES = 3
    }
}
