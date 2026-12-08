package com.mtolba.printerhubpro.flutter

/**
 * What the share card shows about a file that arrived from another app. Nothing here creates a print
 * session. Null means "not known" (size unreadable), never 0 or empty. [verdict] is the
 * SourceFormatPolicy status name (PRINTABLE, PRINTABLE_TEXT_ONLY, NEEDS_CONVERSION, UNSUPPORTED), so
 * the card can say an unsupported file is unsupported before the user confirms.
 */
object SharedFilePayload {
    /**
     * 50.34: [pageCount] and [pageCountStatus] are the page answer read at intake, so the card can
     * show the count before the file is opened. They are separate keys rather than one number
     * because "two pages", "could not be read" and "read when the document is opened" are three
     * different facts and the card says them in three different sentences.
     */
    fun of(
        count: Int,
        fileName: String?,
        mimeType: String?,
        sizeBytes: Long?,
        verdict: String?,
        label: String?,
        note: String?,
        pageCount: Int? = null,
        pageCountStatus: String? = null,
        pageCountNote: String? = null
    ): Map<String, Any?> =
        if (count <= 0) mapOf("hasFile" to false)
        else mapOf(
            "hasFile" to true,
            "count" to count,
            "fileName" to fileName?.takeIf { it.isNotBlank() },
            "mimeType" to mimeType?.takeIf { it.isNotBlank() },
            "sizeBytes" to sizeBytes?.takeIf { it >= 0 },
            "verdict" to verdict,
            "label" to label?.takeIf { it.isNotBlank() },
            "note" to note?.takeIf { it.isNotBlank() },
            // Only the first file is opened when the user confirms.
            "opensFirstOnly" to (count > 1),
            "pageCount" to pageCount?.takeIf { it > 0 },
            "pageCountStatus" to pageCountStatus?.takeIf { it.isNotBlank() },
            "pageCountNote" to pageCountNote?.takeIf { it.isNotBlank() }
        )
}
