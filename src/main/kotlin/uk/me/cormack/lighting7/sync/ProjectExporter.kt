package uk.me.cormack.lighting7.sync

import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fixture.locate.storedLocate
import uk.me.cormack.lighting7.fixture.media.fittedMedia
import uk.me.cormack.lighting7.fixture.lantern.LanternFocus
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.dao.IntEntity
import org.jetbrains.exposed.v1.dao.with
import uk.me.cormack.lighting7.fx.ParameterInfo
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.CueMoveInDarkSettings
import uk.me.cormack.lighting7.models.MoveInDarkSettings
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.models.DaoCueSceneryRow
import uk.me.cormack.lighting7.models.DaoCueStackSceneryRow
import uk.me.cormack.lighting7.models.DaoLookSceneryRow
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoShowColour
import uk.me.cormack.lighting7.models.DaoShowColours
import uk.me.cormack.lighting7.models.DaoShowGroupOrder
import uk.me.cormack.lighting7.models.DaoShowGroupOrders
import uk.me.cormack.lighting7.models.ShowGroupOrders
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.DaoShowHide
import uk.me.cormack.lighting7.models.DaoShowParkRelease
import uk.me.cormack.lighting7.models.DaoShowParkReleases
import uk.me.cormack.lighting7.models.DaoShowHides
import uk.me.cormack.lighting7.models.DaoShowOverride
import uk.me.cormack.lighting7.models.DaoShowOverrides
import uk.me.cormack.lighting7.models.decodeFacet
import uk.me.cormack.lighting7.models.facetElement
import uk.me.cormack.lighting7.models.detachedFrom
import uk.me.cormack.lighting7.models.isVenueBound
import uk.me.cormack.lighting7.sync.dto.ShowColourJson
import uk.me.cormack.lighting7.sync.dto.ShowGroupOrderJson
import uk.me.cormack.lighting7.sync.dto.ShowHideJson
import uk.me.cormack.lighting7.sync.dto.ShowParkReleaseJson
import uk.me.cormack.lighting7.sync.dto.ShowOverrideJson
import uk.me.cormack.lighting7.venue.VenuePins
import uk.me.cormack.lighting7.routes.typedNumber
import org.jetbrains.exposed.v1.core.eq
import uk.me.cormack.lighting7.models.DaoCueEvent
import uk.me.cormack.lighting7.models.storedParamsObject
import uk.me.cormack.lighting7.models.warnMalformedBuskPad
import uk.me.cormack.lighting7.models.warnMalformedBuskRigTile
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.dto.ControlSurfaceBindingJson
import uk.me.cormack.lighting7.sync.dto.SurfaceJobJson
import uk.me.cormack.lighting7.sync.dto.CueAdHocFxJson
import uk.me.cormack.lighting7.sync.dto.CueJson
import uk.me.cormack.lighting7.sync.dto.CueStackEntryJson
import uk.me.cormack.lighting7.sync.dto.LookFxJson
import uk.me.cormack.lighting7.sync.dto.SceneryChangeJson
import uk.me.cormack.lighting7.sync.dto.CueEventJson
import uk.me.cormack.lighting7.sync.dto.CueSpeedMasterJson
import uk.me.cormack.lighting7.sync.dto.LookJson
import uk.me.cormack.lighting7.sync.dto.LookRowJson
import uk.me.cormack.lighting7.sync.dto.PaletteJson
import uk.me.cormack.lighting7.sync.dto.PaletteFxJson
import uk.me.cormack.lighting7.sync.dto.PaletteRowJson
import uk.me.cormack.lighting7.sync.dto.CueLayerJson
import uk.me.cormack.lighting7.sync.dto.CueAttributeAssignmentJson
import uk.me.cormack.lighting7.sync.dto.BuskBankJson
import uk.me.cormack.lighting7.sync.dto.BuskColumnJson
import uk.me.cormack.lighting7.sync.dto.BuskPadJson
import uk.me.cormack.lighting7.sync.dto.BuskPageJson
import uk.me.cormack.lighting7.sync.dto.BuskRigRowJson
import uk.me.cormack.lighting7.sync.dto.BuskRigTileJson
import uk.me.cormack.lighting7.sync.dto.CueSlotJson
import uk.me.cormack.lighting7.sync.dto.CueStackJson
import uk.me.cormack.lighting7.sync.dto.CueStackRigColumnJson
import uk.me.cormack.lighting7.sync.dto.CueTransitionLaneJson
import uk.me.cormack.lighting7.sync.dto.CueTriggerJson
import uk.me.cormack.lighting7.sync.dto.FixtureGroupJson
import uk.me.cormack.lighting7.sync.dto.FixtureGroupMemberJson
import uk.me.cormack.lighting7.sync.dto.FixturePatchJson
import uk.me.cormack.lighting7.sync.dto.PatchPlacementJson
import uk.me.cormack.lighting7.sync.dto.FormatVersionJson
import uk.me.cormack.lighting7.sync.dto.FxDefinitionJson
import uk.me.cormack.lighting7.sync.dto.InstallsJson
import uk.me.cormack.lighting7.sync.dto.ParkedChannelJson
import uk.me.cormack.lighting7.sync.dto.ProjectJson
import uk.me.cormack.lighting7.sync.dto.PromptBookAnchorJson
import uk.me.cormack.lighting7.sync.dto.PromptBookAnnotationJson
import uk.me.cormack.lighting7.sync.dto.PromptBookBookmarkJson
import uk.me.cormack.lighting7.sync.dto.PromptBookJson
import uk.me.cormack.lighting7.sync.dto.SpeedMasterJson
import uk.me.cormack.lighting7.sync.dto.RiggingJson
import uk.me.cormack.lighting7.sync.dto.ScriptMetaJson
import uk.me.cormack.lighting7.sync.dto.StageElementJson
import uk.me.cormack.lighting7.sync.dto.StageRegionJson
import uk.me.cormack.lighting7.sync.dto.StageViewpointJson
import uk.me.cormack.lighting7.sync.dto.ShowRunJson
import uk.me.cormack.lighting7.sync.dto.ShowRunMarkJson
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRuns
import uk.me.cormack.lighting7.models.toIsoUtc
import uk.me.cormack.lighting7.sync.dto.TombstoneJson
import uk.me.cormack.lighting7.sync.dto.UniverseConfigJson
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import uk.me.cormack.lighting7.models.CueStackEntryKind
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.innerJoin
import org.jetbrains.exposed.v1.dao.IntEntityClass
import org.jetbrains.exposed.v1.jdbc.select
import uk.me.cormack.lighting7.models.DaoBuskBank
import uk.me.cormack.lighting7.models.DaoBuskBanks
import uk.me.cormack.lighting7.models.DaoBuskColumn
import uk.me.cormack.lighting7.models.DaoBuskColumns
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.DaoBuskPads
import uk.me.cormack.lighting7.models.DaoBuskPage
import uk.me.cormack.lighting7.models.DaoBuskPages
import uk.me.cormack.lighting7.models.DaoBuskRigRow
import uk.me.cormack.lighting7.models.DaoBuskRigRows
import uk.me.cormack.lighting7.models.DaoBuskRigTile
import uk.me.cormack.lighting7.models.DaoBuskRigTiles
import uk.me.cormack.lighting7.models.DaoControlSurfaceBinding
import uk.me.cormack.lighting7.models.DaoControlSurfaceBindings
import uk.me.cormack.lighting7.models.DaoCueAdHocFx
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignments
import uk.me.cormack.lighting7.models.DaoCueEvents
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoCueLayers
import uk.me.cormack.lighting7.models.DaoCueSlot
import uk.me.cormack.lighting7.models.DaoCueSlots
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntries
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoCueStackRigColumn
import uk.me.cormack.lighting7.models.DaoCueStackRigColumns
import uk.me.cormack.lighting7.models.DaoCueStackScenery
import uk.me.cormack.lighting7.models.DaoCueStacks
import uk.me.cormack.lighting7.models.DaoCueTrigger
import uk.me.cormack.lighting7.models.DaoCueTriggers
import uk.me.cormack.lighting7.models.DaoCues
import uk.me.cormack.lighting7.models.DaoFixtureGroup
import uk.me.cormack.lighting7.models.DaoFixtureGroupMember
import uk.me.cormack.lighting7.models.DaoFixtureGroupMembers
import uk.me.cormack.lighting7.models.DaoFixtureGroups
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatchPlacement
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.DaoFxDefinition
import uk.me.cormack.lighting7.models.DaoFxDefinitions
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookFx
import uk.me.cormack.lighting7.models.DaoLookFxEntity
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoLookRows
import uk.me.cormack.lighting7.models.DaoLookScenery
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPaletteFx
import uk.me.cormack.lighting7.models.DaoPaletteFxEntity
import uk.me.cormack.lighting7.models.DaoPaletteRow
import uk.me.cormack.lighting7.models.DaoPaletteRows
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.DaoParkedChannel
import uk.me.cormack.lighting7.models.DaoParkedChannels
import uk.me.cormack.lighting7.models.DaoPromptBookAnchor
import uk.me.cormack.lighting7.models.DaoPromptBookAnchors
import uk.me.cormack.lighting7.models.DaoPromptBookAnnotation
import uk.me.cormack.lighting7.models.DaoPromptBookAnnotations
import uk.me.cormack.lighting7.models.DaoPromptBookBookmark
import uk.me.cormack.lighting7.models.DaoPromptBookBookmarks
import uk.me.cormack.lighting7.models.DaoRigging
import uk.me.cormack.lighting7.models.DaoRiggings
import uk.me.cormack.lighting7.models.DaoScript
import uk.me.cormack.lighting7.models.DaoScripts
import uk.me.cormack.lighting7.models.DaoSpeedMaster
import uk.me.cormack.lighting7.models.DaoSpeedMasters
import uk.me.cormack.lighting7.models.DaoStageElement
import uk.me.cormack.lighting7.models.DaoStageElements
import uk.me.cormack.lighting7.models.DaoStageRegion
import uk.me.cormack.lighting7.models.DaoStageRegions
import uk.me.cormack.lighting7.models.DaoStageViewpoint
import uk.me.cormack.lighting7.models.DaoStageViewpoints
import uk.me.cormack.lighting7.models.DaoSurfaceJob
import uk.me.cormack.lighting7.models.DaoSurfaceJobs
import uk.me.cormack.lighting7.models.DaoUniverseConfig
import uk.me.cormack.lighting7.models.DaoUniverseConfigs
import uk.me.cormack.lighting7.models.cueSceneryByCue
import uk.me.cormack.lighting7.models.drawable
import uk.me.cormack.lighting7.models.extraPlacementsByPatch

/**
 * Exports a project's portable graph as canonical JSON: to a folder of files ([export]), or any of
 * its record folders to a [RecordSink] ([exportKinds]) — a [MapSink] for a reader that wants the
 * records in memory. Each folder is one [RecordKind] in [KINDS].
 *
 * Layout (Phase 1, flatter than the eventual git-repo layout in `docs/plans/cloud-sync.md` —
 * future phases may re-nest cues under their stack folder for diff scoping):
 *
 * ```
 * /formatVersion.json
 * /project.json                  -- v24: `kind`, and a show's pin (`venueUuid`, `venueVersion`, `venueRepo`);
 *                                    a standalone show's origin (`detachedFromVenueUuid`, `detachedFromVersion`)
 *                                    and `inProduction`, omitted while true; v66: `curtainTime` and
 *                                    `intervalLengthMs`, omitted when unset
 * /installs.json                  -- empty in Phase 1; Phase 2 populates
 * /showHides/{uuid}.json           -- v24: a show's hides of its venue's records
 * /showOverrides/{uuid}.json       -- v24 (session 5): a show's facet overrides of venue patches
 * /showColours/{uuid}.json         -- v36: a show's recolours of venue patches and groups
 * /showGroupOrders/{uuid}.json     -- v44: a show's orders of venue groups' members
 * /showParkReleases/{uuid}.json    -- v27: a show's releases of its venue's parks
 * /cueStacks/{uuid}.json           -- includes SEPARATOR rows and show order (sortOrder)
 * /cues/{uuid}.json               -- v32: what a cue is; no stack, position, number or follow
 * /cueStackEntries/{uuid}.json    -- v32: one place in a stack's list (a cue's, or a marker)
 * /cueAttributeAssignments/{uuid}.json  -- v38: was cuePropertyAssignments/
 * /cueLayers/{uuid}.json
 * /cueAdHocFx/{uuid}.json        -- v38: was cueAdHocEffects/
 * /cueTriggers/{uuid}.json
 * /fixturePatches/{uuid}.json
 * /universeConfigs/{uuid}.json     -- omits machine-local `address` field
 * /riggings/{uuid}.json
 * /stageRegions/{uuid}.json
 * /stageElements/{uuid}.json
 * /stageViewpoints/{uuid}.json
 * /fixtureGroups/{uuid}.json       -- members embedded inline
 * /looks/{uuid}.json               -- rows and FX (`fx`) embedded inline
 * /palettes/{uuid}.json            -- v38: was templates/; rows, or one FX (`fx`), embedded inline
 * /speedMasters/{uuid}.json
 * /fxDefinitions/{uuid}.json
 * /cueSlots/{uuid}.json           -- a cue, or (v10+) a Look
 * /buskPages/{uuid}.json           -- v10+: columns, banks and pads embedded inline
 * /buskRig/{uuid}.json             -- v12+: one rig row per document, tiles embedded inline
 * /parkedChannels/{uuid}.json
 * /controlSurfaceBindings/{uuid}.json
 * /surfaceJobs/{uuid}.json
 * /showRuns/{uuid}.json            -- v66: a show's runs, marks embedded inline
 * /scripts/{uuid}.kts              -- raw script body for git-friendly diffs
 * /scripts/{uuid}.meta.json
 * /tombstones/{tableName}/{uuid}.json -- deletion markers; written by [SnapshotEngine]
 *                                       via [writeTombstones], not by [export], because
 *                                       the exporter doesn't know which records were
 *                                       just deleted.
 * ```
 */
class ProjectExporter(private val state: State) {

    /**
     * `liveKeys` is every record the exporter wrote as a live record (i.e. not a
     * tombstone — the snapshot engine writes those separately). Returning them lets
     * callers diff against `sync_state` without re-walking the export folder.
     */
    data class Result(val path: Path, val fileCount: Int, val liveKeys: Set<RecordKey>)

    /**
     * Export to [targetDir]. [knownInstalls] is the registry of peer installs already in
     * the cloud repo (read by [SnapshotEngine] from `installs.json` before the wipe step);
     * the local install is unioned in so the file accumulates every install that has ever
     * pushed. Manual export passes an empty map — the result is just the local install,
     * matching pre-Phase-8 behaviour.
     */
    fun export(
        projectId: Int,
        targetDir: Path,
        knownInstalls: Map<String, String> = emptyMap(),
        /**
         * Copy the referenced prompt-book PDFs and scene images into the folder too. Only a reader
         * of the records alone passes false, which has no use for up to a hundred megabytes of bytes
         * it never looks at.
         */
        blobs: Boolean = true,
    ): Result {
        val sink = DirSink(targetDir)
        var reconcileProjectUuid: UUID? = null
        var referencedScriptHashes: Set<String> = emptySet()
        var referencedImageHashes: Set<String> = emptySet()
        transaction(state.database) {
            val project = DaoProject.findById(projectId)
                ?: throw IllegalArgumentException("Project not found: $projectId")
            reconcileProjectUuid = project.uuid

            Files.createDirectories(targetDir)

            writeJson(targetDir.resolve("formatVersion.json"), FormatVersionJson.serializer(), FormatVersionJson())
            // installs.json is the registry of installs that have written to this repo —
            // union the peer set already on disk with the local install so the file
            // accumulates rather than overwrites. Local install always wins on key clash
            // (a renamed install should propagate its new friendlyName).
            val localInstalls = DaoInstall.all()
                .associate { it.uuid.toString() to it.friendlyName }
            val installs = knownInstalls + localInstalls
            writeJson(
                targetDir.resolve("installs.json"),
                InstallsJson.serializer(),
                InstallsJson(installs = installs),
            )

            KINDS.forEach { it.write(project, null, sink) }

            // Capture the referenced script-PDF hashes; the actual (up-to-100MB) copy
            // happens AFTER the transaction commits so it never holds the DB write lock.
            referencedScriptHashes = listOfNotNull(project.promptBook).map { it.scriptHash }.toSet()
            // Likewise the images the scene's cloths are painted with (v23).
            referencedImageHashes = SceneImageRepoSync.referencedHashes(projectId)
        }
        // Copy the referenced script PDF(s) into `promptScripts/{hash}.pdf` (raw bytes)
        // and remove orphaned ones — outside the transaction so the copy never blocks the
        // DB writer. PDFs are not records; they ride the repo as content-addressed blobs.
        reconcileProjectUuid?.takeIf { blobs }?.let {
            PromptScriptRepoSync.reconcileTree(state, it, referencedScriptHashes, targetDir)
            // And the referenced scene images into `sceneImages/{hash}.{png|jpg}`, the same way.
            SceneImageRepoSync.reconcileTree(state, it, referencedImageHashes, targetDir)
        }
        // formatVersion.json and installs.json, which are not records.
        return Result(targetDir, sink.fileCount + 2, sink.liveKeys)
    }

    /**
     * Write [projectId]'s records of [folders] — each a [RecordKind.folder] — to [sink], in one
     * transaction (the caller's, when there is one). [export] is every folder into a [DirSink].
     */
    fun exportKinds(projectId: Int, folders: Set<String>, sink: RecordSink) =
        exportRows(projectId, folders.associateWith { null }, sink)

    /**
     * Write [projectId]'s records of the folders [rows] names to [sink], as [exportKinds] does, but only
     * those read from the row ids given for their folder: null is the whole folder. An id that is no
     * record of the project's writes nothing.
     */
    fun exportRows(projectId: Int, rows: Map<String, Set<Int>?>, sink: RecordSink) {
        val unknown = rows.keys - FOLDERS
        require(unknown.isEmpty()) { "No record kind for folder(s) $unknown" }
        transaction(state.database) {
            val project = DaoProject.findById(projectId)
                ?: throw IllegalArgumentException("Project not found: $projectId")
            KINDS.filter { it.folder in rows }.forEach { it.write(project, rows[it.folder], sink) }
        }
    }

    /** Every record of [projectId], in memory. */
    fun exportRecords(projectId: Int): MapSink = MapSink().also { exportKinds(projectId, FOLDERS, it) }

    private fun <T> writeJson(path: Path, serializer: KSerializer<T>, value: T) {
        Files.writeString(path, canonicalEncode(serializer, value))
    }

    /**
     * Write a tombstone marker for each [keys] entry under
     * `[targetDir]/tombstones/{tableName}/{uuid}.json`. The body is intentionally minimal
     * and timestamp-free so the file's hash stays stable across re-snapshots — see
     * [TombstoneJson].
     */
    fun writeTombstones(targetDir: Path, keys: Collection<RecordKey>): Int {
        if (keys.isEmpty()) return 0
        val body = canonicalEncode(TombstoneJson.serializer(), TombstoneJson())
        val byTable = keys.groupBy { it.tableName }
        var count = 0
        for ((tableName, recordKeys) in byTable) {
            val sub = targetDir.resolve(RecordHasher.TOMBSTONES_DIR).resolve(tableName)
            Files.createDirectories(sub)
            for (key in recordKeys) {
                Files.writeString(sub.resolve("${key.uuid}.json"), body)
                count++
            }
        }
        return count
    }

    /**
     * One record folder of the export: [folder], and how [write] puts a project's records of it to a
     * sink, all of them or only those of the row ids it is given. [tables] are the tables its records
     * are made of, from [SyncDispositions].
     *
     * A kind reads in a fixed number of queries, however many records it writes: what a record embeds
     * or names is loaded for all of them at once ([childrenOf], `with`), never record by record.
     */
    class RecordKind(val folder: String, val write: (DaoProject, Set<Int>?, RecordSink) -> Unit) {
        val tables: Set<Table> get() = SyncDispositions.tablesOf(folder)
    }

    companion object {
        private val logger = LoggerFactory.getLogger(ProjectExporter::class.java)

        /** The rows of a table that belong to a project: all of them, or those of the ids given. */
        private fun <E : IntEntity> rowsOf(entities: IntEntityClass<E>, project: Column<EntityID<Int>>): (DaoProject, Set<Int>?) -> List<E> =
            { owner, ids -> entities.owned(project, owner.id, ids) }

        /** As [rowsOf], for the prompt book's children: a project has at most one book. */
        private fun <E : IntEntity> bookRowsOf(entities: IntEntityClass<E>, book: Column<EntityID<Int>>): (DaoProject, Set<Int>?) -> List<E> =
            { project, ids -> project.promptBook?.let { entities.owned(book, it.id, ids) }.orEmpty() }

        private fun <E : IntEntity> IntEntityClass<E>.owned(column: Column<EntityID<Int>>, owner: EntityID<Int>, ids: Set<Int>?): List<E> =
            find { if (ids == null) column eq owner else (column eq owner) and (table.id inList ids) }.toList()

        /** The rows of a child table under [owners], by owner id, in no order. */
        private fun <E : IntEntity> childrenOf(owners: Collection<IntEntity>, entities: IntEntityClass<E>, owner: Column<EntityID<Int>>): Map<Int, List<E>> =
            if (owners.isEmpty()) emptyMap()
            else entities.find { owner inList owners.map { it.id } }.groupBy { it.readValues[owner].value }

        /** A kind writing one record per entity [entities] lists, each through [mapper]. */
        private fun <E : IntEntity, J> kind(
            folder: String,
            serializer: KSerializer<J>,
            entities: (DaoProject, Set<Int>?) -> List<E>,
            uuidOf: (E) -> UUID,
            mapper: (E) -> J,
        ) = kind(folder, serializer, entities, uuidOf, {}) { e, _ -> mapper(e) }

        /** A kind whose records need rows of other tables, which [load] reads for all of them at once. */
        private fun <E : IntEntity, L, J> kind(
            folder: String,
            serializer: KSerializer<J>,
            entities: (DaoProject, Set<Int>?) -> List<E>,
            uuidOf: (E) -> UUID,
            load: (List<E>) -> L,
            mapper: (E, L) -> J,
        ) = RecordKind(folder) { project, ids, sink ->
            val rows = entities(project, ids)
            val loaded = load(rows)
            rows.forEach { e -> sink.record(folder, uuidOf(e), e.id.value, serializer, mapper(e, loaded)) }
        }

        /** A kind writing the rows [children] keeps for a project's cues, each through [mapper] with its cue's uuid. */
        private fun <E : IntEntity, J> cueChildKind(
            folder: String,
            serializer: KSerializer<J>,
            children: IntEntityClass<E>,
            cue: Column<EntityID<Int>>,
            uuidOf: (E) -> UUID,
            load: (List<E>) -> Unit = {},
            mapper: (E, String) -> J,
        ) = RecordKind(folder) { project, ids, sink ->
            val inProject = DaoCues.project eq project.id
            val rows = children.wrapRows(
                children.table.innerJoin(DaoCues, { cue }, { DaoCues.id }).select(children.table.columns)
                    .where { if (ids == null) inProject else inProject and (children.table.id inList ids) },
            ).toList()
            load(rows)
            val cueUuids = if (rows.isEmpty()) emptyMap() else {
                val cueIds = rows.mapTo(HashSet()) { it.readValues[cue] }
                DaoCues.select(DaoCues.id, DaoCues.uuid).where { DaoCues.id inList cueIds }.associate { it[DaoCues.id] to it[DaoCues.uuid].toString() }
            }
            rows.forEach { e -> sink.record(folder, uuidOf(e), e.id.value, serializer, mapper(e, cueUuids.getValue(e.readValues[cue]))) }
        }

        /** Every record folder, in the order [export] writes them. */
        val KINDS: List<RecordKind> = listOf(
            RecordKind(SyncDispositions.PROJECT_FOLDER) { project, ids, sink ->
                if (ids != null && project.id.value !in ids) return@RecordKind
                val origin = project.detachedFrom()
                sink.record(
                    SyncDispositions.PROJECT_FOLDER, project.uuid, project.id.value, ProjectJson.serializer(),
                    ProjectJson(
                        uuid = project.uuid.toString(),
                        name = project.name,
                        description = project.description,
                        stageWidthM = project.stageWidthM,
                        stageDepthM = project.stageDepthM,
                        stageHeightM = project.stageHeightM,
                        // v24: what the project is, and a show's pin with the hint naming where its venue
                        // syncs. The hint the show arrived with wins, so every desk that imported it writes
                        // the same bytes whatever it has attached; a show made here, with none, names the
                        // venue's own attached repo when this desk has one.
                        kind = project.kind,
                        venueUuid = project.venueUuid?.takeIf { project.isVenueBound }?.toString(),
                        venueVersion = project.venueVersion?.takeIf { project.isVenueBound },
                        venueRepo = project.venueUuid?.takeIf { project.isVenueBound }?.let { venueUuid ->
                            project.venueRepo ?: VenuePins.venueOf(venueUuid)?.let { VenuePins.repoHintOf(it.id.value) }
                        },
                        // A standalone show's origin (venue-attach plan D1), both or neither.
                        detachedFromVenueUuid = origin?.first?.toString(),
                        detachedFromVersion = origin?.second,
                        inProduction = project.inProduction,
                        curtainTime = project.curtainTime,
                        intervalLengthMs = project.intervalLength?.toMillis(),
                    ),
                )
            },

            // v24: a show's hides of its venue's records. Only the show's own rows travel in its
            // archive (every table below reads the project's own rows, never `RigScope`'s effective
            // rig); the hides are what it subtracts from the venue's.
            kind(
                "showHides", ShowHideJson.serializer(),
                rowsOf(DaoShowHide, DaoShowHides.project), { it.uuid },
            ) { h ->
                ShowHideJson(uuid = h.uuid.toString(), recordKind = h.recordKind, recordUuid = h.recordUuid.toString())
            },

            // v24, session 5: a show's facet overrides of venue patches. The value and base travel as the
            // facet's fields; a row whose stored text no longer parses is left out rather than written
            // as something another desk would refuse.
            kind(
                "showOverrides", ShowOverrideJson.serializer(),
                { project, ids ->
                    DaoShowOverride.owned(DaoShowOverrides.project, project.id, ids)
                        .filter { o ->
                            (decodeFacet(o.facet, o.value) != null && decodeFacet(o.facet, o.base) != null).also { ok ->
                                if (!ok) logger.warn("Export: override {} ({} of {}) does not parse as its facet; leaving it out", o.uuid, o.facet, o.recordUuid)
                            }
                        }
                },
                { it.uuid },
            ) { o ->
                ShowOverrideJson(
                    uuid = o.uuid.toString(),
                    recordUuid = o.recordUuid.toString(),
                    facet = o.facet,
                    value = facetElement(decodeFacet(o.facet, o.value)!!),
                    base = facetElement(decodeFacet(o.facet, o.base)!!),
                )
            },

            // v36: a show's recolours of venue patches and groups, as stored.
            kind(
                "showColours", ShowColourJson.serializer(),
                rowsOf(DaoShowColour, DaoShowColours.project), { it.uuid },
            ) { c ->
                ShowColourJson(uuid = c.uuid.toString(), recordUuid = c.recordUuid.toString(), colour = c.colour)
            },

            // v44: a show's orders of venue groups, as stored.
            kind(
                "showGroupOrders", ShowGroupOrderJson.serializer(),
                rowsOf(DaoShowGroupOrder, DaoShowGroupOrders.project), { it.uuid },
            ) { o ->
                ShowGroupOrderJson(
                    uuid = o.uuid.toString(),
                    groupUuid = o.groupUuid.toString(),
                    members = ShowGroupOrders.decode(o.members).map { it.toString() },
                )
            },

            kind("cueStacks", CueStackJson.serializer(), rowsOf(DaoCueStack, DaoCueStacks.project), { it.uuid }, ::StackChildren) { s, children ->
                CueStackJson(
                    uuid = s.uuid.toString(),
                    name = s.name,
                    loop = s.loop,
                    sortOrder = s.sortOrder,
                    type = s.type,
                    label = s.label,
                    scenery = children.scenery[s.id.value].orEmpty().map { it.toJson() },
                    rigColumns = children.rigColumns[s.id.value].orEmpty().map {
                        CueStackRigColumnJson(it.uuid.toString(), it.patchRow?.uuid?.toString(), it.groupRow?.uuid?.toString(), it.showHeads)
                    },
                    inRunningOrder = s.inRunningOrder,
                    releaseAtEnd = s.releaseAtEnd,
                    releaseTimeMs = s.releaseTime.toMillis(),
                    overShow = s.overShow.name,
                    continueAtEnd = s.continueAtEnd,
                ).withMoveInDark(s.moveInDarkSettings)
            },

            // v32: a cue is what a state is, never where it sits (cue model plan D2, §3.9).
            kind("cues", CueJson.serializer(), rowsOf(DaoCue, DaoCues.project), { it.uuid }, ::CueChildren) { c, children ->
                CueJson(
                    uuid = c.uuid.toString(),
                    name = c.name,
                    fadeDurationMs = c.fadeDuration?.toMillis(),
                    fadeCurve = c.fadeCurve,
                    notes = c.notes,
                    stomp = c.stomp,
                    scenery = children.scenery[c.id.value].orEmpty().map { it.toJson() },
                    events = children.events[c.id.value].orEmpty().map { it.toJson() },
                    speedMasters = c.speedMasters.map { CueSpeedMasterJson(it.speedMasterUuid, it.bpm) },
                    transition = c.transition.map { canonicalJson.encodeToJsonElement(CueTransitionLaneJson.serializer(), it.toJson()) },
                ).withMoveInDark(c.moveInDarkSettings)
            },

            // v32: each place in a stack's list is its own record, written from the entry itself, so a
            // shared or loose cue travels as it is. The number only when typed: a reader derives every
            // auto number from position (v54).
            RecordKind("cueStackEntries") { project, ids, sink ->
                val inProject = DaoCueStacks.project eq project.id
                val entries = DaoCueStackEntry.wrapRows(
                    DaoCueStackEntries.innerJoin(DaoCueStacks, { stack }, { DaoCueStacks.id }).select(DaoCueStackEntries.columns)
                        .where { if (ids == null) inProject else inProject and (DaoCueStackEntries.id inList ids) },
                ).toList().with(DaoCueStackEntry::stack, DaoCueStackEntry::cue)
                entries.forEach { e ->
                    val json = CueStackEntryJson(
                        uuid = e.uuid.toString(),
                        cueStackUuid = e.stack.uuid.toString(),
                        cueUuid = e.cue?.uuid?.toString(),
                        kind = CueStackEntryKind.MARKER.name.takeIf { e.isMarker },
                        label = e.label.takeIf { e.isMarker },
                        ordinal = e.ordinal,
                        cueNumber = e.typedNumber.takeIf { !e.isMarker },
                        autoAdvance = e.autoAdvance && !e.isMarker,
                        autoAdvanceDelayMs = e.autoAdvanceDelay?.toMillis()?.takeIf { !e.isMarker },
                    )
                    sink.record("cueStackEntries", e.uuid, e.id.value, CueStackEntryJson.serializer(), json)
                }
            },

            // A cue's children, each its own folder.
            cueChildKind(
                "cueAttributeAssignments", CueAttributeAssignmentJson.serializer(),
                DaoCueAttributeAssignment, DaoCueAttributeAssignments.cue, { it.uuid },
            ) { a, cueUuid ->
                CueAttributeAssignmentJson(
                    uuid = a.uuid.toString(),
                    cueUuid = cueUuid,
                    targetType = a.targetType,
                    targetKey = a.targetKey,
                    attribute = a.attribute,
                    value = a.value,
                    fadeDurationMs = a.fadeDuration?.toMillis(),
                    sortOrder = a.sortOrder,
                )
            },

            cueChildKind(
                "cueLayers", CueLayerJson.serializer(), DaoCueLayer, DaoCueLayers.cue, { it.uuid },
                { it.with(DaoCueLayer::look, DaoCueLayer::palette) },
            ) { l, cueUuid ->
                CueLayerJson(
                    uuid = l.uuid.toString(),
                    cueUuid = cueUuid,
                    lookUuid = l.look?.uuid?.toString(),
                    paletteUuid = l.palette?.uuid?.toString(),
                    sortOrder = l.sortOrder,
                    enabled = l.enabled,
                    targets = l.targets,
                    attributeMask = l.attributeMask,
                    blendMode = l.blendMode,
                    amount = l.amount,
                    stomp = l.stomp,
                    speedMasterUuid = l.speedMasterUuid?.toString(),
                    rateSpeedMasterUuid = l.rateSpeedMasterUuid?.toString(),
                    delayMs = l.delay?.toMillis(),
                    intervalMs = l.interval?.toMillis(),
                    randomWindowMs = l.randomWindow?.toMillis(),
                )
            },

            cueChildKind("cueAdHocFx", CueAdHocFxJson.serializer(), DaoCueAdHocFxEntity, DaoCueAdHocFx.cue, { it.uuid }) { e, cueUuid ->
                CueAdHocFxJson(
                    uuid = e.uuid.toString(),
                    cueUuid = cueUuid,
                    targetType = e.targetType,
                    targetKey = e.targetKey,
                    fxType = e.fxType,
                    family = e.family,
                    attribute = e.attribute,
                    cycle = e.cycle,
                    blendMode = e.blendMode,
                    order = e.order,
                    phaseOffset = e.phaseOffset,
                    elementMode = e.elementMode,
                    elementFilter = e.elementFilter,
                    timing = e.timing,
                    parameters = e.parameters,
                    delayMs = e.delay?.toMillis(),
                    intervalMs = e.interval?.toMillis(),
                    randomWindowMs = e.randomWindow?.toMillis(),
                    sortOrder = e.sortOrder,
                    speedMasterUuid = e.speedMasterUuid?.toString(),
                    rateSpeedMasterUuid = e.rateSpeedMasterUuid?.toString(),
                    ownBpm = e.ownBpm,
                    amount = e.amount,
                    direction = e.direction,
                    runs = e.runs,
                    spread = e.spread,
                    wings = e.wings,
                    segments = e.segments,
                    parts = e.parts,
                    spreadUnit = e.spreadUnit,
                    cycleUnit = e.cycleUnit,
                    start = e.start,
                    runUuid = e.runUuid?.toString(),
                )
            },

            cueChildKind(
                "cueTriggers", CueTriggerJson.serializer(), DaoCueTrigger, DaoCueTriggers.cue, { it.uuid },
                { it.with(DaoCueTrigger::script) },
            ) { t, cueUuid ->
                CueTriggerJson(
                    uuid = t.uuid.toString(),
                    cueUuid = cueUuid,
                    triggerType = t.triggerType,
                    scriptUuid = t.script.uuid.toString(),
                    delayMs = t.delay?.toMillis(),
                    intervalMs = t.interval?.toMillis(),
                    randomWindowMs = t.randomWindow?.toMillis(),
                    sortOrder = t.sortOrder,
                )
            },

            // A project has at most one prompt book.
            kind("promptBooks", PromptBookJson.serializer(), { project, ids -> listOfNotNull(project.promptBook?.takeIf { ids == null || it.id.value in ids }) }, { it.uuid }) { b ->
                PromptBookJson(
                    uuid = b.uuid.toString(),
                    scriptHash = b.scriptHash,
                    scriptFileName = b.scriptFileName,
                    pageCount = b.pageCount,
                    coverPages = b.coverPages,
                )
            },
            kind(
                "promptBookAnchors", PromptBookAnchorJson.serializer(),
                bookRowsOf(DaoPromptBookAnchor, DaoPromptBookAnchors.promptBook), { it.uuid },
                { it.with(DaoPromptBookAnchor::entry) },
            ) { a, _ ->
                PromptBookAnchorJson(
                    uuid = a.uuid.toString(),
                    // v32: the entry it marks (cue model plan D4).
                    entryUuid = a.entry.uuid.toString(),
                    region = a.region,
                    label = a.label,
                )
            },
            kind(
                "promptBookAnnotations", PromptBookAnnotationJson.serializer(),
                bookRowsOf(DaoPromptBookAnnotation, DaoPromptBookAnnotations.promptBook), { it.uuid },
            ) { n ->
                PromptBookAnnotationJson(
                    uuid = n.uuid.toString(),
                    kind = n.kind,
                    region = n.region,
                    text = n.text,
                    color = n.color,
                    tone = n.tone,
                )
            },
            kind(
                "promptBookBookmarks", PromptBookBookmarkJson.serializer(),
                bookRowsOf(DaoPromptBookBookmark, DaoPromptBookBookmarks.promptBook), { it.uuid },
            ) { b ->
                PromptBookBookmarkJson(
                    uuid = b.uuid.toString(),
                    kind = b.kind,
                    title = b.title,
                    label = b.label,
                    page = b.page,
                    y = b.y,
                )
            },

            kind("universeConfigs", UniverseConfigJson.serializer(), rowsOf(DaoUniverseConfig, DaoUniverseConfigs.project), { it.uuid }) { u ->
                // `address` deliberately omitted — machine-local per cloud-sync design.
                UniverseConfigJson(u.uuid.toString(), u.subnet, u.universe, u.controllerType)
            },

            kind("riggings", RiggingJson.serializer(), rowsOf(DaoRigging, DaoRiggings.project), { it.uuid }) { r ->
                RiggingJson(
                    uuid = r.uuid.toString(),
                    name = r.name,
                    kind = r.kind,
                    positionX = r.positionX,
                    positionY = r.positionY,
                    positionZ = r.positionZ,
                    yawDeg = r.yawDeg,
                    pitchDeg = r.pitchDeg,
                    rollDeg = r.rollDeg,
                    lengthM = r.lengthM,
                    sortOrder = r.sortOrder,
                )
            },

            kind("stageRegions", StageRegionJson.serializer(), rowsOf(DaoStageRegion, DaoStageRegions.project), { it.uuid }) { s ->
                StageRegionJson(
                    uuid = s.uuid.toString(),
                    name = s.name,
                    centerX = s.centerX,
                    centerY = s.centerY,
                    centerZ = s.centerZ,
                    widthM = s.widthM,
                    depthM = s.depthM,
                    heightM = s.heightM,
                    yawDeg = s.yawDeg,
                    sortOrder = s.sortOrder,
                )
            },

            // v18: the scene document. Params travel as a nested object, so the canonical encoder
            // sorts them and the clone remapper reaches a platform's `regionUuid`.
            kind("stageElements", StageElementJson.serializer(), rowsOf(DaoStageElement, DaoStageElements.project), { it.uuid }) { e ->
                StageElementJson(
                    uuid = e.uuid.toString(),
                    name = e.name,
                    kind = e.kind,
                    layer = e.layer,
                    positionX = e.positionX,
                    positionY = e.positionY,
                    positionZ = e.positionZ,
                    yawDeg = e.yawDeg,
                    widthM = e.widthM,
                    depthM = e.depthM,
                    heightM = e.heightM,
                    finishColour = e.finishColour,
                    finishPattern = e.finishPattern,
                    emissive = e.emissive,
                    finishUvGlow = e.finishUvGlow,
                    params = storedParamsObject(e.params).takeIf { it.isNotEmpty() },
                    hidden = e.hidden,
                    sortOrder = e.sortOrder,
                )
            },

            kind("stageViewpoints", StageViewpointJson.serializer(), rowsOf(DaoStageViewpoint, DaoStageViewpoints.project), { it.uuid }) { v ->
                StageViewpointJson(
                    uuid = v.uuid.toString(),
                    name = v.name,
                    kind = v.kind,
                    eyeX = v.eyeX,
                    eyeY = v.eyeY,
                    eyeZ = v.eyeZ,
                    targetX = v.targetX,
                    targetY = v.targetY,
                    targetZ = v.targetZ,
                    fovDeg = v.fovDeg,
                    seatElementUuid = v.seatElementUuid?.toString(),
                    seatId = v.seatId,
                    sortOrder = v.sortOrder,
                )
            },

            kind("fixturePatches", FixturePatchJson.serializer(), rowsOf(DaoFixturePatch, DaoFixturePatches.project), { it.uuid }, { patches ->
                patches.with(DaoFixturePatch::universeConfig, DaoFixturePatch::rigging)
                extraPlacementsByPatch(patches.map { it.id }).also { it.values.flatten().with(DaoFixturePatchPlacement::rigging) }
            }) { p, placements ->
                FixturePatchJson(
                    uuid = p.uuid.toString(),
                    universeConfigUuid = p.universeConfig.uuid.toString(),
                    fixtureTypeKey = p.fixtureTypeKey,
                    key = p.key,
                    displayName = p.displayName,
                    headNumber = p.headNumber,
                    startChannel = p.startChannel,
                    sortOrder = p.sortOrder,
                    stageX = p.stageX,
                    stageY = p.stageY,
                    stageZ = p.stageZ,
                    baseYawDeg = p.baseYawDeg,
                    basePitchDeg = p.basePitchDeg,
                    baseRollDeg = p.baseRollDeg,
                    riggingUuid = p.rigging?.uuid?.toString(),
                    beamAngleDeg = p.beamAngleDeg,
                    gelCode = p.gelCode,
                    kindOverride = p.kindOverride,
                    lengthM = p.lengthM,
                    stageHidden = p.stageHidden,
                    infrastructure = p.infrastructure,
                    lanternType = p.lanternType,
                    zoomDeg = p.zoomDeg,
                    lampRotationDeg = p.lampRotationDeg,
                    shutters = LanternFocus.shuttersFromText(p.shutters),
                    gateRotationDeg = p.gateRotationDeg,
                    iris = p.iris,
                    focusSoftness = p.focusSoftness,
                    lampWatts = p.lampWatts,
                    lampKelvin = p.lampKelvin,
                    locate = p.storedLocate,
                    media = p.fittedMedia,
                    colour = p.colour,
                    extraPlacements = placements[p.id.value].orEmpty().map { pl ->
                        PatchPlacementJson(
                            uuid = pl.uuid.toString(),
                            label = pl.label,
                            riggingUuid = pl.rigging?.uuid?.toString(),
                            stageX = pl.stageX,
                            stageY = pl.stageY,
                            stageZ = pl.stageZ,
                            baseYawDeg = pl.baseYawDeg,
                            basePitchDeg = pl.basePitchDeg,
                            baseRollDeg = pl.baseRollDeg,
                            lengthM = pl.lengthM,
                            lanternType = pl.lanternType,
                            zoomDeg = pl.zoomDeg,
                            lampRotationDeg = pl.lampRotationDeg,
                            shutters = LanternFocus.shuttersFromText(pl.shutters),
                            gateRotationDeg = pl.gateRotationDeg,
                            iris = pl.iris,
                            focusSoftness = pl.focusSoftness,
                            media = pl.fittedMedia,
                        )
                    },
                )
            },

            kind("fixtureGroups", FixtureGroupJson.serializer(), rowsOf(DaoFixtureGroup, DaoFixtureGroups.project), { it.uuid }, { groups ->
                childrenOf(groups, DaoFixtureGroupMember, DaoFixtureGroupMembers.group).also { it.values.flatten().with(DaoFixtureGroupMember::fixturePatch) }
            }) { g, membersOf ->
                val members = membersOf[g.id.value].orEmpty()
                    .sortedWith(compareBy({ it.sortOrder }, { it.uuid }))
                    .map { m ->
                        FixtureGroupMemberJson(
                            uuid = m.uuid.toString(),
                            fixturePatchUuid = m.fixturePatch.uuid.toString(),
                            sortOrder = m.sortOrder,
                            panOffset = m.panOffset,
                            tiltOffset = m.tiltOffset,
                        )
                    }
                FixtureGroupJson(g.uuid.toString(), g.name, members, g.colour)
            },

            kind("buskRig", BuskRigRowJson.serializer(), rowsOf(DaoBuskRigRow, DaoBuskRigRows.project), { it.uuid }, { rows ->
                childrenOf(rows, DaoBuskRigTile, DaoBuskRigTiles.row).also { it.values.flatten().with(DaoBuskRigTile::group, DaoBuskRigTile::patch) }
            }) { row, tiles ->
                BuskRigRowJson(
                    uuid = row.uuid.toString(),
                    name = row.name,
                    sortOrder = row.sortOrder,
                    flow = row.flow,
                    width = row.width,
                    tiles = tiles[row.id.value].orEmpty()
                        .sortedWith(compareBy({ it.sortOrder }, { it.uuid }))
                        // A malformed tile is absent everywhere else it is read; exporting it would
                        // only hand the next importer the same row to drop.
                        .filter { tile -> tile.kind != null || run { warnMalformedBuskRigTile { tile.uuid.toString() }; false } }
                        .map { tile ->
                            BuskRigTileJson(
                                uuid = tile.uuid.toString(),
                                sortOrder = tile.sortOrder,
                                groupUuid = tile.group?.uuid?.toString(),
                                patchUuid = tile.patch?.uuid?.toString(),
                                elementKey = tile.elementKey,
                                cellMode = tile.cellMode,
                                cellSplit = tile.cellSplit,
                                label = tile.label,
                            )
                        },
                )
            },

            // FX presets and named palettes are no longer exported: v5 collapsed both into looks,
            // and the startup migration converts any local rows. Writing either alongside `looks/`
            // would put two representations of one entity in the repo, and an import would
            // materialise both.
            kind("looks", LookJson.serializer(), rowsOf(DaoLook, DaoLooks.project), { it.uuid }, ::LookChildren) { l, children ->
                val rows = children.rows[l.id.value].orEmpty()
                    .sortedWith(compareBy({ it.sortOrder }, { it.uuid }))
                    .map { r ->
                        LookRowJson(
                            uuid = r.uuid.toString(),
                            targetType = r.targetType,
                            targetKey = r.targetKey,
                            attribute = r.attribute,
                            value = r.value,
                            fadeDurationMs = r.fadeDuration?.toMillis(),
                            elementKey = r.elementKey,
                            sortOrder = r.sortOrder,
                        )
                    }
                val effects = children.effects[l.id.value].orEmpty()
                    .sortedWith(compareBy({ it.sortOrder }, { it.uuid }))
                    .map { e ->
                        LookFxJson(
                            uuid = e.uuid.toString(),
                            targetType = e.targetType,
                            targetKey = e.targetKey,
                            fxType = e.fxType,
                            family = e.family,
                            attribute = e.attribute,
                            cycle = e.cycle,
                            blendMode = e.blendMode,
                            order = e.order,
                            phaseOffset = e.phaseOffset,
                            elementMode = e.elementMode,
                            elementFilter = e.elementFilter,
                            timing = e.timing,
                            parameters = e.parameters,
                            speedMasterUuid = e.speedMasterUuid?.toString(),
                            rateSpeedMasterUuid = e.rateSpeedMasterUuid?.toString(),
                            ownBpm = e.ownBpm,
                            amount = e.amount,
                            direction = e.direction,
                            runs = e.runs,
                            spread = e.spread,
                            wings = e.wings,
                            segments = e.segments,
                            parts = e.parts,
                            spreadUnit = e.spreadUnit,
                            cycleUnit = e.cycleUnit,
                            start = e.start,
                            sortOrder = e.sortOrder,
                        )
                    }
                LookJson(
                    uuid = l.uuid.toString(),
                    name = l.name,
                    notes = l.notes,
                    rows = rows,
                    fx = effects,
                    scenery = children.scenery[l.id.value].orEmpty().map { it.toJson() },
                )
            },

            kind("palettes", PaletteJson.serializer(), rowsOf(DaoPalette, DaoPalettes.project), { it.uuid }, ::PaletteChildren) { t, children ->
                PaletteJson(
                    uuid = t.uuid.toString(),
                    name = t.name,
                    notes = t.notes,
                    fadeDurationMs = t.fadeDuration?.toMillis(),
                    rows = children.rows[t.id.value].orEmpty()
                        .sortedWith(compareBy({ it.sortOrder }, { it.uuid }))
                        .map { r ->
                            PaletteRowJson(
                                uuid = r.uuid.toString(),
                                targetType = r.targetType,
                                targetKey = r.targetKey,
                                attribute = r.attribute,
                                value = r.value,
                                sortOrder = r.sortOrder,
                            )
                        },
                    // At most one (D2), so no `sortedWith` — there is no order to stabilise.
                    fx = children.effects[t.id.value]?.firstOrNull()?.let { e ->
                        PaletteFxJson(
                            uuid = e.uuid.toString(),
                            fxType = e.fxType,
                            family = e.family,
                            attribute = e.attribute,
                            cycle = e.cycle,
                            blendMode = e.blendMode,
                            order = e.order,
                            phaseOffset = e.phaseOffset,
                            elementMode = e.elementMode,
                            elementFilter = e.elementFilter,
                            timing = e.timing,
                            parameters = e.parameters,
                            speedMasterUuid = e.speedMasterUuid?.toString(),
                            rateSpeedMasterUuid = e.rateSpeedMasterUuid?.toString(),
                            ownBpm = e.ownBpm,
                            amount = e.amount,
                            direction = e.direction,
                            runs = e.runs,
                            spread = e.spread,
                            wings = e.wings,
                            segments = e.segments,
                            parts = e.parts,
                            spreadUnit = e.spreadUnit,
                            cycleUnit = e.cycleUnit,
                            start = e.start,
                        )
                    },
                )
            },

            kind("speedMasters", SpeedMasterJson.serializer(), rowsOf(DaoSpeedMaster, DaoSpeedMasters.project), { it.uuid }) { m ->
                SpeedMasterJson(
                    uuid = m.uuid.toString(),
                    masterIndex = m.masterIndex,
                    name = m.name,
                    bpm = m.bpm,
                    source = m.source,
                    notes = m.notes,
                    family = m.family,
                    // Through the sanitising getter, not the raw columns: a half-written or
                    // non-positive pair (or a ratio on master 1) reads as "manual" on every
                    // other surface, and exporting the junk verbatim would clone/sync it.
                    followNum = m.followRatio?.first,
                    followDen = m.followRatio?.second,
                    followTargetUuid = m.followTarget?.toString(),
                    tapSync = m.tapSync,
                )
            },

            kind("fxDefinitions", FxDefinitionJson.serializer(), rowsOf(DaoFxDefinition, DaoFxDefinitions.project), { it.uuid }) { d ->
                // Encode ParameterInfo through the canonical JSON instance so nested defaults/nulls
                // follow the same omission rules as the parent document.
                val parametersJson = canonicalJson.encodeToJsonElement(
                    ListSerializer(ParameterInfo.serializer()),
                    d.parameters,
                )
                FxDefinitionJson(
                    uuid = d.uuid.toString(),
                    fxId = d.fxId,
                    name = d.name,
                    family = d.family,
                    outputType = d.outputType,
                    fxMode = d.fxMode.name,
                    parameters = parametersJson,
                    compatibleAttributes = d.compatibleAttributes,
                    script = d.script,
                    defaultTiming = d.defaultTiming,
                    timingSource = d.timingSource,
                )
            },

            kind("cueSlots", CueSlotJson.serializer(), rowsOf(DaoCueSlot, DaoCueSlots.project), { it.uuid }, { it.with(DaoCueSlot::cue, DaoCueSlot::look) }) { s, _ ->
                CueSlotJson(
                    uuid = s.uuid.toString(),
                    page = s.page,
                    slotIndex = s.slotIndex,
                    cueUuid = s.cue?.uuid?.toString(),
                    lookUuid = s.look?.uuid?.toString(),
                )
            },

            kind("buskPages", BuskPageJson.serializer(), rowsOf(DaoBuskPage, DaoBuskPages.project), { it.uuid }, ::PageChildren) { page, children ->
                BuskPageJson(
                    uuid = page.uuid.toString(),
                    name = page.name,
                    sortOrder = page.sortOrder,
                    columns = children.columns[page.id.value].orEmpty()
                        .sortedWith(compareBy({ it.row }, { it.sortOrder }, { it.uuid }))
                        .map { column ->
                            BuskColumnJson(
                                uuid = column.uuid.toString(),
                                row = column.row,
                                sortOrder = column.sortOrder,
                                width = column.width,
                                banks = children.banks[column.id.value].orEmpty()
                                    .sortedWith(compareBy({ it.sortOrder }, { it.uuid }))
                                    .map { bank ->
                                        BuskBankJson(
                                            uuid = bank.uuid.toString(),
                                            sortOrder = bank.sortOrder,
                                            name = bank.name,
                                            solo = bank.solo,
                                            flow = bank.flow,
                                            kind = bank.kind,
                                            offPageOnly = bank.offPageOnly,
                                            pads = children.pads[bank.id.value].orEmpty()
                                                .sortedWith(compareBy({ it.sortOrder }, { it.uuid }))
                                                // A malformed pad is absent everywhere else it is read;
                                                // exporting it would only hand the next importer the
                                                // same row to drop.
                                                .filter { pad ->
                                                    pad.kind != null || run { warnMalformedBuskPad { pad.uuid.toString() }; false }
                                                }
                                                .map { pad ->
                                                    BuskPadJson(
                                                        uuid = pad.uuid.toString(),
                                                        sortOrder = pad.sortOrder,
                                                        paletteUuid = pad.palette?.uuid?.toString(),
                                                        lookUuid = pad.look?.uuid?.toString(),
                                                        cueUuid = pad.cue?.uuid?.toString(),
                                                        cueStackUuid = pad.cueStack?.uuid?.toString(),
                                                        deskFunction = pad.function?.name,
                                                    )
                                                },
                                        )
                                    },
                            )
                        },
                )
            },

            kind("parkedChannels", ParkedChannelJson.serializer(), rowsOf(DaoParkedChannel, DaoParkedChannels.project), { it.uuid }) { p ->
                ParkedChannelJson(
                    uuid = p.uuid.toString(),
                    universe = p.universe,
                    channel = p.channel,
                    value = p.value,
                )
            },

            // v27: a show's releases of its venue's parks, by channel.
            kind(
                "showParkReleases", ShowParkReleaseJson.serializer(),
                rowsOf(DaoShowParkRelease, DaoShowParkReleases.project), { it.uuid },
            ) { r ->
                ShowParkReleaseJson(uuid = r.uuid.toString(), universe = r.universe, channel = r.channel)
            },

            kind(
                "controlSurfaceBindings", ControlSurfaceBindingJson.serializer(),
                rowsOf(DaoControlSurfaceBinding, DaoControlSurfaceBindings.project), { it.uuid },
            ) { b ->
                ControlSurfaceBindingJson(
                    uuid = b.uuid.toString(),
                    deviceTypeKey = b.deviceTypeKey,
                    controlId = b.controlId,
                    part = b.part,
                    bank = b.bank,
                    targetType = b.targetType,
                    targetPayload = b.targetPayload,
                    takeoverPolicy = b.takeoverPolicy,
                    sortOrder = b.sortOrder,
                )
            },

            // v55: each region's job on a control surface.
            kind(
                "surfaceJobs", SurfaceJobJson.serializer(),
                rowsOf(DaoSurfaceJob, DaoSurfaceJobs.project), { it.uuid },
            ) { j ->
                SurfaceJobJson(uuid = j.uuid.toString(), deviceTypeKey = j.deviceTypeKey, region = j.region, bank = j.bank, kind = j.kind, items = j.items)
            },

            // v66: a show's runs, each with its marks in the order they opened (show-time plan D12).
            kind(
                RecordFolders.SHOW_RUNS, ShowRunJson.serializer(),
                { project, ids -> DaoShowRun.owned(DaoShowRuns.project, project.id, ids).with(DaoShowRun::marks) }, { it.uuid },
            ) { r ->
                ShowRunJson(
                    uuid = r.uuid.toString(),
                    kind = r.kind.name,
                    startedAt = r.startedAt.toIsoUtc(),
                    endedAt = r.endedAt?.toIsoUtc(),
                    endedBy = r.endedBy?.name,
                    curtainAt = r.curtainAt?.toIsoUtc(),
                    intervalLengthMs = r.intervalLength?.toMillis(),
                    showReport = r.showReport,
                    marks = r.orderedMarks().map { m ->
                        ShowRunMarkJson(
                            uuid = m.uuid.toString(),
                            kind = m.kind.name,
                            phase = m.phase?.name,
                            bookmarkUuid = m.bookmarkUuid?.toString(),
                            label = m.label,
                            title = m.title,
                            cueNumber = m.cueNumber,
                            startedAt = m.startedAt.toIsoUtc(),
                            endedAt = m.endedAt?.toIsoUtc(),
                        )
                    },
                )
            },

            RecordKind("scripts") { project, ids, sink ->
                DaoScript.owned(DaoScripts.project, project.id, ids).forEach { s ->
                    sink.script(s.uuid, s.id.value, ScriptMetaJson(s.uuid.toString(), s.name, s.scriptType.name), s.script)
                }
            },
        )

        /** What each of [stacks] embeds, by stack id, each list in its stored order. */
        private class StackChildren(stacks: List<DaoCueStack>) {
            val scenery = childrenOf(stacks, DaoCueStackSceneryRow, DaoCueStackScenery.stack)
                .also { it.values.flatten().with(DaoCueStackSceneryRow::element) }
                .mapValues { (_, rows) -> rows.sortedWith(compareBy({ it.sortOrder }, { it.id.value })) }
            val rigColumns = childrenOf(stacks, DaoCueStackRigColumn, DaoCueStackRigColumns.stack)
                .also { it.values.flatten().with(DaoCueStackRigColumn::patch, DaoCueStackRigColumn::group) }
                .mapValues { (_, columns) -> columns.drawable() }
        }

        /** What each of [cues] embeds, as [StackChildren]. */
        private class CueChildren(cues: List<DaoCue>) {
            val scenery = cueSceneryByCue(cues.map { it.id }).also { it.values.flatten().with(DaoCueSceneryRow::element) }
            val events = childrenOf(cues, DaoCueEvent, DaoCueEvents.cue)
                .also { it.values.flatten().with(DaoCueEvent::patch) }
                .mapValues { (_, events) -> events.sortedWith(compareBy({ it.sortOrder }, { it.id.value })) }
        }

        private class LookChildren(looks: List<DaoLook>) {
            val rows = childrenOf(looks, DaoLookRow, DaoLookRows.look)
            val effects = childrenOf(looks, DaoLookFxEntity, DaoLookFx.look)
            val scenery = childrenOf(looks, DaoLookSceneryRow, DaoLookScenery.look)
                .also { it.values.flatten().with(DaoLookSceneryRow::element) }
                .mapValues { (_, rows) -> rows.sortedWith(compareBy({ it.sortOrder }, { it.id.value })) }
        }

        private class PaletteChildren(palettes: List<DaoPalette>) {
            val rows = childrenOf(palettes, DaoPaletteRow, DaoPaletteRows.palette)
            val effects = childrenOf(palettes, DaoPaletteFxEntity, DaoPaletteFx.palette)
        }

        private class PageChildren(pages: List<DaoBuskPage>) {
            val columns = childrenOf(pages, DaoBuskColumn, DaoBuskColumns.page)
            val banks = childrenOf(columns.values.flatten(), DaoBuskBank, DaoBuskBanks.column)
            val pads = childrenOf(banks.values.flatten(), DaoBuskPad, DaoBuskPads.bank)
                .also { it.values.flatten().with(DaoBuskPad::palette, DaoBuskPad::look, DaoBuskPad::cue, DaoBuskPad::cueStack) }
        }

        val FOLDERS: Set<String> = KINDS.mapTo(linkedSetOf()) { it.folder }
    }
}

// v21: a cue's events travel embedded in the cue, the patch by uuid; v63: all loaded tubes names neither.
private fun DaoCueEvent.toJson() = CueEventJson(
    uuid = uuid.toString(),
    patchUuid = patch?.uuid?.toString(),
    trigger = trigger,
    offsetMs = offset.toMillis(),
    sortOrder = sortOrder,
)

private fun TransitionLaneDto.toJson() = CueTransitionLaneJson(
    kind = kind.name,
    target = target,
    startMs = startMs,
    timeMs = timeMs,
    curve = curve?.name,
    perHeadMs = perHeadMs,
    order = order,
    colourPath = colourPath?.name,
    settingsAt = settingsAt?.name,
)

// v20: scenery travels embedded in its owner, its element by uuid and its states as an object.
private fun DaoCueSceneryRow.toJson() = SceneryChangeJson(
    uuid = uuid.toString(),
    elementUuid = element.uuid.toString(),
    state = storedParamsObject(stateJson),
    transitionMs = transition?.toMillis(),
    sortOrder = sortOrder,
)

private fun DaoCueStackSceneryRow.toJson() = SceneryChangeJson(
    uuid = uuid.toString(),
    elementUuid = element.uuid.toString(),
    state = storedParamsObject(stateJson),
    sortOrder = sortOrder,
)

private fun DaoLookSceneryRow.toJson() = SceneryChangeJson(
    uuid = uuid.toString(),
    elementUuid = element.uuid.toString(),
    state = storedParamsObject(stateJson),
    sortOrder = sortOrder,
)

/** [this] stack's record carrying [settings] (v45). */
private fun CueStackJson.withMoveInDark(settings: MoveInDarkSettings) = copy(
    moveInDark = settings.on,
    moveInDarkWhen = settings.whenMode.name,
    moveInDarkDelayMs = settings.delay.toMillis(),
    moveInDarkTimeMs = settings.time.toMillis(),
    moveInDarkFamilies = settings.families.map { it.name }.sorted(),
)

/** [this] cue carrying its *Move in dark* setting (v46). */
private fun CueJson.withMoveInDark(settings: CueMoveInDarkSettings): CueJson = copy(
    moveInDarkMode = settings.mode.name,
    moveInDarkDelayMs = settings.delay?.toMillis(),
    moveInDarkTimeMs = settings.time?.toMillis(),
    moveInDarkLive = settings.live,
)
