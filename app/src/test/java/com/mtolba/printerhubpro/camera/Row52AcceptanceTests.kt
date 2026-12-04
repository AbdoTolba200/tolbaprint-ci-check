package com.mtolba.printerhubpro.camera

import com.mtolba.printerhubpro.ocr.ErrorScreenOutcome
import com.mtolba.printerhubpro.ocr.ErrorScreenReader
import com.mtolba.printerhubpro.ocr.OcrRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

private class RecStore : DeviceModelStore {
    val links = mutableListOf<Triple<String, String, String?>>()
    override fun link(deviceId: String, modelId: String, imageId: String?) { links += Triple(deviceId, modelId, imageId) }
}

class Row52_9ErrorScreenAcceptanceTest {
    @Test
    fun aClearJamMessageGetsPracticalStepsAndAnUnknownOneIsTextOnly() {
        val jam = ErrorScreenReader.interpret(OcrRead("13.20.00 Paper jam", 0.9f, true), "HP") as ErrorScreenOutcome.Match
        assertTrue(jam.explanationAr.isNotBlank() && jam.nextStepAr.isNotBlank())
        val unknown = ErrorScreenReader.interpret(OcrRead("Qwx 12 odd", 0.9f, true), "HP")
        assertEquals(ErrorScreenOutcome.NoMatch("Qwx 12 odd"), unknown)
    }
}

class Row52_16ModelIdentificationAcceptanceTest {
    @Test
    fun theRightModelIsInTheTopThreeAndConfirmingLinksOnlyThatDevice() {
        val store = RecStore()
        val s = ModelIdentificationSession(
            "dev-A",
            listOf(
                ModelCandidate("m1", "M1", 0.4f, "i1", true),
                ModelCandidate("m2", "M2", 0.8f, "i2", true),
                ModelCandidate("m3", "M3", 0.3f, "i3", true),
                ModelCandidate("m4", "M4", 0.1f, "i4", true)
            )
        )
        assertTrue(s.candidates.any { it.modelId == "m2" })
        s.confirm("m2", store)
        assertEquals(listOf(Triple("dev-A", "m2", "i2")), store.links)
    }

    @Ignore("whether a supported real device lands in the top three needs the model image database and a camera")
    @Test
    fun realDeviceLandsInTopThree() {}
}

class Row52_28CameraCopyAcceptanceTest {
    private class Engine : PrintEngineGate {
        var jobs = 0
        override fun submit(pages: List<ScanPage>, choice: CopyChoice): String? { jobs++; return null }
    }

    @Test
    fun threeCopiesOfOnePageGoThroughTheEngineAndOnlyReportedOptionsAreAccepted() {
        val engine = Engine()
        val caps = ReportedCopyCapabilities(paperSizes = listOf("A4"), colorModes = null, duplexSupported = null, maxCopies = 99)
        val set = ScanPageSet(listOf(ScanPage("1", "p1")))
        assertEquals(CopySubmit.Sent, set.submit(CopyChoice(3, "A4", null, false), caps, engine))
        assertEquals(1, engine.jobs)
        assertEquals(CopySubmit.Rejected("COLOR_NOT_REPORTED"), set.submit(CopyChoice(3, "A4", "color", false), caps, engine))
        assertEquals(CopySubmit.Rejected("DUPLEX_NOT_REPORTED"), set.submit(CopyChoice(3, "A4", null, true), caps, engine))
        assertEquals(1, engine.jobs)
    }

    @Ignore("the under-thirty-seconds timing needs a device, a camera and a real printer")
    @Test
    fun scanAndPrintUnderThirtySeconds() {}
}
