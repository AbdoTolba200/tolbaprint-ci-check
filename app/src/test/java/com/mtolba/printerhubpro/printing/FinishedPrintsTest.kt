package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FinishedPrintsTest {
    private fun job(
        id: String,
        life: String = "COMPLETED",
        source: String = "PRINTER",
        truthful: Boolean = false,
        printer: String? = "p1",
        type: String = "pdf",
        completed: Long = 100L,
        created: Long = 1L,
        confirmedPages: Int? = null
    ) = PrintJob(
        id = id, printerId = printer, printerName = "HP", printerIp = "10.0.0.2", documentName = "$id.pdf",
        protocolUsed = "IPP", createdAt = created, status = life, lifecycleState = life, truthfulEstimate = truthful,
        completedAt = completed, statusSource = source, fileType = type, confirmedPages = confirmedPages
    )

    @Test fun `a job counts only when it is COMPLETED or SUCCESS, from the PRINTER, and not an estimate`() {
        assertTrue(FinishedPrints.isConfirmedFinished(job("a")))
        assertTrue(FinishedPrints.isConfirmedFinished(job("b", life = "SUCCESS")))
        assertFalse("transport only", FinishedPrints.isConfirmedFinished(job("c", source = "TRANSPORT_DELIVERED")))
        assertFalse("inferred", FinishedPrints.isConfirmedFinished(job("d", source = "PRINTER_INFERENCE")))
        assertFalse("estimated", FinishedPrints.isConfirmedFinished(job("e", source = "ESTIMATED")))
        assertFalse("flagged as an estimate", FinishedPrints.isConfirmedFinished(job("f", truthful = true)))
        assertFalse("failed", FinishedPrints.isConfirmedFinished(job("g", life = "FAILED")))
        assertFalse("cancelled", FinishedPrints.isConfirmedFinished(job("h", life = "CANCELED")))
        assertFalse("still printing", FinishedPrints.isConfirmedFinished(job("i", life = "PRINTING")))
        assertFalse("printer accepted only", FinishedPrints.isConfirmedFinished(job("j", life = "SUBMITTED", source = "PRINTER_ACCEPTED")))
    }

    @Test fun `unconfirmed page count does not exclude a confirmed completion`() {
        assertTrue(FinishedPrints.isConfirmedFinished(job("a", confirmedPages = null)))
    }

    @Test fun `list is newest first, limited, and keeps only confirmed jobs`() {
        val jobs = listOf(job("old", completed = 10), job("new", completed = 30), job("mid", completed = 20), job("bad", source = "TRANSPORT", completed = 99))
        assertEquals(listOf("new", "mid", "old"), FinishedPrints.list(jobs).map { it.id })
        assertEquals(listOf("new"), FinishedPrints.list(jobs, limit = 1).map { it.id })
    }

    @Test fun `list narrows by printer and by file type ignoring case`() {
        val jobs = listOf(job("a", printer = "p1", type = "PDF"), job("b", printer = "p2", type = "pdf"), job("c", printer = "p1", type = "docx"))
        assertEquals(listOf("a"), FinishedPrints.list(jobs, printerId = "p1", fileType = "pdf").map { it.id })
        assertEquals(listOf("a", "c"), FinishedPrints.list(jobs, printerId = "p1").map { it.id }.sorted())
    }

    @Test fun `lastSuccessful is the newest confirmed print of that type on that printer, else null`() {
        val jobs = listOf(
            job("older", completed = 10), job("newer", completed = 50),
            job("failedNewest", life = "FAILED", completed = 90),
            job("otherPrinter", printer = "p2", completed = 80), job("otherType", type = "docx", completed = 70)
        )
        assertEquals("newer", FinishedPrints.lastSuccessful(jobs, "p1", "pdf")?.id)
        assertNull(FinishedPrints.lastSuccessful(jobs, "p1", "png"))
        assertNull(FinishedPrints.lastSuccessful(emptyList(), "p1", "pdf"))
    }

    @Test fun `settings sent keep null as null and blank text as null`() {
        val j = job("a").copy(paperSize = null, colorMode = "  ", duplex = null, orientation = null, quality = "high", margins = null,
            paperSource = null, mediaType = null, presetName = "", copies = 2, pageRange = "1-3")
        val s = FinishedPrints.settingsOf(j)
        assertEquals(2, s["copies"]); assertEquals("1-3", s["pageRange"]); assertEquals("high", s["quality"])
        for (k in listOf("paperSize", "colorMode", "duplex", "orientation", "margins", "paperSource", "mediaType", "presetName")) {
            assertTrue("$k must be present", s.containsKey(k)); assertNull("$k must be null", s[k])
        }
    }

    @Test fun `toMap carries the job identity and returns completedAt null when none was recorded`() {
        val m = FinishedPrints.toMap(job("a", completed = 0L))
        assertEquals("a", m["jobId"]); assertEquals("p1", m["printerId"]); assertEquals("pdf", m["fileType"])
        assertNull(m["completedAt"]); assertNull(m["confirmedPages"])
    }
}
