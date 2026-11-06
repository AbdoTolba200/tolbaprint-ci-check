package com.mtolba.printerhubpro.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.ai.SmartAdvisor
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.onlineState
import com.mtolba.printerhubpro.ui.components.InkBars
import com.mtolba.printerhubpro.ui.components.InfoLine
import com.mtolba.printerhubpro.ui.components.IssueBanner
import com.mtolba.printerhubpro.ui.components.MetricCard
import com.mtolba.printerhubpro.ui.components.PrinterCard
import com.mtolba.printerhubpro.ui.components.SectionCard
import com.mtolba.printerhubpro.ui.components.SignalBar
import com.mtolba.printerhubpro.ui.components.StateBox
import com.mtolba.printerhubpro.ui.components.SweetAlertDialog
import com.mtolba.printerhubpro.ui.components.SweetAlertType
import com.mtolba.printerhubpro.ui.components.TrayStatusBars
import com.mtolba.printerhubpro.ui.components.formatDate
import com.mtolba.printerhubpro.ui.components.healthProgress
import com.mtolba.printerhubpro.ui.components.paperProgress
import com.mtolba.printerhubpro.ui.components.primaryIssue
import com.mtolba.printerhubpro.ui.components.statusLabel
import com.mtolba.printerhubpro.ui.components.tonerProgress
import java.util.Locale
import java.util.TimeZone

@Composable
fun TestLabScreen(
    printers: List<PrinterDevice>,
    jobs: List<PrintJob>,
    settings: AppSettings,
    selectedPrinter: PrinterDevice?,
    expertMode: Boolean,
    onSelectPrinter: (PrinterDevice) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onRefreshPrinter: (PrinterDevice) -> Unit,
    onRefreshAll: () -> Unit,
    onPrintTestPage: (PrinterDevice) -> Unit,
    onPrintReport: (PrinterDevice, String) -> Unit,
    onOpenWeb: (PrinterDevice) -> Unit
) {
    val context = LocalContext.current
    val search = remember { mutableStateOf("") }
    val showRefreshDialog = remember { mutableStateOf(false) }
    val showPrintDialog = remember { mutableStateOf(false) }
    val appFingerprint = remember { buildAppFingerprint(context) }
    val labInsights = remember(
        selectedPrinter?.id,
        selectedPrinter?.status,
        selectedPrinter?.paperStatus,
        selectedPrinter?.tonerStatus,
        selectedPrinter?.responseTimeMs
    ) { SmartAdvisor.printer(selectedPrinter) }
    val readiness = remember(
        selectedPrinter?.id,
        selectedPrinter?.status,
        selectedPrinter?.paperStatus,
        selectedPrinter?.tonerStatus,
        selectedPrinter?.responseTimeMs
    ) { SmartAdvisor.readinessScore(selectedPrinter) }

    val onlineCount = printers.count { it.onlineState() == PrinterOnlineState.ONLINE }
    val successRatio = if (jobs.isEmpty()) 0 else (jobs.count { it.status.equals("SUCCESS", true) } * 100 / jobs.size)
    val filtered = printers.filter { printer ->
        val q = search.value.trim()
        q.isBlank() || listOf(
            printer.name,
            printer.customName,
            printer.ip,
            printer.brandHint,
            printer.modelHint,
            printer.status,
            printer.discoveryChannels,
            printer.connectionType
        ).any { it.contains(q, true) }
    }

    val reportText = selectedPrinter?.let { printer ->
        buildDiagnosticReport(
            printer = printer,
            jobs = jobs,
            settings = settings,
            appFingerprint = appFingerprint,
            context = context
        )
    }.orEmpty()

    val toastReportCopied = stringResource(R.string.toast_diagnostic_report_copied)
    val suggestionLabel = stringResource(R.string.common_recommendation, "")

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.verticalScroll(rememberScrollState())
    ) {
        SectionCard(
            title = stringResource(R.string.lab_title),
            subtitle = stringResource(R.string.lab_subtitle)
        ) {
            Text(
                stringResource(R.string.lab_app_fingerprint, appFingerprint.signature),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(R.string.app_developer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard(modifier = Modifier.fillMaxWidth(), title = stringResource(R.string.home_metric_total_printers), value = printers.size.toString(), icon = Icons.Rounded.Print)
            MetricCard(modifier = Modifier.fillMaxWidth(), title = stringResource(R.string.lab_metric_online), value = onlineCount.toString(), icon = Icons.Rounded.Wifi)
            MetricCard(modifier = Modifier.fillMaxWidth(), title = stringResource(R.string.home_metric_success_rate), value = "$successRatio%", icon = Icons.AutoMirrored.Rounded.ViewList)
        }

        SectionCard(stringResource(R.string.lab_choose_printer_title)) {
            OutlinedTextField(
                value = search.value,
                onValueChange = { search.value = it },
                label = { Text(stringResource(R.string.lab_search_hint)) },
                modifier = Modifier.fillMaxWidth()
            )
            if (filtered.isEmpty()) {
                StateBox(stringResource(R.string.discover_no_results_title), stringResource(R.string.lab_no_results_body))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filtered.take(8).forEach { printer ->
                        PrinterCard(
                            printer = printer,
                            selected = selectedPrinter?.id == printer.id,
                            isFavorite = printer.isFavorite,
                            expertMode = expertMode,
                            onClick = { onSelectPrinter(printer) },
                            onToggleFavorite = { onToggleFavorite(printer.id) }
                        )
                    }
                }
            }
        }

        if (selectedPrinter == null) {
            StateBox(
                stringResource(R.string.lab_no_selection_title),
                stringResource(R.string.lab_no_selection_body)
            )
        } else {
            SectionCard(stringResource(R.string.lab_smart_diag_title)) {
                val readinessProgress = if (readiness >= 0) readiness / 100f else null
                val readinessLabel = if (readiness >= 0) "$readiness%" else stringResource(R.string.common_unknown)
                SignalBar(stringResource(R.string.common_printer_readiness), readinessProgress, readinessLabel)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    labInsights.take(4).forEach { insight ->
                        val recLabel = if (insight.actionHintRes != 0) {
                            "$suggestionLabel ${stringResource(insight.actionHintRes)}"
                        } else ""
                        StateBox(
                            stringResource(insight.titleRes),
                            "${stringResource(insight.messageRes, *insight.messageArgs.toTypedArray())}\n$recLabel".trim()
                        )
                    }
                }
            }

            SectionCard(stringResource(R.string.lab_quick_test_actions)) {
                Button(
                    onClick = { showRefreshDialog.value = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.lab_action_refresh_live)) }
                Button(
                    onClick = { showPrintDialog.value = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.print_test_page)) }
                Button(
                    onClick = { onPrintReport(selectedPrinter, reportText) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.lab_action_print_report)) }
                Button(
                    onClick = {
                        copyReportToClipboard(context, reportText)
                        toast(context, toastReportCopied)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.lab_action_copy_report)) }
                Button(
                    onClick = onRefreshAll,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.health_refresh_all)) }
                if (selectedPrinter.webSupported || selectedPrinter.webUrl.isNotBlank()) {
                    Button(
                        onClick = { onOpenWeb(selectedPrinter) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.health_open_web)) }
                }
            }

            SectionCard(stringResource(R.string.lab_current_status_title)) {
                PrinterCard(
                    printer = selectedPrinter,
                    selected = true,
                    isFavorite = selectedPrinter.isFavorite,
                    expertMode = expertMode,
                    onClick = { onSelectPrinter(selectedPrinter) },
                    onToggleFavorite = { onToggleFavorite(selectedPrinter.id) }
                )
                InfoLine(stringResource(R.string.printers_state_label), selectedPrinter.statusLabel())
                InfoLine(stringResource(R.string.printers_health_summary_label), selectedPrinter.healthSummary)
                InfoLine(stringResource(R.string.printers_response_label), "${selectedPrinter.responseTimeMs}ms")
                InfoLine(stringResource(R.string.printers_last_success_label), formatDate(selectedPrinter.lastSuccessAt))
                InfoLine(stringResource(R.string.nav_discover), selectedPrinter.discoveryChannels)
                InfoLine(stringResource(R.string.printers_connection_label), selectedPrinter.connectionAddress.ifBlank { "-" })
                InfoLine(stringResource(R.string.health_connection_line, ""), selectedPrinter.connectionType)
                InfoLine(stringResource(R.string.lab_host_mdns_label), "${selectedPrinter.hostName.ifBlank { "-" }} / ${selectedPrinter.mdnsName.ifBlank { "-" }}")
                InfoLine(stringResource(R.string.printers_ports_label), selectedPrinter.lastOpenPorts.ifBlank { "-" })
                selectedPrinter.primaryIssue()?.let { issue ->
                    IssueBanner(issue.first, issue.second)
                }
                Text(
                    selectedPrinter.lastStatusDetails.ifBlank { stringResource(R.string.lab_no_extra_details_body) },
                    style = MaterialTheme.typography.bodySmall
                )
            }

            SectionCard(stringResource(R.string.lab_ink_paper_tray_title)) {
                SignalBar(stringResource(R.string.common_printer_readiness), selectedPrinter.healthProgress(), selectedPrinter.statusLabel())
                SignalBar(stringResource(R.string.printers_toner_label), selectedPrinter.tonerProgress(), selectedPrinter.tonerStatus)
                SignalBar(stringResource(R.string.printers_paper_label), selectedPrinter.paperProgress(), selectedPrinter.paperStatus)
                InkBars(selectedPrinter.inkLevelsJson)
                TrayStatusBars(selectedPrinter.trayStatusJson)
            }

            SectionCard(stringResource(R.string.lab_model_caps_title)) {
                InfoLine(stringResource(R.string.printers_vendor_profile_label), selectedPrinter.vendorProfile)
                InfoLine(stringResource(R.string.printers_model_label), selectedPrinter.modelHint.ifBlank { "-" })
                InfoLine(stringResource(R.string.printers_brand_label), selectedPrinter.brandHint.ifBlank { "-" })
                InfoLine(stringResource(R.string.printers_kind_label), selectedPrinter.deviceKind)
                InfoLine(stringResource(R.string.printers_cap_paper_sources), selectedPrinter.supportedPaperSources)
                InfoLine(stringResource(R.string.printers_cap_paper_sizes), selectedPrinter.supportedPaperSizes)
                InfoLine(stringResource(R.string.printers_cap_color), selectedPrinter.supportedColorModes)
                InfoLine(stringResource(R.string.printers_cap_duplex), selectedPrinter.supportedDuplexModes)
                InfoLine(stringResource(R.string.printers_cap_quality), selectedPrinter.supportedQualities)
                InfoLine(stringResource(R.string.printers_cap_resolution), selectedPrinter.supportedResolutions)
                InfoLine(stringResource(R.string.printers_cap_media_types), selectedPrinter.supportedMediaTypes)
                InfoLine(stringResource(R.string.printer_tab_capabilities), selectedPrinter.compatibilityNotes.ifBlank { "-" })
                InfoLine(stringResource(R.string.printers_recommendation_label), selectedPrinter.smartRecommendation.ifBlank { "-" })
            }

            SectionCard(stringResource(R.string.lab_text_report_title)) {
                Text(
                    reportText,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        SectionCard(stringResource(R.string.lab_app_info_title)) {
            InfoLine(stringResource(R.string.lab_info_app_name), "TolbaPrint")
            InfoLine(stringResource(R.string.lab_info_package), appFingerprint.applicationId)
            InfoLine(stringResource(R.string.lab_info_version), appFingerprint.versionName)
            InfoLine(stringResource(R.string.lab_info_build_type), appFingerprint.buildType)
            InfoLine(stringResource(R.string.lab_info_signature), appFingerprint.signature)
            InfoLine(stringResource(R.string.lab_info_android), appFingerprint.androidVersion)
            InfoLine(stringResource(R.string.lab_info_device), appFingerprint.deviceName)
            InfoLine(stringResource(R.string.lab_info_locale), appFingerprint.locale)
            InfoLine(stringResource(R.string.lab_info_timezone), appFingerprint.timeZone)
            Text(
                stringResource(R.string.app_developer),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(R.string.lab_footer_note),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    if (selectedPrinter != null) {
        SweetAlertDialog(
            visible = showRefreshDialog.value,
            type = SweetAlertType.INFO,
            title = stringResource(R.string.lab_refresh_dialog_title),
            message = stringResource(R.string.lab_refresh_dialog_message, selectedPrinter.customName.ifBlank { selectedPrinter.name }),
            confirmText = stringResource(R.string.lab_refresh_dialog_confirm),
            dismissText = stringResource(R.string.common_cancel),
            onConfirm = {
                showRefreshDialog.value = false
                onRefreshPrinter(selectedPrinter)
            },
            onDismiss = { showRefreshDialog.value = false }
        )

        SweetAlertDialog(
            visible = showPrintDialog.value,
            type = SweetAlertType.QUESTION,
            title = stringResource(R.string.lab_test_page_dialog_title),
            message = stringResource(R.string.lab_test_page_dialog_message, selectedPrinter.customName.ifBlank { selectedPrinter.name }),
            confirmText = stringResource(R.string.common_send),
            dismissText = stringResource(R.string.common_cancel),
            onConfirm = {
                showPrintDialog.value = false
                onPrintTestPage(selectedPrinter)
            },
            onDismiss = { showPrintDialog.value = false }
        )
    }
}

private data class AppFingerprint(
    val applicationId: String,
    val versionName: String,
    val buildType: String,
    val signature: String,
    val androidVersion: String,
    val deviceName: String,
    val locale: String,
    val timeZone: String
)

private fun buildAppFingerprint(context: Context): AppFingerprint {
    val packageInfo = readPackageInfo(context)
    val versionName = packageInfo?.versionName ?: "0.0.0"
    val versionCode = if (packageInfo == null) {
        "0"
    } else {
        packageInfoVersionCode(packageInfo)
    }
    val buildType = if ((context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) "تجريبي" else "إصدار"
    val localeTag = Locale.getDefault().toLanguageTag()
    val timeZone = TimeZone.getDefault().id
    val rawSeed = listOf(
        context.packageName,
        versionName,
        versionCode,
        Build.BRAND,
        Build.MODEL
    ).joinToString("|")
    val signature = "TOLBA-$versionCode-${rawSeed.hashCode().toUInt().toString(16).uppercase(Locale.US)}"
    return AppFingerprint(
        applicationId = context.packageName,
        versionName = "$versionName ($versionCode)",
        buildType = buildType,
        signature = signature,
        androidVersion = "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
        deviceName = "${Build.BRAND} ${Build.MODEL}",
        locale = localeTag,
        timeZone = timeZone
    )
}

private fun readPackageInfo(context: Context) = runCatching {
    val packageName = context.packageName
    if (Build.VERSION.SDK_INT >= 33) {
        context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(packageName, 0)
    }
}.getOrNull()

private fun packageInfoVersionCode(packageInfo: android.content.pm.PackageInfo): String {
    return if (Build.VERSION.SDK_INT >= 28) {
        packageInfo.longVersionCode.toString()
    } else {
        @Suppress("DEPRECATION")
        packageInfo.versionCode.toString()
    }
}

private fun buildDiagnosticReport(
    printer: PrinterDevice,
    jobs: List<PrintJob>,
    settings: AppSettings,
    appFingerprint: AppFingerprint,
    context: Context
): String {
    val relatedJobs = jobs.filter { it.printerId == printer.id || it.printerIp == printer.ip }
    val successCount = relatedJobs.count { it.status.equals("SUCCESS", true) }
    val failCount = relatedJobs.count { it.status.equals("FAILED", true) }

    val res = context.resources
    return buildString {
        appendLine("تقرير تشخيص TolbaPrint")
        appendLine("${res.getString(R.string.lab_info_signature)}: ${appFingerprint.signature}")
        appendLine(res.getString(R.string.app_developer))
        appendLine("${res.getString(R.string.common_printer)}: ${printer.customName.ifBlank { printer.name }}")
        appendLine("عنوان IP: ${printer.ip}")
        appendLine("${res.getString(R.string.printers_state_label)}: ${printer.status} / ${printer.healthSummary}")
        appendLine("${res.getString(R.string.printers_response_label)}: ${printer.responseTimeMs}ms")
        appendLine("${res.getString(R.string.printers_connection_label)}: ${printer.connectionType}")
        appendLine("${res.getString(R.string.discover_label_channels)}: ${printer.discoveryChannels}")
        appendLine("${res.getString(R.string.discover_label_endpoint)}: ${printer.connectionAddress.ifBlank { "-" }}")
        appendLine("${res.getString(R.string.printers_brand_label)}/${res.getString(R.string.printers_model_label)}: ${printer.brandHint.ifBlank { "-" }} / ${printer.modelHint.ifBlank { "-" }}")
        appendLine("${res.getString(R.string.lab_host_mdns_label)}: ${printer.hostName.ifBlank { "-" }} / ${printer.mdnsName.ifBlank { "-" }}")
        appendLine("${res.getString(R.string.printers_ports_label)}: ${printer.lastOpenPorts.ifBlank { "-" }}")
        appendLine("${res.getString(R.string.printers_toner_label)}: ${printer.tonerStatus}")
        appendLine("${res.getString(R.string.printers_paper_label)}: ${printer.paperStatus}")
        appendLine("بيانات الحبر JSON: ${printer.inkLevelsJson}")
        appendLine("بيانات الأدراج JSON: ${printer.trayStatusJson}")
        appendLine("${res.getString(R.string.printers_cap_paper_sources)}: ${printer.supportedPaperSources}")
        appendLine("${res.getString(R.string.printers_cap_paper_sizes)}: ${printer.supportedPaperSizes}")
        appendLine("${res.getString(R.string.printers_cap_color)}: ${printer.supportedColorModes}")
        appendLine("${res.getString(R.string.printers_cap_duplex)}: ${printer.supportedDuplexModes}")
        appendLine("${res.getString(R.string.printers_cap_quality)}: ${printer.supportedQualities}")
        appendLine("${res.getString(R.string.printers_cap_resolution)}: ${printer.supportedResolutions}")
        appendLine("${res.getString(R.string.printers_cap_media_types)}: ${printer.supportedMediaTypes}")
        appendLine("${res.getString(R.string.printers_vendor_profile_label)}: ${printer.vendorProfile}")
        appendLine("${res.getString(R.string.printer_tab_capabilities)}: ${printer.compatibilityNotes.ifBlank { "-" }}")
        appendLine("${res.getString(R.string.printers_recommendation_label)}: ${printer.smartRecommendation.ifBlank { "-" }}")
        appendLine("${res.getString(R.string.printers_last_success_label)}: ${formatDate(printer.lastSuccessAt)}")
        appendLine("${res.getString(R.string.printers_last_seen_label)}: ${formatDate(printer.lastSeen)}")
        appendLine("${res.getString(R.string.lab_no_extra_details_body)}:")
        appendLine(printer.lastStatusDetails.ifBlank { "-" })
        appendLine("${res.getString(R.string.report_label_jobs)}: الإجمالي=${relatedJobs.size}، الناجح=$successCount، الفاشل=$failCount")
        appendLine("${res.getString(R.string.report_label_settings)}: المهلة=${settings.timeoutMs}م.ث، SNMP=${settings.snmpEnabled}، البديل=${settings.vendorFallbackEnabled}، إطار النظام=${settings.printFrameworkEnabled}")
        appendLine("${res.getString(R.string.report_label_app)}: ${appFingerprint.applicationId} ${appFingerprint.versionName} / ${appFingerprint.buildType}")
        appendLine("${res.getString(R.string.report_label_device)}: ${appFingerprint.deviceName} / أندرويد ${appFingerprint.androidVersion}")
    }
}

private fun copyReportToClipboard(context: Context, report: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("تقرير تشخيص TolbaPrint", report))
}

private fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
