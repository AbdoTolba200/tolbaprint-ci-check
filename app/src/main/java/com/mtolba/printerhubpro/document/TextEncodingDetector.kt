package com.mtolba.printerhubpro.document

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

sealed class EncodingResult {
    data class Detected(val charset: String, val basis: String, val bomLength: Int) : EncodingResult()

    /** Not decidable from the bytes. The user picks from [candidates]; nothing is guessed. */
    data class Unknown(val candidates: List<String>) : EncodingResult()
}

/** Spec 8.41: text file encoding. A BOM or valid UTF-8 is evidence; anything else is left to the user. */
object TextEncodingDetector {
    val LEGACY_CANDIDATES = listOf("windows-1256", "ISO-8859-6", "windows-1252")

    fun detect(head: ByteArray): EncodingResult {
        fun starts(vararg b: Int) = head.size >= b.size && b.indices.all { (head[it].toInt() and 0xFF) == b[it] }
        if (starts(0xEF, 0xBB, 0xBF)) return EncodingResult.Detected("UTF-8", "BOM", 3)
        if (starts(0xFF, 0xFE, 0x00, 0x00)) return EncodingResult.Detected("UTF-32LE", "BOM", 4)
        if (starts(0x00, 0x00, 0xFE, 0xFF)) return EncodingResult.Detected("UTF-32BE", "BOM", 4)
        if (starts(0xFF, 0xFE)) return EncodingResult.Detected("UTF-16LE", "BOM", 2)
        if (starts(0xFE, 0xFF)) return EncodingResult.Detected("UTF-16BE", "BOM", 2)
        if (head.all { it >= 0 }) return EncodingResult.Detected("UTF-8", "ASCII_ONLY", 0)
        // A head cut in the middle of a character is not invalid UTF-8: allow up to 3 dropped bytes.
        for (drop in 0..3) {
            if (head.size - drop <= 0) break
            if (validUtf8(head.copyOf(head.size - drop))) return EncodingResult.Detected("UTF-8", "VALID_UTF8", 0)
        }
        return EncodingResult.Unknown(LEGACY_CANDIDATES)
    }

    /** Decodes with the chosen charset and drops the BOM, or null if the bytes are not valid in it. */
    fun decode(bytes: ByteArray, charsetName: String, bomLength: Int = 0): String? = try {
        java.nio.charset.Charset.forName(charsetName)
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, bomLength, bytes.size - bomLength))
            .toString()
    } catch (e: Exception) {
        null
    }

    private fun validUtf8(b: ByteArray): Boolean = decode(b, "UTF-8") != null
}
