package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.network.PrinterSendFreeze
import com.mtolba.printerhubpro.repo.ProbeFreezeRules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * 34.13: one writer for printer freezes, both registries, one expiry.
 * Mutations: make SendFreezes.freeze write only the queue (the old probe behaviour) and the "both registries" test fails;
 * make SendFreezes.unfreeze clear only one registry and the unfreeze test fails; drop the ttl from queue.freezePrinter
 * and the expiry test fails; call printJobQueue.freezePrinter or PrinterSendFreeze.freeze directly in the repository
 * and the source guard fails.
 */
class SendFreezesTest {
    private var now = 1_000_000L
    private lateinit var queue: PrintJobQueue
    private lateinit var freezes: SendFreezes

    @Before fun setUp() {
        PrinterSendFreeze.clearForTest()
        queue = PrintJobQueue(clock = { now })
        freezes = SendFreezes(queue, clock = { now })
    }

    @After fun tearDown() = PrinterSendFreeze.clearForTest()

    @Test fun `a freeze lands in both registries with one reason`() {
        queue.enqueue("a", "p1")
        assertTrue(freezes.freeze("p1", ProbeFreezeRules.REASON))
        assertEquals(ProbeFreezeRules.REASON, queue.freezeReason("p1"))
        assertEquals(ProbeFreezeRules.REASON, PrinterSendFreeze.active("p1", now)?.reason)
        assertNull("the waiting job does not start", queue.takeNext("p1"))
        assertFalse(freezes.freeze("", "x"))
        assertFalse(freezes.freeze("p1", " "))
    }

    @Test fun `unfreezing from the UI clears every registry for that printer`() {
        queue.enqueue("a", "p1"); queue.enqueue("b", "p2")
        freezes.freeze("p1", "user stopped it"); freezes.freeze("p2", "other")
        // fixture guard: both registries hold p1 before the unfreeze
        assertNotNull(queue.freezeReason("p1")); assertNotNull(PrinterSendFreeze.active("p1", now))

        assertTrue(freezes.unfreeze("p1"))
        assertNull(queue.freezeReason("p1"))
        assertFalse(queue.isPrinterFrozen("p1"))
        assertNull(PrinterSendFreeze.active("p1", now))
        assertNull(freezes.reasonFor("p1"))
        assertEquals("a", queue.takeNext("p1")?.id)
        // another printer's freeze is not touched
        assertEquals("other", freezes.reasonFor("p2"))
        assertFalse("nothing left to clear", freezes.unfreeze("p1"))
    }

    @Test fun `a freeze taken by the probe expires on its own in both registries`() {
        queue.enqueue("a", "p1")
        assertEquals(ProbeFreezeRules.Action.FREEZE, ProbeFreezeRules.decide(false, null))
        freezes.freeze("p1", ProbeFreezeRules.REASON)
        now += PrinterSendFreeze.DEFAULT_TTL_MS - 1
        assertNotNull("still frozen one millisecond before expiry", freezes.reasonFor("p1"))
        assertNull(queue.takeNext("p1"))
        now += 1
        assertNull(queue.freezeReason("p1"))
        assertNull(PrinterSendFreeze.active("p1", now))
        assertNull(freezes.reasonFor("p1"))
        assertEquals("the waiting job starts without anyone lifting the freeze", "a", queue.takeNext("p1")?.id)
        // A probe that still gets no answer freezes again, so an unreachable printer is not released by the clock alone.
        assertEquals(ProbeFreezeRules.Action.FREEZE, ProbeFreezeRules.decide(false, freezes.reasonFor("p1")))
    }

    @Test fun `a second freeze keeps the first reason and does not extend the expiry`() {
        freezes.freeze("p1", "first")
        now += 60_000L
        freezes.freeze("p1", "second")
        assertEquals("first", queue.freezeReason("p1"))
        assertEquals("first", PrinterSendFreeze.active("p1", now)?.reason)
        now += PrinterSendFreeze.DEFAULT_TTL_MS - 60_000L
        assertNull("expiry counts from the first freeze", freezes.reasonFor("p1"))
    }

    @Test fun `a queue freeze with no ttl still never expires`() {
        queue.freezePrinter("p1", "legacy")
        now += 10 * PrinterSendFreeze.DEFAULT_TTL_MS
        assertEquals("legacy", queue.freezeReason("p1"))
    }

    @Test fun `the repository freezes and unfreezes only through SendFreezes`() {
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt",
            "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").map(::File).firstOrNull { it.exists() }
        assertNotNull("guard must load PrinterRepository.kt from ${File(".").absolutePath}", f)
        val text = f!!.readText()
        assertEquals("every freeze goes through sendFreezes.freeze", 3, Regex("""sendFreezes\.freeze\(""").findAll(text).count())
        assertEquals("every unfreeze goes through sendFreezes.unfreeze", 2, Regex("""sendFreezes\.unfreeze\(""").findAll(text).count())
        assertFalse(Regex("""printJobQueue\.freezePrinter\(""").containsMatchIn(text))
        assertFalse(Regex("""printJobQueue\.unfreezePrinter\(""").containsMatchIn(text))
        assertFalse(Regex("""PrinterSendFreeze\.freeze\(""").containsMatchIn(text))
        assertFalse(Regex("""PrinterSendFreeze\.unfreeze\(""").containsMatchIn(text))
    }
}
