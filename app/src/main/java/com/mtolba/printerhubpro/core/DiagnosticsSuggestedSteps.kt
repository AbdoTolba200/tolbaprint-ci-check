package com.mtolba.printerhubpro.core

/**
 * The remediation steps the printer card suggests, each with the condition it is about.
 *
 * The sentence and the key travel together so the two lists cannot fall out of step: [step] is the
 * English the host has always sent, and [key] names the CONDITION rather than the sentence, so the
 * wording can change without the key changing and the same key can serve the queue and the card later.
 * Dart words the key in the language on screen and falls back to [step] when it has no wording for it -
 * the fallback matters, because a keyed scheme whose missing wording renders an empty row is worse than
 * English text.
 *
 * Extracted from the diagnostics snapshot so the branches can be driven by a JVM test: the activity
 * holds a call and nothing else.
 */
data class SuggestedStep(val key: String, val sentence: String)

object DiagnosticsSuggestedSteps {

    /** The printer answered on no port, so nothing is known about how to reach it. */
    const val NO_RESOLVED_ENDPOINT_PORT = "noResolvedEndpointPort"

    /** The capabilities are unknown or were never reported: conservative defaults, or ask again. */
    const val CAPABILITIES_UNCONFIRMED = "capabilitiesUnconfirmed"

    /** Ink or paper is low: refill before a large job rather than during it. */
    const val CONSUMABLES_LOW = "consumablesLow"

    /** Nothing in the current telemetry asks for anything. Said out loud rather than shown as no row. */
    const val NO_REMEDIATION_NEEDED = "noRemediationNeeded"

    /**
     * One step per condition that holds, in the order a person would act on them, and the
     * no-remediation step only when nothing else holds - so the list is never empty and never
     * contradicts itself.
     */
    fun forPrinter(
        endpointPort: Int,
        capabilityTruth: String,
        tonerStatus: String,
        paperStatus: String
    ): List<SuggestedStep> {
        val steps = mutableListOf<SuggestedStep>()
        if (endpointPort <= 0) {
            steps += SuggestedStep(
                NO_RESOLVED_ENDPOINT_PORT,
                "No resolved endpoint port. Run discovery to refresh protocol evidence."
            )
        }
        if (capabilityTruth.equals("UNKNOWN", true) || capabilityTruth.equals("NOT_REPORTED", true)) {
            steps += SuggestedStep(
                CAPABILITIES_UNCONFIRMED,
                "Capabilities are not confirmed yet. Use conservative defaults or refresh printer attributes."
            )
        }
        if (tonerStatus.contains("low", true) || paperStatus.contains("low", true)) {
            steps += SuggestedStep(
                CONSUMABLES_LOW,
                "Consumables are low. Refill paper/toner before submitting large jobs."
            )
        }
        if (steps.isEmpty()) {
            steps += SuggestedStep(
                NO_REMEDIATION_NEEDED,
                "No immediate remediation required from current telemetry."
            )
        }
        return steps
    }
}
