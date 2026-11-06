package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.onlineState
import com.mtolba.printerhubpro.model.paperState
import com.mtolba.printerhubpro.model.tonerState
import com.mtolba.printerhubpro.ui.components.DashboardHero
import com.mtolba.printerhubpro.ui.components.InfoLine
import com.mtolba.printerhubpro.ui.components.PrinterCard
import com.mtolba.printerhubpro.ui.components.SectionCard
import com.mtolba.printerhubpro.ui.components.StateBox
import com.mtolba.printerhubpro.ui.components.formatDate
import com.mtolba.printerhubpro.ui.components.InkBars
import com.mtolba.printerhubpro.ui.components.TrayStatusBars

@Composable
fun HealthScreen(
    printers: List<PrinterDevice>,
    selectedPrinter: PrinterDevice?,
    expertMode: Boolean,
    onSelectPrinter: (PrinterDevice) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onRefreshPrinter: (PrinterDevice) -> Unit,
    onRefreshAll: () -> Unit,
    onOpenWeb: (PrinterDevice) -> Unit
) {
    val search = remember { mutableStateOf("") }
    val filtered = printers.filter {
        val q = search.value.trim()
        q.isBlank() || listOf(
            it.name,
            it.customName,
            it.ip,
            it.healthSummary,
            it.hostName,
            it.mdnsName,
            it.brandHint,
            it.modelHint,
            it.locationHint,
            it.deviceKind,
            it.connectionType,
            it.lastStatusDetails
        ).any { field -> field.contains(q, true) }
    }

    val onlineCount = printers.count { it.onlineState() == PrinterOnlineState.ONLINE }
    val needingAttention = printers.count {
        it.onlineState() == PrinterOnlineState.OFFLINE ||
            it.tonerState() == ConsumableState.LOW ||
            it.tonerState() == ConsumableState.EMPTY ||
            it.paperState() == PaperTelemetryState.EMPTY ||
            it.paperState() == PaperTelemetryState.JAMMED
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
        DashboardHero(
            eyebrow = stringResource(R.string.nav_health),
            title = stringResource(R.string.health_title),
            subtitle = stringResource(R.string.health_subtitle),
            metrics = listOf(
                stringResource(R.string.printers_metric_total) to printers.size.toString(),
                stringResource(R.string.printers_metric_online) to onlineCount.toString(),
                stringResource(R.string.home_metric_health_title) to needingAttention.toString()
            )
        )

        SectionCard(stringResource(R.string.common_search_and_filter)) {
            OutlinedTextField(search.value, { search.value = it }, label = { Text(stringResource(R.string.health_search_label)) }, modifier = Modifier.fillMaxWidth())
            Button(onClick = onRefreshAll, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.health_refresh_all)) }
        }

        if (selectedPrinter != null) {
            SectionCard(stringResource(R.string.health_overview_title)) {
                PrinterCard(
                    printer = selectedPrinter,
                    selected = true,
                    isFavorite = selectedPrinter.isFavorite,
                    expertMode = expertMode,
                    onClick = { onSelectPrinter(selectedPrinter) },
                    onToggleFavorite = { onToggleFavorite(selectedPrinter.id) }
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                   InfoLine(stringResource(R.string.health_summary_line, ""), selectedPrinter.healthSummary)
                   InfoLine(stringResource(R.string.health_status_line, ""), selectedPrinter.status)
                   InfoLine(stringResource(R.string.health_response_line, 0).substringBefore("0"), "${selectedPrinter.responseTimeMs} ms")
                   InfoLine(stringResource(R.string.health_kind_line, ""), selectedPrinter.deviceKind)
                   InfoLine(stringResource(R.string.health_connection_line, ""), selectedPrinter.connectionType)
                   InfoLine(stringResource(R.string.health_last_success_line, ""), formatDate(selectedPrinter.lastSuccessAt))
                }
            }
            SectionCard(stringResource(R.string.health_capabilities_title)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoLine(stringResource(R.string.printers_cap_paper_sources), selectedPrinter.supportedPaperSources)
                    InfoLine(stringResource(R.string.printers_cap_paper_sizes), selectedPrinter.supportedPaperSizes)
                    InfoLine(stringResource(R.string.printers_cap_color), selectedPrinter.supportedColorModes)
                    InfoLine(stringResource(R.string.printers_cap_duplex), selectedPrinter.supportedDuplexModes)
                    InfoLine(stringResource(R.string.printers_cap_quality), selectedPrinter.supportedQualities)
                    InfoLine(stringResource(R.string.printers_cap_resolution), selectedPrinter.supportedResolutions)
                    InfoLine(stringResource(R.string.printers_cap_media_types), selectedPrinter.supportedMediaTypes)
                }
            }
            SectionCard(stringResource(R.string.health_network_notes_title)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoLine(stringResource(R.string.printers_ports_label), selectedPrinter.lastOpenPorts)
                    InfoLine(stringResource(R.string.printers_host_label), selectedPrinter.hostName)
                    InfoLine(stringResource(R.string.printers_mdns_label), selectedPrinter.mdnsName)
                    InfoLine(stringResource(R.string.printers_location_label), selectedPrinter.locationHint)
                    InfoLine(stringResource(R.string.printers_serial_label), selectedPrinter.serialHint)
                    InfoLine(stringResource(R.string.printers_mac_label), selectedPrinter.macHint)
                    
                    Text(stringResource(R.string.printers_toner_label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    InkBars(selectedPrinter.inkLevelsJson)
                    
                    Text(stringResource(R.string.printers_paper_label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    TrayStatusBars(selectedPrinter.trayStatusJson)
                    
                    if (selectedPrinter.smartRecommendation.isNotBlank()) {
                        Text(stringResource(R.string.printers_recommendation_label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                        Text(selectedPrinter.smartRecommendation, style = MaterialTheme.typography.bodySmall)
                    }

                    Button(onClick = { onRefreshPrinter(selectedPrinter) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.health_refresh_this)) }
                    if (selectedPrinter.webSupported || selectedPrinter.webUrl.isNotBlank()) {
                        Button(onClick = { onOpenWeb(selectedPrinter) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.health_open_web)) }
                    }
                }
            }
        }

        SectionCard(stringResource(R.string.health_printers_summary_title)) {
            if (filtered.isEmpty()) {
                StateBox(stringResource(R.string.printers_empty_title), stringResource(R.string.health_empty_body))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    filtered.forEach { printer ->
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
    }
}
