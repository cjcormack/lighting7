package uk.me.cormack.lighting7.sync

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoFixtureGroupMember
import uk.me.cormack.lighting7.models.DaoFixturePatchPlacement
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookFxEntity
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoMachineOverride
import uk.me.cormack.lighting7.models.DaoMachineOverrides
import uk.me.cormack.lighting7.models.DaoPaletteFxEntity
import uk.me.cormack.lighting7.models.DaoPaletteRow
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.routes.deleteProjectRows
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import uk.me.cormack.lighting7.testsupport.seedRichProject
import uk.me.cormack.lighting7.testsupport.seedShowOnVenue
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Tests for [ProjectImporter.replaceFromWorkingTree] — the entry point cloud-sync uses
 * after a fast-forward pull. Properties under test:
 *  - the project row's id and uuid are preserved (so non-synced FKs survive)
 *  - child rows are dropped + re-imported from JSON, each keeping the row id it had
 *  - machine_overrides survive (they're keyed by uuid, not row id)
 *  - UUID mismatch between JSON and DB is refused
 */
class ProjectImporterReplaceTest {

    private lateinit var workingRoot: Path
    private lateinit var state: State
    private lateinit var exporter: ProjectExporter
    private lateinit var importer: ProjectImporter

    @Before
    fun setUp() {
        IntegrationTestDb.reset()
        workingRoot = Files.createTempDirectory("lighting7-importer-replace-")
        state = State(testAppConfig("sync.workingTreeRoot" to workingRoot.toString()))
        exporter = ProjectExporter(state)
        importer = ProjectImporter(state)
    }

    @After
    fun tearDown() {
        runCatching { state.shutdown() }
        runCatching { workingRoot.toFile().deleteRecursively() }
    }

    @Test
    fun `replace round-trips through working tree without changing project id or uuid`() {
        val projectId = seedMinimalProject(state)
        val (origUuid, origName) = transaction(state.database) {
            val p = DaoProject.findById(projectId)!!
            p.uuid to p.name
        }

        val exportDir = workingRoot.resolve("export")
        Files.createDirectories(exportDir)
        exporter.export(projectId, exportDir)

        importer.replaceFromWorkingTree(projectId, exportDir)

        transaction(state.database) {
            val p = DaoProject.findById(projectId)!!
            assertEquals(origUuid, p.uuid)
            assertEquals(origName, p.name)
        }
    }

    @Test
    fun `replace drops removed cue stacks and re-imports the JSON-only set`() {
        val projectId = seedMinimalProject(state)

        // Add a cue stack we'll later remove from JSON.
        val orphanStackId = transaction(state.database) {
            val p = DaoProject.findById(projectId)!!
            DaoCueStack.new {
                this.project = p
                this.name = "Doomed"
            }.id.value
        }

        val exportDir = workingRoot.resolve("export")
        Files.createDirectories(exportDir)
        exporter.export(projectId, exportDir)

        // Delete the JSON for the doomed stack so it disappears from the working tree.
        val cueStacksDir = exportDir.resolve("cueStacks")
        Files.list(cueStacksDir).use { stream ->
            stream.forEach { Files.deleteIfExists(it) }
        }
        // Add a fresh stack JSON with a different UUID so the post-import set is non-empty.
        val newUuid = UUID.randomUUID().toString()
        Files.writeString(
            cueStacksDir.resolve("$newUuid.json"),
            """{"loop":false,"name":"Fresh","uuid":"$newUuid"}""" + "\n",
        )

        importer.replaceFromWorkingTree(projectId, exportDir)

        transaction(state.database) {
            val p = DaoProject.findById(projectId)!!
            val names = p.cueStacks.map { it.name }
            assertTrue("Doomed" !in names, "removed stack must be gone after replace; got $names")
            assertTrue("Fresh" in names, "new stack must appear after replace; got $names")
            // Row id of the doomed stack is gone too (cascade-delete worked).
            assertEquals(null, DaoCueStack.findById(orphanStackId))
        }
    }

    @Test
    fun `replace preserves machine_overrides keyed by record uuid`() {
        val projectId = seedMinimalProject(state)
        val (universeUuid, projectUuid) = transaction(state.database) {
            val p = DaoProject.findById(projectId)!!
            val u = p.universeConfigs.first()
            u.uuid to p.uuid
        }

        // Set a machine-local override on the universe.
        transaction(state.database) { Overrides.setUniverseAddress(projectId, universeUuid, "10.0.0.5") }

        val exportDir = workingRoot.resolve("export")
        Files.createDirectories(exportDir)
        exporter.export(projectId, exportDir)
        importer.replaceFromWorkingTree(projectId, exportDir)

        val resolved = transaction(state.database) { Overrides.resolveUniverseAddress(projectId, universeUuid) }
        assertEquals("10.0.0.5", resolved, "override should survive replace because it's keyed by uuid")
        // Row count sanity check — exactly one override row.
        val rowCount = transaction(state.database) {
            DaoMachineOverride.find {
                (DaoMachineOverrides.project eq projectId) and (DaoMachineOverrides.recordUuid eq universeUuid)
            }.count()
        }
        assertEquals(1L, rowCount)

        // Belt-and-braces: project uuid is still what we expect.
        transaction(state.database) {
            assertEquals(projectUuid, DaoProject.findById(projectId)!!.uuid)
        }
    }

    @Test
    fun `replace does not duplicate or orphan templates`() {
        // A1 regression (docs/plans/completed/backend-post-refactor-sweep.md): replaceFromWorkingTree had no
        // teardown loop for templates, so re-import re-inserted the JSON templates onto the
        // untouched survivors and tripped uniqueIndex(project, name).
        val projectId = seedRichProject(state)
        val origNames = transaction(state.database) {
            DaoProject.findById(projectId)!!.palettes.map { it.name }.toSet()
        }
        assertTrue(origNames.isNotEmpty(), "test sanity: rich fixture should seed templates")

        val exportDir = workingRoot.resolve("export")
        Files.createDirectories(exportDir)
        exporter.export(projectId, exportDir)

        importer.replaceFromWorkingTree(projectId, exportDir)

        transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            val names = project.palettes.map { it.name }
            assertEquals(origNames, names.toSet(), "template set should be unchanged after replace")
            assertEquals(names.size, names.toSet().size, "no duplicate template names after replace")

            // v10: the busk page has the same index and the same failure mode, and its pads must
            // point at the re-imported records rather than the swept ones.
            assertEquals(listOf("act-one"), project.buskPages.map { it.name }, "one page, not a duplicate and not an orphan")
            val pads = project.buskPages.single().columns.flatMap { it.banks }.flatMap { it.pads }
            assertEquals(10, pads.size)
            assertTrue(pads.all { it.kind != null }, "every pad still names a live record")
        }
    }

    /** Every record's row id by key, and the embedded rows' the import matches by uuid. */
    private fun rowIds(projectId: Int): Map<Any, Int> = transaction(state.database) {
        val project = DaoProject[projectId]
        val embedded = project.looks.flatMap { it.rows + it.effects } + project.palettes.flatMap { it.rows + it.effects } +
            project.fixtureGroups.flatMap { it.members } +
            DaoFixturePatchPlacement.all().filter { it.fixturePatch.project.id == project.id }
        exporter.exportRecords(projectId).images.mapValues { it.value.rowId } + embedded.associate {
            (it::class.simpleName to when (it) {
                is DaoLookRow -> it.uuid
                is DaoLookFxEntity -> it.uuid
                is DaoPaletteRow -> it.uuid
                is DaoPaletteFxEntity -> it.uuid
                is DaoFixtureGroupMember -> it.uuid
                is DaoFixturePatchPlacement -> it.uuid
                else -> error("no uuid read for $it")
            }) to it.id.value
        }
    }

    /** Every record's content by key: a row put back under another's parent shows here, and not in its id. */
    private fun contents(projectId: Int): Map<RecordKey, String> =
        transaction(state.database) { exporter.exportRecords(projectId).images.mapValues { it.value.json } }

    private fun export(projectId: Int): Path =
        workingRoot.resolve("export").also { Files.createDirectories(it); exporter.export(projectId, it) }

    @Test
    fun `replace gives every record and matched embedded row back its row id`() {
        val projectId = seedRichProject(state)
        val before = rowIds(projectId)
        for (type in EMBEDDED) assertTrue(before.keys.any { (it as? Pair<*, *>)?.first == type }, "the fixture holds a $type")

        importer.replaceFromWorkingTree(projectId, export(projectId))

        assertEquals(before, rowIds(projectId))
    }

    @Test
    fun `replace gives a show's own records over its venue back their row ids`() {
        val projectId = seedShowOnVenue(state).showId
        val before = rowIds(projectId)
        val folders = before.keys.filterIsInstance<RecordKey>().map { it.tableName }.toSet()
        assertTrue(folders.containsAll(listOf("showHides", "showOverrides", "showColours", "showGroupOrders", "showParkReleases")), "$folders")

        importer.replaceFromWorkingTree(projectId, export(projectId))

        assertEquals(before, rowIds(projectId))
    }

    @Test
    fun `a record the project does not hold takes a new row id`() {
        val projectId = seedRichProject(state)
        val tree = export(projectId)
        val before = rowIds(projectId)
        val contents = contents(projectId)
        val gone = transaction(state.database) {
            val viewpoint = DaoProject[projectId].stageViewpoints.first()
            RecordKey("stageViewpoints", viewpoint.uuid).also { viewpoint.delete() }
        }

        importer.replaceFromWorkingTree(projectId, tree)

        val after = rowIds(projectId)
        assertEquals(before - gone, after - gone)
        assertEquals(contents, contents(projectId))
        assertTrue(after.getValue(gone) > before.getValue(gone), "a deleted row's id is never used again")
    }

    @Test
    fun `a clone and a first import take new row ids`() {
        val projectId = seedRichProject(state)
        val tree = export(projectId)
        val before = rowIds(projectId)

        val clone = rowIds(ProjectCloner(state).clone(projectId, "Clone", description = null).projectId)
        val highest = clone.entries.groupBy({ folderOf(it.key) }, { it.value }).mapValues { it.value.max() }
        for ((key, id) in clone) assertTrue(id > before.filterKeys { folderOf(it) == folderOf(key) }.values.max(), "$key is a new row")

        transaction(state.database) { deleteProjectRows(state, DaoProject[projectId]) }
        val imported = rowIds(importer.import(tree, nameOverride = null).projectId)
        assertEquals(before.keys, imported.keys)
        for ((key, id) in imported) assertTrue(id > (highest[folderOf(key)] ?: 0), "$key is a new row")
    }

    private fun folderOf(key: Any): Any? = if (key is RecordKey) key.tableName else (key as Pair<*, *>).first

    @Test
    fun `an archive naming one embedded row's uuid in two records still imports`() {
        val projectId = seedMinimalProject(state)
        val tree = transaction(state.database) {
            fun look(name: String) = DaoLook.new { project = DaoProject[projectId]; this.name = name }.also {
                DaoLookRow.new {
                    look = it
                    targetType = "fixture"; targetKey = "hex-1"
                    attribute = "dimmer"; value = "10"; sortOrder = 0
                    uuid = UUID(0, 1)
                }
            }
            look("One")
            look("Two")
            projectId
        }.let(::export)

        importer.replaceFromWorkingTree(projectId, tree)

        transaction(state.database) {
            assertEquals(listOf(1, 1), DaoProject[projectId].looks.map { it.rows.count().toInt() })
        }
    }

    @Test
    fun `replace leaves the playhead unless its stack goes or leaves the running order`() {
        val projectId = seedMinimalProject(state)
        val stackId = transaction(state.database) {
            DaoCueStack.new { project = DaoProject[projectId]; name = "Show" }.id.value.also { DaoProject[projectId].activeStackId = it }
        }
        fun playhead() = transaction(state.database) { DaoProject[projectId].activeStackId }
        val tree = export(projectId)

        importer.replaceFromWorkingTree(projectId, tree)
        assertEquals(stackId, playhead())

        val file = Files.list(tree.resolve("cueStacks")).use { it.toList() }.single()
        val json = Files.readString(file)
        Files.writeString(file, json.replaceFirst("{", """{"inRunningOrder":false,"""))
        importer.replaceFromWorkingTree(projectId, tree)
        assertNull(playhead(), "a busk stack is never the playhead's")

        Files.writeString(file, json)
        importer.replaceFromWorkingTree(projectId, tree)
        transaction(state.database) { DaoProject[projectId].activeStackId = stackId }
        Files.delete(file)
        importer.replaceFromWorkingTree(projectId, tree)
        assertNull(playhead(), "nor one that is gone")
    }

    @Test
    fun `replace refuses when JSON project uuid mismatches DB uuid`() {
        val projectId = seedMinimalProject(state)
        val exportDir = workingRoot.resolve("export")
        Files.createDirectories(exportDir)
        exporter.export(projectId, exportDir)

        // Hand-edit project.json to a different uuid.
        val projectFile = exportDir.resolve("project.json")
        val text = Files.readString(projectFile)
        val foreignUuid = UUID.randomUUID().toString()
        val mutated = text.replace(Regex(""""uuid":\s*"[^"]+""""), """"uuid": "$foreignUuid"""")
        assertNotEquals(text, mutated, "test sanity: regex must have matched. Actual: $text")
        Files.writeString(projectFile, mutated)

        try {
            importer.replaceFromWorkingTree(projectId, exportDir)
            fail("expected ImportError on uuid mismatch")
        } catch (e: ImportError) {
            assertTrue(e.message!!.contains("Refusing to clobber"), "message should explain the refusal: ${e.message}")
        }
    }

    @Test
    fun `replace refuses when format is too new`() {
        val projectId = seedMinimalProject(state)
        val exportDir = workingRoot.resolve("export")
        Files.createDirectories(exportDir)
        exporter.export(projectId, exportDir)

        Files.writeString(
            exportDir.resolve("formatVersion.json"),
            """{"formatVersion":99,"minReader":99}""" + "\n",
        )

        try {
            importer.replaceFromWorkingTree(projectId, exportDir)
            fail("expected ImportError on too-new format")
        } catch (e: ImportError) {
            assertTrue(e.message!!.contains("newer"), "message should mention version mismatch: ${e.message}")
        }
    }

    private companion object {
        val EMBEDDED = listOf(
            "DaoLookRow", "DaoLookFxEntity", "DaoPaletteRow", "DaoPaletteFxEntity", "DaoFixtureGroupMember", "DaoFixturePatchPlacement",
        )
    }
}

private infix fun org.jetbrains.exposed.v1.core.Op<Boolean>.and(other: org.jetbrains.exposed.v1.core.Op<Boolean>): org.jetbrains.exposed.v1.core.Op<Boolean> =
    org.jetbrains.exposed.v1.core.AndOp(listOf(this, other))
