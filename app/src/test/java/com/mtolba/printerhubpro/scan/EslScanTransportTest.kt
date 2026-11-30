package com.mtolba.printerhubpro.scan

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EslScanTransportTest {
    @Test
    fun blankHostIsUnavailableWithoutCreatingAFile() {
        val result = EslScanTransport.scanOnePage(" ", 80, File("build/tmp/scan-test"))
        assertFalse(result.available)
        assertFalse(result.ok)
        assertEquals("HOST_MISSING", result.reason)
        assertEquals("", result.outputPath)
    }
}
