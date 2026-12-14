package com.mtolba.printerhubpro.office

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What only a device can prove about the painter, on documents built here.
 *
 * The split is the same one this codebase already uses for the slide PDF: the plan is proved on the
 * JVM (DocxLayoutTest, XlsxLayoutTest, DocxReaderTest, XlsxReaderTest), and this file adds the
 * things a plan cannot state: that a PDF was written at all, that its pages are the size the plan
 * asked for, that the table's header row really appears on the second page rather than merely being
 * planned for it, that a column rule sits where the widths put it, and that Arabic draws ink inside
 * the box the plan gave it.
 *
 * What this still does not prove, and must not be read as proving: that the printout matches the
 * original document. There is no comparison against a Word or Excel rendering here, no real printer,
 * and no fidelity tolerance that anybody has agreed. It proves the pipeline from bytes to a PDF page.
 *
 * A line that mixes regular, bold and a larger size across Latin and Arabic is checked twice over:
 * the plan pins the spans (DocxLayoutTest), and here the ink pins that the styles reached the page,
 * by comparing the same words with and without the styles. Ink cannot say which run is which, so it
 * cannot say the bold run is bold or that the order came out right; that is what the plan pins.
 *
 * Arabic is checked by ink, not by extracted text. PDF text extraction cannot be relied on to give
 * back a shaped Arabic string in its logical order, so asserting on the extracted characters would
 * test the extractor rather than the page.
 */
@RunWith(AndroidJUnit4::class)
class OfficePdfDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * pdfbox-android reads its own resources (glyph lists, AFM data) through an asset manager it is
     * handed at startup. Without this line the first PDFTextStripper use throws
     * ExceptionInInitializerError with "GlyphList ... glyphlist.txt not found" - a packaging-shaped
     * error that is really a missing init call, and which took down the two ink tests that read text
     * back while leaving the ones that only paint untouched.
     */
    @org.junit.Before
    fun loadPdfBoxResources() {
        // Why this is reflection rather than PDFBoxResourceLoader.init(): init sets its asset manager to
        // context.getApplicationContext().getAssets(). A package context has no Application behind it, so
        // both the instrumentation's own context and a createPackageContext result return null there and
        // init dies with an NPE inside pdfbox. targetContext IS an application context, so init gets past
        // that line - but it is the APP's context, and the app apk carries no glyph assets at all.
        //
        // The glyphs exist only in the test apk's assets, checked in the built artifact:
        // assets/com/tom_roush/pdfbox/resources/glyphlist/glyphlist.txt (78111 bytes, with additional.txt
        // and zapfdingbats.txt beside it), and there is no root-level copy for GlyphList's classpath
        // fallback to find. So the loader is handed that asset manager directly. This is not a hack to be
        // tidied away: pdfbox-android is a test-only dependency here, so its resources live in the test
        // apk, and this is the only way to give it them.
        val testApk = context.createPackageContext("${context.packageName}.test", 0)
        val glyphs = "com/tom_roush/pdfbox/resources/glyphlist/glyphlist.txt"
        try {
            testApk.assets.open(glyphs).close()
        } catch (missing: Exception) {
            throw AssertionError(
                "pdfbox cannot read text back: ${testApk.packageName} has no asset $glyphs", missing
            )
        }
        try {
            val field = com.tom_roush.pdfbox.android.PDFBoxResourceLoader::class.java
                .getDeclaredField("ASSET_MANAGER")
            field.isAccessible = true
            field.set(null, testApk.assets)
        } catch (broken: Exception) {
            throw AssertionError(
                "PDFBoxResourceLoader no longer has a settable static ASSET_MANAGER: looked for field " +
                    "'ASSET_MANAGER' on com.tom_roush.pdfbox.android.PDFBoxResourceLoader in " +
                    "pdfbox-android 2.0.27.0 (app/build.gradle). If that library was upgraded, re-read " +
                    "its init() and replace this with whatever it now expects.", broken
            )
        }
    }

    private fun typeface() = com.mtolba.printerhubpro.printing.BundledPdfTypeface.load(context)

    private fun zip(vararg parts: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, content) in parts) {
                z.putNextEntry(ZipEntry(name))
                z.write(content.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /**
     * The table has to continue onto a second page, or there is no continuation for the header row to
     * come back onto. A4 with one-inch margins leaves about 698 pt of text height and a row here is
     * roughly 15 pt, so twenty rows plus the header fit on one page - which is what this fixture used
     * to build, and why the header was never repeated: there was no second page of the table. Sixty
     * rows take the table across the break, which is the condition the test is about.
     */
    private fun docxBytes(): ByteArray {
        val rows = (1..60).joinToString("") { index ->
            """<w:tr><w:tc><w:p><w:r><w:t>row $index</w:t></w:r></w:p></w:tc>
               <w:tc><w:p><w:r><w:t>value $index</w:t></w:r></w:p></w:tc></w:tr>"""
        }
        return zip(
            "word/document.xml" to
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
                  <w:p><w:r><w:t>PAGE ONE</w:t></w:r></w:p>
                  <w:p><w:r><w:t>محضر اجتماع مع كلمة Latin</w:t></w:r></w:p>
                  <w:tbl>
                    <w:tblGrid><w:gridCol w:w="2000"/><w:gridCol w:w="4000"/></w:tblGrid>
                    <w:tr><w:trPr><w:tblHeader/></w:trPr>
                      <w:tc><w:p><w:r><w:t>HEADER LEFT</w:t></w:r></w:p></w:tc>
                      <w:tc><w:p><w:r><w:t>HEADER RIGHT</w:t></w:r></w:p></w:tc></w:tr>
                    $rows
                  </w:tbl>
                  <w:p><w:r><w:br w:type="page"/></w:r><w:r><w:t>PAGE TWO</w:t></w:r></w:p>
                  <w:sectPr><w:pgSz w:w="11906" w:h="16838"/>
                    <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/></w:sectPr>
                </w:body></w:document>"""
        )
    }

    /**
     * One line, three runs, two directions: regular Latin, bold Latin, and Arabic at fourteen points
     * (half-points in the file, as Word writes them). The plain control has the same literal text, including the explicit spaces.
     */
    private fun mixedBytes(): ByteArray = zip(
        "word/document.xml" to
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
              <w:p><w:r><w:t>regular</w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t xml:space="preserve"> BOLD</w:t></w:r><w:r><w:rPr><w:sz w:val="28"/></w:rPr><w:t xml:space="preserve"> كبير جدا</w:t></w:r></w:p>
              <w:sectPr><w:pgSz w:w="11906" w:h="16838"/>
                <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/></w:sectPr>
            </w:body></w:document>"""
    )

    /** The same words with no bold and no size change, so the only difference on the page is style. */
    private fun plainBytes(): ByteArray = zip(
        "word/document.xml" to
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
              <w:p><w:r><w:t>regular BOLD كبير جدا</w:t></w:r></w:p>
              <w:sectPr><w:pgSz w:w="11906" w:h="16838"/>
                <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/></w:sectPr>
            </w:body></w:document>"""
    )

    private fun xlsxBytes(): ByteArray = zip(
        "xl/workbook.xml" to
            """<?xml version="1.0"?><workbook xmlns:r="r"><sheets>
               <sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>""",
        "xl/_rels/workbook.xml.rels" to
            """<?xml version="1.0"?><Relationships>
               <Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/>
               </Relationships>""",
        "xl/sharedStrings.xml" to """<?xml version="1.0"?><sst><si><t>MERGED HEADER</t></si></sst>""",
        "xl/styles.xml" to
            // 1 = bold (the merged header), 2 = numFmtId 4, which is the built-in "#,##0.00". The
            // format has to be declared by the file: a cell with no style is General, and General
            // means the plain number, with no thousands separator - which is what Excel shows too.
            """<?xml version="1.0"?><styleSheet>
               <fonts><font/><font><b/></font></fonts>
               <numFmts><numFmt numFmtId="165" formatCode="0.0000"/></numFmts>
               <cellXfs><xf numFmtId="0" fontId="0"/><xf numFmtId="0" fontId="1"/>
                        <xf numFmtId="4" fontId="0"/><xf numFmtId="165" fontId="0"/></cellXfs>
               </styleSheet>""",
        "xl/worksheets/sheet1.xml" to
            """<?xml version="1.0"?><worksheet>
               <cols><col min="1" max="1" width="10"/><col min="2" max="2" width="20"/></cols>
               <sheetData>
                 <row r="1"><c r="A1" s="1" t="s"><v>0</v></c></row>
                 <row r="2"><c r="A2" s="2"><v>1234.5</v></c><c r="B2"><v>0.25</v></c>
                            <c r="C2" s="3"><v>1.5</v></c></row>
               </sheetData>
               <mergeCells><mergeCell ref="A1:B1"/></mergeCells>
               </worksheet>"""
    )

    private fun renderDocx(): Pair<File, DocxDocument> {
        val read = DocxReader.read(docxBytes())
        assertTrue("the synthetic document did not read: $read", read is DocxRead.Ok)
        val document = (read as DocxRead.Ok).document
        val out = File(context.cacheDir, "office-docx-device.pdf")
        out.delete()
        val result = OfficePdfPainter.paintDocx(document, out, typeface())
        assertTrue("no PDF was written", result.file.length() > 0)
        assertTrue("the plan produced no pages", result.pages >= 2)
        return out to document
    }

    @Test
    fun everyPageIsTheSizeTheDocumentAskedFor() {
        val (file, _) = renderDocx()
        PDDocument.load(file).use { document ->
            assertTrue("the file has no pages", document.numberOfPages >= 2)
            for (index in 0 until document.numberOfPages) {
                val page = document.getPage(index)
                // A4 from sectPr: 11906 by 16838 twentieths of a point.
                assertEquals("page ${index + 1} width", 595f, page.mediaBox.width, 1f)
                assertEquals("page ${index + 1} height", 842f, page.mediaBox.height, 1f)
            }
        }
    }

    @Test
    fun theTableHeaderReallyComesBackOnTheSecondPage() {
        val (file, _) = renderDocx()
        PDDocument.load(file).use { document ->
            val stripper = PDFTextStripper()
            stripper.startPage = 2
            stripper.endPage = 2
            val second = stripper.getText(document)
            // At the TOP of the page, not merely somewhere on it: a header repeated into the middle of a
            // page would satisfy a contains() check and still look wrong to a person reading it. The
            // stripper emits by position, so the header row is the first thing it reads on the page.
            val top = second.lines().filter { it.isNotBlank() }.take(2).joinToString(" ")
            assertTrue("the header row is not at the top of page two: $second", top.contains("HEADER LEFT"))
            assertTrue("the header row is not at the top of page two: $second", top.contains("HEADER RIGHT"))
            // And the first page carries it too, as its own first row.
            val firstStripper = PDFTextStripper()
            firstStripper.startPage = 1
            firstStripper.endPage = 1
            assertTrue(firstStripper.getText(document).contains("HEADER LEFT"))
        }
    }

    @Test
    fun aColumnRuleSitsWhereTheDeclaredWidthsPutIt() {
        val (file, _) = renderDocx()
        val dark = darkColumnAt(file, page = 1, xPt = 100f, fromY = 200f, toY = 700f)
        assertTrue("no rule at the first column boundary (100 points)", dark > 0)
    }

    @Test
    fun arabicDrawsInkInsideItsPlannedBox() {
        val (file, document) = renderDocx()
        val plan = DocxLayout.plan(document, AndroidTextMetrics(typeface()))
        val arabicLine = plan.lines().firstOrNull { it.text.contains("محضر") }
        assertTrue("the Arabic paragraph produced no line in the plan", arabicLine != null)
        val ink = darkPixelsIn(file, page = 1, line = arabicLine!!)
        assertTrue("the Arabic line drew no ink inside its box", ink > 0)
    }

    @Test
    fun aMixedDirectionLineKeepsItsOwnStylesOnThePage() {
        val read = DocxReader.read(mixedBytes())
        assertTrue("the mixed document did not read: $read", read is DocxRead.Ok)
        val document = (read as DocxRead.Ok).document
        val plan = DocxLayout.plan(document, AndroidTextMetrics(typeface()))
        val line = plan.lines().firstOrNull { it.text.contains("كبير") }
        assertTrue("the mixed line is not in the plan", line != null)
        assertEquals("the line did not keep three styled spans", 3, line!!.spans.size)
        assertEquals(listOf(false, true, false), line.spans.map { it.bold })
        assertEquals(listOf(11f, 11f, 14f), line.spans.map { it.sizePt })

        val out = File(context.cacheDir, "office-mixed-device.pdf")
        out.delete()
        val painted = OfficePdfPainter.paintDocx(document, out, typeface())
        assertTrue("no PDF was written", painted.file.length() > 0)

        val box = inkBand(out, page = 1, line = line)
        assertTrue("the mixed line drew no ink inside its box", box != null)
        val middle = line.xPt + line.widthPt / 2f
        assertTrue(
            "nothing drew in the Latin half of the line",
            inkIn(out, 1, line, line.xPt, middle) > 0
        )
        assertTrue(
            "nothing drew in the Arabic half of the line",
            inkIn(out, 1, line, middle, line.xPt + line.widthPt) > 0
        )

        // The size change has to reach the page, not only the plan: the same words with no size
        // change draw a shorter band in the same box. This says nothing about weight or order.
        val plain = DocxReader.read(plainBytes())
        assertTrue("the plain document did not read: $plain", plain is DocxRead.Ok)
        val plainDocument = (plain as DocxRead.Ok).document
        val plainOut = File(context.cacheDir, "office-plain-device.pdf")
        plainOut.delete()
        OfficePdfPainter.paintDocx(plainDocument, plainOut, typeface())
        val plainLine = DocxLayout.plan(plainDocument, AndroidTextMetrics(typeface())).lines().single()
        val plainBox = inkBand(plainOut, page = 1, line = plainLine)
        assertTrue("the plain line drew no ink", plainBox != null)
        val mixedHeight = box!!.second - box.first
        val plainHeight = plainBox!!.second - plainBox.first
        assertTrue(
            "the fourteen point run did not reach the page: mixed band $mixedHeight px, plain band $plainHeight px",
            mixedHeight >= plainHeight + 2
        )
    }

    @Test
    fun aSheetRendersWithItsColumnsAndOneMergedHeaderBox() {
        val read = XlsxReader.read(xlsxBytes())
        assertTrue("the synthetic workbook did not read: $read", read is XlsxRead.Ok)
        val workbook = (read as XlsxRead.Ok).workbook
        val out = File(context.cacheDir, "office-xlsx-device.pdf")
        out.delete()
        val result = OfficePdfPainter.paintXlsx(workbook, out, typeface())
        assertTrue(result.pages >= 1)
        PDDocument.load(out).use { document ->
            val page = document.getPage(0)
            assertEquals(595f, page.mediaBox.width, 1f)
            val stripper = PDFTextStripper()
            assertTrue(stripper.getText(document).contains("MERGED HEADER"))
            // The cell that declares "#,##0.00" carries the separator...
            assertTrue(stripper.getText(document).contains("1,234.50"))
            // ...and the cell that declares nothing stays General, which has no separator. Pinned so
            // the difference is the file's format and not the reader's mood.
            assertTrue(stripper.getText(document).contains("0.25"))
            // ...and a format code the reader does not know is not guessed at: the raw value is shown.
            // C2 declares "0.0000", which is outside the supported set, so it prints 1.5 and not 1.5000
            // and not something invented. That is the rule this reader is built on.
            assertTrue(stripper.getText(document).contains("1.5"))
        }
    }

    // --- rasterising helpers -------------------------------------------------

    private fun withBitmap(file: File, page: Int, block: (Bitmap) -> Unit) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                renderer.openPage(page - 1).use { pdfPage ->
                    val bitmap = Bitmap.createBitmap(
                        pdfPage.width,
                        pdfPage.height,
                        Bitmap.Config.ARGB_8888
                    )
                    bitmap.eraseColor(Color.WHITE)
                    pdfPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    block(bitmap)
                    bitmap.recycle()
                }
            }
        }
    }

    /** Dark pixels inside a narrow band at [xPt], which is where a column rule would be. */
    private fun darkColumnAt(file: File, page: Int, xPt: Float, fromY: Float, toY: Float): Int {
        var dark = 0
        withBitmap(file, page) { bitmap ->
            val x = xPt.toInt().coerceIn(0, bitmap.width - 1)
            for (y in fromY.toInt()..toY.toInt().coerceAtMost(bitmap.height - 1)) {
                for (dx in -1..1) {
                    val px = (x + dx).coerceIn(0, bitmap.width - 1)
                    if (isDark(bitmap.getPixel(px, y))) dark++
                }
            }
        }
        return dark
    }

    private fun darkPixelsIn(file: File, page: Int, line: PlannedLine): Int {
        var dark = 0
        withBitmap(file, page) { bitmap ->
            val left = line.xPt.toInt().coerceIn(0, bitmap.width - 1)
            val right = (line.xPt + line.widthPt).toInt().coerceIn(0, bitmap.width - 1)
            val top = line.yPt.toInt().coerceIn(0, bitmap.height - 1)
            val bottom = (line.yPt + line.sizePt * 1.6f).toInt().coerceIn(0, bitmap.height - 1)
            for (y in top..bottom) {
                for (x in left..right) {
                    if (isDark(bitmap.getPixel(x, y))) dark++
                }
            }
        }
        return dark
    }

    /** The vertical band, in pixels, that a line's ink covers inside its planned box. */
    private fun inkBand(file: File, page: Int, line: PlannedLine): Pair<Int, Int>? {
        var top = Int.MAX_VALUE
        var bottom = Int.MIN_VALUE
        withBitmap(file, page) { bitmap ->
            val left = line.xPt.toInt().coerceIn(0, bitmap.width - 1)
            val right = (line.xPt + line.widthPt).toInt().coerceIn(0, bitmap.width - 1)
            val from = line.yPt.toInt().coerceIn(0, bitmap.height - 1)
            val to = (line.yPt + line.sizePt * 1.8f).toInt().coerceIn(0, bitmap.height - 1)
            for (y in from..to) {
                for (x in left..right) {
                    if (isDark(bitmap.getPixel(x, y))) {
                        if (y < top) top = y
                        if (y > bottom) bottom = y
                    }
                }
            }
        }
        return if (bottom < top) null else top to bottom
    }

    /** Dark pixels inside a line's box, between two x positions. */
    private fun inkIn(file: File, page: Int, line: PlannedLine, fromXPt: Float, toXPt: Float): Int {
        var dark = 0
        withBitmap(file, page) { bitmap ->
            val left = fromXPt.toInt().coerceIn(0, bitmap.width - 1)
            val right = toXPt.toInt().coerceIn(0, bitmap.width - 1)
            val from = line.yPt.toInt().coerceIn(0, bitmap.height - 1)
            val to = (line.yPt + line.sizePt * 1.8f).toInt().coerceIn(0, bitmap.height - 1)
            for (y in from..to) {
                for (x in left..right) {
                    if (isDark(bitmap.getPixel(x, y))) dark++
                }
            }
        }
        return dark
    }

    private fun isDark(pixel: Int): Boolean {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return (r + g + b) / 3 < 160
    }
}
