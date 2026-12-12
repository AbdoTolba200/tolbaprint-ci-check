package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.DocumentUnreadable
import com.mtolba.printerhubpro.printing.JobSettingsRefused
import com.mtolba.printerhubpro.printing.NoDocumentToSendRefused
import com.mtolba.printerhubpro.printing.OfficeRefused
import com.mtolba.printerhubpro.printing.PrintDecisionChangedException
import com.mtolba.printerhubpro.printing.PrintRefused
import com.mtolba.printerhubpro.printing.PrinterRejectedJob
import com.mtolba.printerhubpro.printing.PrintOutcomeUncertainException
import com.mtolba.printerhubpro.printing.InterruptedSendException
import com.mtolba.printerhubpro.repo.UnidentifiedPrinterRefused

/**
 * Bug 37: a typed refusal must reach the screen with its identity. respondAsync used to turn every
 * exception into one code, "flutter_bridge_error", so the UI could not tell "nothing was sent" from
 * "may have printed". This maps the exception, or a refusal code carried in its message, to a stable code.
 * Written, not compiled, not run.
 */
object BridgeErrors {
    const val GENERIC = "flutter_bridge_error"
    const val PRINT_DECISION_CHANGED = "PRINT_DECISION_CHANGED"
    const val JOB_SETTINGS_REFUSED = "JOB_SETTINGS_REFUSED"
    const val PRINTER_UNIDENTIFIED = "PRINTER_UNIDENTIFIED"
    const val PRINTER_NOT_FOUND = "PRINTER_NOT_FOUND"
    const val NO_SOURCE_SELECTED = "NO_SOURCE_SELECTED"
    const val CAPABILITIES_UNKNOWN = "CAPABILITIES_UNKNOWN"

    /** C4: the plan carried no prepared document, so the door refused and nothing was sent. */
    const val NO_DOCUMENT_TO_SEND = "NO_DOCUMENT_TO_SEND"

    /**
     * The printer answered a Print-Job with an error status: it refused the job, and its own RFC 8011
     * keyword travels in the details so the screen can word the reason instead of saying "unconfirmed".
     * A job the device refused is not a job whose fate is unknown, and the difference is what the person
     * does next.
     */
    const val PRINTER_REJECTED = PrinterRejectedJob.CODE

    /**
     * 38.21: the four Office refusals, one code each, so a screen can name a next step instead of only
     * showing a sentence. A refused file was never sent, so every one of these means nothing printed.
     */
    const val OFFICE_NO_EXTRACTOR = "NO_EXTRACTOR_FOR"
    const val OFFICE_POLICY_REFUSES_TEXT = "POLICY_REFUSES_TEXT_ONLY"
    const val OFFICE_TEXT_NOT_APPROVED = "TEXT_ROUTE_NOT_APPROVED"
    const val OFFICE_NO_TEXT_IN_FILE = "NO_TEXT_IN"

    /**
     * 51.69: the document-identity codes (DocumentIdentity.kt). The host checks the file it rendered
     * against the document it was asked for and reports one of these. DOCUMENT_PAGES_MISSING is the one
     * refusal in the family - the send does not happen - and until it reached the screen with its code,
     * the screen could only fall through to "the job may have printed", which is false for it.
     */
    const val DOCUMENT_PAGES_MISSING = "DOCUMENT_PAGES_MISSING"
    const val DOCUMENT_UNREADABLE = "DOCUMENT_UNREADABLE"
    const val DOCUMENT_NOT_CHECKED = "DOCUMENT_NOT_CHECKED"

    /**
     * The document never became bytes: nothing was planned, sent or recorded. Published under its own code
     * rather than DocumentUnreadable.KEY, because that string means the opposite in the identity family - the
     * PDF could not be read well enough to count its pages and the job printed anyway. A screen given one
     * string for both would tell a person a job printed when nothing had left the app.
     */
    const val DOCUMENT_UNREADABLE_BEFORE_SEND = "DOCUMENT_UNREADABLE_BEFORE_SEND"

    /** Codes a lower layer may put at the start or inside of a message. */
    val CODES_IN_MESSAGES = listOf(
        "PLAINTEXT_DOCUMENT_BLOCKED",
        "NETWORK_NOT_CONFIRMED",
        "PRINTER_SENDS_FROZEN",
        "PRINT_DECISION_CHANGED",
        "CAPABILITIES_UNKNOWN",
        // 51.69: the identity refusal travels as a code in the message until it has its own type, and
        // the longest-first order matters: DOCUMENT_PAGES_MISSING must not be shadowed by a shorter code.
        "DOCUMENT_PAGES_MISSING",
        "DOCUMENT_NOT_CHECKED",
        "DOCUMENT_PAGE_SIZE_CHANGED",
        "DOCUMENT_BYTES_CHANGED",
        "DOCUMENT_UNREADABLE"
    )

    fun codeOf(error: Throwable): String {
        when (error) {
            is UsbPermissionRefused -> return error.code
            is OfficeRefused -> return error.code
            is PrintDecisionChangedException -> return PRINT_DECISION_CHANGED
            is JobSettingsRefused -> return JOB_SETTINGS_REFUSED
            is NoDocumentToSendRefused -> return NO_DOCUMENT_TO_SEND
            is UnidentifiedPrinterRefused -> return PRINTER_UNIDENTIFIED
            is PrintOutcomeUncertainException -> return FlutterUiBridgeContract.ErrorCodes.OUTCOME_UNCERTAIN
            is InterruptedSendException -> return FlutterUiBridgeContract.ErrorCodes.INTERRUPTED_SEND_DECISION_REQUIRED
            // 51.71: the app's own refusals (PrintRefusal.kt) now publish their code. Without this branch
            // the six of them arrived as flutter_bridge_error with the host's Arabic sentence in the
            // message, so the screen had no key to word and said "may have printed" about a job the app
            // had refused before opening a connection. The code is the sentence's key on the Dart side;
            // the message stays for the log and is never put on screen.
            is PrintRefused -> return error.code
            is DocumentUnreadable -> return DOCUMENT_UNREADABLE_BEFORE_SEND
            // A Print-Job the printer refused keeps its own code. Before this it fell through to
            // GENERIC, and GENERIC is worded as "the outcome is unconfirmed" - which sent a person to
            // check a printer that had answered and had said why it said no. A failure that names no
            // keyword is not this case and still falls through, on purpose.
            is PrinterRejectedJob -> return PRINTER_REJECTED
        }
        val msg = error.message.orEmpty()
        CODES_IN_MESSAGES.firstOrNull { msg.contains(it) }?.let { return it }
        if (msg == "Printer not found") return PRINTER_NOT_FOUND
        if (msg.startsWith("No source selected")) return NO_SOURCE_SELECTED
        return GENERIC
    }

    /**
     * The structured facts a refusal carries, shaped for MethodChannel's `details` argument.
     *
     * Nested under "params" so a later refusal can add keys beside it without a second shape on the
     * wire. Null, never an empty map: a reply that carries no details must decode as null in Dart, and
     * an empty map is a map the screen would have to know to ignore.
     */
    fun detailsOf(error: Throwable): Map<String, Any?>? {
        val params = (error as? JobSettingsRefused)?.params
        return if (params.isNullOrEmpty()) null else mapOf("params" to params)
    }

    /**
     * Every structured fact a refusal can carry, for MethodChannel's `details` argument, or null when it
     * carries none. Three kinds, one place: a USB refusal names its printer, an Office refusal carries the key
     * its sentence is worded from, a job settings refusal carries the values its key needs.
     *
     * One `when` rather than a chain in respondAsync, because that chain was one line edited by two lanes in
     * one night and a details map assembled by two patches is how half of it goes missing. The three types are
     * disjoint - no refusal is a USB refusal and an Office refusal at once - so the first match wins without
     * swallowing anything, and a pure test can drive all three without an activity.
     */
    fun detailsFor(error: Throwable): Map<String, Any?>? = when (error) {
        is UsbPermissionRefused -> mapOf("printerName" to error.printerName, "code" to error.code)
        is OfficeRefused -> officeDetails(error)
        // The printer's own keyword, as a value the screen words in its language, and the one fact that
        // decides whether this refusal can have printed anything. No sentence here: the host's prose is
        // Arabic whatever language the screen is speaking.
        is PrinterRejectedJob -> mapOf(
            "ippKeyword" to error.keyword,
            "ippStatus" to error.statusCode,
            "rejectedBeforePrint" to error.rejectedBeforePrint
        )
        else -> detailsOf(error)
    }

    /**
     * 50.89: an Office refusal that names a key sends it with the values its sentence needs, so a screen in
     * any language can word the refusal instead of showing the Arabic sentence the plan composed. A blank key
     * means this refusal has nothing to name - the same rule OfficePrintPlan.noteKeyFor applies - and
     * contributes no details at all rather than an empty map.
     */
    private fun officeDetails(error: OfficeRefused): Map<String, Any?>? =
        if (error.noteKey.isBlank()) null
        else mapOf("noteKey" to error.noteKey, "noteParams" to error.noteParams)
}
