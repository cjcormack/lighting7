package uk.me.cormack.lighting7.models

import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.java.javaUUID

/**
 * Which one-shot tubes on this machine hold a **cartridge** (pyro plan D1, D3): a row per loaded tube,
 * keyed by the patch's uuid and the trigger's name. No row is an empty tube, which fires nothing. A
 * fire keeps the row and stamps [lastFiredAt]; switching the cartridge off deletes it.
 *
 * **Machine-local**, never synced and never cloned: what is loaded in a confetti cannon on this rig is
 * a fact about the physical cannon in this hall, not about the show. Keyed by the patch's **uuid**, not
 * its id, so a row survives a re-import of the project that owns it (an import keeps uuids) and simply
 * stops mattering for a patch that is gone. Read into memory when a show starts and written off the
 * firing path (`state/EffectsService.kt`), so a fire never waits on SQLite.
 */
object DaoEffectCartridges : IntIdTable("effect_cartridges") {
    val patchUuid = javaUUID("patch_uuid")
    /** The trigger's name on its fixture type (`output1`). */
    val trigger = varchar("trigger", 64)
    /** When this tube last fired for real; null until it does. */
    val lastFiredAt = utcInstant("last_fired_at").nullable()

    init {
        uniqueIndex(patchUuid, trigger)
    }
}
