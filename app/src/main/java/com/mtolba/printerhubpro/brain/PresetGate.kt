package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.PresetValidationResult
import com.mtolba.printerhubpro.printing.PresetValidator

/**
 * The validation gate for settings suggestions, from any source.
 *
 * 1. PresetValidator checks the five fields against the printer's reported capabilities. INVALID
 *    rejects the suggestion; ADJUSTED keeps the validator's corrected values.
 * 2. [enforce] is the print flow's own enforceCanonicalPayload for this printer and path. A field it
 *    would change is not honored on this path, so the suggestion falls back to the current value for
 *    that field. Only values that will really be sent are ever suggested.
 *
 * The gate only returns a proposal. Nothing here can submit a print.
 */
class PresetGate(private val enforce: (PrintPayload) -> PrintPayload) : SuggestionGate {
    private companion object {
        const val MIN_COPIES = 1
        const val MAX_COPIES = 99

        /** The print flow rewrote the field, so it is not sent: the printer cannot do it that way. */
        const val REFUSAL_NOT_SUPPORTED = "NOT_SUPPORTED"

        /** The suggestion itself was not acceptable to the validator, so nothing in it was sent. */
        const val REFUSAL_GATE_REJECTED = "GATE_REJECTED"
    }

    override fun validate(request: BrainRequest, result: BrainResult): BrainResult? {
        if (request !is BrainRequest.SuggestSettings || result !is BrainResult.Settings) {
            return StructuralGate.validate(request, result)
        }
        val s = result.suggestion
        val p = request.printer
        val checked = PresetValidator.validate(
            protocol = PrinterProtocol.AUTO.name,
            paperSource = s.paperSource.name,
            paperSize = s.paperSize.name,
            quality = s.quality.name,
            colorMode = s.colorMode.name,
            duplexMode = s.duplexMode.name,
            margins = "",
            supportedPaperSources = p.supportedPaperSources,
            supportedPaperSizes = p.supportedPaperSizes,
            supportedColorModes = p.supportedColorModes,
            supportedDuplexModes = p.supportedDuplexModes
        )
        if (checked.result == PresetValidationResult.INVALID) {
            // A suggestion the validator will not take is still an answer: nothing in it is sent and the
            // settings it named stay as they were. Answering null made the whole reading disappear, and the
            // screen then told the person it could not match their words to a setting at all.
            return BrainResult.Settings(
                request.current,
                BrainMeta(0f, result.meta.source, ReasonKey.PRINTER_LIMITS),
                refused = refusedFields(s, request.current),
                refusalCode = REFUSAL_GATE_REJECTED
            )
        }
        val r = checked.resolved
        val copies = if (s.copies in MIN_COPIES..MAX_COPIES) s.copies else request.current.copies
        val validated = SettingsChoice(r.paperSize, r.colorMode, r.duplexMode, r.quality, r.paperSource, copies)

        val enforced = enforce(
            PrintPayload(
                protocol = PrinterProtocol.AUTO,
                paperSource = validated.paperSource,
                copies = validated.copies,
                orientation = PageOrientation.PORTRAIT,
                // The preset says portrait, so portrait is what it sends.
                orientationWire = PageOrientation.PORTRAIT.name,
                paperSize = validated.paperSize,
                quality = validated.quality,
                colorMode = validated.colorMode,
                duplexMode = validated.duplexMode,
                margins = ""
            )
        )
        val cur = request.current
        val honored = SettingsChoice(
            paperSize = if (enforced.paperSize == validated.paperSize) validated.paperSize else cur.paperSize,
            colorMode = if (enforced.colorMode == validated.colorMode) validated.colorMode else cur.colorMode,
            duplexMode = if (enforced.duplexMode == validated.duplexMode) validated.duplexMode else cur.duplexMode,
            quality = if (enforced.quality == validated.quality) validated.quality else cur.quality,
            paperSource = if (enforced.paperSource == validated.paperSource) validated.paperSource else cur.paperSource,
            copies = if (enforced.copies == validated.copies) validated.copies else cur.copies
        )
        if (honored == s) return result
        // Something was corrected: say so, and trust it less. What was corrected is named, so the screen can
        // say which setting stayed as it was instead of answering nothing at all.
        return BrainResult.Settings(
            honored,
            BrainMeta(result.meta.confidence * 0.8f, result.meta.source, ReasonKey.PRINTER_LIMITS),
            refused = refusedFields(s, honored),
            refusalCode = REFUSAL_NOT_SUPPORTED
        )
    }

    /**
     * What the reading asked for and did not get, per setting. Copies are the user's typed request's, never
     * the model's, so a copies difference is not a refusal and is not listed here.
     */
    private fun refusedFields(asked: SettingsChoice, kept: SettingsChoice): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (asked.paperSize != kept.paperSize) out["paperSize"] = asked.paperSize.name
        if (asked.colorMode != kept.colorMode) out["colorMode"] = asked.colorMode.name
        if (asked.duplexMode != kept.duplexMode) out["duplexMode"] = asked.duplexMode.name
        if (asked.quality != kept.quality) out["quality"] = asked.quality.name
        if (asked.paperSource != kept.paperSource) out["paperSource"] = asked.paperSource.name
        return out
    }
}
