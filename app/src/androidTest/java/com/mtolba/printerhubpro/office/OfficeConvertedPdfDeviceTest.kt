package com.mtolba.printerhubpro.office

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.OfficePrintPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 8.25: the converted route on a device.
 *
 * What this proves: the converter produces a real PDF, the page count the app would report is the page count the
 * file has, and no cache file survives the conversion. What it does not prove, and cannot: that the printer
 * received those bytes. That assertion belongs to the repeat-print harness, which reads the Print-Job's
 * document-format and byte count back from the printer's own record.
 */
@RunWith(AndroidJUnit4::class)
class OfficeConvertedPdfDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fixture(name: String): ByteArray {
        val candidates = listOf(
            File("app/src/test/resources/fixtures/office/$name"),
            File(context.cacheDir, "fixtures/office/$name")
        )
        val file = candidates.firstOrNull { it.isFile }
        require(file != null) { "fixture $name is not on this device; tried $candidates" }
        return file.readBytes()
    }

    @Test
    fun convertedDocxIsARealPdfAndLeavesNoCacheFile() {
        val outDir = File(context.cacheDir, AndroidOfficePdfConversion.OUT_DIR)
        outDir.mkdirs()
        outDir.listFiles()?.forEach { it.delete() }

        val converted = AndroidOfficePdfConversion().convert(
            name = "pdf-witness.docx",
            bytes = fixture("pdf-witness.docx"),
            outputDir = outDir
        )

        assertTrue(
            "the bytes handed to a transport start with %PDF-",
            converted.bytes.size > 5 && String(converted.bytes.copyOf(5), Charsets.US_ASCII) == "%PDF-"
        )
        assertTrue("a converted document has at least one page", converted.pages >= 1)

        val probe = File(outDir, "probe.pdf")
        probe.writeBytes(converted.bytes)
        val pagesInFile = ParcelFileDescriptor.open(probe, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { it.pageCount }
        }
        probe.delete()
        assertEquals("the count the app reports is the count the file has", pagesInFile, converted.pages)

        assertEquals(
            "no cache file survives the conversion",
            emptyList<String>(),
            outDir.listFiles()?.map { it.name } ?: emptyList<String>()
        )
    }

    @Test
    fun aPrinterThatAdvertisesOnlyPdfIsConvertedNotTextAndNotRefused() {
        val route = OfficePrintPlan.route(
            name = "pdf-witness.docx",
            protocol = PrinterProtocol.IPP,
            isNetwork = true,
            advertised = listOf("application/pdf")
        )
        assertTrue("a PDF-only printer routes a DOCX to conversion, not to text: $route", route is OfficePrintPlan.Route.Converted)

        val other = OfficePrintPlan.route(
            name = "pdf-witness.docx",
            protocol = PrinterProtocol.entries.first { it != PrinterProtocol.IPP && it != PrinterProtocol.AUTO },
            isNetwork = true,
            advertised = listOf("application/pdf")
        )
        assertTrue("a transport that cannot carry the PDF decision is not converted: $other", other !is OfficePrintPlan.Route.Converted)
    }
}
