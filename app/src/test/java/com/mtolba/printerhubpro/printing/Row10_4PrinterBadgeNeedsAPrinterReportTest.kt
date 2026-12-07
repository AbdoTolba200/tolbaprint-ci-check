package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 10.4: "confirmed by the printer" is a claim, and only a printer report earns it.
 *
 * The badge is [ConfirmationLevel.PRINTER_REPORTED] - "مؤكد من الطابعة" in Job Details
 * (JobCentre.kt:39) and the `confirmation` column in the CSV export. It is read from
 * [PrintJob.statusSource], and two rows in PrinterRepository wrote that source from a DEFAULT:
 * `statusSource = completedEvent?.statusSource ?: "PRINTER"` (PrinterRepository.kt:5863) and the same
 * shape for a failed job (:5962). So a job with no printer event at all - one whose lifecycle state
 * fell back to UNKNOWN, or a send that failed before the printer answered - carried the source
 * "PRINTER" and wore the badge the printer had not given.
 *
 * It is worse than a wrong label: FinishedPrints.isConfirmedFinished also requires
 * SOURCE_PRINTER, so the same default let such a job seed the "last settings that worked" features
 * in section 50 with settings no printer ever confirmed.
 *
 * The first two tests pin the reading side and are green today - they are what the badge is allowed
 * to mean. The third is the guard: it fails while the default is in PrinterRepository, and it is why
 * this file must be applied AFTER the two-line change that removes it (the change is in the report,
 * not in this patch, because PrinterRepository.kt is not this builder's file).
 */
class Row10_4PrinterBadgeNeedsAPrinterReportTest {

    private fun job(source: String, lifecycle: String = "COMPLETED", estimate: Boolean = false) = PrintJob(
        printerName = "HP LaserJet Pro",
        printerIp = "192.168.1.50",
        documentName = "report.pdf",
        protocolUsed = "IPP",
        lifecycleState = lifecycle,
        status = lifecycle,
        statusSource = source,
        truthfulEstimate = estimate,
        completedAt = 1_700_000_000_000L
    )

    @Test
    fun `only a printer report earns the printer badge`() {
        assertEquals(
            ConfirmationLevel.PRINTER_REPORTED,
            JobStateModel.read("COMPLETED", JobTrackingEngine.SOURCE_PRINTER, false).confirmation
        )
        assertEquals(
            ConfirmationLevel.PRINTER_REPORTED,
            JobStateModel.read("COMPLETED", JobTrackingEngine.SOURCE_PRINTER_ACCEPTED, false).confirmation
        )
        // An estimate is not a report, even when it comes from the printer path.
        assertTrue(
            JobStateModel.read("COMPLETED", JobTrackingEngine.SOURCE_PRINTER, true).confirmation !=
                ConfirmationLevel.PRINTER_REPORTED
        )
    }

    @Test
    fun `a job nobody reported does not wear it`() {
        assertEquals(
            ConfirmationLevel.NONE,
            JobStateModel.read("COMPLETED", JobTrackingEngine.SOURCE_UNKNOWN, false).confirmation
        )
        assertEquals("a blank source is not a printer report", ConfirmationLevel.NONE, JobStateModel.read("COMPLETED", "", false).confirmation)
        assertEquals(
            ConfirmationLevel.TRANSPORT_ONLY,
            JobStateModel.read("COMPLETED", JobTrackingEngine.SOURCE_TRANSPORT_ACCEPTED, false).confirmation
        )
        // And the consequence that matters more than the label: it is not a confirmed finished print.
        assertFalse(FinishedPrints.isConfirmedFinished(job(JobTrackingEngine.SOURCE_UNKNOWN)))
        assertTrue(FinishedPrints.isConfirmedFinished(job(JobTrackingEngine.SOURCE_PRINTER)))
    }

    // The guard. Red until the two defaults in PrinterRepository are gone, green forever after.
    @Test
    fun `no status source is defaulted to a printer source`() {
        val start = java.io.File("").absoluteFile
        val root = generateSequence(start) { it.parentFile }
            .firstOrNull { java.io.File(it, "settings.gradle").exists() }
            ?: start
        val file = listOf(
            java.io.File(root, "app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt"),
            java.io.File("src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt")
        ).firstOrNull { it.isFile }
        assertNotNull("the guard must find PrinterRepository.kt from ${java.io.File(".").absolutePath}", file)

        val defaulted = Regex("""statusSource\s*=\s*[^\n]*\?:\s*(?:"PRINTER"|JobTrackingEngine\.SOURCE_PRINTER\b)""")
        val offenders = file!!.readLines().withIndex()
            .filter { (_, line) -> defaulted.containsMatchIn(line) }
            .map { (index, line) -> "PrinterRepository.kt:${index + 1}: ${line.trim()}" }

        assertTrue(
            "a status source defaulted to PRINTER wears the printer's badge without a printer report:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty()
        )
    }
}
