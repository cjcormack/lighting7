package uk.me.cormack.lighting7.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.eclipse.jgit.lib.Repository
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.history.RecordLabeler
import uk.me.cormack.lighting7.history.RecordRestorer
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.DaoSyncConfigs
import uk.me.cormack.lighting7.models.ProjectKind
import uk.me.cormack.lighting7.plugins.CloudSyncWaitingOutMessage
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.dto.FormatVersionJson
import uk.me.cormack.lighting7.sync.dto.ProjectJson
import uk.me.cormack.lighting7.sync.dto.VenueVersionJson
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Other desks' changes that wait while a show is on (`docs/sync-engineering.md` §"Changes that wait"): how many
 * there are for each project and which desks they came from, counted from git after each run and at start, and
 * said on the cloud-sync stream; and, for *Sync now*'s dialog, what each one is and what it would move on stage.
 *
 * Read from git alone, as the last fetch left the remote's branch and tags: nothing here holds the writer.
 */
class WaitingChanges(private val state: State) {
    private val workingTree = SyncWorkingTree(state)
    private val counted = ConcurrentHashMap<Int, Counted>()
    private val counting = ConcurrentHashMap<Int, Mutex>()

    /** What waits for [projectId], as last counted. */
    fun of(projectId: Int): WaitingSummary = counted[projectId]?.summary ?: WaitingSummary.NONE

    /** The projects with something waiting. */
    fun projectsWaiting(): Set<Int> = counted.filterValues { it.summary.count > 0 }.keys

    /**
     * Count [projectId] again, and say so if it moved. Nothing waits while no show is on, except what the show's end
     * has yet to take ([ShowEndSync.owes]). One project's counts run one at a time, so a later count always lands last.
     */
    suspend fun recount(projectId: Int) = withContext(Dispatchers.IO) {
        counting.computeIfAbsent(projectId) { Mutex() }.withLock {
            val summary = try {
                if (state.showOn.isOn() || state.showEndSync.owes(projectId)) count(projectId) else Counted.NONE
            } catch (e: Exception) {
                logger.warn("Could not count what waits for project {}", projectId, e)
                return@withLock
            }
            val was = counted.put(projectId, summary)?.summary ?: WaitingSummary.NONE
            if (was != summary.summary) {
                state.emitCloudSyncEvent(CloudSyncWaitingOutMessage(projectId, summary.summary.count, summary.summary.from))
            }
        }
    }

    /** Count every project with a repo again: at start, and when the show ends ([ShowEndSync.showEnded]). */
    suspend fun recountAll() {
        val ids = transaction(state.database) {
            DaoSyncConfig.all().filter { !it.repoUrl.isNullOrBlank() }.map { it.project.id.value }
        }
        for (id in ids + counted.keys) recount(id)
    }

    private fun count(projectId: Int): Counted {
        val (kind, uuid) = transaction(state.database) { DaoProject.findById(projectId)?.let { it.kind to it.uuid } } ?: return Counted.NONE
        val branch = branchOf(projectId) ?: return Counted.NONE
        val path = workingTree.pathFor(uuid)
        if (!Files.exists(path)) return Counted.NONE
        val repo = JGitClient.open(path) ?: return Counted.NONE
        return repo.use {
            when (kind) {
                ProjectKind.VENUE -> {
                    val waiting = VenueRepoSync.waitingVersions(state, it, projectId)
                    val from = waiting.keys.mapNotNull { n -> JGitClient.authorOf(it, VenueRepoSync.remoteTagRef(n)) }
                    Counted(WaitingSummary(waiting.size, desks(from)), null, null)
                }
                ProjectKind.VENUE_VERSION -> Counted.NONE
                else -> {
                    val head = JGitClient.head(it)?.sha ?: return@use Counted.NONE
                    val remote = it.resolve(remoteRef(branch))?.name ?: return@use Counted.NONE
                    counted[projectId]?.takeIf { c -> c.head == head && c.remote == remote }?.let { c -> return@use c }
                    val changes = subjects(it, head, remote, changes(it, head, remote))
                    val from = if (changes.isEmpty()) emptyList() else desks(JGitClient.authorsBetween(it, head, remote))
                    Counted(WaitingSummary(changes.size, from), head, remote)
                }
            }
        }
    }

    /** The names of the desks behind [authors], this desk left out. */
    private fun desks(authors: List<Pair<String, String>>): List<String> {
        val mine = transaction(state.database) { DaoInstall.all().firstOrNull()?.uuid?.toString()?.take(8) }
        return authors.filter { (_, email) -> mine == null || email != "$mine@${SnapshotEngine.INSTALL_EMAIL_DOMAIN}" }
            .map { it.first }.filter { it.isNotBlank() }.distinct()
    }

    /**
     * What *Take them now* would bring into [projectId], each record named, and what it would move on the live stage;
     * with an open conflict session, under its choices so far. Its [WaitingReviewDto.token] is what
     * `POST …/sync/run?take=true&expect=` and `POST …/sync/apply?take=true&expect=` hold the change to.
     */
    suspend fun review(projectId: Int): WaitingReviewDto = withContext(Dispatchers.IO) {
        val showOn = state.showOn.isOn()
        inRepo(projectId, WaitingReviewDto.empty(showOn)) { repo, kind, branch ->
            if (kind == ProjectKind.VENUE) return@inRepo venueReview(repo, projectId, showOn)
            val head = JGitClient.head(repo)?.sha ?: return@inRepo WaitingReviewDto.empty(showOn)
            val remote = repo.resolve(remoteRef(branch))?.name ?: return@inRepo WaitingReviewDto.empty(showOn)
            val changes = underChoices(projectId, changes(repo, head, remote))
            if (changes.isEmpty()) return@inRepo WaitingReviewDto.empty(showOn)
            val subjects = subjects(repo, head, remote, changes)
            val targets = changes.filter { c -> c.key.tableName != SyncDispositions.PROJECT_FOLDER }.associate { c -> c.key to c.incoming }
            val restorer = RecordRestorer(state)
            val wholeShow = needsWholeImport(repo, head, remote)
            WaitingReviewDto(
                count = subjects.size,
                from = desks(JGitClient.authorsBetween(repo, head, remote)),
                showOn = showOn,
                token = tokenOf(changes),
                kinds = kindsOf(subjects),
                moves = restorer.movesFor(projectId, targets, namingFixtures = false),
                fixtures = restorer.fixturesReloading(projectId, targets),
                reloadsShow = wholeShow,
                mayHoldGo = wholeShow || changes.size > SLOW_ABOVE,
            )
        }
    }

    /** [review]'s token for [projectId] as git and its conflict session stand now. */
    fun currentToken(projectId: Int): String = inRepo(projectId, tokenOf(emptyList())) { repo, kind, branch ->
        if (kind == ProjectKind.VENUE) return@inRepo venueTokenOf(VenueRepoSync.waitingVersions(state, repo, projectId))
        val head = JGitClient.head(repo)?.sha ?: return@inRepo tokenOf(emptyList())
        val remote = repo.resolve(remoteRef(branch))?.name ?: return@inRepo tokenOf(emptyList())
        tokenOf(underChoices(projectId, changes(repo, head, remote)))
    }

    private fun <T> inRepo(projectId: Int, none: T, block: (Repository, ProjectKind, String) -> T): T {
        val (kind, uuid) = transaction(state.database) { DaoProject.findById(projectId)?.let { it.kind to it.uuid } }
            ?: throw SyncException(SyncErrorCode.REPO_URL_MISSING, "Project $projectId not found.")
        val branch = branchOf(projectId) ?: throw SyncException(SyncErrorCode.REPO_URL_MISSING, "No repository is attached to this project.")
        val path = workingTree.pathFor(uuid)
        val repo = (if (Files.exists(path)) JGitClient.open(path) else null) ?: return none
        return repo.use { block(it, kind, branch) }
    }

    private fun venueReview(repo: Repository, venueId: Int, showOn: Boolean): WaitingReviewDto {
        val waiting = VenueRepoSync.waitingVersions(state, repo, venueId)
        if (waiting.isEmpty()) return WaitingReviewDto.empty(showOn)
        val from = desks(waiting.keys.mapNotNull { JGitClient.authorOf(repo, VenueRepoSync.remoteTagRef(it)) })
        return WaitingReviewDto(
            count = waiting.size,
            from = from,
            showOn = showOn,
            token = venueTokenOf(waiting),
            kinds = listOf(
                WaitingKindDto(
                    folder = "versions", noun = "version", plural = "versions",
                    records = waiting.values.map { v ->
                        WaitingRecordDto("v${v.number}", "v${v.number} “${v.note}”" + (v.publishedBy?.let { " by $it" } ?: ""), WaitingChange.ADDED)
                    },
                ),
            ),
            moves = emptyList(),
            fixtures = emptyList(),
            reloadsShow = false,
            mayHoldGo = false,
        )
    }

    /** [changes] as an open conflict session's choices leave them: one kept as this desk has it does not come in. */
    private fun underChoices(projectId: Int, changes: List<Change>): List<Change> {
        val choices = transaction(state.database) {
            ConflictSession.findActive(projectId)?.let { session ->
                ConflictSession.listConflicts(session).associate { RecordKey(it.tableName, it.recordUuid) to (it.resolution to it.manualValueJson) }
            }
        } ?: return changes
        return changes.mapNotNull { change ->
            val (resolution, manual) = choices[change.key] ?: return@mapNotNull change
            when (resolution) {
                ConflictResolution.LOCAL.name -> null
                ConflictResolution.MANUAL.name -> manual?.let { change.copy(incoming = RecordImage(it, NO_ROW, RecordHasher.sha256Hex(it))) } ?: change
                else -> change
            }
        }
    }

    /**
     * Whether taking the remote would replace the whole show rather than put it in record by record: the take's
     * merge, approximated as HEAD's tree with every file the remote changed since the merge base as the remote has it,
     * compared with HEAD's records as the take compares it with this desk's snapshot.
     */
    private fun needsWholeImport(repo: Repository, head: String, remote: String): Boolean {
        val scratch = Files.createTempDirectory("lighting7-waiting-")
        return try {
            val theirs = JGitClient.walkTree(repo, remote)
            val then = JGitClient.mergeBase(repo, head, remote)?.let { JGitClient.walkTree(repo, it) }.orEmpty()
            val merged = HashMap(JGitClient.walkTree(repo, head))
            for (path in theirs.keys + then.keys) {
                val now = theirs[path]
                if (now == then[path]) continue
                if (now == null) merged.remove(path) else merged[path] = now
            }
            for ((relPath, content) in merged) {
                val target = scratch.resolve(relPath)
                Files.createDirectories(target.parent)
                Files.writeString(target, content)
            }
            val format = JGitClient.readBlob(repo, remote, "formatVersion.json")
                ?.let { canonicalDecode(FormatVersionJson.serializer(), it).formatVersion }
            PulledChanges.between(CommittedShow.at(repo, head), scratch, format) == null
        } catch (e: Exception) {
            logger.info("The waiting changes cannot be compared record by record: {}", e.message)
            true
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    private fun branchOf(projectId: Int): String? = transaction(state.database) {
        DaoSyncConfig.find { DaoSyncConfigs.project eq projectId }.firstOrNull()?.takeIf { !it.repoUrl.isNullOrBlank() }?.branch
    }

    private class Counted(val summary: WaitingSummary, val head: String?, val remote: String?) {
        companion object {
            val NONE = Counted(WaitingSummary.NONE, null, null)
        }
    }

    /** One record another desk changed: as the remote has it ([incoming], null when it takes it away) and as this desk does. */
    internal data class Change(val key: RecordKey, val incoming: RecordImage?, val held: RecordImage?)

    companion object {
        private val logger = LoggerFactory.getLogger(WaitingChanges::class.java)

        private const val NO_ROW = -1

        /**
         * Above this many records, taking them by hand may hold the writer past 100 ms, so a GO may wait. 10 changed
         * cues held it 44 to 95 ms, and 100 held it 217 to 419 ms.
         */
        const val SLOW_ABOVE = 10

        private fun remoteRef(branch: String) = "refs/remotes/${RemoteSyncEngine.REMOTE_NAME}/$branch"

        /**
         * The records [theirs] changed since it and [ours] last shared a commit, that [ours] does not already hold as
         * [theirs] does; `project.json` as one. This desk's own unsent work is never among them, nor are log records.
         */
        internal fun changes(repo: Repository, ours: String, theirs: String): List<Change> {
            if (ours == theirs) return emptyList()
            val base = JGitClient.mergeBase(repo, ours, theirs)
            if (base == theirs) return emptyList()
            val mine = RecordHasher.fromRef(repo, ours)
            val incoming = RecordHasher.fromRef(repo, theirs)
            val then = base?.let { RecordHasher.fromRef(repo, it) }.orEmpty()
            val out = ArrayList<Change>()
            for (key in incoming.keys + then.keys) {
                if (key.tableName in RecordFolders.LOGS) continue
                val now = incoming[key]?.toMeta()
                if (ThreeWayDiff.disagreement(then[key]?.toMeta(), now) == null) continue
                if (ThreeWayDiff.disagreement(mine[key]?.toMeta(), now) == null) continue
                out += Change(key, incoming[key]?.live(), mine[key]?.live())
            }
            fun projectAt(sha: String?) = sha?.let { JGitClient.readBlob(repo, it, "project.json") }
            fun ProjectJson.comparable() = copy(fxLibrary = null)
            fun decoded(json: String?) = json?.let { runCatching { canonicalDecode(ProjectJson.serializer(), it).comparable() }.getOrNull() }
            val theirsJson = projectAt(theirs)
            val theirsProject = decoded(theirsJson)
            if (theirsJson != null && theirsProject != null && theirsProject != decoded(projectAt(base)) && theirsProject != decoded(projectAt(ours))) {
                val oursJson = projectAt(ours)
                out += Change(
                    RecordKey(SyncDispositions.PROJECT_FOLDER, UUID.fromString(theirsProject.uuid)),
                    RecordImage(theirsJson, NO_ROW, RecordHasher.sha256Hex(theirsJson)),
                    oursJson?.let { RecordImage(it, NO_ROW, RecordHasher.sha256Hex(it)) },
                )
            }
            return out
        }

        private fun RecordSnapshot.live(): RecordImage? = if (isDeleted) null else PulledChanges.imageOf(this)

        /**
         * [changes] as the operator counts them: a stack entry is its cue's place when its cue changed too, and
         * otherwise a change to its stack, which it joins.
         */
        internal fun subjects(repo: Repository, ours: String, theirs: String, changes: List<Change>): List<Change> {
            val keys = changes.mapTo(HashSet()) { it.key }
            val stacks = LinkedHashSet<RecordKey>()
            val own = changes.filter { c ->
                if (c.key.tableName != RecordFolders.CUE_STACK_ENTRIES) return@filter true
                val entry = (c.incoming ?: c.held)?.let { runCatching { canonicalJson.parseToJsonElement(it.json).jsonObject }.getOrNull() }
                fun keyOf(field: String, folder: String) = (entry?.get(field) as? JsonPrimitive)?.content
                    ?.let { runCatching { RecordKey(folder, UUID.fromString(it)) }.getOrNull() }
                if (keyOf("cueUuid", RecordFolders.CUES)?.let { it in keys } == true) return@filter false
                val stack = keyOf("cueStackUuid", RecordFolders.CUE_STACKS) ?: return@filter true
                if (stack !in keys) stacks += stack
                false
            }
            if (stacks.isEmpty()) return own
            val mine = RecordHasher.fromRef(repo, ours)
            val incoming = RecordHasher.fromRef(repo, theirs)
            return own + stacks.map { Change(it, incoming[it]?.live(), mine[it]?.live()) }
        }

        /** What a take is held to: each record that waits, as the remote has it. */
        internal fun tokenOf(changes: List<Change>): String = hashOf(changes.map { "${it.key.tableName}/${it.key.uuid}" to it.incoming?.hash })

        private fun hashOf(entries: List<Pair<String, String?>>): String =
            RecordHasher.sha256Hex(entries.sortedBy { it.first }.joinToString("\n") { "${it.first}=${it.second ?: "-"}" })

        internal fun venueTokenOf(waiting: Map<Int, VenueVersionJson>): String =
            hashOf(waiting.map { (n, v) -> "v$n" to "${v.publishedAt} ${v.note}" })

        private fun kindsOf(changes: List<Change>): List<WaitingKindDto> {
            val order = ProjectExporter.FOLDERS.withIndex().associate { (i, folder) -> folder to i }
            return changes.groupBy { it.key.tableName }.entries
                .sortedWith(compareBy({ order[it.key] ?: -1 }, { it.key }))
                .map { (folder, list) ->
                    val (noun, plural) = RecordLabeler.nouns(folder)
                    WaitingKindDto(
                        folder = folder, noun = noun, plural = plural,
                        records = list.map { c ->
                            val change = when {
                                c.incoming == null -> WaitingChange.REMOVED
                                c.held == null -> WaitingChange.ADDED
                                else -> WaitingChange.CHANGED
                            }
                            WaitingRecordDto(c.key.uuid.toString(), RecordLabeler.name(c.key, c.incoming ?: c.held), change)
                        }.sortedWith(compareBy({ it.label }, { it.uuid })),
                    )
                }
        }
    }
}

/** How many of other desks' changes wait for one project, and the desks they came from. */
@Serializable
data class WaitingSummary(val count: Int, val from: List<String>) {
    companion object {
        val NONE = WaitingSummary(0, emptyList())
    }
}

@Serializable
enum class WaitingChange { ADDED, CHANGED, REMOVED }

@Serializable
data class WaitingRecordDto(val uuid: String, val label: String, val change: WaitingChange)

/** One kind of record that waits, in the exporter's folder order, its records by label. */
@Serializable
data class WaitingKindDto(val folder: String, val noun: String, val plural: String, val records: List<WaitingRecordDto>)

/**
 * `GET …/sync/waiting/review`: what *Take them now* would bring in and what it would move on stage. [moves] is what
 * undo's confirm would name, with a running stack that would stop and a held cue that would go, the fixtures left to
 * [fixtures], which names those that would reload; [reloadsShow] that the whole show would be imported and reloaded;
 * [mayHoldGo] that a GO may wait behind it.
 */
@Serializable
data class WaitingReviewDto(
    val count: Int,
    val from: List<String>,
    val showOn: Boolean,
    val token: String,
    val kinds: List<WaitingKindDto>,
    val moves: List<String>,
    val fixtures: List<String>,
    val reloadsShow: Boolean,
    val mayHoldGo: Boolean,
) {
    companion object {
        fun empty(showOn: Boolean) = WaitingReviewDto(
            count = 0, from = emptyList(), showOn = showOn, token = WaitingChanges.tokenOf(emptyList()),
            kinds = emptyList(), moves = emptyList(), fixtures = emptyList(), reloadsShow = false, mayHoldGo = false,
        )
    }
}

/** `GET …/sync/waiting`: the count on the Sync tab and the show's home. */
@Serializable
data class WaitingCountDto(val count: Int, val from: List<String>, val showOn: Boolean)
