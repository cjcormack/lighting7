package uk.me.cormack.lighting7.models

import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import uk.me.cormack.lighting7.fixture.TriggerIndex
import java.util.UUID

/** The Looks, palettes and cues whose rows an import has written, by uuid. */
class RowOwners(val looks: Set<UUID>, val palettes: Set<UUID>, val cues: Set<UUID>)

/**
 * Delete every stored row of [project] that names a one-shot trigger or its arm (stage-view plan
 * session 9, D15): Look rows and effects, template rows and effects, cue rows and cue effects. The
 * write boundaries refuse such a row from now on (`fixture/TriggerGuard.kt`); this clears what was
 * stored before they did — the Twin Shot's `output1`, `output2` and `master` were plain sliders until
 * this session, so any of them could have been recorded.
 *
 * Judged exactly as the write boundary judges a new row ([TriggerIndex.refusal]): a row naming a
 * trigger on a fixture or group that carries one, and a row with no target of its own (a generic
 * template row, a palette's effect) naming any trigger's name at all. Returns how many rows went.
 * Must run inside a transaction.
 *
 * Every sync import runs it, so an archive written before v21 cannot bring a raised trigger back.
 * [only] judges the rows of those records and no others.
 */
fun stripTriggerRows(project: DaoProject, only: RowOwners? = null): Int {
    val index = TriggerIndex.of(project)
    fun refused(type: String?, key: String?, attribute: String?) = index.refusal(type, key, attribute, "") != null

    var stripped = 0
    val looks = DaoLook.find { DaoLooks.project eq project.id }.filter { only == null || it.uuid in only.looks }.map { it.id }
    if (looks.isNotEmpty()) {
        DaoLookRow.find { DaoLookRows.look inList looks }
            .filter { refused(it.targetType, it.elementKey?.let { e -> "${it.targetKey}.$e" } ?: it.targetKey, it.attribute) }
            .forEach { it.delete(); stripped++ }
        DaoLookFxEntity.find { DaoLookFx.look inList looks }
            .filter { refused(it.targetType, it.targetKey, it.attribute) }
            .forEach { it.delete(); stripped++ }
    }
    val templates = DaoPalette.find { DaoPalettes.project eq project.id }.filter { only == null || it.uuid in only.palettes }.map { it.id }
    if (templates.isNotEmpty()) {
        DaoPaletteRow.find { DaoPaletteRows.palette inList templates }
            .filter { refused(it.targetType, it.targetKey, it.attribute) }
            .forEach { it.delete(); stripped++ }
        DaoPaletteFxEntity.find { DaoPaletteFx.palette inList templates }
            .filter { refused(null, null, it.attribute) }
            .forEach { it.delete(); stripped++ }
    }
    val cues = DaoCue.find { DaoCues.project eq project.id }.filter { only == null || it.uuid in only.cues }.map { it.id }
    if (cues.isNotEmpty()) {
        DaoCueAttributeAssignment.find { DaoCueAttributeAssignments.cue inList cues }
            .filter { refused(it.targetType, it.targetKey, it.attribute) }
            .forEach { it.delete(); stripped++ }
        DaoCueAdHocFxEntity.find { DaoCueAdHocFx.cue inList cues }
            .filter { refused(it.targetType, it.targetKey, it.attribute) }
            .forEach { it.delete(); stripped++ }
    }
    return stripped
}
