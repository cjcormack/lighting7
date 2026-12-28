package uk.me.cormack.lighting7.models

import org.jetbrains.exposed.v1.dao.IntEntity
import org.jetbrains.exposed.v1.dao.IntEntityClass
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.java.javaUUID

/**
 * Singleton machine identity. One row per install — bootstrapped on first
 * startup with `friendlyName = hostname` (see `State.initDatabase`). The
 * `uuid` is the stable identifier exposed in `installs.json` exports and
 * referenced in future cloud-sync attribution metadata. Machine-local;
 * never synced to the cloud repo.
 */
object DaoInstalls : IntIdTable("installs") {
    val uuid = javaUUID("uuid").autoGenerate()
    val friendlyName = varchar("friendly_name", 100)
    val createdAt = utcInstant("created_at")

    /**
     * Whether this desk polls GitHub for new releases in the background.
     *
     * Lives here rather than in `local.conf` because it is a per-machine preference a user can
     * change from the UI, and this table is already the machine's row. It is a *user* opt-out;
     * `update.enabled` in the config is the separate hard kill-switch for a locked-down venue
     * install, which the UI cannot override.
     */
    val updateCheckEnabled = bool("update_check_enabled").default(true)

    /**
     * Whether the desk still owes its first admin the onboarding steps (diagnostics, cloud sync,
     * first projects). Set when the first admin account is created, cleared when onboarding is
     * finished or skipped. Defaults false, so an install that predates onboarding never sees it.
     */
    val onboardingPending = bool("onboarding_pending").default(false)

    /** Whether a show is on at this desk ([uk.me.cormack.lighting7.state.ShowOn]), kept across a restart. */
    val showOn = bool("show_on").default(false)
}

class DaoInstall(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<DaoInstall>(DaoInstalls)

    var uuid by DaoInstalls.uuid
    var friendlyName by DaoInstalls.friendlyName
    var createdAt by DaoInstalls.createdAt
    var updateCheckEnabled by DaoInstalls.updateCheckEnabled
    var onboardingPending by DaoInstalls.onboardingPending
    var showOn by DaoInstalls.showOn
}
