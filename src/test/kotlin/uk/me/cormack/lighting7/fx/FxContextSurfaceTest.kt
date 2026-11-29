package uk.me.cormack.lighting7.fx

import kotlin.reflect.full.primaryConstructor
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What an FX is told about the member it is calculating: every script and built-in reads these, so a
 * field added, renamed or dropped is a change to the FX API, and this test is where it is made on
 * purpose. Update `ai/FxScriptGuide.kt` and `docs/fx-engineering.md` §"FxContext" with it.
 */
class FxContextSurfaceTest {

    @Test
    fun `the context's fields are the FX API`() {
        assertEquals(
            listOf(
                "groupSize", "memberIndex", "distributionOffset", "hasDistributionSpread",
                "numDistinctSlots", "trianglePhase", "head",
            ),
            FxContext::class.primaryConstructor!!.parameters.map { it.name },
        )
    }

    @Test
    fun `a head names its fixture and element and aims`() {
        assertEquals(listOf("fixtureKey", "elementKey"), FxHead::class.primaryConstructor!!.parameters.take(2).map { it.name })
        assertEquals(listOf("pan", "tilt"), FxAim::class.primaryConstructor!!.parameters.map { it.name })
        val aimAt = FxHead::class.members.single { it.name == "aimAt" }
        assertEquals(listOf("x", "y", "z", "near"), aimAt.parameters.drop(1).map { it.name })
    }

    @Test
    fun `only the compile-time dummy has no head`() {
        assertEquals(null, FxContext.SINGLE.head)
    }
}
