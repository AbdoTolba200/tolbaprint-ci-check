package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import com.mtolba.printerhubpro.model.supportedProtocolsOrdered
import java.net.SocketTimeoutException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun j(
    life: String, src: String = "", est: Boolean = false, id: String = "j1",
    paper: String? = null, ipp: Int? = null, pages: Int? = null
) = PrintJob(
    id = id, printerName = "P", printerIp = "1.1.1.1", documentName = "doc.pdf", protocolUsed = "IPP",
    lifecycleState = life, status = life, statusSource = src, truthfulEstimate = est,
    paperSize = paper, ippJobId = ipp, confirmedPages = pages, createdAt = 1000L, pageCount = 3, copies = 1
)

/** 10.1: protocol selection by what the printer supports. */
class Row10_1RequestedProtocolTest {
    private fun dev(raw: Boolean = false, ipp: Boolean = false, lpd: Boolean = false) =
        PrinterDevice(name = "p", ip = "1.1.1.1", rawSupported = raw, ippSupported = ipp, lpdSupported = lpd)

    @Test fun autoPrefersIppThenRawThenLpdAndNothingReportedIsNotRaw() {
        assertEquals(PrinterProtocol.IPP, dev(raw = true, ipp = true).resolveRequestedProtocol(PrinterProtocol.AUTO))
        assertEquals(PrinterProtocol.RAW, dev(raw = true, lpd = true).resolveRequestedProtocol(PrinterProtocol.AUTO))
        assertEquals(PrinterProtocol.AUTO, dev().resolveRequestedProtocol(PrinterProtocol.AUTO))
        assertTrue(dev().supportedProtocolsOrdered().isEmpty())
    }
    @Test fun anUnsupportedRequestIsNotAssumedSupported() {
        assertEquals(PrinterProtocol.LPD, dev(lpd = true).resolveRequestedProtocol(PrinterProtocol.RAW))
        assertEquals(listOf(PrinterProtocol.IPP, PrinterProtocol.RAW), dev(raw = true, ipp = true).supportedProtocolsOrdered())
    }
}

/** 10.3: error classification and the no-auto-resend rule. */
class Row10_3ErrorClassificationTest {
    @Test fun nothingSentMayRetryButOnceDataWasSentATimeoutIsUncertain() {
        val t = SocketTimeoutException("timed out")
        assertEquals(PrintErrorClass.TIMEOUT_BEFORE_SEND, PrintErrorClassifier.classify(t, dataMayHaveBeenSent = false))
        assertTrue(PrintErrorClass.TIMEOUT_BEFORE_SEND.autoRetrySafe)
        val after = PrintErrorClassifier.classify(t, dataMayHaveBeenSent = true)
        assertEquals(PrintErrorClass.UNCERTAIN_OUTCOME, after)
        assertFalse(after.autoRetrySafe)
    }
    @Test fun onlyNothingSentClassesAreAutoRetrySafe() {
        val safe = PrintErrorClass.entries.filter { it.autoRetrySafe }.toSet()
        assertEquals(setOf(PrintErrorClass.UNREACHABLE, PrintErrorClass.CONNECTION_REFUSED, PrintErrorClass.TIMEOUT_BEFORE_SEND), safe)
    }
    @Test fun cancelRejectionAndUnknownNeverRetryByThemselves() {
        assertEquals(PrintErrorClass.CANCELED_BY_USER, PrintErrorClassifier.classify(PrintJobCanceledSignal("x")))
        assertEquals(PrintErrorClass.PRINTER_REJECTED, PrintErrorClassifier.classify(null, "IPP client-error-bad-request"))
        assertEquals(PrintErrorClass.UNKNOWN, PrintErrorClassifier.classify(null, "weird"))
        assertEquals(PrintErrorClass.UNCERTAIN_OUTCOME, PrintErrorClassifier.classify(null, "Uncertain outcome"))
    }
}

/** 10.4: the ten phases and the confirmation level. */
class Row10_4JobStateModelTest {
    @Test fun transportAcceptedIsNeverPrintedAndShowsTransportOnly() {
        val r = JobStateModel.read(j("SUBMITTED", "TRANSPORT_ACCEPTED"))
        assertEquals(JobPhase.TRANSPORT_ACCEPTED, r.phase)
        assertEquals(ConfirmationLevel.TRANSPORT_ONLY, r.confirmation)
    }
    @Test fun printerAcceptedIsReportedButIsNotCompletion() {
        val r = JobStateModel.read(j("SUBMITTED", "PRINTER_ACCEPTED"))
        assertEquals(JobPhase.PRINTER_ACCEPTED, r.phase)
        assertEquals(ConfirmationLevel.PRINTER_REPORTED, r.confirmation)
    }
    @Test fun completionNeedsPrinterEvidenceAndInferenceIsLabelled() {
        assertEquals(ConfirmationLevel.PRINTER_REPORTED, JobStateModel.read(j("COMPLETED", "PRINTER")).confirmation)
        assertEquals(ConfirmationLevel.PRINTER_INFERRED, JobStateModel.read(j("COMPLETED", "PRINTER_INFERENCE", est = true)).confirmation)
    }
    @Test fun transportDeliveredWithoutEvidenceStaysUnknownAndAllTenPhasesAreReachable() {
        assertEquals(ConfirmationLevel.TRANSPORT_ONLY, JobStateModel.read(j("UNKNOWN", "TRANSPORT_DELIVERED", est = true)).confirmation)
        val phases = listOf(
            j("SPOOLING", "CLIENT"), j("QUEUED", "CLIENT"), j("SUBMITTED", "TRANSPORT_SENDING"),
            j("SUBMITTED", "TRANSPORT_ACCEPTED"), j("SUBMITTED", "PRINTER_ACCEPTED"), j("PRINTING", "PRINTER"),
            j("COMPLETED", "PRINTER"), j("FAILED", "PRINTER"), j("CANCELED", "USER"), j("UNKNOWN", "UNKNOWN", est = true)
        ).map { JobStateModel.read(it).phase }.toSet()
        assertEquals(JobPhase.entries.toSet(), phases)
    }
}

/** 11.2: the fourteen fields, exports, and "not recorded" is never a default. */
class Row11_2JobFieldsTest {
    @Test fun detailsHaveFourteenLinesAndUnrecordedFactsAreSaidSo() {
        val d = JobCentre.details(j("COMPLETED", "PRINTER"))
        assertEquals(14, d.size)
        assertEquals(JobCentre.NOT_RECORDED, d.first { it.label == "مقاس الورق" }.value)
        assertFalse(d.first { it.label == "الصفحات المؤكدة" }.recorded)
        val rec = JobCentre.details(j("COMPLETED", "PRINTER", paper = "A4", ipp = 77, pages = 3))
        assertEquals("A4", rec.first { it.label == "مقاس الورق" }.value)
        assertEquals("77", rec.first { it.label == "رقم المهمة" }.value)
        assertEquals("3", rec.first { it.label == "الصفحات المؤكدة" }.value)
    }
    @Test fun csvHeaderHasTheNewColumnsAndHtmlIsEscaped() {
        val csv = JobCentre.csv(listOf(j("COMPLETED", "PRINTER", paper = "A4")))
        val header = csv.lines().first()
        listOf("paper_size", "color_mode", "duplex", "ipp_job_id", "confirmed_pages").forEach { assertTrue(it in header) }
        assertTrue(JobCentre.html(listOf(j("FAILED").copy(documentName = "<b>x</b>"))).contains("&lt;b&gt;"))
    }
}

/** 11.2 and 11.3: JSON export keeps null as null. Robolectric because of org.json. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row11_2JsonExportTest {
    @Test fun unrecordedNullableFactsExportAsJsonNull() {
        val o = JSONObject(JobCentre.json(listOf(j("COMPLETED", "PRINTER")))).getJSONArray("jobs").getJSONObject(0)
        assertTrue(o.isNull("paper_size"))
        assertTrue(o.isNull("ipp_job_id"))
        assertTrue(o.isNull("confirmed_pages"))
    }
}

/** 11.3: search, reprint of any row, and detail. */
class Row11_3JobFunctionsTest {
    @Test fun searchCoversProtocolTraceAndMessageNotOnlyNames() {
        val job = j("FAILED").copy(traceId = "TR-9", message = "paper jam")
        assertTrue(JobCentre.matches(job, "tr-9"))
        assertTrue(JobCentre.matches(job, "JAM"))
        assertTrue(JobCentre.matches(job, "ipp"))
        assertFalse(JobCentre.matches(job, "zzz"))
    }
    @Test fun reprintNeedsThePayloadAndAsksBeforeDuplicatingAMaybePrintedJob() {
        assertFalse(JobCentre.reprint(j("FAILED", id = "a"), cachedPayloadJobId = "b").allowed)
        val failed = JobCentre.reprint(j("FAILED", id = "a"), "a")
        assertTrue(failed.allowed); assertFalse(failed.needsConfirmation)
        val unknown = JobCentre.reprint(j("UNKNOWN", "UNKNOWN", est = true, id = "a"), "a")
        assertTrue(unknown.allowed); assertTrue(unknown.needsConfirmation)
        assertFalse(JobCentre.reprint(j("SPOOLING", id = "a"), "a").allowed)
    }
    @Test fun newestFirstSortIsStable() {
        val a = j("FAILED", id = "a").copy(createdAt = 1); val b = j("FAILED", id = "b").copy(createdAt = 2)
        assertEquals(listOf("b", "a"), JobCentre.sortedNewestFirst(listOf(a, b)).map { it.id })
    }
}

/** 11.3: the registered chain reaches the new version, with no destructive fallback. */
class Row11_3MigrationChainTest {
    // The chain is asserted as it really is: one registered step for every version from 8 up to the
    // database's current version, each one version long, in order. The end is read from the database
    // itself, so a new migration extends this test instead of breaking it; hard-coding 20 here is
    // what made it red when the fault_events migration landed.
    // (Row11_3MigrationChainSchemaTest checks the exported schema for the last one.)
    @Test fun chainRunsFromEightToTheCurrentVersionWithoutAGap() {
        val steps = com.mtolba.printerhubpro.data.AppDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        assertEquals((8 until com.mtolba.printerhubpro.data.DATABASE_VERSION).map { it to it + 1 }, steps)
        assertEquals("every step is exactly one version", true, steps.all { it.second == it.first + 1 })
        assertEquals("each step starts where the last ended", steps.drop(1).map { it.first }, steps.dropLast(1).map { it.second })
    }
}

/** 15.2 column: a printer in no group carries '' and the migration adds the column. */
class Row15_2GroupKeysColumnTest {
    @Test fun newPrinterIsInNoGroup() {
        assertEquals("", PrinterDevice(name = "p", ip = "1.1.1.1").groupKeys)
    }
}
