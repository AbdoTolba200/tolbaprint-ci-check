package com.mtolba.printerhubpro.nativecore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttributesTruncatedTest {
    private fun parse(json: String): RustNetBridge.IppOperationResult {
        val m = RustNetBridge::class.java.getDeclaredMethod("parseIppResult", String::class.java, String::class.java)
        m.isAccessible = true
        return m.invoke(RustNetBridge, json, "Get-Printer-Attributes") as RustNetBridge.IppOperationResult
    }

    @Test fun trueWhenRustSaysSo() = assertTrue(parse("""{"ok":true,"attributesTruncated":true}""").attributesTruncated)
    @Test fun falseWhenAbsent() = assertFalse(parse("""{"ok":true}""").attributesTruncated)
    @Test fun falseWhenExplicitlyFalse() = assertFalse(parse("""{"ok":true,"attributesTruncated":false}""").attributesTruncated)
    @Test fun malformedPayloadNeverClaimsTruncation() {
        val r = parse("not json")
        assertFalse(r.attributesTruncated)
        assertEquals(false, r.ok)
    }
}
