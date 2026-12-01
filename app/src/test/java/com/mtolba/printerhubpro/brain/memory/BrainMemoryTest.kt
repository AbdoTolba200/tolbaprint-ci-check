package com.mtolba.printerhubpro.brain.memory

import com.mtolba.printerhubpro.brain.BrainMeta
import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.FaultCode
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.PastPrint
import com.mtolba.printerhubpro.brain.PrinterFacts
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainMemoryTest {
    private var clock = 5_000L
    private val repo = FakeMemoryRepository()
    private val store = LearningStore(repo, HashedNgramEmbedder(), PiiCleaner(), MemoryPolicy()) { clock++ }
    private val mem = BrainMemory(store)

    private val printer = PrinterFacts(
        "printer-secret-id", "AUTO,TRAY1", "A4,LETTER", "AUTO,MONO,COLOR", "AUTO,SIMPLEX", "NORMAL,HIGH",
        PrinterOnlineState.ONLINE, false, false, PrinterProtocol.AUTO, 80
    )
    private val cur = SettingsChoice(PaperSize.A4, ColorMode.AUTO, DuplexMode.AUTO, PrintQuality.NORMAL, PaperSource.AUTO)
    private fun req(kind: DocKind? = DocKind.PHOTO, pages: Int = 1) =
        BrainRequest.SuggestSettings(printer, DocFacts(FileFormat.IMAGE, pages, 1, kind), emptyList(), cur)
    private fun ans(color: ColorMode = ColorMode.COLOR, src: BrainSource = BrainSource.CLOUD) = BrainResult.Settings(
        SettingsChoice(PaperSize.A4, color, DuplexMode.SIMPLEX, PrintQuality.HIGH, PaperSource.TRAY1),
        BrainMeta(0.85f, src, ReasonKey.RULE)
    )

    @Test fun storedAnswerComesBackTypedWithCurrentPrinterAndNoIdStored() = runBlocking {
        mem.recordAccepted(req(), ans())
        val row = repo.examples.values.single()
        assertFalse(row.inputText.contains("secret"))
        assertEquals("CLOUD_ACCEPTED", row.source)
        val ex = mem.examples(req(pages = 1), 4).single()
        assertEquals(ans(), ex.answer)
        val r = ex.request as BrainRequest.SuggestSettings
        assertEquals("printer-secret-id", r.printer.id) // the current request's printer, not stored data
        assertTrue(r.history.isEmpty())
        assertEquals(DocKind.PHOTO, r.doc.kindHint)
    }

    @Test fun similarRequestRetrievesAndOtherTaskDoesNot() = runBlocking {
        mem.recordAccepted(req(), ans())
        val fault = BrainRequest.ExplainFault(FaultCode.PAPER_JAMMED, printer)
        assertTrue(mem.examples(fault, 4).isEmpty())
        assertEquals(1, mem.examples(req(pages = 1), 4).size)
    }

    @Test fun mismatchedTaskAndNameScanAreNotStored() = runBlocking {
        mem.recordAccepted(BrainRequest.ClassifyDocument(DocFacts(FileFormat.PDF, 2, 1)), ans())
        mem.recordAccepted(BrainRequest.NameScan(DocKind.FORM, 2026, 12, 1, 3), BrainResult.ScanName("scan_1", BrainMeta(0.9f, BrainSource.CLOUD, ReasonKey.RULE)))
        assertEquals(0, repo.examples.size)
        assertTrue(mem.examples(BrainRequest.NameScan(DocKind.FORM, 2026, 12, 1, 3), 4).isEmpty())
    }

    @Test fun rulesAndLocalAnswersAreNeverStored() = runBlocking {
        mem.recordAccepted(req(), ans(src = BrainSource.RULES))
        mem.recordAccepted(req(), ans(src = BrainSource.LOCAL_MODEL))
        assertEquals(0, repo.examples.size)
        mem.recordAccepted(req(), ans(src = BrainSource.CLOUD))
        assertEquals(1, repo.examples.size)
    }

    @Test fun faultAndClassificationRoundTrip() = runBlocking {
        val f = BrainRequest.ExplainFault(FaultCode.PAPER_JAMMED, printer)
        val fa = BrainResult.Fault(FaultCode.PAPER_JAMMED, listOf(com.mtolba.printerhubpro.brain.ActionKey.CLEAR_JAM, com.mtolba.printerhubpro.brain.ActionKey.RETRY_LATER), BrainMeta(0.9f, BrainSource.CLOUD, ReasonKey.RULE))
        mem.recordAccepted(f, fa)
        assertEquals(fa, mem.examples(f, 2).single().answer)
        val c = BrainRequest.ClassifyDocument(DocFacts(FileFormat.XLSX, 12, 1))
        val ca = BrainResult.Classification(DocKind.SPREADSHEET, BrainMeta(0.7f, BrainSource.CLOUD, ReasonKey.RULE))
        mem.recordAccepted(c, ca)
        assertEquals(ca, mem.examples(c, 2).single().answer)
    }

    @Test fun undecodableRowsAreSkippedNotThrown() = runBlocking {
        mem.recordAccepted(req(), ans())
        val id = repo.examples.keys.single()
        repo.examples[id] = repo.examples.getValue(id).copy(outputJson = "paper=NOT_A_SIZE;conf=1")
        assertTrue(mem.examples(req(), 4).isEmpty())
    }

    @Test fun printHistoryRoundTripOnlySuccessful() = runBlocking {
        val p = PastPrint("pr1", DocKind.TEXT_DOCUMENT, cur, 1L, succeeded = true)
        assertTrue(mem.recordPrint(p, 2))
        assertFalse(mem.recordPrint(p.copy(succeeded = false), 1))
        val r = mem.recent("pr1", 10).single()
        assertEquals(DocKind.TEXT_DOCUMENT, r.kind)
        assertEquals(cur, r.choice)
        assertTrue(r.succeeded)
        assertTrue(mem.recent("other", 10).isEmpty())
        assertNull(store.topPrior("pr1", "duplex")) // one sample is below the 3 needed
    }

    @Test fun codecBucketsKeepKeysStableAcrossSmallPageChanges() {
        assertEquals(BrainCodec.requestKey(req(pages = 3)), BrainCodec.requestKey(req(pages = 5)))
        assertTrue(BrainCodec.requestKey(req(pages = 3)) != BrainCodec.requestKey(req(pages = 30)))
    }
}
