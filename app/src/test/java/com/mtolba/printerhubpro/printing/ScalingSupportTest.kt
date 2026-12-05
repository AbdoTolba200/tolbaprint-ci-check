package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

/** Scaling availability from what the printer reported. Stopgap Kotlin, see resolveScalingSupport. */
class ScalingSupportTest {
    private fun support(json: String, ipp: Boolean = true) = resolveScalingSupport(json, ipp)

    private fun viaResolver(json: String): OptionAvailability {
        val printer = PrinterDevice(
            name = "p", ip = "10.0.0.5", ippSupported = true, ippPort = 631,
            capabilityTruth = "AVAILABLE", capabilitiesJson = json
        )
        return resolvePrintOptionSupport(printer, PrinterProtocol.IPP, false).scaling
    }

    @Test fun reportedFitIsSelectable() {
        assertEquals(OptionAvailability.LIMITED, support("""{"ippScalingKeywordsReported":["fit","none"]}"""))
        assertEquals(OptionAvailability.LIMITED, support("""{"ippScalingKeywordsReported":["auto-fit"]}"""))
    }

    @Test fun reportedOnlyNoneIsNotSelectable() {
        val a = support("""{"ippScalingKeywordsReported":["none"]}""")
        assertEquals(OptionAvailability.UNSUPPORTED, a)
        assertEquals(false, a.isSelectable())
    }

    @Test fun reportedFillIsSelectableAndAutoOnItsOwnIsNot() {
        // Row 8.21: fill is a mode the engine can name, so a printer that reports it gets a picker.
        assertEquals(OptionAvailability.LIMITED, support("""{"ippScalingKeywordsReported":["fill","auto"]}"""))
        // "auto" alone still has no name in the engine's vocabulary: not evidence of a mode.
        assertEquals(OptionAvailability.UNKNOWN, support("""{"ippScalingKeywordsReported":["auto"]}"""))
    }

    @Test fun silenceIsNeitherYesNorNo() {
        assertEquals(OptionAvailability.UNKNOWN, support(""))
        assertEquals(OptionAvailability.UNKNOWN, support("{}"))
        assertEquals(OptionAvailability.UNKNOWN, support("not json"))
        assertEquals(OptionAvailability.UNKNOWN, support("""{"ippScalingKeywordsReported":[]}"""))
        assertEquals(OptionAvailability.UNKNOWN, support("""{"ippScalingsSupported":[]}"""))
    }

    @Test fun olderRowsReadTheMappedList() {
        assertEquals(OptionAvailability.LIMITED, support("""{"ippScalingsSupported":["fit"]}"""))
        assertEquals(OptionAvailability.UNSUPPORTED, support("""{"ippScalingsSupported":["actual"]}"""))
    }

    @Test fun keywordsWinOverTheOlderList() {
        assertEquals(OptionAvailability.UNSUPPORTED,
            support("""{"ippScalingKeywordsReported":["none"],"ippScalingsSupported":["fit"]}"""))
    }

    @Test fun notIppStaysUnknown() {
        assertEquals(OptionAvailability.UNKNOWN, support("""{"ippScalingKeywordsReported":["fit"]}""", ipp = false))
    }

    @Test fun resolverUsesIt() {
        assertEquals(OptionAvailability.UNSUPPORTED, viaResolver("""{"ippScalingKeywordsReported":["none"]}"""))
        assertEquals(OptionAvailability.LIMITED, viaResolver("""{"ippScalingKeywordsReported":["fit"]}"""))
        assertEquals(OptionAvailability.UNKNOWN, viaResolver("{}"))
    }
}

/** The app never picks a scaling mode for the user. A blank request stays blank. */
class ScalingNotInventedTest {
    private fun support(scaling: OptionAvailability) = PrintOptionSupport(
        copies = OptionAvailability.LIMITED, paperSize = OptionAvailability.UNKNOWN, tray = OptionAvailability.UNKNOWN,
        duplex = OptionAvailability.UNKNOWN, color = OptionAvailability.UNKNOWN, quality = OptionAvailability.UNKNOWN,
        scaling = scaling, margins = OptionAvailability.UNKNOWN, pageRange = OptionAvailability.UNSUPPORTED
    )

    private fun enforce(scalingMode: String, scaling: OptionAvailability, path: PrintExecutionPath = PrintExecutionPath.DIRECT_BACKEND) =
        enforceCanonicalPayload(PrintSetupState().payload().copy(scalingMode = scalingMode), support(scaling), path)

    @Test fun unsetDraftSendsNoScaling() {
        assertEquals("", PrintSetupState().scalingMode)
        assertEquals("", PrintSetupState().payload().scalingMode)
    }

    @Test fun draftThatHoldsAValueKeepsIt() {
        assertEquals("Fill", PrintSetupState(scalingMode = "Fill").payload().scalingMode)
    }

    @Test fun blankStaysBlankWhateverTheSupport() {
        for (a in OptionAvailability.entries) {
            assertEquals("blank on $a", "", enforce("", a).payload.scalingMode)
        }
        assertEquals("", enforce("", OptionAvailability.LIMITED, PrintExecutionPath.ANDROID_FRAMEWORK).payload.scalingMode)
    }

    @Test fun selectedValueIsKeptOnlyWhereSelectable() {
        assertEquals("Actual size", enforce("Actual size", OptionAvailability.LIMITED).payload.scalingMode)
        assertEquals("Actual size", enforce("Actual size", OptionAvailability.LIMITED, PrintExecutionPath.ANDROID_FRAMEWORK).payload.scalingMode)
    }

    @Test fun notSelectableSendsNothingAndNeverFit() {
        assertEquals("", enforce("Actual size", OptionAvailability.UNKNOWN).payload.scalingMode)
        assertEquals("", enforce("", OptionAvailability.UNKNOWN).payload.scalingMode)
    }

    @Test fun unsupportedSendsNothingAndSaysSo() {
        val plan = enforce("Fit", OptionAvailability.UNSUPPORTED)
        assertEquals("", plan.payload.scalingMode)
        assertEquals(true, plan.limitations.isNotEmpty())
        assertEquals(emptyList<String>(), enforce("", OptionAvailability.UNSUPPORTED).limitations.filter { it.contains("تحجيم") })
        assertEquals(emptyList<String>(), enforce("", OptionAvailability.UNKNOWN).limitations.filter { it.contains("تحجيم") })
    }
}
