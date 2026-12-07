package com.mtolba.printerhubpro.network

import java.util.Locale

/**
 * Spec 44: separate print path for thermal printers (ZPL, EPL, ESC/POS). Pure byte builders: they return the
 * exact bytes for the RAW (9100) path and open no socket. Nothing here has run on a real device.
 */
object ThermalPrint {
    enum class Language { ZPL, EPL, ESC_POS }

    /** 58 mm and 80 mm rolls at 203 dpi, with the usual text columns of font A. */
    enum class Roll(val widthMm: Int, val printableDots: Int, val columns: Int) {
        MM58(58, 384, 32),
        MM80(80, 576, 48)
    }

    const val PREVIEW_WARNING =
        "Approximate preview. The printer draws its own fonts, so the printed label can look different."

    /**
     * 44.2: the printer's own command-set claim, read out of the IEEE 1284 device id it reported.
     *
     * Only the CMD field decides. A model name that happens to contain "ZPL" is not a claim about the
     * command language, and a device id with no CMD field is silence, not a guess. Fields are separated
     * by ';' as every 1284 id is; a bare "CMD:ZPL" string answers the same way.
     */
    fun languageFromDeviceId(deviceId: String): Language? {
        val cmd = deviceId.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("CMD:", ignoreCase = true) }
            ?.substringAfter(':')
            ?: return null
        return detectLanguage(cmd)
    }

    /** 44.2: one independent thermal job - the bytes for the RAW transport, or why there are none. */
    sealed class Job {
        data class Ready(val language: Language, val bytes: ByteArray) : Job()
        data class Refused(val code: String, val message: String) : Job()
    }

    /**
     * 44.2: the whole decision for one thermal job, in one pure place, so what the independent path
     * sends can be asserted without a printer row and without a socket.
     *
     * [kind] is the language the caller asked for: "receipt" (ESC/POS), "zpl", "epl", or "auto" to take
     * it from [deviceIdClaim], the printer's own CMD field. ESC/POS is also accepted spelled "escpos",
     * "esc/pos" and "esc_pos", because the same language arrives spelled differently from different
     * callers. An unknown kind and a label with no usable size are refused with a code; nothing is
     * guessed into a byte stream.
     */
    fun buildJob(
        kind: String,
        text: String,
        copies: Int,
        rollWidthMm: Int,
        autoCut: Boolean,
        labelWidthMm: Int,
        labelHeightMm: Int,
        deviceIdClaim: String
    ): Job {
        val language = when (kind.trim().lowercase(Locale.US)) {
            "receipt", "escpos", "esc/pos", "esc_pos" -> Language.ESC_POS
            "zpl" -> Language.ZPL
            "epl" -> Language.EPL
            "auto" -> languageFromDeviceId(deviceIdClaim) ?: return Job.Refused(
                "UNKNOWN_THERMAL_LANGUAGE",
                "لم تُعلن هذه الطابعة لغة أوامر نعرفها (ZPL أو EPL أو ESC/POS)، فلم يُرسل شيء. اختر نوع الطباعة بنفسك."
            )
            else -> return Job.Refused("UNKNOWN_KIND", "نوع الطباعة الحرارية غير معروف: $kind")
        }
        return when (language) {
            Language.ESC_POS -> Job.Ready(
                language,
                receipt(if (rollWidthMm >= 80) Roll.MM80 else Roll.MM58, text, autoCut, copies)
            )
            Language.ZPL -> zplLabel(labelWidthMm * 8, labelHeightMm * 8, copies, text)
                ?.toByteArray(Charsets.UTF_8)
                ?.let { Job.Ready(language, it) }
                ?: Job.Refused("INVALID_LABEL", "مقاس الليبل أو عدد النسخ غير صالح لهذه الطباعة.")
            Language.EPL -> eplLabel(copies, text)
                ?.toByteArray(Charsets.US_ASCII)
                ?.let { Job.Ready(language, it) }
                ?: Job.Refused("INVALID_LABEL", "عدد النسخ غير صالح لهذه الطباعة.")
        }
    }

    /** The printer's own command-set claim (IEEE 1284 CMD / COMMAND SET). Unknown stays null, never guessed. */
    fun detectLanguage(commandSet: String): Language? {
        val v = commandSet.uppercase().replace("/", "").replace("-", "").replace(" ", "")
        return when {
            v.contains("ZPL") -> Language.ZPL
            v.contains("EPL") -> Language.EPL
            v.contains("ESCPOS") || v.contains("ESCP0S") -> Language.ESC_POS
            else -> null
        }
    }

    private fun asciiLine(text: String): String =
        text.replace('\r', ' ').replace('\n', ' ').map { if (it.code in 0x20..0x7E) it else '?' }.joinToString("")

    /** ^FH_ escapes: control characters ^ ~ _ and anything outside printable ASCII become _XX of the UTF-8 byte. */
    fun zplEscape(text: String): String {
        val sb = StringBuilder()
        for (b in text.replace('\r', ' ').replace('\n', ' ').toByteArray(Charsets.UTF_8)) {
            val v = b.toInt() and 0xFF
            if (v in 0x20..0x7E && v != '^'.code && v != '~'.code && v != '_'.code) sb.append(v.toChar())
            else sb.append("_").append(String.format("%02X", v))
        }
        return sb.toString()
    }

    fun zplLabel(widthDots: Int, heightDots: Int, copies: Int, text: String): String? {
        if (widthDots !in 1..20_000 || heightDots !in 1..20_000 || copies !in 1..999) return null
        return "^XA\n^CI28\n^PW$widthDots\n^LL$heightDots\n^FO20,20^A0N,40,40^FH_^FD${zplEscape(text)}^FS\n^PQ$copies\n^XZ\n"
    }

    /** EPL2 text label: quotes and backslashes are escaped, non-ASCII becomes '?' (EPL2 has no UTF-8). */
    fun eplLabel(copies: Int, text: String): String? {
        if (copies !in 1..999) return null
        val safe = asciiLine(text).replace("\\", "\\\\").replace("\"", "\\\"")
        return "\nN\nA20,20,0,3,1,1,N,\"$safe\"\nP$copies\n"
    }

    /** Wraps [text] to [width] columns on spaces; a word longer than a line is split. */
    fun wrap(text: String, width: Int): List<String> {
        val out = ArrayList<String>()
        for (raw in asciiLine(text).split(' ').filter { it.isNotEmpty() }) {
            var word = raw
            while (word.length > width) {
                out.add(word.substring(0, width))
                word = word.substring(width)
            }
            if (word.isEmpty()) continue
            if (out.isNotEmpty() && out.last().length + 1 + word.length <= width) out[out.size - 1] = out.last() + " " + word
            else out.add(word)
        }
        return out
    }

    /**
     * ESC/POS receipt: init, wrapped ASCII lines, feed, then feed-and-partial-cut when [autoCut].
     *
     * [copies] complete receipts are written one after another, each with its own init and its own cut, because
     * ESC/POS has no copy command: the printer prints exactly the stream it is handed. A count below one is one
     * receipt, never zero, so a bad number cannot turn a print into silence.
     */
    fun receipt(roll: Roll, text: String, autoCut: Boolean, copies: Int = 1): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        repeat(copies.coerceAtLeast(1)) {
            out.write(byteArrayOf(0x1B, 0x40))
            for (line in wrap(text, roll.columns)) {
                out.write(line.toByteArray(Charsets.US_ASCII)); out.write(0x0A)
            }
            out.write(byteArrayOf(0x1B, 0x64, 0x03))
            if (autoCut) out.write(byteArrayOf(0x1D, 0x56, 0x42, 0x00))
        }
        return out.toByteArray()
    }

    /** Common label sizes for the simple label editor, at about 8 dots per mm (203 dpi). */
    data class LabelSize(val name: String, val widthMm: Int, val heightMm: Int) {
        val widthDots: Int get() = widthMm * 8
        val heightDots: Int get() = heightMm * 8
    }

    val COMMON_LABEL_SIZES: List<LabelSize> = listOf(
        LabelSize("40x30 mm", 40, 30),
        LabelSize("50x25 mm", 50, 25),
        LabelSize("50x30 mm", 50, 30),
        LabelSize("60x40 mm", 60, 40),
        LabelSize("100x50 mm", 100, 50),
        LabelSize("100x150 mm", 100, 150)
    )

    /**
     * Raw passthrough: is this file already ZPL or EPL? ZPL starts with ^XA (or a ~ command), EPL with N, q<digits> or
     * Q<digits>,<digits> on its first line. Looks at the first 512 bytes only; anything else is null, not guessed.
     */
    fun looksLikeRawThermal(bytes: ByteArray): Language? {
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.ISO_8859_1).trimStart('\uFEFF', ' ', '\t', '\r', '\n', '\u00EF', '\u00BB', '\u00BF')
        if (head.startsWith("^XA") || head.startsWith("~")) return Language.ZPL
        val first = head.lineSequence().firstOrNull()?.trim().orEmpty()
        if (first == "N" || Regex("^q\\d+$").matches(first) || Regex("^Q\\d+,\\d+$").matches(first)) return Language.EPL
        return null
    }

    data class LabelPreview(val lines: List<String>, val widthDots: Int, val warning: String)

    /** Approximate preview of the text; always carries [PREVIEW_WARNING]. */
    fun preview(roll: Roll, text: String): LabelPreview =
        LabelPreview(wrap(text, roll.columns), roll.printableDots, PREVIEW_WARNING)
}
