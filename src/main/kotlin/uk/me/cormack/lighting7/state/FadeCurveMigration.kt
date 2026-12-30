package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.sync.LegacyNames
import java.nio.file.Path
import java.time.Instant
import javax.sql.DataSource

private val logger = LoggerFactory.getLogger("FadeCurveMigration")

/** `PRAGMA user_version` once [FadeCurveMigration] has run, the step after [BUSK_PAD_FUNCTION_USER_VERSION]. */
internal const val FADE_CURVE_USER_VERSION = 24

/**
 * Database step 24: a cue's `fade_curve` is an [EasingCurve] name. The names the screens once offered
 * and the desk never knew are moved to the curves they meant ([LegacyNames.fadeCurve]); any other
 * unknown name becomes `LINEAR`, which is how it played, with a warning.
 *
 * Runs after step 23. A database with a cue to move is backed up first to `<db>.pre-fade-curves-<utc>.db`.
 * Never twice: below [FADE_CURVE_USER_VERSION] is the only way in.
 */
internal object FadeCurveMigration {
    /** What the step did: the cues given a new name, those of them whose name meant nothing, and the backup taken. */
    data class Outcome(val moved: Int, val unknown: Int, val backup: Path?)

    /**
     * Run the step if the database is below [FADE_CURVE_USER_VERSION]. [dbPath] is the database file,
     * the backup's directory and stem; null skips the backup. Answers null when the database was
     * already marked.
     */
    fun runIfNeeded(dataSource: DataSource, database: Database, dbPath: String?, now: Instant = Instant.now()): Outcome? {
        val stale = transaction(database) {
            val version = userVersion()
            if (version >= FADE_CURVE_USER_VERSION) return@transaction null
            check(version >= BUSK_PAD_FUNCTION_USER_VERSION) { "Fade curves: step 23 has not run (user_version $version)" }
            val counts = linkedMapOf<String, Int>()
            exec("SELECT fade_curve, COUNT(*) FROM cues GROUP BY fade_curve") { rs ->
                while (rs.next()) counts[rs.getString(1)] = rs.getInt(2)
            }
            counts.filterKeys { name -> EasingCurve.entries.none { it.name == name } }
        } ?: return null
        val backup = if (stale.isNotEmpty()) dbPath?.let { backUpDatabase(dataSource, it, "pre-fade-curves", now) } else null
        var unknown = 0
        transaction(database) {
            for ((name, cues) in stale) {
                val renamed = LegacyNames.fadeCurve(name)
                val curve = EasingCurve.ofStored(renamed)
                if (curve.name != renamed) {
                    unknown += cues
                    logger.warn("Fade curves: {} cue(s) named an unknown curve '{}'; now {}", cues, name, curve)
                }
                exec("UPDATE cues SET fade_curve = ${sqlText(curve.name)} WHERE fade_curve = ${sqlText(name)}")
            }
            exec("PRAGMA user_version = $FADE_CURVE_USER_VERSION", explicitStatementType = StatementType.OTHER)
        }
        val moved = stale.values.sum()
        if (moved > 0) logger.info("Fade curves: {} cue(s) moved to today's names; backup {}", moved, backup ?: "skipped")
        return Outcome(moved, unknown, backup)
    }
}
