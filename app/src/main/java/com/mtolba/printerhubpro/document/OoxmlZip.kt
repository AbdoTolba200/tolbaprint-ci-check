package com.mtolba.printerhubpro.document

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** Reads the parts of an Office Open XML zip into memory, capped so a hostile file cannot fill the heap. */
internal object OoxmlZip {
    const val MAX_PART_BYTES = 8 * 1024 * 1024
    const val MAX_ENTRIES = 5000

    /** Part name to bytes for parts whose name passes [wanted]; null when the bytes are not a readable zip. */
    fun readParts(bytes: ByteArray, wanted: (String) -> Boolean): Map<String, ByteArray>? {
        val out = LinkedHashMap<String, ByteArray>()
        var seen = 0
        return try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var count = 0
                var entry = zip.nextEntry
                while (entry != null) {
                    seen = ++count
                    if (count > MAX_ENTRIES) return null
                    if (!entry.isDirectory && wanted(entry.name)) {
                        val buf = ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = zip.read(chunk)
                            if (n < 0) break
                            total += n
                            if (total > MAX_PART_BYTES) return null
                            buf.write(chunk, 0, n)
                        }
                        out[entry.name] = buf.toByteArray()
                    }
                    entry = zip.nextEntry
                }
            }
            if (seen == 0) null else out
        } catch (e: Exception) {
            null
        }
    }

    /** Value of attribute [name] inside one tag's text, or null. Matches the local name after any prefix. */
    fun attr(tag: String, name: String): String? =
        Regex("""(?:^|[\s:])${Regex.escape(name)}\s*=\s*"([^"]*)"""").find(tag)?.groupValues?.get(1)
}
