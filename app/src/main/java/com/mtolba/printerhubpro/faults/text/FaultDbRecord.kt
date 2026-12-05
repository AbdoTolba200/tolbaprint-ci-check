package com.mtolba.printerhubpro.faults.text

/**
 * One record of the vendor error-code database, as the caller needs it: the key the extractor reads,
 * and the vendor's own words about the fault, in both languages the app shows.
 *
 * Nothing here is written by the app. The meaning and the steps are the vendor's, and the record's own
 * source URL is kept so a step can be traced back to the page it came from.
 */
data class FaultDbRecord(
    val key: FaultKeyRecord,
    val meaningEn: String,
    val meaningAr: String,
    val stepsEn: List<String>,
    val stepsAr: List<String>,
    /** The database's own action for this fault: guide_fix, order_supplies, replace_supplies, service, wait. */
    val appAction: String?,
    /** The vendor page the record was read from. */
    val sourceUrl: String?,
) {
    val vendor: String get() = key.vendor
    val family: String get() = key.family
    val recordIndex: Int get() = key.recordIndex
}

/** A fault text resolved to one database record. */
data class FaultDbAnswer(
    val match: FaultTextMatch,
    val record: FaultDbRecord,
) {
    /**
     * Stable reference of the record that answered: vendor, family, key kind and the matched key value.
     * The same fault on the same model gives the same reference.
     */
    val recordRef: String
        get() = "${record.vendor}|${record.family}|${kindName(match.recordKind)}|${record.key.value}"

    private fun kindName(kind: FaultKeyKind): String = when (kind) {
        FaultKeyKind.DISPLAY_MESSAGE -> "display_message"
        FaultKeyKind.PRINTED_ERROR_CODE -> "printed_code"
        FaultKeyKind.LIGHT_PATTERN -> "light_pattern"
    }
}

/** Reads fault text against the database and names the record it resolves to, or null when it resolves to none. */
object FaultDbLookup {
    fun resolve(family: String?, text: String, records: List<FaultDbRecord>): FaultDbAnswer? {
        if (records.isEmpty()) return null
        val match = FaultTextExtractor.extract(family, text, records.map { it.key }) ?: return null
        val record = records.firstOrNull { it.key.recordIndex == match.recordIndex } ?: return null
        return FaultDbAnswer(match, record)
    }
}
