package uk.me.cormack.lighting7.history

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoBuskBanks
import uk.me.cormack.lighting7.models.DaoBuskColumns
import uk.me.cormack.lighting7.models.DaoBuskPads
import uk.me.cormack.lighting7.models.DaoCueLayers
import uk.me.cormack.lighting7.models.DaoCues
import uk.me.cormack.lighting7.models.DaoLookRows
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.DaoProjects
import uk.me.cormack.lighting7.models.DaoShowColours
import uk.me.cormack.lighting7.models.DaoShowGroupOrders
import uk.me.cormack.lighting7.models.DaoShowHides
import uk.me.cormack.lighting7.models.DaoShowOverrides
import uk.me.cormack.lighting7.models.DaoShowParkReleases
import uk.me.cormack.lighting7.sync.MapSink
import uk.me.cormack.lighting7.sync.ProjectExporter
import uk.me.cormack.lighting7.sync.RecordFolders
import uk.me.cormack.lighting7.sync.RecordImage
import uk.me.cormack.lighting7.sync.RecordKey
import uk.me.cormack.lighting7.sync.SyncDispositions
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.seedRichProject
import uk.me.cormack.lighting7.testsupport.seedShowOnVenue
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A commit exports only the records it touched (UI latency plan P6): after any write to any journaled
 * table, the record cache is what exporting the whole folder would make it.
 */
class NarrowedJournalTest : RouteIntegrationTest() {

    private fun exported(project: Int, folder: String): Map<RecordKey, RecordImage> =
        MapSink().also { ProjectExporter(state).exportKinds(project, setOf(folder), it) }.images

    private fun cached(project: Int, folder: String) = state.history.recordsIn(project, setOf(folder))

    /** Run [write] in a commit that must change [folder]'s records, and hold the cache to the whole folder. */
    private fun changes(project: Int, folder: String, what: String, write: JdbcTransaction.() -> Unit) {
        val before = cached(project, folder)
        WriteOrigin.with(WriteOrigin(HistorySource.DESK)) { transaction(state.database) { write() } }
        assertTrue(state.history.isJournaled(project), "$what: the history was cleared")
        assertNotEquals(before, cached(project, folder), "$what: the journal saw nothing")
        assertEquals(exported(project, folder), cached(project, folder), what)
    }

    /** The rows of [table] written into [project]'s records, with what each row holds. */
    private fun rowsOf(project: Int, table: IdTable<Int>): List<Map<Column<*>, Any?>> = transaction(state.database) {
        val folder = SyncDispositions.folderOf(table)!!
        val records = cached(project, folder).values.mapTo(HashSet()) { it.rowId }
        val sql = "SELECT ${table.tableName}.id, ${TouchedRows.recordOf(table, table.tableName)} FROM ${table.tableName}"
        val ids = exec(sql) { rs -> buildList { while (rs.next()) if (rs.getInt(2) in records) add(rs.getInt(1)) } }.orEmpty()
        table.selectAll().where { table.id inList ids }.map { row -> table.columns.associateWith { row[it] } }
    }

    @Suppress("UNCHECKED_CAST") // A value goes back into the column it was read from.
    private fun insertAgain(table: IdTable<Int>, values: Map<Column<*>, Any?>) {
        table.insert { row -> values.forEach { (column, value) -> row[column as Column<Any?>] = value } }
    }

    /** Every row of every journaled table [project] holds, changed, put back, deleted and inserted again. */
    @Suppress("UNCHECKED_CAST") // Every portable table is an IntIdTable with a uuid.
    private fun everyWriteIsSeenWhole(project: Int): Set<Table> {
        state.history.ensure(project)
        val covered = mutableSetOf<Table>()
        for (table in TouchedRows.JOURNALED) {
            table as IdTable<Int>
            val folder = SyncDispositions.folderOf(table)!!
            val uuid = table.columns.single { it.name == "uuid" } as Column<UUID>
            for (row in rowsOf(project, table).also { if (it.isNotEmpty()) covered += table }.take(3)) {
                val id = row.getValue(table.id) as EntityID<Int>
                changes(project, folder, "update ${table.tableName}") { table.update({ table.id eq id }) { it[uuid] = UUID.randomUUID() } }
                changes(project, folder, "put back ${table.tableName}") { table.update({ table.id eq id }) { it[uuid] = row.getValue(uuid) as UUID } }
                if (table == DaoProjects) continue
                changes(project, folder, "delete ${table.tableName}") { table.deleteWhere { table.id eq id } }
                changes(project, folder, "insert ${table.tableName}") { insertAgain(table, row) }
            }
        }
        return covered
    }

    @Test
    fun `every kind of write to every journaled table leaves the cache as a whole export would`() {
        val covered = everyWriteIsSeenWhole(seedRichProject(state))
        assertEquals(VENUE_SHOW_TABLES, TouchedRows.JOURNALED - covered, "a journaled table the fixture holds no row of")
    }

    @Test
    fun `and so does every kind of write to a show on a venue`() {
        val covered = everyWriteIsSeenWhole(seedShowOnVenue(state).showId)
        assertEquals(emptySet(), VENUE_SHOW_TABLES - covered)
    }

    @Test
    fun `an embedded row that moves changes the record it left and the one it joined`() {
        val project = seedRichProject(state)
        state.history.ensure(project)
        transaction(state.database) {
            val look = DaoLookRows.selectAll().first()
            val other = DaoLooks.selectAll().first { it[DaoLooks.id] != look[DaoLookRows.look] && it[DaoLooks.project].value == project }
            look[DaoLookRows.id] to other[DaoLooks.id]
        }.let { (row, look) ->
            changes(project, RecordFolders.LOOKS, "move a Look's row") { DaoLookRows.update({ DaoLookRows.id eq row }) { it[DaoLookRows.look] = look } }
        }
        assertEquals(2, state.history.entries(project).first().changes.size)
    }

    @Test
    fun `a bank deleted before its pads is a page changed all the same`() {
        val project = seedRichProject(state)
        state.history.ensure(project)
        val bank = transaction(state.database) { bankOf(project) }
        changes(project, RecordFolders.BUSK_PAGES, "delete a bank, then its pads") {
            DaoBuskBanks.deleteWhere { DaoBuskBanks.id eq bank }
            DaoBuskPads.deleteWhere { DaoBuskPads.bank eq bank }
        }
    }

    /** A bank of [project]'s with a pad on it. */
    private fun bankOf(project: Int) = DaoBuskPads.select(DaoBuskPads.bank).first {
        val column = DaoBuskBanks.select(DaoBuskBanks.column).where { DaoBuskBanks.id eq it[DaoBuskPads.bank] }.single()[DaoBuskBanks.column]
        val page = DaoBuskColumns.select(DaoBuskColumns.page).where { DaoBuskColumns.id eq column }.single()[DaoBuskColumns.page]
        cached(project, RecordFolders.BUSK_PAGES).values.any { image -> image.rowId == page.value }
    }[DaoBuskPads.bank]

    @Test
    fun `a record written again as it was, in a new row, is found when it goes`() {
        val project = seedRichProject(state)
        state.history.ensure(project)
        val row = rowsOf(project, DaoCueLayers).first()
        val old = row.getValue(DaoCueLayers.id)
        WriteOrigin.with(WriteOrigin(HistorySource.DESK)) {
            transaction(state.database) {
                DaoCueLayers.deleteWhere { DaoCueLayers.uuid eq (row.getValue(DaoCueLayers.uuid) as UUID) }
                insertAgain(DaoCueLayers, row - DaoCueLayers.id)
            }
        }
        assertTrue(state.history.entries(project).isEmpty(), "nothing in it changed")
        val key = RecordKey(RecordFolders.CUE_LAYERS, row.getValue(DaoCueLayers.uuid) as UUID)
        assertNotEquals(old.toString(), assertNotNull(state.history.recordOf(project, key)).rowId.toString())
        changes(project, RecordFolders.CUE_LAYERS, "delete the layer") { DaoCueLayers.deleteWhere { DaoCueLayers.uuid eq key.uuid } }
        assertNull(state.history.recordOf(project, key))
    }

    @Test
    fun `a write after a rolled back one, and one on a new connection, are still seen`() {
        val project = seedRichProject(state)
        state.history.ensure(project)
        fun rename(name: String) = DaoCues.update({ DaoCues.project eq project }) { it[DaoCues.name] = name }
        runCatching { transaction(state.database) { rename("Never"); error("rolled back") } }
        changes(project, RecordFolders.CUES, "after a rollback") { rename("Once") }
        // What a replaced connection leaves: the temporary tables gone, and with them the triggers.
        transaction(state.database) {
            exec("SELECT name FROM temp.sqlite_master WHERE type = 'trigger'") { rs -> buildList { while (rs.next()) add(rs.getString(1)) } }
                .orEmpty().forEach { exec("DROP TRIGGER temp.$it") }
        }
        changes(project, RecordFolders.CUES, "with its triggers gone") { rename("Twice") }
    }

    @Test
    fun `a commit reads only the records it touched, and a folder whole where it cannot tell`() {
        val project = seedRichProject(state)
        state.history.ensure(project)
        val touched = TouchedRows()
        fun <T : Table> taken(vararg tables: T, watch: Boolean = true, write: JdbcTransaction.() -> Unit): Map<String, Set<Int>?> =
            transaction(state.database) {
                if (watch) touched.watch(this, tables.toList())
                write()
                touched.take(this, tables.toSet()).rows.also { rollback(); touched.forget() }
            }

        val cue = transaction(state.database) { DaoCues.select(DaoCues.id).where { DaoCues.project eq project }.first()[DaoCues.id] }
        val rename: JdbcTransaction.() -> Unit = { DaoCues.update({ DaoCues.id eq cue }) { it[DaoCues.name] = "New" } }
        assertEquals(mapOf(RecordFolders.CUES to setOf(cue.value)), taken(DaoCues, write = rename))
        assertEquals(emptyMap(), taken(DaoCues) { DaoCues.update({ DaoCues.id eq -1 }) { it[DaoCues.name] = "None" } }, "no row changed")
        val layer = transaction(state.database) { DaoCueLayers.select(DaoCueLayers.id).where { DaoCueLayers.cue eq cue }.firstOrNull()?.get(DaoCueLayers.id) }
            ?: transaction(state.database) { DaoCueLayers.select(DaoCueLayers.id).first()[DaoCueLayers.id] }
        assertEquals(
            mapOf(RecordFolders.CUE_LAYERS to setOf(layer.value)),
            taken(DaoCueLayers) { DaoCueLayers.deleteWhere { DaoCueLayers.id eq layer } }, "no other record can name a layer",
        )
        val palette = transaction(state.database) { DaoPalettes.select(DaoPalettes.id).where { DaoPalettes.project eq project }.first()[DaoPalettes.id] }
        assertEquals(
            mapOf(RecordFolders.PALETTES to null, RecordFolders.CUES to null),
            taken(DaoPalettes, DaoCues) { rename(); DaoPalettes.deleteWhere { DaoPalettes.id eq palette } },
            "a cue layer can name a palette",
        )
        assertEquals(
            mapOf(SyncDispositions.PROJECT_FOLDER to null),
            taken(DaoProjects) { DaoProjects.update({ DaoProjects.id eq project }) { it[DaoProjects.description] = "x" } },
        )
    }

    /** A record taken away sends every touched folder back whole; an embedded row taken away does not. */
    @Test
    fun `other folders name only whole records, never a row embedded in one`() {
        for (table in TouchedRows.JOURNALED) for (named in table.columns.mapNotNull { it.referee?.table }) {
            val folder = SyncDispositions.folderOf(named) ?: continue
            if (folder != SyncDispositions.folderOf(table)) assertEquals(SyncDispositions.recordTableOf(folder), named, table.tableName)
        }
    }

    private companion object {
        /** The journaled tables only a show on a venue has rows in. */
        val VENUE_SHOW_TABLES: Set<Table> = setOf(DaoShowHides, DaoShowOverrides, DaoShowColours, DaoShowGroupOrders, DaoShowParkReleases)
    }
}
