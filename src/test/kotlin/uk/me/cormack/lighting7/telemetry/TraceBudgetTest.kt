package uk.me.cormack.lighting7.telemetry

import kotlin.test.Test
import kotlin.test.assertEquals

class TraceBudgetTest {
    @Test
    fun `a second holds the budget and no more, and the next second starts again`() {
        var now = 5_000_000_000L
        val budget = TraceBudget(3) { now }
        assertEquals(listOf(true, true, true, false, false), List(5) { budget.take() })
        now += 999_999_999L
        assertEquals(false, budget.take())
        now += 1L
        assertEquals(listOf(true, true, true, false), List(4) { budget.take() })
    }
}
