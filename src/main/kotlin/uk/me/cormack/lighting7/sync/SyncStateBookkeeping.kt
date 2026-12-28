package uk.me.cormack.lighting7.sync

import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.revwalk.RevWalk
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.DaoSyncConfigs
import uk.me.cormack.lighting7.models.DaoSyncState
import uk.me.cormack.lighting7.models.DaoSyncStates
import uk.me.cormack.lighting7.state.DbLane
import uk.me.cormack.lighting7.sync.dto.FormatVersionJson
import java.util.concurrent.ConcurrentHashMap

/**
 * The project's `sync_state` rows: the last tree this install and the remote agreed on, one
 * `(hash, isDeleted)` per record. That tree is the three-way diff's base and the snapshot's tombstone
 * source, so a project that has synced and has no rows is not "nothing agreed yet" but a hole: every
 * record both sides hold with different content is a conflict ([ThreeWayDiff]'s `base == null`
 * arm) and a local deletion writes no tombstone ([SnapshotEngine]).
 *
 * The rows are read on [DbLane.syncRead], and only what changed is written.
 */
internal object SyncStateBookkeeping {

    private val logger = LoggerFactory.getLogger(SyncStateBookkeeping::class.java)

    private class Row(val id: Int, val key: RecordKey, val sha: String, val stored: SnapshotMeta)

    /** [projectId]'s rows as the three-way diff's base ([RowReader.read]). */
    fun readMeta(database: Database, projectId: Int, repo: Repository): Map<RecordKey, SnapshotMeta> {
        val reader = RowReader(repo)
        return DbLane.syncRead { transaction(database) { rowsOf(projectId) } }.associate { it.key to reader.read(it) }
    }

    /**
     * Bring [projectId]'s rows to the tree at [sha]: afterwards [readMeta] answers what it would had every
     * row been written there. Only the rows that read otherwise are written, so the rest keep the commit
     * they were last written at.
     */
    fun bootstrapAt(database: Database, projectId: Int, repo: Repository, sha: String) {
        val rows = DbLane.syncRead { transaction(database) { rowsOf(projectId) } }
        val snapshots = RecordHasher.fromRef(repo, sha)
        val reader = RowReader(repo)
        val standing = rows.associateBy { it.key }
        val changed = snapshots.filter { (key, snap) -> standing[key]?.let { reader.agrees(it, snap.toMeta()) } != true }
        val stale = rows.filter { it.key in changed || it.key !in snapshots }.map { it.id }
        if (changed.isEmpty() && stale.isEmpty()) return

        transaction(database) {
            // [seedIfMissing] may have written an older commit's rows since none were read.
            if (rows.isEmpty()) DaoSyncStates.deleteWhere { project eq projectId }
            stale.chunked(DELETE_BATCH).forEach { ids -> DaoSyncStates.deleteWhere { id inList ids } }
            writeRows(projectId, sha, changed)
        }
    }

    /**
     * Whether an earlier run ended with [projectId] and the remote agreed on [sha], so that a run which finds
     * them still there has no rows to look at.
     */
    fun isRecordedAt(database: Database, projectId: Int, sha: String): Boolean =
        DbLane.syncRead { transaction(database) { watermarkOf(projectId) == sha && hasRows(projectId) } }

    /**
     * Bring the rows and the watermark up to [mergeBase] when it is past the watermark, as it is after a push
     * whose answer was lost; answers whether they moved. Never back: a run that found both sides alike agreed on
     * a commit the remote's history lacks, so a merge base can be the older.
     */
    fun catchUpTo(database: Database, projectId: Int, repo: Repository, mergeBase: String): Boolean {
        val watermark = watermark(database, projectId)
        if (watermark == mergeBase || watermark != null && !JGitClient.isInHistoryOf(repo, watermark, mergeBase)) return false
        bootstrapAt(database, projectId, repo, mergeBase)
        transaction(database) {
            DaoSyncConfig.find { DaoSyncConfigs.project eq projectId }.firstOrNull()?.lastSyncedSha = mergeBase
        }
        return true
    }

    /** The commit [projectId] and the remote last agreed on, if any. */
    fun watermark(database: Database, projectId: Int): String? =
        DbLane.syncRead { transaction(database) { watermarkOf(projectId) } }

    /** Must be called inside a transaction, as must [rowsOf]. */
    private fun hasRows(projectId: Int): Boolean = !DaoSyncState.find { DaoSyncStates.project eq projectId }.empty()

    private fun rowsOf(projectId: Int): List<Row> = DaoSyncStates.selectAll().where { DaoSyncStates.project eq projectId }.map {
        Row(
            it[DaoSyncStates.id].value,
            RecordKey(it[DaoSyncStates.targetTable], it[DaoSyncStates.recordUuid]),
            it[DaoSyncStates.lastSyncedSha],
            SnapshotMeta(it[DaoSyncStates.lastSyncedHash], it[DaoSyncStates.lastSyncedIsDeleted]),
        )
    }

    /** The keys of [projectId]'s rows, tombstones among them. */
    fun keysOf(database: Database, projectId: Int): Set<RecordKey> =
        DbLane.syncRead { transaction(database) { rowsOf(projectId).mapTo(mutableSetOf()) { it.key } } }

    /** `sync_configs.lastSyncedSha`, if it names a commit. Must be called inside a transaction. */
    private fun watermarkOf(projectId: Int): String? =
        DaoSyncConfig.find { DaoSyncConfigs.project eq projectId }.firstOrNull()?.lastSyncedSha?.takeIf { it.isNotBlank() }

    /** One row per record in [snapshots], all at [sha]. Must be called inside a transaction. */
    private fun writeRows(projectId: Int, sha: String, snapshots: Map<RecordKey, RecordSnapshot>) {
        val project = DaoProject.findById(projectId) ?: return
        DaoSyncStates.batchInsert(snapshots.entries, shouldReturnGeneratedValues = false) { (key, snap) ->
            this[DaoSyncStates.project] = project.id
            this[DaoSyncStates.targetTable] = key.tableName
            this[DaoSyncStates.recordUuid] = key.uuid
            this[DaoSyncStates.lastSyncedSha] = sha
            this[DaoSyncStates.lastSyncedHash] = snap.hash
            this[DaoSyncStates.lastSyncedIsDeleted] = snap.isDeleted
        }
    }

    /**
     * What a row says of its record.
     *
     * A row last written at a commit older than [LegacyNames.SURFACE_GRAMMAR_FORMAT_VERSION] — the
     * newest version that moved a record's words — may hold the hash an older desk took of the record's
     * raw bytes, which no longer match what [RecordHasher] takes of the same record in today's words;
     * so its hash is taken again from that commit's file, and a record nobody touched since reads as
     * unchanged on both sides rather than as a conflict.
     */
    private class RowReader(private val repo: Repository) {
        private val held = HashMap<String, Boolean>()
        private val olderFormat = HashMap<String, Boolean>()

        fun read(row: Row): SnapshotMeta {
            if (row.stored.isDeleted || RecordHasher.isMultiFileTable(row.key.tableName) || !isOlderFormat(row.sha)) return row.stored
            return (listOf(row.key.tableName) + LegacyNames.oldFolders(row.key.tableName))
                .firstNotNullOfOrNull { folder ->
                    runCatching { JGitClient.readBlob(repo, row.sha, "$folder/${row.key.uuid}.json") }.getOrNull()
                }
                ?.let { SnapshotMeta(RecordHasher.recordHash(row.key.tableName, it), isDeleted = false) }
                ?: row.stored
        }

        /**
         * Whether [row] may stay as it is for a record that is now [meta]. Its commit must still be in the
         * repo, since a later format may need the record's file from there.
         */
        fun agrees(row: Row, meta: SnapshotMeta): Boolean =
            row.stored == meta && held.getOrPut(row.sha) { commitExists(repo, row.sha) } && read(row) == meta

        private fun isOlderFormat(sha: String) = olderFormat.getOrPut(sha) {
            runCatching { JGitClient.readBlob(repo, sha, "formatVersion.json") }.getOrNull()
                ?.let { runCatching { canonicalDecode(FormatVersionJson.serializer(), it).formatVersion }.getOrNull() }
                ?.let { it < LegacyNames.SURFACE_GRAMMAR_FORMAT_VERSION } ?: false
        }
    }

    /**
     * Seed the rows from `sync_configs.lastSyncedSha` when the project has none. That watermark
     * names the last agreed tree on every path that sets it — the clone a remote project was
     * imported from, the remote tip a pull-only run kept, the HEAD a push or merge left — so it
     * is exactly what a bootstrap there would have recorded.
     *
     * The repair for a project imported before [CloudSyncImporter] seeded its rows: until its
     * first sync that reached a terminal bootstrap it had none, and a pull-only desk whose
     * every run ended local-ahead never got any. Runs before a snapshot derives tombstones.
     * A watermark the working tree lacks (a re-created repo) seeds nothing.
     */
    fun seedIfMissing(database: Database, projectId: Int, repo: Repository) {
        val watermark = DbLane.syncRead {
            transaction(database) { if (hasRows(projectId)) null else watermarkOf(projectId) }
        } ?: return
        if (!commitExists(repo, watermark)) {
            // Once per project and watermark: a snapshot runs on every auto-sync tick.
            if (warnedMissing.add(projectId to watermark)) {
                logger.warn(
                    "Project {} has no sync_state and its last-synced commit {} is not in the working tree; " +
                        "its next diverged sync has no base.",
                    projectId, watermark,
                )
            }
            return
        }
        val snapshots = RecordHasher.fromRef(repo, watermark)
        // Insert only while still empty, in the transaction that checks: the manual snapshot route
        // does not hold the sync engine's project lock, so a sync may have bootstrapped meanwhile,
        // at a newer commit this older watermark must not overwrite.
        val seeded = transaction(database) {
            if (hasRows(projectId)) return@transaction false
            writeRows(projectId, watermark, snapshots)
            true
        }
        // A watermark tree with no records seeds nothing and is walked again next time; say so only
        // when rows were written.
        if (seeded && snapshots.isNotEmpty()) {
            logger.info("Seeded sync_state for project {} from its last-synced commit {}", projectId, watermark)
        }
    }

    /** Rows deleted per statement, within SQLite's limit on parameters. */
    private const val DELETE_BATCH = 500

    private val warnedMissing: MutableSet<Pair<Int, String>> = ConcurrentHashMap.newKeySet()

    private fun commitExists(repo: Repository, sha: String): Boolean = runCatching {
        val id = repo.resolve(sha) ?: return false
        RevWalk(repo).use { it.parseCommit(id) }
        true
    }.getOrDefault(false)
}
