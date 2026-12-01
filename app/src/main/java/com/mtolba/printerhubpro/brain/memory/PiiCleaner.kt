package com.mtolba.printerhubpro.brain.memory

enum class RefuseReason {
    EMPTY,
    TOO_LONG,
    SECRET,
    CARD_NUMBER,
    NATIONAL_ID,
    RESIDUAL_LONG_NUMBER,
    TOO_MUCH_REDACTED,
    NOT_VALIDATED,
    NOT_ACCEPTED,
    CONTAINS_PLACEHOLDER_IN_OUTPUT
}

sealed interface CleanResult {
    /** [text] is safe to store. [replacements] counts typed placeholders by kind (no original values). */
    data class Clean(val text: String, val replacements: Map<String, Int>) : CleanResult

    /** Nothing may be stored for this input. */
    data class Refused(val reason: RefuseReason) : CleanResult
}

/**
 * Fixed-rule PII cleaner. It runs BEFORE any write to the learning store. No model, no network.
 *
 * Order: Arabic/Persian digits to ASCII, then secrets (refuse), URLs, e-mails, IPs, MACs, paths,
 * file names, long digit runs (phone / card / national id), names (cue words, "Abd al-" pattern,
 * small gazetteer), then residual checks.
 *
 * Limits (be honest about them): surnames that follow no cue word are not removed, and unusual
 * name spellings are not in the gazetteer. That is why the store also refuses text that is long,
 * or mostly placeholders, and why nothing here is ever sent to a cloud service by this module.
 */
class PiiCleaner(private val maxChars: Int = 600) {

    fun clean(raw: String): CleanResult {
        val input = TextNorm.asciiDigits(raw).trim()
        if (input.isEmpty()) return CleanResult.Refused(RefuseReason.EMPTY)
        if (input.length > maxChars) return CleanResult.Refused(RefuseReason.TOO_LONG)
        if (SECRET_CUE.containsMatchIn(input) || SECRET_TOKEN.containsMatchIn(input)) {
            return CleanResult.Refused(RefuseReason.SECRET)
        }

        val counts = linkedMapOf<String, Int>()
        fun bump(kind: String) { counts[kind] = (counts[kind] ?: 0) + 1 }
        var t = input

        t = URL.replace(t) { bump("URL"); "<URL>" }
        t = EMAIL.replace(t) { bump("EMAIL"); "<EMAIL>" }
        t = IPV4.replace(t) { bump("IP"); "<IP>" }
        t = MAC.replace(t) { bump("MAC"); "<MAC>" }
        t = PATH.replace(t) { bump("PATH"); "<PATH>" }
        t = FILE.replace(t) { bump("FILE"); "<FILE>." + it.groupValues[1].lowercase() }
        if (looksLikeOpaqueToken(t)) return CleanResult.Refused(RefuseReason.SECRET)

        // Digit runs with separators: dates and plain short numbers stay, the rest is classified.
        var refused: RefuseReason? = null
        t = DIGIT_RUN.replace(t) { m ->
            val s = m.value
            if (ISO_DATE.matches(s) || TIME.matches(s)) return@replace s
            val digits = s.count { it.isDigit() }
            when {
                digits == 14 && (s.trim()[0] == '2' || s.trim()[0] == '3') -> {
                    refused = RefuseReason.NATIONAL_ID; s
                }
                digits in 13..19 && luhn(s.filter { it.isDigit() }) -> {
                    refused = RefuseReason.CARD_NUMBER; s
                }
                digits >= 8 -> {
                    val lead = s.trim()
                    if (lead.startsWith("+") || lead.startsWith("0")) { bump("PHONE"); "<PHONE>" } else { bump("NUMBER"); "<NUMBER>" }
                }
                else -> s
            }
        }
        refused?.let { return CleanResult.Refused(it) }

        t = NAME_CUE_AR.replace(t) { bump("NAME"); it.groupValues[1] + "<NAME>" }
        t = NAME_CUE_EN.replace(t) { bump("NAME"); it.groupValues[1] + "<NAME>" }
        t = ABD_AL.replace(t) { bump("NAME"); "<NAME>" }
        t = replaceGazetteer(t) { bump("NAME") }
        t = t.replace(Regex("(<NAME>\\s*){2,}"), "<NAME> ").trim()

        if (LONG_DIGITS.containsMatchIn(t)) return CleanResult.Refused(RefuseReason.RESIDUAL_LONG_NUMBER)

        val words = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val placeholders = words.count { it.contains('<') && it.contains('>') }
        if (placeholders >= 6 || (words.size >= 3 && placeholders * 2 > words.size)) {
            return CleanResult.Refused(RefuseReason.TOO_MUCH_REDACTED)
        }
        return CleanResult.Clean(t, counts)
    }

    private fun replaceGazetteer(text: String, onHit: () -> Unit): String {
        return TOKEN.replace(text) { m ->
            val folded = TextNorm.fold(m.value)
            if (folded in NAME_SET) { onHit(); "<NAME>" } else m.value
        }
    }

    private fun looksLikeOpaqueToken(s: String): Boolean {
        for (m in OPAQUE.findAll(s)) {
            val v = m.value
            if (v.any { it.isDigit() } && v.any { it.isLetter() }) return true
        }
        return false
    }

    companion object {
        private val SECRET_CUE = Regex(
            "(password|passwd|pwd|passcode|api[_ -]?key|secret|bearer|token|pin\\s*code|" +
                "\u0643\u0644\u0645\u0629\\s*(?:\u0627\u0644\u0633\u0631|\u0627\u0644\u0645\u0631\u0648\u0631)|\u0628\u0627\u0633\u0648\u0631\u062F|\u0631\u0645\u0632\\s*\u0627\u0644\u062F\u062E\u0648\u0644)" +
                "\\s*[:=]\\s*\\S+",
            RegexOption.IGNORE_CASE
        )
        private val SECRET_TOKEN = Regex("\\b(?:sk|pk|rk)-[A-Za-z0-9_\\-]{12,}|\\bAIza[0-9A-Za-z_\\-]{20,}|\\bgh[pousr]_[A-Za-z0-9]{20,}|\\bxox[abprs]-[A-Za-z0-9\\-]{10,}|\\bAKIA[0-9A-Z]{12,}|\\beyJ[A-Za-z0-9_\\-]{10,}\\.[A-Za-z0-9_\\-]{10,}")
        private val OPAQUE = Regex("[A-Za-z0-9_+=]{24,}")
        private val URL = Regex("(?i)\\b(?:https?|ftp|ipp|ipps|smb)://[^\\s<>\"']+|\\bwww\\.[^\\s<>\"']+")
        private val EMAIL = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")
        private val IPV4 = Regex("(?<![\\d.])(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}(?![\\d.])")
        private val MAC = Regex("\\b(?:[0-9A-Fa-f]{2}[:\\-]){5}[0-9A-Fa-f]{2}\\b")
        private val PATH = Regex("(?:content|file)://\\S+|/(?:storage|sdcard|data|mnt)/\\S+|[A-Za-z]:\\\\\\S+")
        private val FILE = Regex("(?i)[^\\s/\\\\<>]+\\.(pdf|docx?|xlsx?|pptx?|txt|rtf|odt|png|jpe?g|heic|webp|gif|tiff?|csv|zip)\\b")
        private val DIGIT_RUN = Regex("\\+?\\d[\\d ().\\-]{6,}\\d")
        private val ISO_DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val TIME = Regex("\\d{1,2}[:.]\\d{2}([:.]\\d{2})?")
        private val LONG_DIGITS = Regex("\\d{9,}")
        private val TOKEN = Regex("[\\p{L}\\p{M}]+")

        private val NAME_CUE_AR = Regex(
            "(\u0627\u0633\u0645\u064A\\s+|\u0627\u0644\u0633\u064A\u062F\u0629?\\s+|\u0627\u0644\u0623\u0633\u062A\u0627\u0630\u0629?\\s+|\u0627\u0644\u0627\u0633\u062A\u0627\u0630\u0629?\\s+|\u062F\u0643\u062A\u0648\u0631\u0629?\\s+|\u0627\u0644\u062F\u0643\u062A\u0648\u0631\u0629?\\s+|\u0627\u0644\u0645\u0647\u0646\u062F\u0633\u0629?\\s+|\u0645\u0647\u0646\u062F\u0633\\s+|\u0628\u0627\u0634\u0645\u0647\u0646\u062F\u0633\\s+|\u062D\u0636\u0631\u0629\\s+|\u0628\u0627\u0633\u0645\\s+)" +
                "[\\u0621-\\u064A]+(?:\\s+[\\u0621-\\u064A]+){0,2}"
        )
        private val NAME_CUE_EN = Regex(
            "\\b((?i:my name is|name:|dear|attn:?|attention:?|mr\\.?|mrs\\.?|ms\\.?|miss|dr\\.?|eng\\.?|prof\\.?)\\s+)" +
                "[A-Z][a-z]+(?:\\s+[A-Z][a-z]+){0,2}"
        )
        private val ABD_AL = Regex("\u0639\u0628\u062F\\s*\u0627\u0644[\\u0621-\\u064A]+")

        private val NAME_SET: Set<String> = buildSet {
            val ar = "\u0645\u062D\u0645\u062F \u0627\u062D\u0645\u062F \u0645\u062D\u0645\u0648\u062F \u0645\u0635\u0637\u0641\u064A \u0639\u0644\u064A \u062D\u0633\u0646 \u062D\u0633\u064A\u0646 \u0627\u0628\u0631\u0627\u0647\u064A\u0645 \u0627\u0633\u0645\u0627\u0639\u064A\u0644 \u064A\u0648\u0633\u0641 \u0639\u0645\u0631 \u0639\u062B\u0645\u0627\u0646 \u062E\u0627\u0644\u062F \u0637\u0627\u0631\u0642 \u0643\u0631\u064A\u0645 \u0647\u0627\u0646\u064A \u0633\u0627\u0645\u064A \u0645\u0627\u062C\u062F \u0639\u0627\u062F\u0644 \u0633\u0639\u064A\u062F \u0633\u0645\u064A\u0631 \u0634\u0631\u064A\u0641 \u0645\u0627\u0647\u0631 \u0648\u0644\u064A\u062F \u0623\u0645\u064A\u0631 \u0627\u0645\u064A\u0631 \u0632\u064A\u0627\u062F \u0623\u064A\u0645\u0646 \u0627\u064A\u0645\u0646 \u0639\u0645\u0631\u0648 \u0641\u0627\u062A\u0645\u0629 \u0645\u0631\u064A\u0645 \u0646\u0648\u0631 \u0633\u0627\u0631\u0629 \u0647\u0646\u062F \u0647\u0627\u0644\u0629 \u0646\u0647\u0649 \u0645\u0646\u0649 \u0633\u0644\u0645\u0649 \u0644\u064A\u0644\u0649 \u0631\u0646\u0627 \u062F\u0627\u0644\u064A\u0627 \u0634\u064A\u0645\u0627\u0621 \u0623\u0633\u0645\u0627\u0621 \u0627\u0633\u0645\u0627\u0621 \u0639\u0627\u064A\u0634\u0629 \u0632\u064A\u0646\u0628 \u062E\u062F\u064A\u062C\u0629 \u0631\u0634\u0627 \u0645\u0627\u062C\u062F\u0629 \u0637\u0644\u0628\u0647 \u0637\u0644\u0628\u0629 \u0627\u0644\u0633\u064A\u062F \u062C\u0645\u0627\u0644 \u0643\u0645\u0627\u0644 \u0635\u0644\u0627\u062D \u0639\u0644\u0627\u0621 \u0631\u0645\u0636\u0627\u0646 \u0631\u0627\u0636\u064A"
            for (n in ar.split(' ')) add(TextNorm.fold(n))
            remove(TextNorm.fold("\u0627\u0644\u0633\u064A\u062F"))
            val en = "mohamed mohammed muhammad ahmed ahmad mahmoud mostafa mustafa ali hassan hussein ibrahim ismail youssef yusuf omar osman khaled tarek karim hany sami maged adel said sameh sherif maher walid amir ziad ayman amr fatma mariam nour sara hind hala noha mona salma layla rana dalia shaimaa asmaa aisha zeinab khadija rasha"
            for (n in en.split(' ')) add(n)
        }

        fun luhn(digits: String): Boolean {
            var sum = 0
            var alt = false
            for (i in digits.indices.reversed()) {
                var d = digits[i] - '0'
                if (alt) { d *= 2; if (d > 9) d -= 9 }
                sum += d
                alt = !alt
            }
            return sum % 10 == 0
        }
    }
}
