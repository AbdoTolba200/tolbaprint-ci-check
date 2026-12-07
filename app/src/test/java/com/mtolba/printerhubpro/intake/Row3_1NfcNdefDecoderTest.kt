package com.mtolba.printerhubpro.intake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Row 3.1, NFC tag reading. Pure JVM: the decoder touches no Android class. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class Row3_1NfcNdefDecoderTest {
    private fun uriRecord(code: Int, rest: String) = NdefRecordData(
        NfcNdefDecoder.TNF_WELL_KNOWN, "U".toByteArray(),
        byteArrayOf(code.toByte()) + rest.toByteArray(Charsets.UTF_8),
    )

    private fun textRecord(lang: String, text: String) = NdefRecordData(
        NfcNdefDecoder.TNF_WELL_KNOWN, "T".toByteArray(),
        byteArrayOf(lang.length.toByte()) + lang.toByteArray() + text.toByteArray(Charsets.UTF_8),
    )

    @Test fun uriPrefixCodeIsExpanded() {
        val c = NfcNdefDecoder.decode(listOf(uriRecord(0x04, "192.168.1.20/ipp/print")))
        assertEquals("https://192.168.1.20/ipp/print", c.uri)
        assertEquals("https://192.168.1.20/ipp/print", c.discoveryTarget)
    }

    @Test fun firstUriWinsOverLaterUriAndText() {
        val c = NfcNdefDecoder.decode(
            listOf(textRecord("en", "Office printer"), uriRecord(0x03, "10.0.0.5"), uriRecord(0x04, "other")),
        )
        assertEquals("http://10.0.0.5", c.uri)
        assertEquals("Office printer", c.text)
        assertEquals("http://10.0.0.5", c.discoveryTarget)
    }

    @Test fun textIsUsedWhenThereIsNoUri() {
        val c = NfcNdefDecoder.decode(listOf(textRecord("ar", "طابعة الدور الثاني")))
        assertEquals("", c.uri)
        assertEquals("طابعة الدور الثاني", c.discoveryTarget)
    }

    @Test fun emptyTagGivesEmptyTargetNotInvention() {
        val c = NfcNdefDecoder.decode(emptyList())
        assertEquals("", c.discoveryTarget)
        assertEquals("[]", c.recordsJson)
    }

    @Test fun mimeRecordSetsMimeTypeOnly() {
        val c = NfcNdefDecoder.decode(
            listOf(NdefRecordData(NfcNdefDecoder.TNF_MIME_MEDIA, "application/vnd.x".toByteArray(), "abc".toByteArray())),
        )
        assertEquals("application/vnd.x", c.mimeType)
        assertEquals("", c.discoveryTarget)
    }

    @Test fun truncatedTextPayloadDoesNotThrow() {
        val c = NfcNdefDecoder.decode(
            listOf(NdefRecordData(NfcNdefDecoder.TNF_WELL_KNOWN, "T".toByteArray(), byteArrayOf(0x05, 'e'.code.toByte()))),
        )
        assertEquals("", c.text)
    }

    @Test fun recordsJsonEscapesQuotesAndControlChars() {
        val c = NfcNdefDecoder.decode(listOf(textRecord("en", "a\"b\\c\nd")))
        assertTrue(c.recordsJson.contains("a\\\"b\\\\c\\nd"))
    }
}
