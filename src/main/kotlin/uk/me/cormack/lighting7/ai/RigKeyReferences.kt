package uk.me.cormack.lighting7.ai

import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.select
import uk.me.cormack.lighting7.midi.Binding
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.midi.decodeBinding
import uk.me.cormack.lighting7.midi.JobItem
import uk.me.cormack.lighting7.midi.decodeJobItems
import uk.me.cormack.lighting7.midi.encodeJobItems
import uk.me.cormack.lighting7.models.DaoSurfaceJob
import uk.me.cormack.lighting7.models.DaoSurfaceJobs
import uk.me.cormack.lighting7.midi.encodePayload
import uk.me.cormack.lighting7.models.DaoBuskRigRows
import uk.me.cormack.lighting7.models.DaoBuskRigTile
import uk.me.cormack.lighting7.models.DaoBuskRigTiles
import uk.me.cormack.lighting7.models.DaoControlSurfaceBinding
import uk.me.cormack.lighting7.models.DaoControlSurfaceBindings
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueAdHocFx
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoCueLayers
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignments
import uk.me.cormack.lighting7.models.DaoCues
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookFxEntity
import uk.me.cormack.lighting7.models.DaoLookFx
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoLookRows
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoScript
import uk.me.cormack.lighting7.models.DaoScripts
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPaletteRow
import uk.me.cormack.lighting7.models.DaoPaletteRows
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.sameLane
import java.util.UUID
import uk.me.cormack.lighting7.models.entrySlotsOf
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.models.placeLabel

/**
 * Where a project's own stored records name a fixture by key or a group by name — cue rows, ad-hoc
 * effects, palette-layer targets, transition lanes and the heads a cue keeps live, Look rows and effects, template rows, surface bindings and surface jobs' items — for MCP's
 * patch edits: who still names a key `unpatch_fixtures` removes, and the rewrite `rename_fixtures`
 * and `edit_groups` make. A cell is named `<fixture key>.<cell>`, so a fixture key also matches its
 * cells. Scripts are Kotlin source, so they are only ever reported. Inside a transaction.
 */
internal object RigKeyReferences {
    /** Who names a key: `CUE | LOOK | PALETTE | BINDING | SURFACE_JOB | SCRIPT`, [id] the record's row id in its own table. */
    data class User(val kind: String, val id: Int, val name: String)

    /** What a rewrite changed: the records to republish and announce. */
    class Touched {
        /** The cues a rewrite touched, for `republishCueIfLive` and `cuesRecomposed`. */
        val cues = LinkedHashSet<Int>()
        val looks = LinkedHashSet<UUID>()
        val palettes = LinkedHashSet<UUID>()
        var bindings = 0
        var buskTiles = 0
        val isEmpty get() = cues.isEmpty() && looks.isEmpty() && palettes.isEmpty() && bindings == 0 && buskTiles == 0
    }

    /**
     * Every user of [fixtureKeys] (a key or one of its cells) and [groupNames] in [project], keyed by
     * `fixture:<key>` / `group:<name>` as the answer names them. [patchedKeys] is every key in the
     * rig, so a fixture whose own key holds a `.` is never read as another's cell.
     */
    fun users(
        project: DaoProject,
        fixtureKeys: Set<String>,
        groupNames: Set<String>,
        patchedKeys: Set<String>,
    ): Map<String, List<User>> {
        val found = LinkedHashMap<String, LinkedHashSet<User>>()
        walk(project, Touched()) { user, type, key ->
            val name = match(type, key, fixtureKeys, groupNames, patchedKeys)
            if (name != null) found.getOrPut(name) { LinkedHashSet() } += user
            null
        }
        if (fixtureKeys.isNotEmpty() || groupNames.isNotEmpty()) {
            DaoScript.find { DaoScripts.project eq project.id }.forEach { script ->
                val user = User("SCRIPT", script.id.value, script.name)
                fixtureKeys.filter { "\"$it\"" in script.script }.forEach { found.getOrPut("fixture:$it") { LinkedHashSet() } += user }
                groupNames.filter { "\"$it\"" in script.script }.forEach { found.getOrPut("group:$it") { LinkedHashSet() } += user }
            }
        }
        return found.mapValues { it.value.toList() }
    }

    /**
     * Rename [fixtures] (old key → new) and [groups] (old name → new) everywhere [project] names
     * them, the renamed fixtures' busk rig cell tiles included. Every stored value is mapped once
     * from its old value, so a swap (a → b, b → a) lands as one. [patchedKeys] is every key in the
     * rig before the rename, as for [users].
     */
    fun rewrite(
        project: DaoProject,
        fixtures: Map<String, String>,
        groups: Map<String, String>,
        renamedPatchIds: Collection<Int>,
        patchedKeys: Set<String>,
    ): Touched {
        val touched = Touched()
        if (fixtures.isEmpty() && groups.isEmpty()) return touched
        walk(project, touched) { _, type, key -> renamed(type, key, fixtures, groups, patchedKeys) }
        if (renamedPatchIds.isNotEmpty()) {
            // A venue patch's tiles are every show's on that version: only this project's rows are rewritten.
            val rows = DaoBuskRigRows.select(DaoBuskRigRows.id).where { DaoBuskRigRows.project eq project.id }.map { it[DaoBuskRigRows.id] }
            DaoBuskRigTile.find {
                (DaoBuskRigTiles.patch inList renamedPatchIds.toList()) and DaoBuskRigTiles.elementKey.isNotNull() and (DaoBuskRigTiles.row inList rows)
            }
                .forEach { tile ->
                    val next = tile.elementKey?.let { renamed(TargetRef.Fixture.TYPE, it, fixtures, emptyMap(), patchedKeys) } ?: return@forEach
                    tile.elementKey = next
                    touched.buskTiles++
                }
        }
        return touched
    }

    /** The name [key] of [type] answers to among the given sets, or null. */
    private fun match(type: String, key: String, fixtureKeys: Set<String>, groupNames: Set<String>, patchedKeys: Set<String>): String? =
        when (type) {
            TargetRef.Fixture.TYPE -> fixtureOwner(key, fixtureKeys, patchedKeys)?.let { "fixture:$it" }
            TargetRef.Group.TYPE -> key.takeIf { it in groupNames }?.let { "group:$it" }
            else -> null
        }

    private fun renamed(
        type: String,
        key: String,
        fixtures: Map<String, String>,
        groups: Map<String, String>,
        patchedKeys: Set<String>,
    ): String? =
        when (type) {
            TargetRef.Fixture.TYPE -> fixtureOwner(key, fixtures.keys, patchedKeys)?.let { old -> fixtures.getValue(old) + key.removePrefix(old) }
            TargetRef.Group.TYPE -> groups[key]
            else -> null
        }

    /**
     * The fixture key among [keys] that [key] is, or is a cell of — the longest, should two nest. A
     * [key] that is itself one of [patchedKeys] is that fixture, never a cell.
     */
    private fun fixtureOwner(key: String, keys: Set<String>, patchedKeys: Set<String>): String? = when (key) {
        in keys -> key
        in patchedKeys -> null
        else -> keys.filter { key.startsWith("$it.") }.maxByOrNull { it.length }
    }

    /**
     * Visit every key-naming value in [project]'s own records; a non-null answer from [visit] is the
     * value's replacement, written back and recorded in [touched].
     */
    private fun walk(project: DaoProject, touched: Touched, visit: (User, String, String) -> String?) {
        // An effect's target may be a selection (effects plan D3): each fixture and group it names is
        // visited, and the key rebuilt when any of them is renamed.
        fun visitFx(user: User, type: String, key: String): String? {
            if (type != FxTargetsRef.Selection.TYPE) return visit(user, type, key)
            val items = FxTargetsRef.Selection.parseKey(key) ?: return null
            var changed = false
            val next = items.map { item ->
                val renamed = visit(user, item.discriminator, item.key) ?: return@map item
                changed = true
                when (item) {
                    is TargetRef.Fixture -> TargetRef.Fixture(renamed)
                    is TargetRef.Group -> TargetRef.Group(renamed)
                }
            }
            return if (changed) FxTargetsRef.Selection(next).key else null
        }

        val cues = DaoCue.find { DaoCues.project eq project.id }.associateBy { it.id.value }
        if (cues.isNotEmpty()) {
            val ids = cues.keys.toList()
            // A cue is named with every place it has — `Dawn (Act 1 Q14, Act 2 Q3)` — read for every cue at once.
            val places = entrySlotsOf(ids)
            fun cueUser(id: Int) = cues.getValue(id).let { cue ->
                val where = places[id].orEmpty().joinToString { it.placeLabel() }
                User("CUE", id, if (where.isEmpty()) cue.name else "${cue.name} ($where)")
            }
            fun touch(id: Int) { touched.cues += id }
            DaoCueAttributeAssignment.find { DaoCueAttributeAssignments.cue inList ids }.forEach { row ->
                val cueId = row.readValues[DaoCueAttributeAssignments.cue].value
                visit(cueUser(cueId), row.targetType, row.targetKey)?.let { row.targetKey = it; touch(cueId) }
            }
            DaoCueAdHocFxEntity.find { DaoCueAdHocFx.cue inList ids }.forEach { row ->
                val cueId = row.readValues[DaoCueAdHocFx.cue].value
                visitFx(cueUser(cueId), row.targetType, row.targetKey)?.let { row.targetKey = it; touch(cueId) }
            }
            // A palette layer's targets; a Look's layer names none (absolute-looks plan D1).
            DaoCueLayer.find { (DaoCueLayers.cue inList ids) and DaoCueLayers.look.isNull() }.forEach { layer ->
                val cueId = layer.readValues[DaoCueLayers.cue].value
                var changed = false
                val targets = layer.targets.map { t ->
                    visit(cueUser(cueId), t.type, t.key)?.let { changed = true; t.copy(key = it) } ?: t
                }
                if (changed) { layer.targets = targets; touch(cueId) }
            }
            // The heads a cue keeps live through Move in dark, by key (move-in-dark plan D3).
            for ((cueId, cue) in cues) {
                val setting = cue.moveInDarkSettings
                if (setting.live.isEmpty()) continue
                var changed = false
                val live = setting.live.map { key ->
                    visit(cueUser(cueId), TargetRef.Fixture.TYPE, key)?.also { changed = true } ?: key
                }
                if (changed) { cue.moveInDarkSettings = setting.copy(live = live.distinct()); touch(cueId) }
            }
            for ((cueId, cue) in cues) {
                val renamed = mutableListOf<TransitionLaneDto>()
                val lanes = cue.transition.map { lane ->
                    val target = lane.target ?: return@map lane
                    visit(cueUser(cueId), target.type, target.key)?.let { lane.copy(target = target.copy(key = it)).also(renamed::add) } ?: lane
                }
                if (renamed.isEmpty()) continue
                // A lane already naming the new key named nothing in the rig, so the renamed lane replaces it.
                cue.transition = lanes.filter { lane -> lane in renamed || renamed.none(lane::sameLane) }.distinct()
                touch(cueId)
            }
        }

        val looks = DaoLook.find { DaoLooks.project eq project.id }.associateBy { it.id.value }
        if (looks.isNotEmpty()) {
            val ids = looks.keys.toList()
            fun lookUser(id: Int) = User("LOOK", id, looks.getValue(id).name)
            DaoLookRow.find { DaoLookRows.look inList ids }.forEach { row ->
                val lookId = row.readValues[DaoLookRows.look].value
                visit(lookUser(lookId), row.targetType, row.targetKey)?.let { row.targetKey = it; touched.looks += looks.getValue(lookId).uuid }
                row.elementKey?.let { element ->
                    visit(lookUser(lookId), TargetRef.Fixture.TYPE, element)?.let { row.elementKey = it; touched.looks += looks.getValue(lookId).uuid }
                }
            }
            DaoLookFxEntity.find { DaoLookFx.look inList ids }.forEach { row ->
                val lookId = row.readValues[DaoLookFx.look].value
                visitFx(lookUser(lookId), row.targetType, row.targetKey)?.let { row.targetKey = it; touched.looks += looks.getValue(lookId).uuid }
            }
        }

        val templates = DaoPalette.find { DaoPalettes.project eq project.id }.associateBy { it.id.value }
        if (templates.isNotEmpty()) {
            DaoPaletteRow.find { DaoPaletteRows.palette inList templates.keys.toList() }.forEach { row ->
                val paletteId = row.readValues[DaoPaletteRows.palette].value
                val template = templates.getValue(paletteId)
                visit(User("PALETTE", paletteId, template.name), row.targetType, row.targetKey)
                    ?.let { row.targetKey = it; touched.palettes += template.uuid }
            }
        }

        DaoControlSurfaceBinding.find { DaoControlSurfaceBindings.project eq project.id }.forEach { binding ->
            val target = decodeBinding(binding.targetPayload, binding.targetType)
            val user = User(
                "BINDING", binding.id.value,
                listOfNotNull(binding.deviceTypeKey, binding.controlId, binding.bank?.let { "bank $it" }).joinToString(" "),
            )
            target.renamed { type, key -> visit(user, type, key) }?.let {
                binding.targetPayload = it.encodePayload()
                touched.bindings++
            }
        }

        DaoSurfaceJob.find { DaoSurfaceJobs.project eq project.id }.forEach { job ->
            val items = decodeJobItems(job.items) ?: return@forEach
            val user = User("SURFACE_JOB", job.id.value, listOfNotNull(job.deviceTypeKey, job.region, job.bank?.let { "bank $it" }).joinToString(" "))
            var changed = false
            val next = items.map { item ->
                val renamed = item?.renamed { type, key -> visit(user, type, key) }
                if (renamed != null) changed = true
                renamed ?: item
            }
            if (changed) {
                job.items = encodeJobItems(next)
                touched.bindings++
            }
        }
    }

    /** This job item with the fixture or group it names passed through [rename]; null when nothing changed. */
    private fun JobItem.renamed(rename: (String, String) -> String?): JobItem? = when (this) {
        is JobItem.Fixture -> rename(TargetRef.Fixture.TYPE, key)?.let { JobItem.Fixture(it) }
        is JobItem.Group -> rename(TargetRef.Group.TYPE, key)?.let { JobItem.Group(it) }
        is JobItem.Function -> Binding(does, on).renamed(rename)?.let { copy(on = it.on) }
        is JobItem.Record -> null
    }

    /** This binding with the fixture or group it acts on passed through [rename]; null when nothing changed. */
    private fun Binding.renamed(rename: (String, String) -> String?): Binding? = when (val subject = on) {
        is Subject.Fixture -> rename(TargetRef.Fixture.TYPE, subject.key)?.let { copy(on = Subject.Fixture(it)) }
        is Subject.Group -> rename(TargetRef.Group.TYPE, subject.key)?.let { copy(on = Subject.Group(it)) }
        else -> null
    }
}
