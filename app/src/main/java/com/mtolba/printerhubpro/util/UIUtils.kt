package com.mtolba.printerhubpro.util

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.TrayTelemetryState
import com.mtolba.printerhubpro.model.parsePaperTelemetryState
import com.mtolba.printerhubpro.model.parsePaperSources
import com.mtolba.printerhubpro.model.parseTrayTelemetryState
import com.mtolba.printerhubpro.model.safeProtocol

object UIUtils {

    @Composable
    fun getProtocolLabel(protocol: PrinterProtocol): String {
        return when (protocol) {
            PrinterProtocol.AUTO -> stringResource(R.string.print_option_auto)
            PrinterProtocol.RAW -> stringResource(R.string.print_option_raw)
            PrinterProtocol.IPP -> stringResource(R.string.print_option_ipp)
            PrinterProtocol.LPD -> stringResource(R.string.print_option_lpd)
        }
    }

    @Composable
    fun getPaperSourceLabel(source: PaperSource): String {
        return when (source) {
            PaperSource.AUTO -> stringResource(R.string.print_option_auto)
            PaperSource.TRAY1 -> stringResource(R.string.print_source_tray1)
            PaperSource.TRAY2 -> stringResource(R.string.print_source_tray2)
            PaperSource.MP -> stringResource(R.string.print_source_mp)
            PaperSource.MANUAL -> stringResource(R.string.print_source_manual)
        }
    }

    @Composable
    fun getOrientationLabel(orientation: PageOrientation): String {
        return when (orientation) {
            PageOrientation.PORTRAIT -> stringResource(R.string.print_orientation_portrait)
            PageOrientation.LANDSCAPE -> stringResource(R.string.print_orientation_landscape)
        }
    }

    @Composable
    fun getPaperSizeLabel(size: PaperSize): String {
        return when (size) {
            PaperSize.A4 -> "A4"
            PaperSize.A3 -> "A3"
            PaperSize.A5 -> "A5"
            PaperSize.A6 -> "A6"
            PaperSize.B5 -> "B5"
            PaperSize.JIS_B5 -> "JIS B5"
            PaperSize.LETTER -> stringResource(R.string.print_size_letter)
            PaperSize.LEGAL -> stringResource(R.string.print_size_legal)
            PaperSize.LEDGER -> size.label
            PaperSize.TABLOID -> size.label
            PaperSize.UNKNOWN -> size.label
        }
    }

    @Composable
    fun getQualityLabel(quality: PrintQuality): String {
        return when (quality) {
            PrintQuality.DRAFT -> stringResource(R.string.print_quality_draft)
            PrintQuality.NORMAL -> stringResource(R.string.print_quality_normal)
            PrintQuality.HIGH -> stringResource(R.string.print_quality_high)
            PrintQuality.UNKNOWN -> quality.label
        }
    }

    @Composable
    fun getColorModeLabel(mode: ColorMode): String {
        return when (mode) {
            ColorMode.AUTO -> stringResource(R.string.print_option_auto)
            ColorMode.MONO -> stringResource(R.string.print_color_mono)
            ColorMode.COLOR -> stringResource(R.string.print_color_color)
        }
    }

    @Composable
    fun getDuplexModeLabel(mode: DuplexMode): String {
        return when (mode) {
            DuplexMode.AUTO -> stringResource(R.string.print_option_auto)
            DuplexMode.SIMPLEX -> stringResource(R.string.print_duplex_simplex)
            DuplexMode.DUPLEX_LONG -> stringResource(R.string.print_duplex_long)
            DuplexMode.DUPLEX_SHORT -> stringResource(R.string.print_duplex_short)
        }
    }

    @Composable
    fun getPresetLabel(name: String): String {
        return when (name) {
            "مسودة مكتبية" -> stringResource(R.string.print_preset_pdf)
            "صورة" -> stringResource(R.string.print_preset_image)
            "أبيض وأسود" -> stringResource(R.string.print_preset_text)
            "طباعة على الوجهين" -> stringResource(R.string.print_preset_duplex)
            "مخصص" -> stringResource(R.string.common_custom)
            "Office Draft" -> stringResource(R.string.print_preset_pdf)
            "Photo" -> stringResource(R.string.print_preset_image)
            "Black & White" -> stringResource(R.string.print_preset_text)
            "Duplex Standard" -> stringResource(R.string.print_preset_duplex)
            "Custom" -> stringResource(R.string.common_custom)
            else -> name
        }
    }

    fun recommendedProtocolFor(printer: PrinterDevice): PrinterProtocol {
        return when {
            printer.ippSupported && printer.responseTimeMs in 1..900 -> PrinterProtocol.IPP
            printer.rawSupported -> PrinterProtocol.RAW
            printer.ippSupported -> PrinterProtocol.IPP
            printer.lpdSupported -> PrinterProtocol.LPD
            else -> safeProtocol(printer.defaultProtocol)
        }
    }

    data class TrayGuardResult(
        val messageRes: Int,
        val suggestedSource: PaperSource?,
        val arg: String? = null
    )

    fun evaluateTrayGuard(
        printer: PrinterDevice,
        selectedSource: PaperSource
    ): TrayGuardResult? {
        val paperState = parsePaperTelemetryState(printer.paperStatus)
        if (paperState != PaperTelemetryState.EMPTY && paperState != PaperTelemetryState.LOW) return null

        val supported = parsePaperSources(printer.supportedPaperSources)
        val fallback = supported.firstOrNull {
            it != PaperSource.AUTO && it != selectedSource && !isSourceReportedEmpty(printer.trayStatusJson, it)
        }

        return when {
            selectedSource == PaperSource.AUTO -> TrayGuardResult(
                messageRes = R.string.tray_guard_auto_issue,
                suggestedSource = fallback
            )
            isSourceReportedEmpty(printer.trayStatusJson, selectedSource) -> TrayGuardResult(
                messageRes = R.string.tray_guard_source_empty,
                suggestedSource = fallback,
                arg = selectedSource.name // We'll need a way to localize this in the UI
            )
            else -> TrayGuardResult(
                messageRes = R.string.tray_guard_general_issue,
                suggestedSource = fallback
            )
        }
    }

    private fun isSourceReportedEmpty(trayStatusJson: String, source: PaperSource): Boolean {
        if (source == PaperSource.AUTO) return false
        val arr = runCatching { org.json.JSONArray(trayStatusJson) }.getOrNull() ?: return false
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val sourceRaw = obj.optString("source", obj.optString("name", ""))
            if (!sourceRaw.equals(source.name, ignoreCase = true)) continue
            val state = parseTrayTelemetryState(obj.optString("state", obj.optString("status", "")))
            if (state == TrayTelemetryState.EMPTY) return true
            val levelPercent = obj.optInt("levelPercent", -1)
            if (levelPercent in 0..1) return true
        }
        return false
    }
}
