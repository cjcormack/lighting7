package uk.me.cormack.lighting7.fx

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** [StoredSteps] counts a stored step FX as the running FX counts itself, with no registry. */
class StoredStepsTest {

    private fun counted(fxType: String, parameters: Map<String, String>, attribute: String? = null): Int =
        StoredSteps.count(assertNotNull(StoredSteps.sourceOf(fxType), fxType), parameters, attribute) { null }

    @Test
    fun `every built-in step FX is known by id and alias, and no other`() {
        val ids = registry.getLibrary().map { registry.getRegistration(it.name)!!.id }
        val stepTypes = ids.filter { registry.steps(it) == true }.toSet()
        assertEquals(setOf("ColourCycle", "SlotSteps", "PaletteSteps"), stepTypes)
        for (id in stepTypes) {
            assertNotNull(StoredSteps.sourceOf(id), id)
            for (alias in registry.getRegistration(id)!!.aliases) assertNotNull(StoredSteps.sourceOf(alias), alias)
        }
        for (other in ids - stepTypes) assertNull(StoredSteps.sourceOf(other), other)
    }

    @Test
    fun `a stored Colour Cycle or Slot Steps counts what its FX counts`() {
        val cases = listOf(
            "ColourCycle" to mapOf("colours" to "#ff0000,#00ff00"),
            "ColourCycle" to mapOf("colours" to "#ff0000, ,#00ff00,,#0000ff"),
            "ColourCycle" to mapOf("colours" to "#ff0000,pal:11111111-1111-4111-8111-111111111111,not-a-colour"),
            "ColourCycle" to mapOf("colours" to ""),
            "ColourCycle" to emptyMap(),
            "ColourCycle" to mapOf("colours" to "red,white,blue,#ffffff,#ff00ff"),
            "SlotSteps" to mapOf("slots" to "GOBO_1,GOBO_2,GOBO_3"),
            "SlotSteps" to mapOf("slots" to "GOBO_1,,GOBO_2"),
            "SlotSteps" to mapOf("slots" to ""),
            "SlotSteps" to emptyMap(),
        )
        for ((fxType, parameters) in cases) {
            for (attribute in listOf(null, "rgbColour", "setting")) {
                val running = registry.createFx(fxType, registry.withAttributeDefaults(fxType, parameters, attribute)).stepCount ?: 0
                assertEquals(running, counted(fxType, parameters, attribute), "$fxType $parameters on $attribute")
            }
        }
    }

    companion object {
        val registry: FxRegistry by lazy {
            FxRegistry().also { FxFileLoader(FxScriptCompiler()).loadBuiltInFx(it) }
        }
    }
}
