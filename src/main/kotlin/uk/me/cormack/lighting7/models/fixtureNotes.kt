package uk.me.cormack.lighting7.models

import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.java.javaUUID

/**
 * A note against a fixture (phone-views plan D22, D23): a reason and an optional line of text, open
 * until someone ticks it off. Written from Check on the phone; listed by the phone's Notes view and
 * counted at the desk.
 *
 * **Machine-local**, never synced and never cloned: a lamp that is out is a fact about the lantern in
 * this hall, not about the show. There is no project column. A note is keyed by the patch's **uuid**,
 * with no foreign key, so a note on a venue's house lantern is there in every show on the venue, a
 * detached show (which keeps its uuids) keeps its notes, and a deleted patch leaves its notes to be
 * listed apart under [fixtureLabel].
 */
object DaoFixtureNotes : IntIdTable("fixture_notes") {
    val patchUuid = javaUUID("patch_uuid").index()
    /** The fixture's name when the note was written, for a note whose fixture is not in the rig. */
    val fixtureLabel = varchar("fixture_label", FIXTURE_NOTE_LABEL_MAX)
    val kind = enumerationByName<FixtureNoteKind>("kind", 16)
    val text = varchar("text", FIXTURE_NOTE_TEXT_MAX).nullable()
    val createdAt = utcInstant("created_at")
    val createdBy = varchar("created_by", FIXTURE_NOTE_BY_MAX)
    /** Null while the note is open. */
    val resolvedAt = utcInstant("resolved_at").nullable()
    val resolvedBy = varchar("resolved_by", FIXTURE_NOTE_BY_MAX).nullable()
}

enum class FixtureNoteKind { LAMP, GEL, FOCUS, DATA, OTHER }

const val FIXTURE_NOTE_TEXT_MAX = 500
const val FIXTURE_NOTE_LABEL_MAX = 255
const val FIXTURE_NOTE_BY_MAX = 100
