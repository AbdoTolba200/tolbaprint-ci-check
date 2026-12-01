package com.mtolba.printerhubpro.scan

import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 16a item 4: the scan result the UI reads, built in one place, with the dpi facts in it. */
class DocumentResultMapTest {

    @Test
    fun `an adjusted scan carries the dpi it used and the one that was asked for`() {
        val map = DocumentResult(available = true, ok = true, dpiUsed = 300, adjustedFrom = 600).toBridgeMap()
        assertEquals(300, map[DocumentResult.KEY_DPI_USED])
        assertEquals(600, map[DocumentResult.KEY_ADJUSTED_FROM])
    }

    @Test
    fun `an unplanned result reports dpiUsed 0 and no adjustment`() {
        val map = DocumentResult(available = false, ok = false, reason = "HOST_MISSING").toBridgeMap()
        assertEquals(0, map[DocumentResult.KEY_DPI_USED])
        assertNull(map[DocumentResult.KEY_ADJUSTED_FROM])
        assertEquals("HOST_MISSING", map[DocumentResult.KEY_REASON])
    }

    @Test
    fun `a refusal carries its suggested dpi`() {
        val map = DocumentResult(
            available = true,
            ok = false,
            reason = "DPI_NOT_OFFERED_FOR_REGION",
            suggestedDpi = 300
        ).toBridgeMap()
        assertEquals(300, map[DocumentResult.KEY_SUGGESTED_DPI])
    }

    @Test
    fun `every result carries the same ten keys`() {
        val keys = DocumentResult(available = true, ok = true).toBridgeMap().keys
        assertEquals(10, keys.size)
        assertTrue(
            keys.containsAll(
                listOf(
                    "available", "ok", "outputPath", "contentType", "bytes",
                    "pages", "reason", "dpiUsed", "adjustedFrom", "suggestedDpi"
                )
            )
        )
    }

    @Test
    fun `the bridge constants are the same strings as the result keys`() {
        assertEquals(DocumentResult.KEY_DPI_USED, FlutterUiBridgeContract.ARG_DPI_USED)
        assertEquals(DocumentResult.KEY_ADJUSTED_FROM, FlutterUiBridgeContract.ARG_ADJUSTED_FROM)
        assertEquals(DocumentResult.KEY_SUGGESTED_DPI, FlutterUiBridgeContract.ARG_SUGGESTED_DPI)
    }
}
