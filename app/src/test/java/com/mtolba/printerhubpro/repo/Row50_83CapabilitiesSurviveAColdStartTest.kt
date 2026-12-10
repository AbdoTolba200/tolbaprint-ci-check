package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.printing.OptionAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.resolveCapabilityState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 50.83: the app wiped a printer's capabilities on every start.
 *
 * PrinterRepository's cold-start pass calls the capability cleanup, which empties all seven option lists of
 * any row it does not trust. Trust used to be "confirmed truth AND a recorded lastCapabilitiesSync", so a row
 * a backup restore, an import or any path that does not stamp a sync time produced was stripped on the next
 * start, and every reader after that saw a printer that could do nothing.
 *
 * The rule now reads the enum instead of collapsing it. CapabilityAvailability has five values and the cleanup
 * used to treat three of them as one:
 *   AVAILABLE, LIMITED   a confirmed yes   -> keep
 *   UNSUPPORTED          a confirmed no    -> clear, the list is contradicted data
 *   UNKNOWN              nobody asked      -> keep, there is nothing better to put in its place
 *   NOT_REPORTED         asked, no answer  -> keep, same reason
 *
 * Every test here goes through a restart, which is what the row is about: a second repository runs its own
 * cold-start pass over the same database, exactly as the next launch of the app does. The existing coverage in
 * BrainUiAdapterOverwriteAskTest drives the purge through its test seam on one instance.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row50_83CapabilitiesSurviveAColdStartTest {

    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()

    private fun context() = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * A printer carrying the option lists a real read produces, with the capability truth under test and no
     * sync stamp. lastCapabilitiesSync stays 0 on purpose: it is the field the old trust test demanded, and
     * the reason a restored row lost its lists.
     */
    private fun printerWith(id: String, ip: String, truth: CapabilityAvailability) = PrinterDevice(
        id = id,
        name = "Office",
        ip = ip,
        ippSupported = true,
        supportedPaperSources = "AUTO,TRAY1",
        supportedPaperSizes = "A4,LETTER",
        supportedQualities = "DRAFT,NORMAL,HIGH",
        supportedColorModes = "MONO,COLOR",
        supportedDuplexModes = "SIMPLEX,DUPLEX_LONG",
        capabilityTruth = truth.name
    )

    /** Seeds one row, restarts, and returns the row as the next launch sees it. */
    private suspend fun afterARestart(id: String, ip: String, truth: CapabilityAvailability): PrinterDevice {
        val before = PrinterRepository(context())
        before.awaitColdStartPassForTest()
        before.upsertPrinterRaw(printerWith(id = id, ip = ip, truth = truth))
        assertEquals(
            "test precondition: the row carries its colour list before the restart",
            "MONO,COLOR",
            before.printers.first().first { it.id == id }.supportedColorModes
        )

        val after = PrinterRepository(context())
        after.awaitColdStartPassForTest()
        return after.printers.first().first { it.id == id }
    }

    /**
     * The half of 50.83 that was already corrected on the head this was written against: the trust test no
     * longer demands a sync stamp. It is kept as the regression witness, because putting that condition back
     * is a one-line change and this is the test that goes red when someone makes it.
     */
    @Test
    fun aRestartKeepsTheCapabilitiesOfAPrinterWhoseTruthWasConfirmed() = runBlocking {
        val row = afterARestart("p-cold-confirmed", "10.31.1.11", CapabilityAvailability.AVAILABLE)
        assertEquals("a confirmed row keeps its colour list across a restart", "MONO,COLOR", row.supportedColorModes)
        assertEquals("a confirmed row keeps its paper sizes across a restart", "A4,LETTER", row.supportedPaperSizes)
        assertEquals(
            "a confirmed row keeps its duplex modes across a restart",
            "SIMPLEX,DUPLEX_LONG",
            row.supportedDuplexModes
        )
        assertEquals(
            "and the row still says its capabilities were confirmed, so no reader reports them as unknown",
            CapabilityAvailability.AVAILABLE.name,
            row.capabilityTruth
        )
    }

    /** Nobody asked. There is no answer to contradict the lists, so they stay. */
    @Test
    fun aRestartKeepsTheCapabilitiesOfARowNobodyEverAskedAbout() = runBlocking {
        val row = afterARestart("p-cold-unknown", "10.31.1.12", CapabilityAvailability.UNKNOWN)
        assertEquals(
            "a row nobody asked about keeps its colour list: unknown is not a no",
            "MONO,COLOR",
            row.supportedColorModes
        )
        assertEquals("and keeps its paper sources", "AUTO,TRAY1", row.supportedPaperSources)
    }

    /** Asked, and the device answered nothing. Still not a no, so the lists stay. */
    @Test
    fun aRestartKeepsTheCapabilitiesOfARowThatWasAskedAndReportedNothing() = runBlocking {
        val row = afterARestart("p-cold-notreported", "10.31.1.13", CapabilityAvailability.NOT_REPORTED)
        assertEquals(
            "a row that reported nothing keeps its colour list: no answer is not a no",
            "MONO,COLOR",
            row.supportedColorModes
        )
        assertEquals("and keeps its duplex modes", "SIMPLEX,DUPLEX_LONG", row.supportedDuplexModes)
    }

    /** The device said no. A list beside a confirmed no is contradicted data, so it goes. */
    @Test
    fun aRestartClearsTheCapabilitiesOfARowThePrinterSaidItCannotDo() = runBlocking {
        val row = afterARestart("p-cold-unsupported", "10.31.1.14", CapabilityAvailability.UNSUPPORTED)
        assertEquals(
            "a row the printer said it cannot do this for keeps no colour list",
            "",
            row.supportedColorModes
        )
        assertEquals("and no paper sources", "", row.supportedPaperSources)
        assertEquals("and the row still records what the printer said", CapabilityAvailability.UNSUPPORTED.name, row.capabilityTruth)
    }

    /**
     * The safety the cleanup was pretending to provide, held where it actually lives: the reader. A row that
     * carries lists but no confirmed answer must not present any of them as something the app can offer. This
     * is what makes it safe for the cleanup to stop emptying those rows.
     */
    @Test
    fun aRowWithNoConfirmedAnswerOffersNoneOfItsLists() {
        for (truth in listOf(
            CapabilityAvailability.UNKNOWN,
            CapabilityAvailability.NOT_REPORTED,
            CapabilityAvailability.UNSUPPORTED
        )) {
            val support = resolveCapabilityState(
                printerWith("p-offer-$truth", "10.31.1.30", truth),
                PrinterProtocol.IPP,
                false
            ).support
            assertNotEquals(
                "colour is not offered for a row whose answer was $truth",
                OptionAvailability.AVAILABLE,
                support.color
            )
            assertEquals(
                "and it reads as unknown rather than as a no",
                OptionAvailability.UNKNOWN,
                support.color
            )
        }
        // The control: the same lists under a confirmed answer are offered, so the assertions above are about
        // the gate and not about a fixture that carries nothing.
        val confirmed = resolveCapabilityState(
            printerWith("p-offer-confirmed", "10.31.1.31", CapabilityAvailability.AVAILABLE),
            PrinterProtocol.IPP,
            false
        ).support
        assertEquals(
            "control: the same lists under a confirmed answer are offered",
            OptionAvailability.AVAILABLE,
            confirmed.color
        )
    }
}
