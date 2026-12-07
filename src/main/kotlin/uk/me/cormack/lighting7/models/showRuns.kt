package uk.me.cormack.lighting7.models

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.dao.IntEntity
import org.jetbrains.exposed.v1.dao.IntEntityClass
import org.jetbrains.exposed.v1.javatime.duration
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import java.time.Duration

// ─── Show runs (show-time plan §3, D9–D13) ──────────────────────────────────────────────────────
//
// A **run** is one evening of the show from Start to Down: its type, when it started and ended and
// how, its booked curtain and interval, and the show report. Its **marks** are the phases (pre-show,
// each act, the interval, Down), the scenes inside the acts and the stops, each with when it opened
// and closed. A mark keeps its bookmark's uuid and a snapshot of its label, title and first cue
// number, so renaming or moving a bookmark leaves an old report as it was.
//
// Runs are a log, not show content (D13): they sync with the show (`showRuns/`, marks embedded), but
// the show history never journals them, a snapshot restore and an undo leave them as they stand, and
// a clone carries none.

/** A run's type (D11). Averages are over [PREVIEW] and [PERFORMANCE] only. */
enum class ShowRunKind { TECH, DRESS, PREVIEW, PERFORMANCE, OTHER }

/** How a run ended: at Down, or by a Stop before it (D6, D9). */
enum class ShowRunEnd { DOWN, STOPPED }

/** What a mark times: a phase of the evening, a scene inside an act, or a stop (D2, D7, D9). */
enum class ShowRunMarkKind { PHASE, SCENE, STOP }

/** The phase of the evening (D2); a stopped show has none. */
enum class ShowPhase { PRE_SHOW, ACT, INTERVAL, DOWN }

object DaoShowRuns : IntIdTable("show_runs") {
    val project = reference("project_id", DaoProjects)
    val kind = enumerationByName<ShowRunKind>("kind", 16)
    val startedAt = utcInstant("started_at")
    val endedAt = utcInstant("ended_at").nullable()
    val endedBy = enumerationByName<ShowRunEnd>("ended_by", 16).nullable()
    /** The curtain this run booked: the show's curtain time on the run's show day, or as edited (D10). */
    val curtainAt = utcInstant("curtain_at").nullable()
    /** The interval this run booked, copied from the show's at Start (D10). */
    val intervalLength = duration("interval_length").nullable()
    val showReport = text("show_report").nullable()
    val uuid = javaUUID("uuid").autoGenerate()
}

class DaoShowRun(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<DaoShowRun>(DaoShowRuns)

    var project by DaoProject referencedOn DaoShowRuns.project
    var kind by DaoShowRuns.kind
    var startedAt by DaoShowRuns.startedAt
    var endedAt by DaoShowRuns.endedAt
    var endedBy by DaoShowRuns.endedBy
    var curtainAt by DaoShowRuns.curtainAt
    var intervalLength by DaoShowRuns.intervalLength
    var showReport by DaoShowRuns.showReport
    var uuid by DaoShowRuns.uuid

    val marks by DaoShowRunMark referrersOn DaoShowRunMarks.run

    /** The marks in the order they opened, ties by kind and uuid so every desk lists them alike. */
    fun orderedMarks(): List<DaoShowRunMark> =
        marks.sortedWith(compareBy<DaoShowRunMark>({ it.startedAt }, { it.kind.ordinal }, { it.uuid }))
}

object DaoShowRunMarks : IntIdTable("show_run_marks") {
    val run = reference("run_id", DaoShowRuns, onDelete = ReferenceOption.CASCADE)
    val kind = enumerationByName<ShowRunMarkKind>("kind", 16)
    /** Set on a [ShowRunMarkKind.PHASE] mark only. */
    val phase = enumerationByName<ShowPhase>("phase", 16).nullable()
    /** The act's or scene's bookmark; null for a house phase, a stop, and an act that is a stack (D8). */
    val bookmarkUuid = javaUUID("bookmark_uuid").nullable()
    /** Snapshots of the bookmark's label and title (or the stack's name, D8) when the mark opened. */
    val label = varchar("label", BOOKMARK_LABEL_MAX).nullable()
    val title = varchar("title", SHOW_RUN_MARK_TITLE_MAX).nullable()
    /** A snapshot of the number of the cue whose GO opened the mark. */
    val cueNumber = varchar("cue_number", 20).nullable()
    val startedAt = utcInstant("started_at")
    val endedAt = utcInstant("ended_at").nullable()
    val uuid = javaUUID("uuid").autoGenerate()
}

class DaoShowRunMark(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<DaoShowRunMark>(DaoShowRunMarks)

    var run by DaoShowRun referencedOn DaoShowRunMarks.run
    var kind by DaoShowRunMarks.kind
    var phase by DaoShowRunMarks.phase
    var bookmarkUuid by DaoShowRunMarks.bookmarkUuid
    var label by DaoShowRunMarks.label
    var title by DaoShowRunMarks.title
    var cueNumber by DaoShowRunMarks.cueNumber
    var startedAt by DaoShowRunMarks.startedAt
    var endedAt by DaoShowRunMarks.endedAt
    var uuid by DaoShowRunMarks.uuid
}

/** A mark's title holds a bookmark's title or a stack's name, whichever is longer. */
const val SHOW_RUN_MARK_TITLE_MAX = 255

const val SHOW_REPORT_MAX = 20_000

/** The longest interval a show may book (D10). */
val INTERVAL_LENGTH_MAX: Duration = Duration.ofHours(4)

private val CURTAIN_TIME = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")

/** Whether [value] is a curtain time: a 24-hour local `HH:mm` (D1, D10). */
fun isCurtainTime(value: String): Boolean = CURTAIN_TIME.matches(value)

/** Whether [length] is an interval a show may book: more than nothing, at most [INTERVAL_LENGTH_MAX]. */
fun isIntervalLength(length: Duration): Boolean = !length.isNegative && !length.isZero && length <= INTERVAL_LENGTH_MAX

/**
 * Delete one run and its marks. Their CASCADE is not enforced (`PRAGMA foreign_keys` is off), so the
 * marks go by hand.
 */
fun DaoShowRun.deleteWithMarks() {
    DaoShowRunMarks.deleteWhere { DaoShowRunMarks.run eq this@deleteWithMarks.id }
    delete()
}

/** Delete every run of [project] with its marks. Inside a transaction. */
fun deleteShowRuns(project: DaoProject) {
    DaoShowRun.find { DaoShowRuns.project eq project.id }.forEach { it.deleteWithMarks() }
}
