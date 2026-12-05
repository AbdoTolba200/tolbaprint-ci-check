package com.mtolba.printerhubpro.faults.text

/** Which part of a printer's report a key belongs to, as the database records it. */
enum class FaultKeyKind { DISPLAY_MESSAGE, PRINTED_ERROR_CODE, LIGHT_PATTERN }

/**
 * One key of one record in the vendor error-code database, in the shape the extractor reads.
 *
 * [recordIndex] is the record's position in the database, so the caller can keep it and show that
 * record's own meaning and steps. [value] is the key exactly as the database holds it, including
 * the vendor's own wildcards and any " / " alternatives.
 */
data class FaultKeyRecord(
    val recordIndex: Int,
    val vendor: String,
    val family: String,
    val kind: FaultKeyKind,
    val value: String,
)

/** How the text was read: as a display message, or as a printed code. */
enum class FaultTextBasis { DISPLAY_MESSAGE, ERROR_CODE }

/** What fault text resolved to. Nothing here is a guess: it is the key that was found in the text. */
data class FaultTextMatch(
    val recordIndex: Int,
    val family: String,
    val recordKind: FaultKeyKind,
    val recordKey: String,
    val alternative: String,
    val matchedText: String,
    val basis: FaultTextBasis,
)
