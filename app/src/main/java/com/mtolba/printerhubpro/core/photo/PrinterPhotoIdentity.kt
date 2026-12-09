package com.mtolba.printerhubpro.core.photo

import java.net.URI

/**
 * Who a printer is, derived from the string the device reports about itself, and whether a catalogue's answer is
 * allowed to stand for it.
 *
 * Ported from the interface lane's handoff_printer_identity.dart and handoff_printer_photo_resolver.dart rather
 * than re-derived: both were arrived at by probing real catalogue answers, including the case that cost the most -
 * an M507dn answer returned for an M404dn enquiry - and a re-derivation would lose exactly those cases.
 *
 * The strings accepted here are the ones a device reports: IPP printer-make-and-model, DNS-SD ty, and the IEEE 1284
 * MFG/MDL fields. Never printer-info and never the Bonjour service name: those are usually the owner's own name for
 * the machine, and searching on "Office Printer" returns a picture of somebody else's printer.
 */
data class PrinterPhotoIdentity(
    /** The string exactly as the device reported it. The cache key, and the thing an answer is tied back to. */
    val deviceModel: String,
    /** The vendor in the catalogue's own spelling, or null when the string carries none. */
    val brand: String?,
    /** Part codes worth asking about, in the order worth asking. */
    val codeCandidates: List<String>
) {
    /** Whether there is anything to look up at all. A generic device string gives false and no lookup is made. */
    val canLookUp: Boolean get() = brand != null && codeCandidates.isNotEmpty()
}

object PrinterPhotoIdentityRules {

    private val PLACEHOLDER_BRANDS = setOf(
        "generic", "unknown", "oem", "printer", "none", "default", "unbranded", "other", "n/a"
    )

    /** Longest first, so "konica minolta" wins over a bare "minolta" and "hewlett-packard" over "hp". */
    private val VENDOR_ALIASES: List<Pair<String, String>> = listOf(
        "hewlett-packard" to "HP", "hewlett packard" to "HP", "hp inc" to "HP", "hp" to "HP",
        "brother industries" to "Brother", "brother" to "Brother",
        "seiko epson" to "Epson", "epson" to "Epson", "canon" to "Canon", "xerox" to "Xerox",
        "lexmark" to "Lexmark", "zebra technologies" to "Zebra", "zebra" to "Zebra",
        "kyocera" to "Kyocera", "ricoh" to "Ricoh", "konica minolta" to "Konica Minolta",
        "samsung" to "Samsung", "sharp" to "Sharp", "oki" to "OKI", "okidata" to "OKI",
        "dell" to "Dell", "toshiba" to "Toshiba", "pantum" to "Pantum", "sindoh" to "Sindoh",
        "utax" to "UTAX", "develop" to "Develop"
    ).sortedByDescending { it.first.length }

    /** Words that belong to a marketing name and never to a part code. */
    private val FAMILY_WORDS = setOf(
        "laserjet", "officejet", "deskjet", "envy", "smart", "tank", "ecotank", "workforce",
        "expression", "pixma", "maxify", "imagerunner", "imageclass", "workcentre", "workcenter",
        "versalink", "bizhub", "pagewide", "colour", "color", "mono", "multifunction", "all-in-one",
        "aio", "pro", "plus"
    )

    private val MODEL_SUFFIXES = listOf("series", "series.", "سلسلة")

    /** Lowercase, alphanumerics only. The comparison form for a tie between a device string and an answer. */
    fun normalizedModelToken(value: String): String =
        value.lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun hasDigit(token: String) = token.any { it.isDigit() }
    private fun hasLetter(token: String) = token.any { it.isLetter() }

    /** Letters and digits together, or a plain number of three or more. */
    private fun looksLikeCode(token: String): Boolean {
        val cleaned = token.replace(Regex("[^A-Za-z0-9]"), "")
        if (cleaned.length < 3) return false
        if (hasDigit(cleaned) && hasLetter(cleaned)) return true
        return !hasLetter(cleaned) && cleaned.length >= 3
    }

    /** HL, MFC, DCP: two to four letters that are part of the code when the code follows them. */
    private fun isCodePrefix(token: String) =
        token.length in 2..4 && Regex("^[A-Za-z]+$").matches(token)

    private fun cleanDeviceModel(raw: String): String {
        var value = raw.replace(Regex("\\([^)]*\\)"), " ")
        value = value.replace(Regex("[;,]+"), " ")
        value = value.replace(Regex("\\s+"), " ").trim()
        var changed = true
        while (changed) {
            changed = false
            for (suffix in MODEL_SUFFIXES) {
                val pattern = Regex("\\s+" + Regex.escape(suffix) + "$", RegexOption.IGNORE_CASE)
                if (pattern.containsMatchIn(value)) {
                    value = value.replace(pattern, "").trim()
                    changed = true
                }
            }
        }
        return value.replace(Regex("[-_/]+$"), "").trim()
    }

    private fun brandFromField(field: String?): String? {
        val value = field?.trim()?.lowercase().orEmpty()
        if (value.isEmpty()) return null
        if (value in PLACEHOLDER_BRANDS) return null
        VENDOR_ALIASES.firstOrNull { it.first == value }?.let { return it.second }
        VENDOR_ALIASES.firstOrNull { value.startsWith(it.first) }?.let { return it.second }
        // A field that is not a known vendor is only a brand when it could plausibly be one: a short name of one or
        // two words, no digits, and no marketing word. Otherwise "Generic Network Printer" would be read as a vendor
        // and the screen would say the catalogue holds nothing, when nothing was ever asked.
        val words = value.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size > 2) return null
        if (words.any { word -> word.any { it.isDigit() } }) return null
        if (words.any { it in FAMILY_WORDS }) return null
        if (Regex("^[a-z][a-z .&-]{1,30}$").matches(value)) return field!!.trim()
        return null
    }

    private fun brandFromModelString(haystack: String): String? {
        val padded = " " + haystack.lowercase() + " "
        val best = VENDOR_ALIASES.filter { padded.contains(" " + it.first + " ") }.maxByOrNull { it.first.length }
        return best?.second
    }

    /**
     * Derive brand and code candidates from what the device reports. [mfg] and [mdl] are the IEEE 1284 fields when
     * the device exposes them, which is the only structured form we ever get.
     */
    fun derive(model: String, mfg: String? = null, mdl: String? = null): PrinterPhotoIdentity {
        val fromModel = deriveOne(model.trim(), mfg, mdl)
        if (fromModel.codeCandidates.isNotEmpty()) return fromModel
        // The model field can be a marketing name with no code in it ("Office Printer") while the IEEE 1284 MDL
        // field carries the part code. Asking about nothing while a code sits in the next field is the same
        // absence read as an answer, so the structured field is tried before the identity gives up.
        val mdlText = mdl?.trim().orEmpty()
        if (mdlText.isNotEmpty() && !mdlText.equals(model.trim(), ignoreCase = true)) {
            val fromMdl = deriveOne(mdlText, mfg, mdl)
            if (fromMdl.codeCandidates.isNotEmpty()) return fromMdl
        }
        return fromModel
    }

    private fun deriveOne(raw: String, mfg: String?, mdl: String?): PrinterPhotoIdentity {
        val cleaned = cleanDeviceModel(raw)
        val brand = brandFromField(mfg) ?: brandFromModelString(cleaned) ?: brandFromField(mdl)

        var remainder = cleaned
        if (brand != null) {
            remainder = remainder.replace(Regex(Regex.escape(brand), RegexOption.IGNORE_CASE), " ")
            for ((key, value) in VENDOR_ALIASES) {
                if (value != brand) continue
                remainder = remainder.replace(Regex(Regex.escape(key), RegexOption.IGNORE_CASE), " ")
            }
            remainder = remainder.replace(Regex("\\s+"), " ").trim()
            remainder = remainder.replace(Regex("^[-_/\\s]+|[-_/\\s]+$"), "").trim()
        }
        if (remainder.isEmpty()) remainder = cleaned

        val tokens = remainder.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val candidates = mutableListOf<String>()
        fun add(value: String?) {
            val code = value?.replace(Regex("^[-_/\\s]+|[-_/\\s]+$"), "")?.trim().orEmpty()
            if (code.isEmpty() || !looksLikeCode(code)) return
            if (candidates.any { it.equals(code, ignoreCase = true) }) return
            candidates.add(code)
        }

        val codeIndex = tokens.indexOfLast { looksLikeCode(it) }
        if (codeIndex >= 0) {
            val code = tokens[codeIndex]
            add(code)
            // HL + L2350DW: probed at the catalogue on 2026-12-09, "L2350DW" misses while "HL-L2350DW" hits, so the
            // join is load-bearing and not a nicety.
            if (codeIndex > 0 && isCodePrefix(tokens[codeIndex - 1])) add(tokens[codeIndex - 1] + "-" + code)
            // EcoTank + L3250, for catalogues that index the marketing name.
            if (codeIndex > 0 && tokens[codeIndex - 1].lowercase() in FAMILY_WORDS) add(tokens[codeIndex - 1] + code)
        }
        // Only when nothing above produced a code: otherwise this fallback adds the whole marketing name as a
        // candidate and the catalogue is asked about a string no catalogue indexes.
        if (candidates.isEmpty()) add(remainder.replace(Regex("\\s+"), ""))

        return PrinterPhotoIdentity(deviceModel = raw, brand = brand, codeCandidates = candidates)
    }

    /**
     * Whether an answer may stand for this device.
     *
     * The answer's own title or part code has to carry the code we asked about, or the device's own string. That is
     * what refuses a real answer to a different question - the M507dn answer returned for an M404dn enquiry.
     */
    fun answerTies(title: String, partCode: String?, identity: PrinterPhotoIdentity, code: String): Boolean {
        val haystack = normalizedModelToken(title + " " + (partCode ?: ""))
        if (haystack.isEmpty()) return false
        val asked = normalizedModelToken(code)
        if (asked.isNotEmpty() && haystack.contains(asked)) return true
        val device = normalizedModelToken(identity.deviceModel)
        return device.length >= 4 && haystack.contains(device)
    }

    /** Where the catalogue puts a brand's wordmark when it holds no product photo. A wordmark is the same lie. */
    fun isBrandWordmark(url: String): Boolean {
        val path = runCatching { URI(url).path.orEmpty() }.getOrNull().orEmpty()
        return path.contains("/img/brand/")
    }

    /** https only, and never a wordmark. The last check before anything is drawn, not a second opinion on which photo. */
    fun isShowableUrl(url: String): Boolean {
        val parsed = runCatching { URI(url) }.getOrNull() ?: return false
        if (!parsed.scheme.equals("https", true)) return false
        return !isBrandWordmark(url)
    }
}
