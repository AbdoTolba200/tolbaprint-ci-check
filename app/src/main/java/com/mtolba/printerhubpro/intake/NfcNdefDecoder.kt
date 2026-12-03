package com.mtolba.printerhubpro.intake

/**
 * Row 3.1: decode what an NFC tag carries, as text, with no Android classes so a JVM test can
 * run it. A tag is a claim written on a sticker, not an observation of a device: the first URI or
 * text goes to discovery as an address to probe, and nothing else is inferred from it.
 *
 * Only an Activity can receive a tap (reader mode or foreground dispatch both need one), so
 * this decoder is fed from NfcTagListener, which the Activity owns.
 */
data class NdefRecordData(val tnf: Int, val type: ByteArray, val payload: ByteArray)

data class NfcTagContent(
    val uri: String,
    val text: String,
    val mimeType: String,
    val recordsJson: String,
) {
    /** The first URI wins, otherwise the first text; empty when the tag carries neither. */
    val discoveryTarget: String get() = uri.ifBlank { text }
}

object NfcNdefDecoder {
    const val TNF_WELL_KNOWN = 0x01
    const val TNF_MIME_MEDIA = 0x02
    const val TNF_ABSOLUTE_URI = 0x03

    private val URI_PREFIXES = arrayOf(
        "", "http://www.", "https://www.", "http://", "https://", "tel:", "mailto:",
        "ftp://anonymous:anonymous@", "ftp://ftp.", "ftps://", "sftp://", "smb://", "nfs://",
        "ftp://", "dav://", "news:", "telnet://", "imap:", "rtsp://", "urn:", "pop:", "sip:",
        "sips:", "tftp:", "btspp://", "btl2cap://", "btgoep://", "tcpobex://", "irdaobex://",
        "file://", "urn:epc:id:", "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:",
        "urn:nfc:",
    )

    fun decodeUri(payload: ByteArray): String {
        if (payload.isEmpty()) return ""
        val code = payload[0].toInt() and 0xFF
        val prefix = if (code < URI_PREFIXES.size) URI_PREFIXES[code] else ""
        return prefix + String(payload, 1, payload.size - 1, Charsets.UTF_8)
    }

    fun decodeText(payload: ByteArray): String {
        if (payload.isEmpty()) return ""
        val status = payload[0].toInt() and 0xFF
        val langLength = status and 0x3F
        if (1 + langLength > payload.size) return ""
        val charset = if (status and 0x80 != 0) Charsets.UTF_16 else Charsets.UTF_8
        return String(payload, 1 + langLength, payload.size - 1 - langLength, charset)
    }

    fun decode(records: List<NdefRecordData>): NfcTagContent {
        var uri = ""
        var text = ""
        var mime = ""
        val json = StringBuilder("[")
        records.forEachIndexed { index, r ->
            val typeText = String(r.type, Charsets.US_ASCII)
            var kind = "other"
            var value = ""
            when {
                r.tnf == TNF_WELL_KNOWN && typeText == "U" -> {
                    kind = "uri"; value = decodeUri(r.payload)
                    if (uri.isEmpty()) uri = value
                }
                r.tnf == TNF_WELL_KNOWN && typeText == "T" -> {
                    kind = "text"; value = decodeText(r.payload)
                    if (text.isEmpty()) text = value
                }
                r.tnf == TNF_ABSOLUTE_URI -> {
                    kind = "uri"; value = String(r.type, Charsets.UTF_8)
                    if (uri.isEmpty()) uri = value
                }
                r.tnf == TNF_MIME_MEDIA -> {
                    kind = "mime"; value = String(r.payload, Charsets.UTF_8)
                    if (mime.isEmpty()) mime = typeText
                }
            }
            if (index > 0) json.append(',')
            json.append("{\"kind\":").append(quote(kind))
                .append(",\"type\":").append(quote(typeText))
                .append(",\"value\":").append(quote(value)).append('}')
        }
        json.append(']')
        return NfcTagContent(uri = uri, text = text, mimeType = mime, recordsJson = json.toString())
    }

    internal fun quote(s: String): String {
        val b = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> b.append("\\\"")
                c == '\\' -> b.append("\\\\")
                c == '\n' -> b.append("\\n")
                c == '\r' -> b.append("\\r")
                c == '\t' -> b.append("\\t")
                c.code < 0x20 -> b.append(String.format("\\u%04x", c.code))
                else -> b.append(c)
            }
        }
        return b.append('"').toString()
    }
}
