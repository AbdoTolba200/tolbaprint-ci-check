package com.mtolba.printerhubpro.nativecore

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IppJobOptionsRedactionTest {
    @Test fun toStringNeverContainsThePin() {
        val text = RustNetBridge.IppJobOptions(jobPassword = "s3cr3tPIN", jobHoldUntil = "indefinite").toString()
        assertFalse(text.contains("s3cr3tPIN"))
        assertTrue(text.contains("indefinite"))
    }
}
