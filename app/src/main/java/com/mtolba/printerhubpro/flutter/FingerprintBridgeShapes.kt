package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.DeviceAction
import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.DeviceListing
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.core.FingerprintVerdict
import com.mtolba.printerhubpro.network.ProbeBudget
import java.util.TimeZone

/**
 * Spec §51 bridge shapes for the Flutter surface (rows 51.15, 51.22, 51.23, 51.24, 51.29).
 *
 * The UI for these rows is B6's work and the host bridge lives in FlutterFrontendActivity,
 * which this builder does not touch. What is here is the contract between them: one method
 * name per action, and one payload builder per method, so the host handler is a call and the
 * Flutter side reads a shape that is pinned by a test instead of guessed from Kotlin.
 *
 * Two rules are enforced by construction, not by the UI:
 *
 *  * Every row carries the band the core decided - including a stored user correction, which
 *    outranks the machine band (§51.24) - so a card cannot show a score without its meaning.
 *  * Every row carries exactly one action (§51.23): print for a confirmed printer, verify for
 *    a candidate, ignore for an unknown or a non-printer. There is no state with two buttons.
 *
 * Everything takes primitives, not the Room entity, so these builders are unit-testable on the
 * JVM and the host decides which stored fields to pass.
 */
object FingerprintBridgeShapes {

    // §51.15: the candidate list with its evidence and an active-verify action.
    const val METHOD_GET_DEVICE_CLASSIFICATIONS = "getDeviceClassifications"

    // §51.22: "why is this shown like this" - the evidence list behind one device.
    const val METHOD_GET_CLASSIFICATION_EXPLANATION = "getClassificationExplanation"

    // §51.23/§51.24: the one action per state, and the user's correction of the band.
    const val METHOD_SET_DEVICE_CORRECTION = "setDeviceCorrection"

    // §51.23/§51.29: the ignore action for an unknown or non-printer device.
    const val METHOD_SET_DEVICE_IGNORED = "setDeviceIgnored"

    // §51.15/§51.20: the active verification behind the "verify" action.
    const val METHOD_VERIFY_DEVICE = "verifyDevice"

    /** True when this object answers [method]; the host uses it to route before it parses. */
    fun handles(method: String): Boolean = method == METHOD_GET_DEVICE_CLASSIFICATIONS ||
        method == METHOD_GET_CLASSIFICATION_EXPLANATION ||
        method == METHOD_SET_DEVICE_CORRECTION ||
        method == METHOD_SET_DEVICE_IGNORED ||
        method == METHOD_VERIFY_DEVICE

    /**
     * §51.15: the whole list, as a map with the key `devices`.
     *
     * A map and not a bare list: a page cursor, a total, or a scan timestamp can be added
     * later without changing the shape the Flutter side already parses. Each entry is one
     * [classificationRow].
     */
    fun classificationsPayload(
        rows: List<Map<String, Any?>>,
        specRow: String = "51.15"
    ): Map<String, Any?> = mapOf(
        "devices" to rows,
        "count" to rows.size,
        "specRow" to specRow,
        // §51.24: the labels a correction may use, sent with the rows rather than only after a
        // correction was attempted. The picker had its own copy of this list, so a label the host
        // stopped accepting was still offered and the correction came back refused.
        "validLabels" to correctionLabels(),
        // 51.63: the same four choices as keys, so the screen words them in its own language instead of showing
        // the host's Arabic labels on an English screen. validLabels stays for a client that still reads it.
        "validKeys" to com.mtolba.printerhubpro.core.DeviceOverrides.validKeys()
    )

    /**
     * §51.15/§51.20: the echo of one bounded verification attempt.
     *
     * The bound is [ProbeBudget]'s, not the caller's: the timeout is clamped to the probe
     * budget, there is one attempt per stage and no retry, and a protocol an open port only
     * implies is labelled "(port only)" (§3.3).
     *
     * [band] is the band the core decided for this row after the answer was stored - the same
     * [DiscoveryFingerprint.bandForRow] the classification list reads, so a stored correction
     * still outranks the machine verdict. This builder does not derive a band from [confidence]:
     * a number cannot say why the engine withheld confirmation (one signal family, an unverified
     * certificate, a contradiction), and the Kotlin copy of that rule shipped the guess while the
     * engine's own verdict was in hand. A verification that answered nothing carries no band, so
     * the row keeps whatever the evidence already supported - it never becomes a printer because
     * something was listening.
     */
    fun verifyPayload(
        printerId: String,
        ip: String,
        port: Int,
        requestedTimeoutMs: Int,
        startedAtMs: Long,
        finishedAtMs: Long,
        answered: Boolean,
        protocol: String = "",
        proven: Boolean = false,
        confidence: Int = 0,
        evidence: List<String> = emptyList(),
        reason: String = "",
        band: DeviceBand? = null
    ): Map<String, Any?> {
        val timeoutMs = ProbeBudget.clampTimeout(requestedTimeoutMs)
        val action = when (band) {
            DeviceBand.CONFIRMED_PRINTER -> DeviceAction.PRINT
            DeviceBand.PRINTER_CANDIDATE -> DeviceAction.VERIFY
            else -> DeviceAction.IGNORE
        }
        return mapOf(
            "printerId" to printerId,
            "ip" to ip,
            "port" to port,
            "timeoutMs" to timeoutMs,
            "attempts" to ProbeBudget.ATTEMPTS_PER_STAGE,
            "startedAtMs" to startedAtMs,
            "finishedAtMs" to finishedAtMs,
            "durationMs" to (finishedAtMs - startedAtMs).coerceAtLeast(0L),
            "answered" to answered,
            "protocol" to protocol,
            "proven" to proven,
            "capabilityLabel" to if (protocol.isBlank()) "" else ProbeBudget.capabilityLabel(protocol, proven),
            "confidence" to confidence,
            "band" to band?.name,
            "bandLabel" to (band?.arabicLabel ?: ""),
            "action" to action.name,
            "evidence" to evidence,
            "reason" to reason
        )
    }

    /** §51.24: the three labels a correction may use, in the order the UI lists them. */
    fun correctionLabels(): List<String> = com.mtolba.printerhubpro.core.DeviceOverrides.validLabels()

    /**
     * One row for the devices list.
     *
     * [kindOverride] and [kindOverrideAtMs] are the stored correction (§51.24); a valid one
     * wins the band, which is what [DiscoveryFingerprint.bandForRow] already decides.
     * [verdict] is the current scan's verdict, or null when this device has none - a row
     * without a verdict shows the stored band and offers verification, never a print action
     * it cannot justify.
     */
    fun classificationRow(
        printerId: String,
        name: String,
        ip: String,
        diagnosticsJson: String = "",
        kindOverride: String = "",
        kindOverrideAtMs: Long = 0L,
        verdict: FingerprintVerdict? = null,
        ignored: Boolean = false
    ): Map<String, Any?> {
        // 51.24: the user said this is not a printer. It is reported as that, with only the ignore action,
        // and it is never offered for printing.
        if (com.mtolba.printerhubpro.core.DeviceOverrides.isNotAPrinter(kindOverride, kindOverrideAtMs)) {
            return mapOf(
                "printerId" to printerId,
                "name" to name,
                "ip" to ip,
                "band" to com.mtolba.printerhubpro.core.DeviceOverrides.NOT_A_PRINTER_BAND,
                "bandLabel" to com.mtolba.printerhubpro.core.DeviceOverrides.NOT_A_PRINTER_LABEL,
                "confidence" to 0,
                "action" to DeviceAction.IGNORE.name,
                "listing" to DeviceListing.LISTED_UNKNOWN.name,
                "evidenceCount" to (verdict?.evidence?.size ?: 0),
                "contradictionCount" to (verdict?.contradictions?.size ?: 0),
                "looksLikeNonPrinter" to true,
                "canPrint" to false,
                "hasExplanation" to (verdict?.evidence?.isNotEmpty() ?: false),
                "corrected" to true,
                "correctedLabel" to com.mtolba.printerhubpro.core.DeviceOverrides.NOT_A_PRINTER_LABEL,
                "correctedAtMs" to kindOverrideAtMs,
                "ignored" to ignored
            )
        }
        val storedBand = DiscoveryFingerprint.bandForRow(kindOverride, kindOverrideAtMs, diagnosticsJson)
        val band = storedBand ?: verdict?.band
        val looksLikeNonPrinter = verdict?.looksLikeNonPrinter ?: false
        val action = actionFor(band, looksLikeNonPrinter, ignored)
        val listing = when {
            band == null -> DeviceListing.HIDDEN
            looksLikeNonPrinter -> DeviceListing.LISTED_UNKNOWN
            band == DeviceBand.CONFIRMED_PRINTER -> DeviceListing.LISTED_CONFIRMED
            band == DeviceBand.PRINTER_CANDIDATE -> DeviceListing.LISTED_CANDIDATE
            else -> DeviceListing.LISTED_UNKNOWN
        }
        return mapOf(
            "printerId" to printerId,
            "name" to name,
            "ip" to ip,
            // Null, not a guessed band: a device with no verdict and no correction has no
            // classification to show, and the UI must be able to tell that apart from unknown.
            "band" to band?.name,
            "bandLabel" to (band?.arabicLabel ?: ""),
            "confidence" to (verdict?.confidence ?: 0),
            "action" to action.name,
            "listing" to listing.name,
            "evidenceCount" to (verdict?.evidence?.size ?: 0),
            "contradictionCount" to (verdict?.contradictions?.size ?: 0),
            "looksLikeNonPrinter" to looksLikeNonPrinter,
            // §51.3: only a confirmed printer is offered for printing. A candidate gets the
            // verify action, so a band that is still being established never opens a print path.
            "canPrint" to (band == DeviceBand.CONFIRMED_PRINTER && (verdict?.mayBeOfferedForPrinting ?: false)),
            "hasExplanation" to (verdict?.evidence?.isNotEmpty() ?: false),
            "corrected" to (storedBand != null),
            "correctedLabel" to (storedBand?.arabicLabel ?: ""),
            "correctedAtMs" to kindOverrideAtMs,
            "ignored" to ignored
        )
    }

    /**
     * §51.22: the evidence behind one device's classification, strongest first. Every row
     * keeps the source it was read from and the time it was read, so the user can check the
     * claim instead of trusting the number.
     */
    fun explanationPayload(
        printerId: String,
        verdict: FingerprintVerdict,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Map<String, Any?> {
        val explanation = DiscoveryFingerprint.explainClassification(verdict, timeZone)
        return mapOf(
            "printerId" to printerId,
            "headline" to explanation.headline,
            "band" to verdict.band.name,
            "bandLabel" to verdict.band.arabicLabel,
            "confidence" to verdict.confidence,
            "evidence" to explanation.evidence.map { row ->
                mapOf(
                    "claim" to row.claim,
                    "source" to row.source,
                    "weight" to row.weight,
                    "readAtMs" to row.readAtMs,
                    "readAtText" to row.readAtText
                )
            },
            "contradictions" to explanation.contradictions
        )
    }

    /**
     * §51.24: the echo of a correction the user made, with the labels the UI may offer.
     * The band the label names is resolved here, so a stale or misspelled label is refused
     * at the bridge instead of being stored and read back as a classification later.
     */
    fun correctionPayload(printerId: String, kindLabel: String, correctedAtMs: Long): Map<String, Any?> {
        val band = DiscoveryFingerprint.correctionBand(kindLabel)
        return mapOf(
            "printerId" to printerId,
            "accepted" to (band != null && correctedAtMs > 0L),
            "kindLabel" to (band?.arabicLabel ?: ""),
            "band" to band?.name,
            "correctedAtMs" to correctedAtMs,
            "validLabels" to correctionLabels(),
            // 51.63: the same four choices as keys, so the screen words them in its own language instead of showing
            // the host's Arabic labels on an English screen. validLabels stays for a client that still reads it.
            "validKeys" to com.mtolba.printerhubpro.core.DeviceOverrides.validKeys()
        )
    }

    /** §51.23/§51.29: the ignore action, echoed so the row can update without a refetch. */
    fun ignoredPayload(printerId: String, ignored: Boolean): Map<String, Any?> = mapOf(
        "printerId" to printerId,
        "ignored" to ignored,
        "action" to DeviceAction.IGNORE.name
    )

    /**
     * §51.23: the one action a row carries for its state.
     *
     * Pure, so a JVM test can hold it against [com.mtolba.printerhubpro.core.FingerprintVerdict.primaryAction].
     * The rule is written twice - once there for the verdict, once here for the payload - and this is the copy
     * that ships, so the two are pinned to each other instead of to a third table. The decision is separated
     * out because classificationRow itself cannot be reached from a JVM test: it reads the row's stored band
     * through DiscoveryFingerprint.bandForRow, which needs the engine. Same inputs, same outputs, one `when`.
     */
    fun actionFor(band: DeviceBand?, looksLikeNonPrinter: Boolean, ignored: Boolean): DeviceAction = when {
        ignored -> DeviceAction.IGNORE
        looksLikeNonPrinter -> DeviceAction.IGNORE
        band == DeviceBand.CONFIRMED_PRINTER -> DeviceAction.PRINT
        band == DeviceBand.PRINTER_CANDIDATE -> DeviceAction.VERIFY
        else -> DeviceAction.IGNORE
    }
}
