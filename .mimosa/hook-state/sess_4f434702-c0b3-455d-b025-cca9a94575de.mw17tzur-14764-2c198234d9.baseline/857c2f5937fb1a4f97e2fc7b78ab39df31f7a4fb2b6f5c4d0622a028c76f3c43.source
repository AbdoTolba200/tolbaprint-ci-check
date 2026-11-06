package com.mtolba.printerhubpro.ai

import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.onlineState
import com.mtolba.printerhubpro.model.parsePaperTelemetryState
import com.mtolba.printerhubpro.model.tonerState
import org.json.JSONObject
import kotlin.math.roundToInt

enum class InsightSeverity {
    CRITICAL, WARNING, INFO, SUCCESS
}

data class SmartInsight(
    val severity: InsightSeverity,
    val titleRes: Int,
    val messageRes: Int,
    val messageArgs: List<Any> = emptyList(),
    val actionHintRes: Int = 0
)

object SmartAdvisor {
    fun fleet(printers: List<PrinterDevice>, jobs: List<PrintJob>): List<SmartInsight> {
        if (printers.isEmpty()) {
            return listOf(
                SmartInsight(
                    severity = InsightSeverity.INFO,
                    titleRes = R.string.smart_advisor_no_printers_title,
                    messageRes = R.string.smart_advisor_no_printers_body,
                    actionHintRes = R.string.smart_advisor_no_printers_hint
                )
            )
        }

        val insights = mutableListOf<SmartInsight>()
        val offline = printers.count { it.onlineState() == PrinterOnlineState.OFFLINE }
        val slow = printers.count {
            val state = it.onlineState()
            state == PrinterOnlineState.BUSY || state == PrinterOnlineState.DEGRADED
        }
        val emptyPaper = printers.count { hasPaperIssue(it) }
        val lowInk = printers.count { hasLowInk(it) || it.tonerState() == ConsumableState.LOW }
        val failed = jobs.count { it.status.equals("FAILED", true) }
        val success = jobs.count { it.status.equals("SUCCESS", true) }
        val failRatio = if (jobs.isEmpty()) 0f else failed.toFloat() / jobs.size.toFloat()

        if (offline > 0) {
            insights += SmartInsight(
                severity = if (offline >= 2) InsightSeverity.CRITICAL else InsightSeverity.WARNING,
                titleRes = R.string.smart_advisor_offline_printers_title,
                messageRes = R.string.smart_advisor_offline_printers_body,
                messageArgs = listOf(offline),
                actionHintRes = R.string.smart_advisor_offline_printers_hint
            )
        }
        if (slow > 0) {
            insights += SmartInsight(
                severity = InsightSeverity.WARNING,
                titleRes = R.string.smart_advisor_slow_response_title,
                messageRes = R.string.smart_advisor_slow_response_body,
                messageArgs = listOf(slow),
                actionHintRes = R.string.smart_advisor_slow_response_hint
            )
        }
        if (emptyPaper > 0) {
            insights += SmartInsight(
                severity = InsightSeverity.CRITICAL,
                titleRes = R.string.smart_advisor_paper_issue_title,
                messageRes = R.string.smart_advisor_paper_issue_body,
                messageArgs = listOf(emptyPaper),
                actionHintRes = R.string.smart_advisor_paper_issue_hint
            )
        }
        if (lowInk > 0) {
            insights += SmartInsight(
                severity = InsightSeverity.WARNING,
                titleRes = R.string.smart_advisor_low_ink_title,
                messageRes = R.string.smart_advisor_low_ink_body,
                messageArgs = listOf(lowInk),
                actionHintRes = R.string.smart_advisor_low_ink_hint
            )
        }
        if (jobs.isNotEmpty()) {
            insights += SmartInsight(
                severity = if (failRatio >= 0.35f) InsightSeverity.CRITICAL else if (failRatio >= 0.15f) InsightSeverity.WARNING else InsightSeverity.SUCCESS,
                titleRes = R.string.smart_advisor_job_quality_title,
                messageRes = R.string.smart_advisor_job_quality_body,
                messageArgs = listOf(success, failed, (failRatio * 100f).roundToInt()),
                actionHintRes = if (failRatio >= 0.15f) R.string.smart_advisor_job_quality_hint_bad else R.string.smart_advisor_job_quality_hint_good
            )
        }
        if (printers.none { it.isDefault }) {
            insights += SmartInsight(
                severity = InsightSeverity.INFO,
                titleRes = R.string.smart_advisor_no_default_title,
                messageRes = R.string.smart_advisor_no_default_body,
                actionHintRes = R.string.smart_advisor_no_default_hint
            )
        }
        if (insights.isEmpty()) {
            insights += SmartInsight(
                severity = InsightSeverity.SUCCESS,
                titleRes = R.string.smart_advisor_perfect_title,
                messageRes = R.string.smart_advisor_perfect_body,
                actionHintRes = R.string.smart_advisor_perfect_hint
            )
        }
        return insights
    }

    fun printer(
        printer: PrinterDevice?,
        selectedProtocol: PrinterProtocol? = null
    ): List<SmartInsight> {
        if (printer == null) {
            return listOf(
                SmartInsight(
                    severity = InsightSeverity.INFO,
                    titleRes = R.string.smart_advisor_select_printer_title,
                    messageRes = R.string.smart_advisor_select_printer_body,
                    actionHintRes = R.string.smart_advisor_select_printer_hint
                )
            )
        }
        val items = mutableListOf<SmartInsight>()
        val recommended = recommendedProtocol(printer)
        when (printer.onlineState()) {
            PrinterOnlineState.OFFLINE -> {
                items += SmartInsight(
                    severity = InsightSeverity.CRITICAL,
                    titleRes = R.string.smart_advisor_printer_offline_title,
                    messageRes = R.string.smart_advisor_printer_offline_body,
                    actionHintRes = R.string.smart_advisor_printer_offline_hint
                )
            }
            PrinterOnlineState.BUSY,
            PrinterOnlineState.DEGRADED -> {
                items += SmartInsight(
                    severity = InsightSeverity.WARNING,
                    titleRes = R.string.smart_advisor_printer_slow_title,
                    messageRes = R.string.smart_advisor_printer_slow_body,
                    messageArgs = listOf(printer.responseTimeMs),
                    actionHintRes = R.string.smart_advisor_printer_slow_hint
                )
            }
            PrinterOnlineState.ONLINE -> {
                items += SmartInsight(
                    severity = InsightSeverity.SUCCESS,
                    titleRes = R.string.smart_advisor_printer_ready_title,
                    messageRes = R.string.smart_advisor_printer_ready_body,
                    actionHintRes = R.string.smart_advisor_printer_ready_hint
                )
            }
            PrinterOnlineState.UNKNOWN,
            PrinterOnlineState.NOT_REPORTED,
            PrinterOnlineState.UNSUPPORTED -> {
                items += SmartInsight(
                    severity = InsightSeverity.INFO,
                    titleRes = R.string.smart_advisor_printer_unknown_title,
                    messageRes = R.string.smart_advisor_printer_unknown_body,
                    actionHintRes = R.string.smart_advisor_printer_unknown_hint
                )
            }
        }

        if (hasPaperIssue(printer)) {
            items += SmartInsight(
                severity = InsightSeverity.CRITICAL,
                titleRes = R.string.smart_advisor_printer_paper_alert_title,
                messageRes = R.string.smart_advisor_printer_paper_alert_body,
                actionHintRes = R.string.smart_advisor_printer_paper_alert_hint
            )
        }
        if (hasLowInk(printer) || printer.tonerState() == ConsumableState.LOW) {
            items += SmartInsight(
                severity = InsightSeverity.WARNING,
                titleRes = R.string.smart_advisor_printer_ink_alert_title,
                messageRes = R.string.smart_advisor_printer_ink_alert_body,
                actionHintRes = R.string.smart_advisor_printer_ink_alert_hint
            )
        }
        if (selectedProtocol != null && selectedProtocol != recommended) {
            items += SmartInsight(
                severity = InsightSeverity.INFO,
                titleRes = R.string.smart_advisor_protocol_suggestion_title,
                messageRes = R.string.smart_advisor_protocol_suggestion_body,
                messageArgs = listOf(selectedProtocol.name, recommended.name), // Note: Need mapping or just name for now
                actionHintRes = R.string.smart_advisor_protocol_suggestion_hint
            )
        }
        if (items.none { it.severity == InsightSeverity.CRITICAL }) {
            items += SmartInsight(
                severity = InsightSeverity.SUCCESS,
                titleRes = R.string.smart_advisor_low_risk_title,
                messageRes = R.string.smart_advisor_low_risk_body,
                actionHintRes = R.string.smart_advisor_low_risk_hint
            )
        }
        return items
    }

    fun readinessScore(printer: PrinterDevice?): Int {
        if (printer == null) return -1
        val onlineState = printer.onlineState()
        if (onlineState == PrinterOnlineState.UNKNOWN ||
            onlineState == PrinterOnlineState.NOT_REPORTED ||
            onlineState == PrinterOnlineState.UNSUPPORTED) {
            return -1
        }
        var score = 100
        if (onlineState == PrinterOnlineState.OFFLINE) score -= 70
        if (onlineState == PrinterOnlineState.BUSY || onlineState == PrinterOnlineState.DEGRADED) score -= 25
        if (printer.responseTimeMs > 1200) score -= 15
        if (hasPaperIssue(printer)) score -= 40
        if (printer.tonerState() == ConsumableState.LOW) score -= 20
        if (printer.tonerState() == ConsumableState.EMPTY) score -= 45
        if (hasLowInk(printer)) score -= 15
        return score.coerceIn(0, 100)
    }

    fun recommendedProtocol(printer: PrinterDevice): PrinterProtocol {
        return when {
            printer.ippSupported && printer.responseTimeMs in 1..900 -> PrinterProtocol.IPP
            printer.rawSupported -> PrinterProtocol.RAW
            printer.ippSupported -> PrinterProtocol.IPP
            printer.lpdSupported -> PrinterProtocol.LPD
            else -> PrinterProtocol.AUTO
        }
    }

    private fun hasPaperIssue(printer: PrinterDevice): Boolean {
        return when (parsePaperTelemetryState(printer.paperStatus)) {
            PaperTelemetryState.EMPTY,
            PaperTelemetryState.JAMMED -> true
            else -> false
        }
    }

    private fun hasLowInk(printer: PrinterDevice): Boolean {
        val obj = runCatching { JSONObject(printer.inkLevelsJson) }.getOrNull() ?: return false
        val levels = listOf(
            obj.optInt("K", obj.optInt("k", -1)),
            obj.optInt("C", obj.optInt("c", -1)),
            obj.optInt("M", obj.optInt("m", -1)),
            obj.optInt("Y", obj.optInt("y", -1))
        ).filter { it >= 0 }
        if (levels.isEmpty()) return false
        return levels.any { it in 0..18 }
    }
}
