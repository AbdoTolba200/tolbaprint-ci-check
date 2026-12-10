package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.JobSettingsRefused
import com.mtolba.printerhubpro.printing.OfficeRefused
import com.mtolba.printerhubpro.printing.PrintDecisionChangedException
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

    /**
     * 38.21: the four Office refusals, one code each, so a screen can name a next step instead of only
     * showing a sentence. A refused file was never sent, so every one of these means nothing printed.
     */
    const val OFFICE_NO_EXTRACTOR = "NO_EXTRACTOR_FOR"
    const val OFFICE_POLICY_REFUSES_TEXT = "POLICY_REFUSES_TEXT_ONLY"
    const val OFFICE_TEXT_NOT_APPROVED = "TEXT_ROUTE_NOT_APPROVED"
    const val OFFICE_NO_TEXT_IN_FILE = "NO_TEXT_IN"

    /** Codes a lower layer may put at the start or inside of a message. */
    val CODES_IN_MESSAGES = listOf(
        "PLAINTEXT_DOCUMENT_BLOCKED",
        "NETWORK_NOT_CONFIRMED",
        "PRINTER_SENDS_FROZEN",
        "PRINT_DECISION_CHANGED",
        "CAPABILITIES_UNKNOWN"
    )

    fun codeOf(error: Throwable): String {
        when (error) {
            is UsbPermissionRefused -> return error.code
            is OfficeRefused -> return error.code
            is PrintDecisionChangedException -> return PRINT_DECISION_CHANGED
            is JobSettingsRefused -> return JOB_SETTINGS_REFUSED
            is UnidentifiedPrinterRefused -> return PRINTER_UNIDENTIFIED
            is PrintOutcomeUncertainException -> return FlutterUiBridgeContract.ErrorCodes.OUTCOME_UNCERTAIN
            is InterruptedSendException -> return FlutterUiBridgeContract.ErrorCodes.INTERRUPTED_SEND_DECISION_REQUIRED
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
