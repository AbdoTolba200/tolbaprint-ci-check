package com.mtolba.printerhubpro.office

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Turns a stored cell value into the text a person would see, for a fixed and declared set of
 * number formats.
 *
 * The rule that matters: a format this object does not understand produces [Outcome.Unsupported]
 * with the format code and the raw value, never a number that looks formatted. A guessed format is
 * worse than a raw number, because the raw number is at least true.
 *
 * Dates use the 1900 serial system including its phantom 29 February 1900 at serial 60, which no
 * date has. Serial 60 is refused rather than mapped to a neighbouring day, and the calendar
 * arithmetic is done here rather than with java.time, which the app cannot use at minSdk 24 without
 * desugaring.
 */
object XlsxNumberFormat {

    enum class Kind { NUMBER, DATE, TEXT }

    sealed class Outcome {
        data class Shown(val text: String, val kind: Kind) : Outcome()
        data class Unsupported(val code: String, val raw: String) : Outcome()
    }

    /** The built-in formats this slice knows, by the id a style refers to. */
    fun builtinCode(id: Int): String? = when (id) {
        0 -> "General"
        1 -> "0"
        2 -> "0.00"
        3 -> "#,##0"
        4 -> "#,##0.00"
        9 -> "0%"
        10 -> "0.00%"
        14 -> "mm-dd-yy"
        49 -> "@"
        else -> null
    }

    private val symbols = DecimalFormatSymbols(Locale.US)

    /**
     * Excel rounds a half away from zero; Java's DecimalFormat rounds it to the even neighbour by
     * default, which turns 1234.5 into 1,234 where Excel shows 1,235. The rounding mode is stated
     * here rather than left to the platform default.
     */
    private fun pattern(pattern: String, value: Double): String =
        DecimalFormat(pattern, symbols).apply {
            roundingMode = java.math.RoundingMode.HALF_UP
        }.format(value)

    fun apply(code: String?, serial: Double): Outcome {
        val raw = plain(serial)
        val carriesLiteral = code != null && (code.contains('"') || code.contains("[$"))
        if (carriesLiteral) {
            // A currency in quotes, or a [$...] locale section, is a claim about the number that
            // this slice cannot honour. Printing the bare number would look priced and be unpriced.
            return Outcome.Unsupported(code ?: "", raw)
        }
        val normalized = normalize(code)
        return when {
            normalized == "general" || normalized.isEmpty() ->
                Outcome.Shown(raw, Kind.NUMBER)

            normalized == "0" -> Outcome.Shown(pattern("0", serial), Kind.NUMBER)
            normalized == "0.00" -> Outcome.Shown(pattern("0.00", serial), Kind.NUMBER)
            normalized == "#,##0" -> Outcome.Shown(pattern("#,##0", serial), Kind.NUMBER)
            normalized == "#,##0.00" -> Outcome.Shown(pattern("#,##0.00", serial), Kind.NUMBER)
            normalized == "0%" -> Outcome.Shown(pattern("0", serial * 100.0) + "%", Kind.NUMBER)
            normalized == "0.00%" -> Outcome.Shown(pattern("0.00", serial * 100.0) + "%", Kind.NUMBER)

            normalized in DATE_CODES -> {
                val date = dateFromSerial(serial)
                if (date == null) {
                    Outcome.Unsupported(code ?: "", raw)
                } else {
                    Outcome.Shown(formatDate(date, normalized), Kind.DATE)
                }
            }

            normalized == "@" -> Outcome.Shown(raw, Kind.TEXT)
            else -> Outcome.Unsupported(code ?: "", raw)
        }
    }

    /** A date as (year, month, day), or null when the serial is not a date this system can state. */
    fun dateFromSerial(serial: Double): IntArray? {
        val days = serial.toInt()
        if (days < 1 || days > 2958465) return null
        // Excel keeps a phantom 29 February 1900 at serial 60. No such day exists, so it is refused
        // rather than silently shifted to 28 February or 1 March.
        if (days == 60) return null
        val base = if (days < 60) CIVIL_1899_12_31 else CIVIL_1899_12_30
        return civilFromDays(base + days)
    }

    private const val CIVIL_1899_12_31 = -25568
    private const val CIVIL_1899_12_30 = -25569

    private val DATE_CODES = setOf(
        "yyyy-mm-dd", "dd/mm/yyyy", "d/m/yyyy", "mm/dd/yyyy", "mm-dd-yy", "yyyy/mm/dd"
    )

    private fun formatDate(date: IntArray, code: String): String {
        val y = date[0]
        val m = date[1]
        val d = date[2]
        fun two(value: Int) = if (value < 10) "0$value" else "$value"
        return when (code) {
            "yyyy-mm-dd" -> "$y-${two(m)}-${two(d)}"
            "dd/mm/yyyy" -> "${two(d)}/${two(m)}/$y"
            "d/m/yyyy" -> "$d/$m/$y"
            "mm/dd/yyyy" -> "${two(m)}/${two(d)}/$y"
            "mm-dd-yy" -> "${two(m)}-${two(d)}-${two(y % 100)}"
            "yyyy/mm/dd" -> "$y/${two(m)}/${two(d)}"
            else -> "$y-${two(m)}-${two(d)}"
        }
    }

    /**
     * Days since 1970-01-01 to a civil date, by Howard Hinnant's algorithm. Exact for every day in
     * range and free of any platform calendar.
     */
    private fun civilFromDays(daysSinceEpoch: Int): IntArray {
        var z = daysSinceEpoch.toLong() + 719468L
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = mp + (if (mp < 10) 3 else -9)
        val year = y + (if (m <= 2) 1 else 0)
        return intArrayOf(year.toInt(), m.toInt(), d.toInt())
    }

    /** The plainest true statement of a number: no exponent, no trailing zeros. */
    private fun plain(value: Double): String {
        if (value == value.toLong().toDouble() && kotlin.math.abs(value) < 1e15) {
            return value.toLong().toString()
        }
        val text = java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
        return text
    }

    /** The first section only, with quoted literals and backslash escapes removed. */
    private fun normalize(code: String?): String {
        if (code == null) return "general"
        val firstSection = code.substringBefore(';').trim()
        val out = StringBuilder()
        var i = 0
        while (i < firstSection.length) {
            val c = firstSection[i]
            when {
                c == '"' -> {
                    val end = firstSection.indexOf('"', i + 1)
                    i = if (end < 0) firstSection.length else end + 1
                }

                c == '\\' -> i += 2
                c == '_' || c == '*' -> i += 2
                c == '[' -> {
                    val end = firstSection.indexOf(']', i)
                    i = if (end < 0) firstSection.length else end + 1
                }

                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        val cleaned = out.toString().trim().lowercase()
        return if (cleaned == "general") "general" else cleaned
    }
}
