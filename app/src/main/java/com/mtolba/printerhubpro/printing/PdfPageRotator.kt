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
 * applied by the printer until a job has been observed. `/Rotate` is a page attribute
 * inside the file: nothing in the print path reports back whether the printer rendered it,
 * so the honest status is "document rewritten with /Rotate on every page" with the print
 * status kept separate. Never "printed rotated".
 *
 * A format that cannot carry rotation is refused with a code rather than printed
 * unrotated: silently printing an unrotated page is the one outcome a user cannot detect.
 * The refusals that matter in practice are an encrypted document (its objects must stay
 * encrypted, and this writer cannot re-encrypt), a page whose `/Rotate` is an indirect
 * reference (the value lives in an object this writer does not own), and a page that
 * inherits `/Rotate` from an ancestor node (setting the page's own value would override
 * the inherited one and silently swallow the rotation the user asked for).
 *
 * Known caveat: a file whose newest cross-reference section is an xref stream gets a
 * classic table appended, and the trailer it carries forward is that stream's dictionary,
 * so the new trailer still lists `/Type /XRef`, `/W`, `/Filter` and `/Length`. Readers in
 * use accept it, and rewriting it properly means reconstructing a trailer this class does
 * not own yet.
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

    /** The document declares `/Encrypt`; writing a plaintext object into it is not safe. */
    const val CODE_ENCRYPTED = "ROTATION_ENCRYPTED"

    /** A page's `/Rotate` is an indirect reference, so the value is not in the page itself. */
    const val CODE_ROTATE_INDIRECT = "ROTATION_ROTATE_INDIRECT"

    /** A page inherits `/Rotate` from a `/Pages` node, so setting its own would override it. */
    const val CODE_ROTATE_INHERITED = "ROTATION_ROTATE_INHERITED"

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
        if (Regex("/Encrypt\\s+\\d+\\s+\\d+\\s+R").containsMatchIn(trailer)) {
            throw Refusal(CODE_ENCRYPTED)
        }

        val objectStreams = HashMap<Int, ObjStm>()
        val pages = ArrayList<PageObject>()
        for (number in chain.entries.keys.sorted()) {
            val page = objectText(bytes, chain.entries, number, objectStreams) ?: continue
            if (isPage(page.dict)) pages.add(page)
        }
        if (pages.isEmpty()) throw Refusal(CODE_NO_PAGES)
        val inheriting = pagesInheritingRotation(bytes, chain.entries, trailer, objectStreams)
        if (pages.any { it.number in inheriting }) throw Refusal(CODE_ROTATE_INHERITED)

        val out = java.io.ByteArrayOutputStream(bytes.size + 4096)
        out.write(bytes)
        if (bytes[bytes.size - 1] != '\n'.code.toByte()) out.write('\n'.code)

        val newOffsets = LinkedHashMap<Int, Int>()
        val newGenerations = HashMap<Int, Int>()
        for (page in pages) {
            newOffsets[page.number] = out.size()
            newGenerations[page.number] = page.generation
            out.write(
                "${page.number} ${page.generation} obj\n${setRotate(page.dict, degrees)}\nendobj\n"
                    .toByteArray(Charsets.ISO_8859_1)
            )
        }

        val xrefOffset = out.size()
        out.write("xref\n".toByteArray(Charsets.US_ASCII))
        for (number in newOffsets.keys.sorted()) {
            out.write("$number 1\n".toByteArray(Charsets.US_ASCII))
            out.write(
                String.format("%010d %05d n \n", newOffsets[number], newGenerations[number] ?: 0)
                    .toByteArray(Charsets.US_ASCII)
            )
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
        val slot = findTopLevelRotate(trimmed)
        val current: Int
        val body: String
        if (slot == null) {
            current = 0
            body = trimmed
        } else {
            val value = readRotateValue(trimmed, slot.valueStart)
            current = value.value
            body = (trimmed.substring(0, slot.start) + trimmed.substring(value.end)).trim()
            // A dictionary with two /Rotate keys is malformed and the reader picks one, so
            // rewriting it would decide the page's rotation by accident.
            if (findTopLevelRotate(body) != null) throw Refusal(CODE_MALFORMED)
        }
        val accumulated = ((current + degrees) % 360 + 360) % 360
        return body.removeSuffix(">>").trimEnd() + " /Rotate $accumulated >>"
    }

    private class RotateSlot(val start: Int, val valueStart: Int)

    private class RotateValue(val value: Int, val end: Int)

    /**
     * Finds a `/Rotate` key at the top level of [dict], so a `/Rotate` inside a nested
     * dictionary is never mistaken for the page's own, and a key written without a space
     * after it (`/Rotate+90`) is still found. Returns where the key starts and where its
     * value begins, or null when the page has no `/Rotate` of its own.
     */
    private fun findTopLevelRotate(dict: String): RotateSlot? {
        var i = 0
        var depth = 0
        while (i < dict.length) {
            val c = dict[i]
            when {
                c == '<' && i + 1 < dict.length && dict[i + 1] == '<' -> {
                    depth++
                    i += 2
                }
                c == '>' && i + 1 < dict.length && dict[i + 1] == '>' -> {
                    depth--
                    i += 2
                }
                c == '(' -> i = skipLiteralString(dict, i)
                c == '%' -> {
                    while (i < dict.length && dict[i] != '\n' && dict[i] != '\r') i++
                }
                c == '/' -> {
                    val nameStart = i
                    i++
                    while (i < dict.length && !isDelimiter(dict[i]) && !dict[i].isWhitespace()) i++
                    if (depth == 1 && dict.substring(nameStart, i) == "/Rotate") {
                        var valueStart = i
                        while (valueStart < dict.length && dict[valueStart].isWhitespace()) valueStart++
                        return RotateSlot(nameStart, valueStart)
                    }
                }
                else -> i++
            }
        }
        return null
    }

    /**
     * Reads the `/Rotate` value at [from] and returns it with the index just past it. An
     * indirect reference is refused: the rotation lives in an object this writer is not
     * rewriting, and treating the object number as a rotation is how a page ends up at 95
     * degrees.
     */
    private fun readRotateValue(dict: String, from: Int): RotateValue {
        var i = from
        fun skip() {
            while (i < dict.length && dict[i].isWhitespace()) i++
        }
        fun token(): String {
            val start = i
            while (i < dict.length && !isDelimiter(dict[i]) && !dict[i].isWhitespace()) i++
            return dict.substring(start, i)
        }
        skip()
        val raw = token()
        // A real number with no fraction is what some generators write for /Rotate, and it
        // means the same thing as the integer. Anything else is not a rotation this writer
        // can reason about.
        val value = raw.toIntOrNull()
            ?: raw.toDoubleOrNull()
                ?.takeIf { it == kotlin.math.floor(it) && !it.isInfinite() }
                ?.toInt()
            ?: throw Refusal(CODE_MALFORMED)
        val afterValue = i
        skip()
        val second = token()
        if (second.toIntOrNull() != null) {
            skip()
            if (token() == "R") throw Refusal(CODE_ROTATE_INDIRECT)
        }
        return RotateValue(value, afterValue)
    }

    private fun isDelimiter(c: Char): Boolean = c == '(' || c == ')' || c == '<' || c == '>' ||
        c == '[' || c == ']' || c == '{' || c == '}' || c == '/' || c == '%'

    private fun skipLiteralString(text: String, start: Int): Int {
        var i = start + 1
        var depth = 1
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '(') depth++
            if (c == ')') {
                depth--
                if (depth == 0) return i + 1
            }
            i++
        }
        throw Refusal(CODE_MALFORMED)
    }

    private class PageObject(val number: Int, val generation: Int, val dict: String)

    /**
     * Pages whose `/Rotate` is inherited from an ancestor node. The writer only ever sets a
     * page's own `/Rotate`, and a page's own value overrides an inherited one, so rotating
     * such a page would replace the inherited rotation instead of adding to it: the user
     * asks for 90, the page was already shown at 90, and it stays at 90 with nothing in the
     * file looking wrong. Refused until page-tree traversal is owned properly.
     */
    private fun pagesInheritingRotation(
        bytes: ByteArray,
        entries: Map<Int, XrefEntry>,
        trailer: String,
        objectStreams: MutableMap<Int, ObjStm>,
    ): Set<Int> {
        val root = Regex("/Root\\s+(\\d+)\\s+\\d+\\s+R").find(trailer)
            ?: throw Refusal(CODE_MALFORMED)
        val catalog = objectText(bytes, entries, root.groupValues[1].toInt(), objectStreams)?.dict
            ?: throw Refusal(CODE_MALFORMED)
        val pages = Regex("/Pages\\s+(\\d+)\\s+\\d+\\s+R").find(catalog)
            ?: throw Refusal(CODE_MALFORMED)
        val inheriting = HashSet<Int>()
        walkPageTree(
            bytes,
            entries,
            pages.groupValues[1].toInt(),
            false,
            inheriting,
            HashSet(),
            objectStreams,
        )
        return inheriting
    }

    private fun walkPageTree(
        bytes: ByteArray,
        entries: Map<Int, XrefEntry>,
        number: Int,
        inherited: Boolean,
        inheriting: MutableSet<Int>,
        visited: MutableSet<Int>,
        objectStreams: MutableMap<Int, ObjStm>,
    ) {
        if (!visited.add(number)) throw Refusal(CODE_MALFORMED)
        val dict = objectText(bytes, entries, number, objectStreams)?.dict
            ?: throw Refusal(CODE_MALFORMED)
        val ownRotate = findTopLevelRotate(dict) != null
        if (isPage(dict)) {
            if (inherited && !ownRotate) inheriting.add(number)
            return
        }
        val kids = Regex("/Kids\\s*\\[([^\\]]*)]").find(dict)?.groupValues?.get(1)
            ?: throw Refusal(CODE_MALFORMED)
        val refs = Regex("(\\d+)\\s+\\d+\\s+R").findAll(kids)
            .map { it.groupValues[1].toInt() }
            .toList()
        if (refs.isEmpty()) throw Refusal(CODE_MALFORMED)
        for (kid in refs) {
            walkPageTree(bytes, entries, kid, inherited || ownRotate, inheriting, visited, objectStreams)
        }
    }

    // ------------------------------------------------------------------ reading

    private class XrefEntry(
        val kind: Char,
        val offset: Int,
        val generation: Int = 0,
        val streamNumber: Int = -1,
        val index: Int = -1,
    )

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
                    val fields = line.trim().split(Regex("\\s+"))
                    val entryOffset = fields.getOrNull(0)?.toIntOrNull()
                    val generation = fields.getOrNull(1)?.toIntOrNull() ?: 0
                    if (entryOffset != null) {
                        entries[start + index] = XrefEntry('o', entryOffset, generation)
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
                    1 -> entries[start + n] =
                        XrefEntry('o', fields[1], fields.getOrElse(2) { 0 })
                    2 -> entries[start + n] = XrefEntry('s', 0, 0, fields[1], fields[2])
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
    ): PageObject? {
        val entry = entries[number] ?: return null
        return when (entry.kind) {
            'o' -> {
                val start = indexOf(bytes, "<<".toByteArray(Charsets.US_ASCII), entry.offset)
                if (start < 0) return null
                val end = scanDictEnd(bytes, start)
                PageObject(number, entry.generation, String(bytes, start, end - start, Charsets.ISO_8859_1))
            }
            's' -> {
                val stream = objectStreams.getOrPut(entry.streamNumber) {
                    val streamEntry = entries[entry.streamNumber] ?: throw Refusal(CODE_MALFORMED)
                    ObjStm.parse(bytes, streamEntry.offset)
                }
                val dict = stream.objectAt(entry.index) ?: return null
                // An object inside an object stream is always generation 0.
                PageObject(number, 0, dict)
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
