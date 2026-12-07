package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Row 34.8: a unit is copy, page and side; collation is a job setting. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class AreaCUnitIdentityTest {

    @Test
    fun `the two sides of one page are different units with different stable keys`() {
        val front = PrintRecoveryPlanner.UnitKey(copyIndex = 1, pageIndex = 3, sequenceIndex = 4, side = 1)
        val back = PrintRecoveryPlanner.UnitKey(copyIndex = 1, pageIndex = 3, sequenceIndex = 5, side = 2)
        assertNotEquals(front, back)
        assertNotEquals(front.stableKey("job"), back.stableKey("job"))
    }

    @Test
    fun `the stable key names the unit and not its place in the order or the attempt`() {
        val a = PrintRecoveryPlanner.UnitKey(2, 7, sequenceIndex = 10)
        val b = PrintRecoveryPlanner.UnitKey(2, 7, sequenceIndex = 99)
        assertEquals(a.stableKey("job"), b.stableKey("job"))
        assertEquals("job:2:7:1", a.stableKey("job"))
        assertNotEquals(a.stableKey("job"), a.stableKey("other-job"))
    }

    @Test
    fun `the side defaults to the front so older callers keep their keys`() {
        assertEquals(1, PrintRecoveryPlanner.UnitKey(1, 1, 0).side)
        assertTrue(PrintRecoveryPlanner.UnitKey(1, 1, 0).stableKey("j").endsWith(":1"))
    }
}
