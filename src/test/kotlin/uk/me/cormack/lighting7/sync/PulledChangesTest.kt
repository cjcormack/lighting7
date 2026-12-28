package uk.me.cormack.lighting7.sync

import org.junit.After
import org.junit.Test
import uk.me.cormack.lighting7.history.RecordRestorer
import uk.me.cormack.lighting7.history.WriteOrigin
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.edited
import uk.me.cormack.lighting7.testsupport.seedRichProject
import uk.me.cormack.lighting7.testsupport.seedShowOnVenue
import uk.me.cormack.lighting7.testsupport.withDependents
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Another desk's records put in one by one leave the project the whole import would, in every synced folder. */
class PulledChangesTest : RouteIntegrationTest() {
    private val tmp = Files.createTempDirectory("lighting7-pulled-")

    @After
    fun deleteTrees() {
        tmp.toFile().deleteRecursively()
    }

    private fun images(project: Int) = ProjectExporter(state).exportRecords(project).images

    private fun hashes(project: Int) = images(project).mapValues { it.value.hash }

    private fun export(project: Int): Path =
        Files.createTempDirectory(tmp, "tree-").also { ProjectExporter(state).export(project, it) }

    /** What git holds of [tree], once this desk has committed it. */
    private fun committed(tree: Path) = CommittedShow(
        RecordHasher.fromDir(tree).mapValues { it.value.hash }, Files.readString(tree.resolve("project.json")),
    )

    private fun between(from: Path, to: Path, format: Int = SUPPORTED_FORMAT_VERSION) = PulledChanges.between(committed(from), to, format)

    private fun pull(project: Int, from: Path, to: Path): RecordRestorer.PutIn? =
        RecordRestorer(state).putIn(project, WriteOrigin.pull(), between(from, to) ?: return null) {}

    /** [tree] with [targets] laid over it as another desk writes them. */
    private fun changed(tree: Path, targets: Map<RecordKey, RecordImage?>): Path {
        val next = Files.createTempDirectory(tmp, "tree-")
        tree.toFile().copyRecursively(next.toFile(), overwrite = true)
        for ((key, image) in targets) {
            val folder = next.resolve(key.tableName)
            when {
                key.tableName == SyncDispositions.PROJECT_FOLDER -> Files.writeString(next.resolve("project.json"), image!!.json)
                key.tableName == RecordFolders.SCRIPTS -> {
                    val meta = folder.resolve("${key.uuid}.meta.json")
                    val body = folder.resolve("${key.uuid}.kts")
                    if (image == null) {
                        Files.delete(meta)
                        Files.delete(body)
                    } else {
                        Files.writeString(body, Files.readString(body) + "\n// edited")
                    }
                }
                image == null -> Files.delete(folder.resolve("${key.uuid}.json"))
                else -> Files.writeString(folder.resolve("${key.uuid}.json"), image.json)
            }
        }
        return next
    }

    private val onVenue = with(RecordFolders) { setOf(SHOW_HIDES, SHOW_OVERRIDES, SHOW_COLOURS, SHOW_GROUP_ORDERS, SHOW_PARK_RELEASES) }

    @Test
    fun `every folder's records changed, taken away and added land as the whole import lands them`() =
        eachRecord(seedRichProject(state), PULLABLE_FOLDERS - onVenue)

    @Test
    fun `a show on a venue's own records land so too`() = eachRecord(seedShowOnVenue(state).showId, onVenue)

    private fun eachRecord(project: Int, folders: Set<String>) {
        val all = images(project)
        val tree = export(project)
        for (folder in folders.sorted()) {
            val keys = all.keys.filter { it.tableName == folder }.sortedBy { it.uuid.toString() }
            assertTrue(keys.isNotEmpty(), "the fixture holds a $folder record")
            keys.forEachIndexed { i, key ->
                if (folder != SyncDispositions.PROJECT_FOLDER) thereAndBack(project, tree, withDependents(all, key).associateWith { null }, i == 0)
                if (folder != RecordFolders.SHOW_HIDES) thereAndBack(project, tree, mapOf(key to edited(folder, all.getValue(key))), i == 0)
            }
        }
    }

    /** Pull [targets], then the tree without them, holding the first to the whole import when [compared]. */
    private fun thereAndBack(project: Int, tree: Path, targets: Map<RecordKey, RecordImage?>, compared: Boolean) {
        val before = images(project)
        val next = changed(tree, targets)
        assertNotNull(pull(project, tree, next), "$targets go in record by record")
        val pulled = images(project)
        for ((key, image) in pulled) before[key]?.let { assertEquals(it.rowId, image.rowId, "$key keeps its row") }
        assertEquals(before.filterKeys { it !in targets }.mapValues { it.value.hash }, pulled.filterKeys { it !in targets }.mapValues { it.value.hash })
        if (compared) {
            ProjectImporter(state).replaceFromWorkingTree(project, next)
            assertEquals(hashes(project), pulled.mapValues { it.value.hash }, "as the whole import of $targets")
        }
        assertNotNull(pull(project, next, tree), "$targets go back record by record")
        assertEquals(before.mapValues { it.value.hash }, hashes(project))
    }

    @Test
    fun `a tree with nothing of another desk's writes nothing`() {
        val project = seedRichProject(state)
        val tree = export(project)
        assertEquals(emptyMap(), between(tree, tree)!!.targets)
        val mark = state.history.writes.mark()

        assertNotNull(pull(project, tree, tree))

        assertEquals(emptySet(), state.history.writes.since(mark))
    }

    @Test
    fun `an older format and a new pin are imported whole`() {
        val onVenue = seedShowOnVenue(state).showId
        val tree = export(onVenue)
        assertNull(between(tree, tree, SUPPORTED_FORMAT_VERSION - 1))
        val moved = changed(tree, emptyMap())
        moved.resolve("project.json").let { Files.writeString(it, Files.readString(it).replace(Regex("\"venueVersion\": *\\d+"), "\"venueVersion\": 99")) }
        assertNull(between(tree, moved))
    }

    @Test
    fun `a record left naming one taken away is imported whole`() {
        val rich = seedRichProject(state)
        val richTree = export(rich)
        val all = images(rich)
        val used = all.keys.first { it.tableName == RecordFolders.CUES && withDependents(all, it).size > 1 }
        assertNull(between(richTree, changed(richTree, mapOf(used to null))))
    }

    @Test
    fun `a record the importer would not keep as written is refused, with nothing changed`() {
        val project = seedRichProject(state)
        val tree = export(project)
        val all = images(project)
        val layer = all.entries.first { it.key.tableName == RecordFolders.CUE_LAYERS }
        val stray = layer.value.json.replace(Regex("\"cueUuid\": *\"[^\"]+\""), "\"cueUuid\": \"00000000-0000-0000-0000-000000000000\"")
        val stack = all.entries.first { it.key.tableName == RecordFolders.CUE_STACKS }

        val refused = pull(
            project, tree,
            changed(tree, mapOf(layer.key to layer.value.copy(json = stray), stack.key to edited(RecordFolders.CUE_STACKS, stack.value))),
        )

        assertNull(refused)
        assertEquals(all, images(project))
    }
}
