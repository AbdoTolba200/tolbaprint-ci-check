package com.mtolba.printerhubpro.camera

import com.mtolba.printerhubpro.camera.ScreenTextRules.Line
import com.mtolba.printerhubpro.camera.ScreenTextRules.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextRulesTest {
    @Test fun noLinesIsNoText() = assertEquals(Outcome.NO_TEXT, ScreenTextRules.classify(emptyList()))

    @Test fun blankAndSymbolLinesAreNoText() =
        assertEquals(Outcome.NO_TEXT, ScreenTextRules.classify(listOf(Line("  ", 0.9f), Line("-", 0.9f), Line("a", 0.9f))))

    @Test fun clearTextIsRead() =
        assertEquals(Outcome.READ, ScreenTextRules.classify(listOf(Line("Paper jam", 0.92f), Line("Tray 2", 0.88f))))

    @Test fun lowConfidenceIsNotClearAndPassesNoText() {
        val lines = listOf(Line("Pap3r j@m", 0.31f), Line("Tr4y", 0.2f))
        assertEquals(Outcome.NOT_CLEAR, ScreenTextRules.classify(lines))
        val wire = ScreenTextRules.toWire(lines)
        assertEquals("not_clear", wire["outcome"])
        assertFalse(wire.containsKey("text"))
    }

    @Test fun missingConfidenceIsUnknownNotLow() =
        assertEquals(Outcome.READ, ScreenTextRules.classify(listOf(Line("Error 59.F0", 0f))))

    @Test fun readWireCarriesTrimmedUsableLinesOnly() {
        val wire = ScreenTextRules.toWire(listOf(Line(" Paper jam ", 0.9f), Line("-", 0.9f), Line("Open door A", 0.8f)))
        assertEquals(true, wire["ok"])
        assertEquals("read", wire["outcome"])
        assertEquals("Paper jam\nOpen door A", wire["text"])
        assertEquals(2, (wire["lines"] as List<*>).size)
    }

    @Test fun failureIsNeverAnOutcomeAndModelFailureIsDistinct() {
        val f = ScreenTextRules.failure(ScreenTextRules.failureCode(true))
        assertEquals(false, f["ok"])
        assertEquals("ocr_model_unavailable", f["errorCode"])
        assertFalse(f.containsKey("outcome"))
        assertEquals("ocr_failed", ScreenTextRules.failureCode(false))
        assertTrue(ScreenTextRules.failureCode(true) != ScreenTextRules.failureCode(false))
    }
}
