package com.mtolba.printerhubpro.faults.flow

import com.mtolba.printerhubpro.faults.text.FaultDbAnswers
import com.mtolba.printerhubpro.faults.text.FaultDbRecord
import com.mtolba.printerhubpro.faults.text.FaultKeyKind
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The per-step escalation against the database that ships, not a fixture.
 *
 * The vendor table is 145 records read through the app's own parser, and 70 of them carry more than one
 * ordered step. A test with a hand-made three-step record would prove the loop; this proves the loop on
 * the data the app actually has, which is the difference between "walks steps" and "walks steps when
 * someone writes a record with steps".
 *
 * It breaks in two places if the escalation goes back to one local fix per record: the multi-step count
 * assertion stops matching the shipped file, and the walk returns the web answer at the second press.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class FaultNextFixRealDbWalkTest {

    private fun root(): File = if (File("src/main").isDirectory) File("..") else File(".")
    private fun records(): List<FaultDbRecord> =
        FaultDbAnswers.parse(File(root(), "app/src/main/assets/faults/error_codes_v1.json").readText())

    private var webCalls = 0
    private fun flow(records: List<FaultDbRecord>) = FaultNextFix(records, { true }, { _ -> webCalls++; null })

    @Test
    fun theShippedDatabaseCarriesOrderedStepsToWalk() {
        val records = records()
        assertEquals("the vendor table ships 145 records", 145, records.size)
        val multiStep = records.count { maxOf(it.stepsEn.size, it.stepsAr.size) > 1 }
        assertTrue("the walk needs real multi-step records, found $multiStep", multiStep >= 70)
    }

    @Test
    fun aRealMultiStepFaultOffersEachStepInOrderAndOnlyThenTheWeb() = runBlocking {
        val records = records()
        // A record whose display text is unique in the table, so the lookup can only resolve to it.
        val record = records.first {
            it.key.kind == FaultKeyKind.DISPLAY_MESSAGE &&
                it.stepsAr.size >= 3 &&
                it.stepsAr.size == it.stepsEn.size &&
                records.count { other -> other.key.value == it.key.value } == 1
        }
        val family = record.family
        val faultText = record.key.value
        val expectedRef = "${record.vendor}|${record.family}|display_message|${record.key.value}"
        val f = flow(records)

        // Nothing tried yet: the record itself is the first fix, with its steps as the vendor wrote them.
        val first = f.next(family, faultText, emptyList())
        assertEquals("db", first["source"])
        assertEquals(expectedRef, first["fixKey"])
        assertEquals(listOf(record.stepsAr.first()), (first["stepsAr"] as String).lines())

        // Each press of "that did not work" offers the next step, and only that step.
        val tried = mutableListOf(expectedRef)
        val offered = mutableListOf(first["stepsAr"] as String)
        for (step in 2..record.stepsAr.size) {
            val answer = f.next(family, faultText, tried.toList())
            assertEquals("step $step must still come from the table", "db", answer["source"])
            assertEquals(FaultNextFix.stepKey(expectedRef, step), answer["fixKey"])
            assertEquals(listOf(record.stepsAr[step - 1]), (answer["stepsAr"] as String).lines())
            assertEquals(listOf(record.stepsEn[step - 1]), (answer["stepsEn"] as String).lines())
            assertEquals(step < record.stepsAr.size, answer["moreLocalFixes"])
            offered += answer["stepsAr"] as String
            tried += answer["fixKey"] as String
        }
        assertEquals(
            "every step must be offered, and each one only once",
            record.stepsAr.size,
            offered.distinct().size
        )
        assertEquals("the web must wait until the last step is tried", 0, webCalls)

        // The list is exhausted: now, and only now, the web is asked.
        val after = f.next(family, faultText, tried.toList())
        assertEquals("the web is asked once the steps run out", 1, webCalls)
        assertEquals("no_fix", after["status"])
        assertEquals("", after["source"])
    }
}
