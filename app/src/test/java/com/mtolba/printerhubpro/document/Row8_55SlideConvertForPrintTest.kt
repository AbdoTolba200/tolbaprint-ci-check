package com.mtolba.printerhubpro.document

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Row 8.55: the entry point the print path calls, exercised at the boundary a JVM can reach.
 *
 * convertForPrint must refuse what is not a deck, with a code and no file, because the caller has to be able to tell
 * "nothing was written" from "a file is there". The half that produces the PDF is PdfDocument's, which has no native
 * document under Robolectric, so the page count is witnessed by the device test the writer's own header names - this
 * file does not pretend to witness it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row8_55SlideConvertForPrintTest {

    private lateinit var outDir: File

    @Before
    fun pointTheOutputSomewhereWritable() {
        outDir = File("build/slide-convert-test")
        System.setProperty(SlideRenderer.OUT_DIR_PROPERTY, outDir.absolutePath)
    }

    @Test
    fun whatIsNotADeckIsRefusedWithACodeAndNoFile() {
        val result = SlidePdfWriter.convertForPrint(byteArrayOf(1, 2, 3), outDir)
        assertFalse(result.ok)
        assertNull("a refused conversion names no file", result.file)
        assertEquals(0, result.pages)
        assertTrue("a refusal carries a code", result.code.isNotBlank() && result.code != "OK")
    }
}
