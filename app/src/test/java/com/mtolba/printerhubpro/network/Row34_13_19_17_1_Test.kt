package com.mtolba.printerhubpro.network

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Row34_13_19_17_1_Test {
    @Test fun Row34_13_FrozenPrinterIsReportedThenExpiresOnItsOwn() {
        PrinterSendFreeze.clearForTest()
        PrinterSendFreeze.freeze("p1", "no answer", nowMs = 1000, ttlMs = 500)
        assertNotNull(PrinterSendFreeze.active("p1", 1499))
        assertNull(PrinterSendFreeze.active("p1", 1500))
        assertTrue(PrinterSendFreeze.all(1600).isEmpty())
    }

    @Test fun Row34_13_OnePrinterFrozenDoesNotFreezeAnother() {
        PrinterSendFreeze.clearForTest()
        PrinterSendFreeze.freeze("p1", "x", nowMs = 0)
        assertNull(PrinterSendFreeze.active("p2", 1))
        assertTrue(PrinterSendFreeze.unfreeze("p1"))
        assertNull(PrinterSendFreeze.active("p1", 1))
    }

    @Test fun Row34_13_TheNoteSaysEarlierJobsAreNotAssumedFailed() {
        assertTrue(PrinterSendFreeze.NOT_ASSUMED.contains("not assumed to have failed"))
    }

    @Test fun Row34_19_LinkKeepsBothJobsAndTheFirstPrintersRecord() {
        val f = File.createTempFile("links", ".jsonl"); f.delete()
        val s = ReplacementJobLinks(f)
        assertTrue(s.add(ReplacementJobLinks.Link(1, "J1", "J2", "pA", "pB")))
        val again = ReplacementJobLinks(f).forOriginal("J1")
        assertEquals(1, again.size)
        assertEquals("pA", again[0].fromPrinterId)
        assertEquals("pB", again[0].toPrinterId)
        assertEquals("J2", again[0].replacementJobId)
    }

    @Test fun Row34_19_BadLinksAreRefusedAndDuplicatesWriteNothing() {
        val f = File.createTempFile("links", ".jsonl"); f.delete()
        val s = ReplacementJobLinks(f)
        assertFalse(s.add(ReplacementJobLinks.Link(1, "", "J2", "a", "b")))
        assertFalse(s.add(ReplacementJobLinks.Link(1, "J1", "J1", "a", "b")))
        assertTrue(s.add(ReplacementJobLinks.Link(1, "J1", "J2", "a", "b")))
        assertTrue(s.add(ReplacementJobLinks.Link(2, "J1", "J2", "a", "b")))
        assertEquals(1, s.all().size)
    }

    private val allowAll = object : AccessControl { override fun mayPrint(userId: String, printerId: String) = true }
    private val denyAll = object : AccessControl { override fun mayPrint(userId: String, printerId: String) = false }
    private fun job(url: String = "https://x.example/f.pdf", exp: Long = 1000) = RemoteJob("j", "u", "p", url, 0, exp)

    @Test fun Row17_1_RemoteJobRulesRefuseExpiredInsecureOffLanAndUnauthorised() {
        // The private-LAN half is the engine's rule; these answers come from the shared corpus, which the
        // engine's own test is held to as well, so this test never carries a second copy of the ranges.
        val lan = PrivateLanHostCorpus::answer
        assertNull(RemotePrintPolicy.refusal(job(), "192.168.1.5", allowAll, 10, lan))
        assertEquals("EXPIRED", RemotePrintPolicy.refusal(job(), "192.168.1.5", allowAll, 1000, lan))
        assertEquals("INSECURE_TRANSFER", RemotePrintPolicy.refusal(job("http://x/f.pdf"), "192.168.1.5", allowAll, 10, lan))
        assertEquals("PRINTER_NOT_ON_PRIVATE_LAN", RemotePrintPolicy.refusal(job(), "8.8.8.8", allowAll, 10, lan))
        assertEquals("ACCESS_DENIED", RemotePrintPolicy.refusal(job(), "192.168.1.5", denyAll, 10, lan))
    }
}
