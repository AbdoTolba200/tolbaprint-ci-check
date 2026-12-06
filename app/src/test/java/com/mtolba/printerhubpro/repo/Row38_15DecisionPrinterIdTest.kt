package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.printing.JobNeeds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 38.15: an audit record says "no printer" by saying nothing, not by saying "".
 *
 * The write path used to coerce a missing printer id with orEmpty(), so a decision that chose no printer was
 * stored as an empty string - a value that reads as a printer with a blank id and never matches a query for a
 * real one. This goes through the repository, because the coercion lived there and not in the DAO.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row38_15DecisionPrinterIdTest {

    private fun repo() = PrinterRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun `a decision that chose no printer is stored as null, not an empty string`() = runBlocking {
        val repository = repo()
        val record = repository.recordPrintDecision(JobNeeds(pages = 1), printerIds = emptyList())
        assertNull(record.printerId)
        val stored = repository.printDecisionHistory(limit = 200).firstOrNull { it.id == record.id }
        assertNotNull("the decision must be readable back from the audit trail", stored)
        assertNull(stored!!.printerId)
    }
}
