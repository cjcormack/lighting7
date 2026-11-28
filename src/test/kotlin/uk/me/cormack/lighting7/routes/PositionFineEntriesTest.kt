package uk.me.cormack.lighting7.routes

import org.junit.Test
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import kotlin.test.assertEquals

class PositionFineEntriesTest {
    private fun entry(key: String, attribute: String, value: AttributeValue) =
        RecordEntry(key, attribute, value, sourceGroup = null, family = null)

    private val isFine = { _: String, attribute: String -> attribute == "panFine" || attribute == "tiltFine" }

    @Test
    fun `fine entries after the position are still collected`() {
        val entries = listOf(
            entry("spot", "position", AttributeValue.Position(127u, 127u)),
            entry("spot", "panFine", AttributeValue.Slider(128u)),
            entry("spot", "tiltFine", AttributeValue.Slider(64u)),
        )
        assertEquals(
            mapOf(("spot" to "panFine") to 128u.toUByte(), ("spot" to "tiltFine") to 64u.toUByte()),
            positionFineEntries(entries, isFine),
        )
    }

    @Test
    fun `a fine on a head with no position is not taken`() {
        val entries = listOf(
            entry("spot", "panFine", AttributeValue.Slider(128u)),
            entry("other", "position", AttributeValue.Position(0u, 0u)),
        )
        assertEquals(emptyMap(), positionFineEntries(entries, isFine))
    }
}
