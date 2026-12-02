package com.mtolba.printerhubpro.printing

import java.util.zip.Inflater

/**
 * Rotates a PDF by rewriting the `/Rotate` entry of every page through an incremental
 * update appended to the original bytes.
 *
 * Why an incremental update: the text layer, the images, the outlines and everything else
 * in the user's document survive byte for byte. Nothing is re-encoded, nothing is
 * rasterised, and the original bytes stay at the front of the file.
 *
 * What this class proves and what it does not: it proves what the bytes say. Only a device
 * can prove what a printer does with them, so callers must not describe a rotation as
 * applied by the printer until a job has been observed.
 *
 * A format that cannot carry rotation is refused with a code rather than printed
 * unrotated: silently printing an unrotated page is the one outcome a user cannot detect.
 */
object PdfPageRotator {

    /** Result of a rotation attempt. Never a silent success on unrotatable input. */
    sealed class Outcome {
        /** The rewritten document. The original bytes are preserved at the front. */
        class Rotated(val bytes: ByteArray) : Outcome()

        /** Nothing was produced, and [code] says why. */
        class Refused(val code: String) : Outcome()
    }

    const val CODE_NOT_A_PDF = "ROTATION_NOT_A_PDF"
    const val CODE_NO_PAGES = "ROTATION_NO_PAGES"
    const val CODE_MALFORMED = "ROTATION_MALFORMED_PDF"
    const val CODE_INVALID_DEGREES = "ROTATION_INVALID_DEGREES"

    /**
     * Accumulates [degrees] onto every page's current rotation and returns the rewritten
     * document. [degrees] must be a multiple of 90; 0 returns the input unchanged, which is
     * a real answer rather than a refusal.
     */
    fun rotate(bytes: ByteArray, degrees: Int): Outcome {
        if (degrees % 90 != 0) return Outcome.Refused(CODE_INVALID_DEGREES)
        if (bytes.isEmpty() || indexOf(bytes, "%PDF-".toByteArray(Charsets.US_ASCII), 0) < 0) {
            return Outcome.Refused(CODE_NOT_A_PDF)
        }
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) return Outcome.Rotated(bytes)
        return try {
            rewrite(bytes, normalized)
        } catch (e: Refusal) {
            Outcome.Refused(e.code)
        } catch (e: Exception) {
            Outcome.Refused(CODE_MALFORMED)
        }
    }

    private class Refusal(val code: String) : Exception(code)

    // ------------------------------------------------------------------ writing

    private fun rewrite(bytes: ByteArray, degrees: Int): Outcome {
        val startXref = lastStartXref(bytes) ?: throw Refusal(CODE_MALFORMED)
        val chain = readXrefChain(bytes, startXref)
        val trailer = chain.trailer ?: throw Refusal(CODE_MALFORMED)
        val size = Regex("/Size\\s+(\\d+)").find(trailer)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw Refusal(CODE_MALFORMED)

        val objectStreams = HashMap<Int, ObjStm>()
        val pages = ArrayList<Pair<Int, String>>()
        for (number in chain.entries.keys.sorted()) {
            val dict = objectText(bytes, chain.entries, number, objectStreams) ?: continue
            if (isPage(dict)) pages.add(number to dict)
        }
        if (pages.isEmpty()) throw Refusal(CODE_NO_PAGES)

        val out = java.io.ByteArrayOutputStream(bytes.size + 4096)
        out.write(bytes)
        if (bytes[bytes.size - 1] != '\n'.code.toByte()) out.write('\n'.code)

        val newOffsets = LinkedHashMap<Int, Int>()
        for ((number, dict) in pages) {
            newOffsets[number] = out.size()
            out.write("$number 0 obj\n${setRotate(dict, degrees)}\nendobj\n".toByteArray(Charsets.ISO_8859_1))
        }

        val xrefOffset = out.size()
        out.write("xref\n".toByteArray(Charsets.US_ASCII))
        for (number in newOffsets.keys.sorted()) {
            out.write("$number 1\n".toByteArray(Charsets.US_ASCII))
            out.write(String.format("%010d 00000 n \n", newOffsets[number]).toByteArray(Charsets.US_ASCII))
        }
        val newSize = maxOf(size, (newOffsets.keys.maxOrNull() ?: 0) + 1)
        var newTrailer = Regex("/Size\\s+\\d+").replace(trailer, "/Size $newSize")
        newTrailer = Regex("/Prev\\s+\\d+").replace(newTrailer, "").trim()
        newTrailer = newTrailer.removeSuffix(">>").trimEnd() + " /Prev $startXref >>"
        out.write("trailer\n$newTrailer\n".toByteArray(Charsets.ISO_8859_1))
        out.write("startxref\n$xrefOffset\n%%EOF\n".toByteArray(Charsets.US_ASCII))
        return Outcome.Rotated(out.toByteArray())
    }

    /** Adds [degrees] to whatever /Rotate the page already carries, mod 360. */
    private fun setRotate(dict: String, degrees: Int): String {
        val trimmed = dict.trim()
        if (!trimmed.endsWith(">>")) throw Refusal(CODE_MALFORMED)
        val current = Regex("/Rotate\\s+(-?\\d+)").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val stripped = Regex("/Rotate\\s+-?\\d+").replace(trimmed, "").trim()
        val accumulated = ((current + degrees) % 360 + 360) % 360
        return stripped.removeSuffix(">>").trimEnd() + " /Rotate $accumulated >>"
    }

    // ------------------------------------------------------------------ reading

    private class XrefEntry(val kind: Char, val offset: Int, val streamNumber: Int = -1, val index: Int = -1)

    private class XrefChain(val entries: Map<Int, XrefEntry>, val trailer: String?)

    private fun lastStartXref(bytes: ByteArray): Int? {
        val marker = "startxref".toByteArray(Charsets.US_ASCII)
        var found = -1
        var from = 0
        while (true) {
            val at = indexOf(bytes, marker, from)
            if (at < 0) break
            found = at
            from = at + marker.size
        }
        if (found < 0) return null
        val window = String(bytes, found, minOf(40, bytes.size - found), Charsets.ISO_8859_1)
        return Regex("startxref\\s+(\\d+)").find(window)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun readXrefChain(bytes: ByteArray, startXref: Int): XrefChain {
        val entries = HashMap<Int, XrefEntry>()
        var trailer: String? = null
        var offset: Int? = startXref
        var hops = 0
        while (offset != null && hops < 64) {
            hops++
            val parsed = if (startsWith(bytes, offset, "xref")) parseClassicXref(bytes, offset)
            else parseXrefStream(bytes, offset)
            for ((number, entry) in parsed.first) {
                if (!entries.containsKey(number)) entries[number] = entry
            }
            if (trailer == null) trailer = parsed.second
            offset = Regex("/Prev\\s+(\\d+)").find(parsed.second)?.groupValues?.get(1)?.toIntOrNull()
        }
        return XrefChain(entries, trailer)
    }

    private fun parseClassicXref(bytes: ByteArray, offset: Int): Pair<Map<Int, XrefEntry>, String> {
        val entries = HashMap<Int, XrefEntry>()
        var position = offset + 4
        while (true) {
            val header = String(bytes, position, minOf(40, bytes.size - position), Charsets.ISO_8859_1)
            val match = Regex("^\\s*(\\d+)\\s+(\\d+)\\s*\r?\n").find(header) ?: break
            val start = match.groupValues[1].toInt()
            val count = match.groupValues[2].toInt()
            position += match.value.length
            for (index in 0 until count) {
                if (position + 20 > bytes.size) throw Refusal(CODE_MALFORMED)
                val line = String(bytes, position, 20, Charsets.ISO_8859_1)
                if (line.length >= 18 && line[17] == 'n') {
                    line.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()?.let {
                        entries[start + index] = XrefEntry('o', it)
                    }
                }
                position += 20
            }
        }
        val trailerAt = String(bytes, position, minOf(40, bytes.size - position), Charsets.ISO_8859_1)
        val trailerMatch = Regex("^\\s*trailer").find(trailerAt) ?: throw Refusal(CODE_MALFORMED)
        position += trailerMatch.value.length
        val dictStart = indexOf(bytes, "<<".toByteArray(Charsets.US_ASCII), position)
        if (dictStart < 0) throw Refusal(CODE_MALFORMED)
        val dictEnd = scanDictEnd(bytes, dictStart)
        return entries to String(bytes, dictStart, dictEnd - dictStart, Charsets.ISO_8859_1)
    }

    private fun parseXrefStream(bytes: ByteArray, offset: Int): Pair<Map<Int, XrefEntry>, String> {
        val entries = HashMap<Int, XrefEntry>()
        val dictStart = indexOf(bytes, "<<".toByteArray(Charsets.US_ASCII), offset)
        if (dictStart < 0) throw Refusal(CODE_MALFORMED)
        val dictEnd = scanDictEnd(bytes, dictStart)
        val dict = String(bytes, dictStart, dictEnd - dictStart, Charsets.ISO_8859_1)
        val widths = Regex("/W\\s*\\[([^\\]]*)]").find(dict)?.groupValues?.get(1)
            ?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toIntOrNull() } ?: throw Refusal(CODE_MALFORMED)
        val size = Regex("/Size\\s+(\\d+)").find(dict)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw Refusal(CODE_MALFORMED)
        val index = Regex("/Index\\s*\\[([^\\]]*)]").find(dict)?.groupValues?.get(1)
            ?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toIntOrNull() } ?: listOf(0, size)
        var raw = streamData(bytes, dictEnd)
        if (dict.contains("/FlateDecode")) raw = inflate(raw)
        val predictor = Regex("/Predictor\\s+(\\d+)").find(dict)?.groupValues?.get(1)?.toIntOrNull()
        if (predictor != null && predictor >= 10) {
            val columns = Regex("/Columns\\s+(\\d+)").find(dict)?.groupValues?.get(1)?.toIntOrNull()
                ?: throw Refusal(CODE_MALFORMED)
            raw = undoPngPredictor(raw, columns)
        }
        var position = 0
        var pair = 0
        while (pair + 1 < index.size) {
            val start = index[pair]
            val count = index[pair + 1]
            pair += 2
            for (n in 0 until count) {
                val fields = IntArray(widths.size)
                for (w in widths.indices) {
                    var value = 0
                    for (b in 0 until widths[w]) {
                        if (position >= raw.size) throw Refusal(CODE_MALFORMED)
                        value = (value shl 8) or (raw[position].toInt() and 0xFF)
                        position++
                    }
                    fields[w] = value
                }
                val type = if (widths[0] == 0) 1 else fields[0]
                when (type) {
                    1 -> entries[start + n] = XrefEntry('o', fields[1])
                    2 -> entries[start + n] = XrefEntry('s', 0, fields[1], fields[2])
                }
            }
        }
        return entries to dict
    }

    private class ObjStm(private val data: ByteArray, private val pairs: List<Pair<Int, Int>>) {
        fun objectAt(index: Int): String? {
            if (index < 0 || index >= pairs.size) return null
            val start = pairs[index].second
            val end = if (index + 1 < pairs.size) pairs[index + 1].second else data.size
            return String(data, start, end - start, Charsets.ISO_8859_1)
        }

        companion object {
            fun parse(bytes: ByteArray, offset: Int): ObjStm {
                val dictStart = indexOf(bytes, "<<".toByteArray(Charsets.US_ASCII), offset)
                if (dictStart < 0) throw Refusal(CODE_MALFORMED)
                val dictEnd = scanDictEnd(bytes, dictStart)
                val dict = String(bytes, dictStart, dictEnd - dictStart, Charsets.ISO_8859_1)
                val count = Regex("/N\\s+(\\d+)").find(dict)?.groupValues?.get(1)?.toIntOrNull()
                    ?: throw Refusal(CODE_MALFORMED)
                val first = Regex("/First\\s+(\\d+)").find(dict)?.groupValues?.get(1)?.toIntOrNull()
                    ?: throw Refusal(CODE_MALFORMED)
                val data = inflate(streamData(bytes, dictEnd))
                val head = String(data, 0, minOf(first, data.size), Charsets.ISO_8859_1)
                    .trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
                val pairs = ArrayList<Pair<Int, Int>>(count)
                for (i in 0 until count) {
                    val number = head.getOrNull(2 * i) ?: break
                    val relative = head.getOrNull(2 * i + 1) ?: break
                    pairs.add(number to (first + relative))
                }
                return ObjStm(data, pairs)
            }
        }
    }

    private fun objectText(
        bytes: ByteArray,
        entries: Map<Int, XrefEntry>,
        number: Int,
        objectStreams: MutableMap<Int, ObjStm>,
    ): String? {
        val entry = entries[number] ?: return null
        return when (entry.kind) {
            'o' -> {
                val start = indexOf(bytes, "<<".toByteArray(Charsets.US_ASCII), entry.offset)
                if (start < 0) return null
                val end = scanDictEnd(bytes, start)
                String(bytes, start, end - start, Charsets.ISO_8859_1)
            }
            's' -> {
                val stream = objectStreams.getOrPut(entry.streamNumber) {
                    val streamEntry = entries[entry.streamNumber] ?: throw Refusal(CODE_MALFORMED)
                    ObjStm.parse(bytes, streamEntry.offset)
                }
                stream.objectAt(entry.index)
            }
            else -> null
        }
    }

    private fun isPage(dict: String?): Boolean {
        if (dict == null) return false
        val trimmed = dict.trim()
        if (!trimmed.startsWith("<<")) return false
        return Regex("/Type\\s*/Page(?![s\\w])").containsMatchIn(trimmed)
    }

    // ------------------------------------------------------------------ byte helpers

    private fun scanDictEnd(bytes: ByteArray, start: Int): Int {
        var depth = 0
        var i = start
        while (i + 1 < bytes.size) {
            if (bytes[i] == '<'.code.toByte() && bytes[i + 1] == '<'.code.toByte()) {
                depth++
                i += 2
                continue
            }
            if (bytes[i] == '>'.code.toByte() && bytes[i + 1] == '>'.code.toByte()) {
                depth--
                i += 2
                if (depth == 0) return i
                continue
            }
            i++
        }
        throw Refusal(CODE_MALFORMED)
    }

    private fun streamData(bytes: ByteArray, dictEnd: Int): ByteArray {
        val marker = "stream".toByteArray(Charsets.US_ASCII)
        var i = indexOf(bytes, marker, dictEnd)
        if (i < 0) throw Refusal(CODE_MALFORMED)
        i += marker.size
        if (i + 1 < bytes.size && bytes[i] == '\r'.code.toByte() && bytes[i + 1] == '\n'.code.toByte()) i += 2
        else if (i < bytes.size && (bytes[i] == '\n'.code.toByte() || bytes[i] == '\r'.code.toByte())) i += 1
        val end = indexOf(bytes, "endstream".toByteArray(Charsets.US_ASCII), i)
        if (end < 0) throw Refusal(CODE_MALFORMED)
        var stop = end
        if (stop > i && bytes[stop - 1] == '\n'.code.toByte()) stop--
        return bytes.copyOfRange(i, stop)
    }

    private fun inflate(data: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = java.io.ByteArrayOutputStream(maxOf(data.size * 4, 64))
            val buffer = ByteArray(8192)
            while (!inflater.finished()) {
                val read = inflater.inflate(buffer)
                if (read == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buffer, 0, read)
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun undoPngPredictor(raw: ByteArray, columns: Int): ByteArray {
        val rowLength = columns + 1
        val out = java.io.ByteArrayOutputStream(raw.size)
        var previous = ByteArray(columns)
        var offset = 0
        while (offset + rowLength <= raw.size) {
            val filter = raw[offset].toInt() and 0xFF
            val row = raw.copyOfRange(offset + 1, offset + rowLength)
            when (filter) {
                0 -> Unit
                1 -> for (j in 1 until columns) {
                    row[j] = ((row[j].toInt() + row[j - 1].toInt()) and 0xFF).toByte()
                }
                2 -> for (j in 0 until columns) {
                    row[j] = ((row[j].toInt() + previous[j].toInt()) and 0xFF).toByte()
                }
                3 -> for (j in 0 until columns) {
                    val left = if (j > 0) row[j - 1].toInt() and 0xFF else 0
                    row[j] = ((row[j].toInt() + ((left + (previous[j].toInt() and 0xFF)) shr 1)) and 0xFF).toByte()
                }
                4 -> for (j in 0 until columns) {
                    val a = if (j > 0) row[j - 1].toInt() and 0xFF else 0
                    val b = previous[j].toInt() and 0xFF
                    val c = if (j > 0) previous[j - 1].toInt() and 0xFF else 0
                    val p = a + b - c
                    val pa = kotlin.math.abs(p - a)
                    val pb = kotlin.math.abs(p - b)
                    val pc = kotlin.math.abs(p - c)
                    val predictor = if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                    row[j] = ((row[j].toInt() + predictor) and 0xFF).toByte()
                }
                else -> throw Refusal(CODE_MALFORMED)
            }
            out.write(row)
            previous = row
            offset += rowLength
        }
        return out.toByteArray()
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty()) return from
        val limit = haystack.size - needle.size
        var i = maxOf(from, 0)
        while (i <= limit) {
            var j = 0
            while (j < needle.size && haystack[i + j] == needle[j]) j++
            if (j == needle.size) return i
            i++
        }
        return -1
    }

    private fun startsWith(bytes: ByteArray, offset: Int, text: String): Boolean {
        val needle = text.toByteArray(Charsets.US_ASCII)
        if (offset + needle.size > bytes.size) return false
        for (i in needle.indices) if (bytes[offset + i] != needle[i]) return false
        return true
    }
}
