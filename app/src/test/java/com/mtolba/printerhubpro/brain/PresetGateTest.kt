package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PresetGateTest {
    private val identity = PresetGate { it }
    private fun result(c: SettingsChoice, conf: Float = 0.9f) =
        BrainResult.Settings(c, BrainMeta(conf, BrainSource.LOCAL_MODEL, ReasonKey.RULE))

    @Test fun supportedSuggestionPassesUnchanged() {
        val req = suggest()
        val res = result(BASE.copy(colorMode = ColorMode.COLOR, duplexMode = DuplexMode.DUPLEX_LONG))
        assertSame(res, identity.validate(req, res))
    }

    @Test fun colorOnAMonoPrinterIsCorrectedAndTrustedLess() {
        val req = suggest(printer = facts(colors = "MONO"))
        val out = identity.validate(req, result(BASE.copy(colorMode = ColorMode.COLOR))) as BrainResult.Settings
        assertEquals(ColorMode.MONO, out.suggestion.colorMode)
        assertEquals(ReasonKey.PRINTER_LIMITS, out.meta.reason)
        assertEquals(0.72f, out.meta.confidence, 0.001f)
    }

    @Test fun unsupportedPaperSizeAndDuplexAreCorrected() {
        val req = suggest(printer = facts(sizes = "A4", duplex = "SIMPLEX"))
        val out = identity.validate(req, result(BASE.copy(paperSize = PaperSize.LEGAL, duplexMode = DuplexMode.DUPLEX_SHORT))) as BrainResult.Settings
        assertEquals(PaperSize.UNKNOWN, out.suggestion.paperSize)
        assertEquals(DuplexMode.SIMPLEX, out.suggestion.duplexMode)
    }

    @Test fun fieldsThePrintPathWillNotHonorFallBackToTheCurrentValue() {
        // Stand-in for the framework path: enforceCanonicalPayload forces tray to AUTO and keeps the rest.
        val frameworkLike = PresetGate { p: PrintPayload -> p.copy(paperSource = PaperSource.AUTO) }
        val req = suggest(current = BASE.copy(paperSource = PaperSource.AUTO))
        val out = frameworkLike.validate(req, result(BASE.copy(paperSource = PaperSource.TRAY1, colorMode = ColorMode.COLOR))) as BrainResult.Settings
        assertEquals(PaperSource.AUTO, out.suggestion.paperSource)
        assertEquals(ColorMode.COLOR, out.suggestion.colorMode)
    }

    @Test fun enforcementThatChangesColorFallsBackToCurrent() {
        val noColor = PresetGate { p: PrintPayload -> p.copy(colorMode = ColorMode.AUTO) }
        val req = suggest(current = BASE.copy(colorMode = ColorMode.MONO))
        val out = noColor.validate(req, result(BASE.copy(colorMode = ColorMode.COLOR))) as BrainResult.Settings
        assertEquals(ColorMode.MONO, out.suggestion.colorMode)
    }

    @Test fun settingsWithoutTheValidatingGateAreRejected() {
        assertNull(StructuralGate.validate(suggest(), result(BASE)))
    }

    @Test fun mismatchedTaskAndBadScanNamesAreRejected() {
        val req = BrainRequest.NameScan(DocKind.FORM, 2026, 1, 1, 1)
        val bad = BrainResult.ScanName("../etc/passwd", BrainMeta(1f, BrainSource.LOCAL_MODEL, ReasonKey.RULE))
        assertNull(identity.validate(req, bad))
        val wrongTask = BrainResult.Classification(DocKind.FORM, BrainMeta(1f, BrainSource.LOCAL_MODEL, ReasonKey.RULE))
        assertNull(identity.validate(req, wrongTask))
        val emptyFault = BrainResult.Fault(FaultCode.UNKNOWN, emptyList(), BrainMeta(1f, BrainSource.CLOUD, ReasonKey.RULE))
        assertNull(identity.validate(BrainRequest.ExplainFault(FaultCode.UNKNOWN, facts()), emptyFault))
    }
}
