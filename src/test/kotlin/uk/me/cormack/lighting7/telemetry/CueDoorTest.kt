package uk.me.cormack.lighting7.telemetry

import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.history.WriteOrigin
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

class CueDoorTest {
    @Test
    fun `a GO's door is the write origin's source, and the desk's own when nobody pressed`() {
        assertEquals("surface", CueDoor.of(WriteOrigin(HistorySource.surface("X-Touch"))))
        assertEquals("osc", CueDoor.of(WriteOrigin(HistorySource.osc(1, "QLab"))))
        assertEquals("mcp", CueDoor.of(WriteOrigin(HistorySource.mcp("cloud-grant:abc"))))
        assertEquals("web", CueDoor.of(WriteOrigin(HistorySource.account(UUID.randomUUID(), "Chris"))))
        assertEquals("web", CueDoor.of(WriteOrigin(HistorySource.DESK)))
        assertEquals("desk", CueDoor.of(null))
        assertEquals("desk", CueDoor.of(WriteOrigin.untracked()))
    }
}
