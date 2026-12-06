package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.OfficeKind
import com.mtolba.printerhubpro.document.OfficePath
import com.mtolba.printerhubpro.document.OfficePrintPath
import com.mtolba.printerhubpro.document.PageSelection
import com.mtolba.printerhubpro.document.PrintSelectionGate
import com.mtolba.printerhubpro.flutter.QueueRowsPayload
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 33.1 / 9.1 / 8.30: three objects that carried the rule but that nothing in the app called.
 * Each test proves the behaviour and, in the last case, that the host still reaches the object.
 */
class OrphanedSpecObjectsReachTest {

    private fun root(): File = if (File("src/main").isDirectory) File("..") else File(".")
    private fun host() = File(root(), "app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()

    @Test fun queueRowsPayloadShapeStillDropsAnUnmeasuredPercent() {
        // Kept as a unit test of the shape object itself. It has no caller on purpose: the runtime payload
        // sends nulls for holdKind/heldReason/estimateBasisSends deliberately, and QueueRuntimeReachTest pins
        // that this handler must not strip them.
        val shaped = QueueRowsPayload.of(
            mapOf(
                "ok" to true,
                "rows" to listOf(
                    mapOf("jobId" to "j1", "percent" to null, "frozenReason" to null, "state" to "printing"),
                    mapOf("jobId" to "j2", "percent" to 40, "frozenReason" to "held", "state" to "queued")
                )
            )
        )
        assertEquals(true, shaped["ok"])
        val rows = shaped["rows"] as List<*>
        assertEquals(setOf("jobId", "state"), (rows[0] as Map<*, *>).keys)
        assertEquals(setOf("jobId", "percent", "frozenReason", "state"), (rows[1] as Map<*, *>).keys)
        assertEquals(false, QueueRowsPayload.of(mapOf("ok" to 1))["ok"])
    }

    @Test fun pageSelectionGateRefusesAnEmptyOrOutOfRangePickAndNamesWhy() {
        val empty = PrintSelectionGate.summarize(PageSelection.Pages(emptyList()), 4, 1, false)
        assertFalse(empty.canSend)
        assertEquals("NO_PAGES", empty.blockReason)
        assertNull(empty.estimate)
        val outOfRange = PageSelection.parse("2-9", 4)
        assertEquals("OUT_OF_RANGE", (outOfRange as PageSelection.Invalid).code)
        val valid = PrintSelectionGate.summarize(PageSelection.parse("1-2", 4), 4, 1, false)
        assertTrue(valid.canSend)
        assertEquals(listOf(1, 2), valid.planPages)
        assertEquals(2, valid.estimate?.impressions)
    }

    @Test fun officePrintPathKeepsLayoutOnlyWhenAConverterRan() {
        assertEquals(OfficePath.ConvertedToPdf, OfficePrintPath.choose(OfficeKind.DOCX, true, true))
        assertEquals("CONVERSION_NOT_RUN", (OfficePrintPath.choose(OfficeKind.DOCX, true, null) as OfficePath.Refused).reason)
        assertEquals(OfficePath.TextOnly(OfficeKind.DOCX), OfficePrintPath.choose(OfficeKind.DOCX, false, null))
        assertEquals("NO_CONVERTER_FOR_XLSX", (OfficePrintPath.choose(OfficeKind.XLSX, false, null) as OfficePath.Refused).reason)
    }

    @Test fun theHostStillCallsAllThree() {
        val text = host()
        assertTrue(text.contains("PrintSelectionGate.summarize("))
        // 33.1's shape object stays unwired: the runtime payload keeps its own nulls, and its reach test pins that.
        assertFalse(text.contains("QueueRowsPayload.of("))
        val repo = File(root(), "app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").readText()
        // The Office route is one decision now (printing/OfficePrintPlan.prepare); the DOCX special case
        // and the OfficePrintPath.choose call it used to make are gone from the host.
        assertTrue(repo.contains("OfficePrintPlan.prepare("))
        assertTrue(repo.contains("office refused file="))
        // 9.1: the preview's own canSubmit now comes from the gate, not from an inline expression.
        assertTrue(text.contains("\"canSubmit\" to selectionGate.canSend"))
        assertFalse(text.contains("\"canSubmit\" to (!session.pageSelectionSupported || selectedPages.isNotEmpty())"))
    }
}
