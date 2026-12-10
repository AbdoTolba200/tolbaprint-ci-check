package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.ui.components.DashboardHero
import com.mtolba.printerhubpro.ui.components.InfoLine
import com.mtolba.printerhubpro.ui.components.PrinterCard
import com.mtolba.printerhubpro.ui.components.SectionCard
import com.mtolba.printerhubpro.ui.components.StateBox
import com.mtolba.printerhubpro.security.ScanStartGate
import com.mtolba.printerhubpro.ui.components.SweetAlertDialog
import com.mtolba.printerhubpro.ui.components.SweetAlertType

@Composable
fun ScanScreen(
    settings: AppSettings,
    scanning: Boolean,
    results: List<PrinterDevice>,
    lastError: String,
    expertMode: Boolean,
    onSaveSettings: (AppSettings) -> Unit,
    onPrepareEnvironment: (AppSettings) -> Unit,
    onScan: (AppSettings) -> Unit,
    onOpenAppSettings: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onSave: (PrinterDevice) -> Unit,
    onFavorite: (String) -> Unit,
    onSaveAll: (List<PrinterDevice>) -> Unit,
    onIgnore: (PrinterDevice) -> Unit,
    onRescan: (PrinterDevice) -> Unit,
    onOpenPrinter: (PrinterDevice) -> Unit,
    /** 42.4: the notice the engine sends before a sweep. A blank notice blocks the scan; it never means "skip it". */
    scanNotice: String = "",
    /** 42.4: why the notice is missing ("ENGINE_UNAVAILABLE" / "TRUST_FAILED"), so the refusal names the real cause. */
    scanNoticeFailure: String = "",
    /** Called when a scan was refused for want of the notice, so the host can refresh it for the next attempt. */
    onScanBlocked: () -> Unit = {},
    /** 42.4: the user saw the notice and continued. The sweep is refused until the host records this. */
    onScanNoticeAcknowledged: () -> Unit = {}
) {
    val subnet = remember(settings.defaultSubnet) { mutableStateOf(settings.defaultSubnet) }
    val start = remember(settings.scanStart) { mutableStateOf(settings.scanStart.toString()) }
    val end = remember(settings.scanEnd) { mutableStateOf(settings.scanEnd.toString()) }
    val timeout = remember(settings.timeoutMs) { mutableStateOf(settings.timeoutMs.toString()) }
    val lanDiscovery = remember(settings.lanDiscoveryEnabled) { mutableStateOf(settings.lanDiscoveryEnabled) }
    val mdns = remember(settings.mdnsEnabled) { mutableStateOf(settings.mdnsEnabled) }
    val wifiDirect = remember(settings.wifiDirectEnabled) { mutableStateOf(settings.wifiDirectEnabled) }
    val bluetoothDiscovery = remember(settings.bluetoothDiscoveryEnabled) { mutableStateOf(settings.bluetoothDiscoveryEnabled) }
    val nfcDiscovery = remember(settings.nfcDiscoveryEnabled) { mutableStateOf(settings.nfcDiscoveryEnabled) }
    val usbDiscovery = remember(settings.usbDiscoveryEnabled) { mutableStateOf(settings.usbDiscoveryEnabled) }
    val snmp = remember(settings.snmpEnabled) { mutableStateOf(settings.snmpEnabled) }
    val community = remember(settings.snmpCommunity) { mutableStateOf(settings.snmpCommunity) }
    val vendorFilter = remember(settings.preferredVendorFilter) { mutableStateOf(settings.preferredVendorFilter) }
    val sourceFilter = remember { mutableStateOf("ALL") }
    val search = remember { mutableStateOf("") }
    val settingsExpanded = remember { mutableStateOf(false) }
    val confirmSaveAllVisible = remember { mutableStateOf(false) }
    val confirmSaveAllItems = remember { mutableStateOf<List<PrinterDevice>>(emptyList()) }
    val confirmSaveAllTitle = remember { mutableStateOf("") }
    val confirmIgnoreVisible = remember { mutableStateOf(false) }
    val confirmIgnorePrinter = remember { mutableStateOf<PrinterDevice?>(null) }
    val noticeForScan = remember { mutableStateOf<AppSettings?>(null) }
    val noticeFailure = remember { mutableStateOf("") }

    val filteredResults = remember(results, vendorFilter.value, search.value, sourceFilter.value) {
        results.filter { printer ->
            val isNotice = printer.category.equals("Notice", ignoreCase = true)
            val vendorOk = vendorFilter.value.equals("الكل", true) || vendorFilter.value.equals("All", true) || printer.brandHint.equals(vendorFilter.value, true)
            val q = search.value.trim()
            val textOk = q.isBlank() || listOf(
                printer.name,
                printer.customName,
                printer.ip,
                printer.brandHint,
                printer.catalogModelName,
                printer.modelHint,
                printer.deviceKind,
                printer.serviceSummary,
                printer.hostName,
                printer.mdnsName,
                printer.discoveryChannels,
                printer.connectionAddress
            ).any { it.contains(q, true) }
            val source = printer.primaryDiscoveryChannel()
            val sourceOk = sourceFilter.value == "ALL" || sourceFilter.value == source
            vendorOk && textOk && sourceOk && !printer.ignored && !isNotice
        }
    }

    fun buildSettings(quick: Boolean): AppSettings {
        return settings.copy(
            defaultSubnet = subnet.value,
            scanStart = if (quick) 1 else ScanRangeInput.value(start.value) ?: 1,
            // .255 is the broadcast address and the engine refuses an out-of-range host instead of clamping
            // it, so this screen refuses too: [ScanRangeInput] words the reason under the field and the
            // buttons that would sweep it are disabled while it stands. Nothing typed is ever narrowed to
            // a different range here - a typed 300 used to become a sweep to 254 without a word.
            scanEnd = if (quick) ScanRangeInput.DEFAULT_SCAN_END
            else ScanRangeInput.value(end.value) ?: ScanRangeInput.DEFAULT_SCAN_END,
            timeoutMs = timeout.value.toIntOrNull() ?: 350,
            lanDiscoveryEnabled = lanDiscovery.value,
            mdnsEnabled = mdns.value,
            wifiDirectEnabled = wifiDirect.value,
            bluetoothDiscoveryEnabled = bluetoothDiscovery.value,
            nfcDiscoveryEnabled = nfcDiscovery.value,
            usbDiscoveryEnabled = usbDiscovery.value,
            snmpEnabled = snmp.value,
            snmpCommunity = community.value.ifBlank { "public" },
            preferredVendorFilter = vendorFilter.value
        )
    }

    /**
     * 42.4: a scan starts only after the notice has been on screen. The engine refuses a sweep without the
     * acknowledgement, so this shows the host's own notice text and records the answer before calling onScan.
     */
    fun requestScan(updated: AppSettings) {
        // 42.4: a blank notice is a failure to obtain it, not permission to scan. The engine refuses a
        // sweep without the acknowledgement, so scanning here would surface as "no printers found".
        val refusal = ScanStartGate.refusalCode(scanNotice)
        if (refusal.isNotEmpty()) {
            noticeFailure.value = scanNoticeFailure.ifBlank { refusal }
            onScanBlocked()
            return
        }
        noticeForScan.value = updated
    }

    fun noticeFailureSentence(code: String): String = when (code) {
        "ENGINE_UNAVAILABLE" -> "محرك الطباعة غير محمَّل، لذلك لم يبدأ البحث. أعد تشغيل التطبيق ثم حاول مرة أخرى."
        "TRUST_FAILED" -> "تعذر التحقق من شبكتك الحالية، لذلك لم يبدأ البحث. حاول مرة أخرى بعد لحظات."
        else -> "لم يصل تنبيه البحث من محرك الطباعة، لذلك لم يبدأ البحث. حاول مرة أخرى بعد لحظات."
    }

    val groupedSummary = remember(filteredResults) {
        filteredResults.groupBy { it.brandHint.ifBlank { "غير معروف" } }.mapValues { it.value.size }
    }
    val groupedByChannel = remember(filteredResults) {
        filteredResults.groupBy { it.primaryDiscoveryChannel() }
    }
    val channelsOrder = listOf("LAN", "MDNS", "WIFI_DIRECT", "BLUETOOTH", "NFC", "USB", "OTHER")
    val confirmSaveAllTitleText = stringResource(R.string.discover_save_all_compatible)
    val discoveryHints = buildList {
        if (wifiDirect.value) add(stringResource(R.string.discover_hint_wifi_direct))
        if (bluetoothDiscovery.value) add(stringResource(R.string.discover_hint_bluetooth))
        if (usbDiscovery.value) add(stringResource(R.string.discover_hint_usb))
        if (isEmpty()) add(stringResource(R.string.discover_hint_default))
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
        DashboardHero(
            eyebrow = stringResource(R.string.discover_center_eyebrow),
            title = stringResource(R.string.discover_center_title),
            subtitle = stringResource(R.string.discover_center_subtitle),
            metrics = listOf(
                stringResource(R.string.discover_metric_results) to filteredResults.size.toString(),
                stringResource(R.string.discover_metric_sources) to groupedByChannel.keys.size.toString(),
                stringResource(R.string.discover_metric_snmp) to if (snmp.value) stringResource(R.string.common_on) else stringResource(R.string.common_off)
            )
        )
        SectionCard(stringResource(R.string.discover_env_ready_title), stringResource(R.string.discover_env_ready_subtitle)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                discoveryHints.forEach { hint -> 
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                        Text(hint, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Spacer(modifier = Modifier.size(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { onPrepareEnvironment(buildSettings(false)) },
                    enabled = ScanRangeInput.rangeError(start.value, end.value) == null,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium
                ) { Text(stringResource(R.string.discover_prepare_env)) }
                OutlinedButton(
                    onClick = onOpenAppSettings,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium
                ) { Text(stringResource(R.string.discover_app_settings)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onEnableBluetooth,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium
                ) { Text(stringResource(R.string.discover_enable_bluetooth)) }
                OutlinedButton(
                    onClick = onOpenLocationSettings,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium
                ) { Text(stringResource(R.string.discover_location_services)) }
            }
        }
        SectionCard(stringResource(R.string.discover_section_title), stringResource(R.string.discover_section_subtitle)) {
            Button(
                onClick = { settingsExpanded.value = !settingsExpanded.value },
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer)
            ) {
                Icon(if (settingsExpanded.value) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                Spacer(Modifier.width(12.dp))
                Text(if (settingsExpanded.value) "إخفاء إعدادات الاكتشاف" else "تعديل إعدادات الاكتشاف والشبكة", fontWeight = FontWeight.Medium)
            }

            if (settingsExpanded.value) {
                OutlinedTextField(
                    subnet.value, 
                    { subnet.value = it }, 
                    label = { Text(stringResource(R.string.discover_subnet_hint)) }, 
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        start.value, 
                        { start.value = it }, 
                        label = { Text(stringResource(R.string.discover_range_start)) }, 
                        isError = ScanRangeInput.startError(start.value) != null,
                        supportingText = {
                            ScanRangeInput.startError(start.value)?.let { Text(it) }
                        },
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.medium
                    )
                    OutlinedTextField(
                        end.value, 
                        { end.value = it }, 
                        label = { Text(stringResource(R.string.discover_range_end)) }, 
                        isError = ScanRangeInput.error(end.value) != null,
                        supportingText = {
                            ScanRangeInput.error(end.value)?.let { Text(it) }
                        },
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.medium
                    )
                }
                ScanRangeInput.errorPair(start.value, end.value)?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                OutlinedTextField(
                    timeout.value, 
                    { timeout.value = it }, 
                    label = { Text(stringResource(R.string.discover_timeout_ms)) }, 
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium
                )
                OutlinedTextField(
                    community.value, 
                    { community.value = it }, 
                    label = { Text(stringResource(R.string.settings_snmp_community)) }, 
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium
                )

                SectionCard(stringResource(R.string.discover_toggle_channels)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        DiscoveryToggle(stringResource(R.string.discover_channel_lan), lanDiscovery.value) { lanDiscovery.value = it }
                        DiscoveryToggle(stringResource(R.string.discover_channel_mdns), mdns.value) { mdns.value = it }
                        DiscoveryToggle(stringResource(R.string.discover_channel_wifi_direct), wifiDirect.value) { wifiDirect.value = it }
                        DiscoveryToggle(stringResource(R.string.discover_channel_bluetooth), bluetoothDiscovery.value) { bluetoothDiscovery.value = it }
                        DiscoveryToggle(stringResource(R.string.discover_channel_nfc), nfcDiscovery.value) { nfcDiscovery.value = it }
                        DiscoveryToggle(stringResource(R.string.discover_channel_usb), usbDiscovery.value) { usbDiscovery.value = it }
                        DiscoveryToggle(stringResource(R.string.discover_snmp_switch), snmp.value) { snmp.value = it }
                    }
                }
            }

            OutlinedTextField(
                search.value, 
                { search.value = it }, 
                label = { Text(stringResource(R.string.discover_search_results_hint)) }, 
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                shape = MaterialTheme.shapes.medium
            )

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "ALL" to stringResource(R.string.common_all),
                    "LAN" to stringResource(R.string.discover_channel_lan),
                    "WIFI_DIRECT" to stringResource(R.string.discover_channel_wifi_direct),
                    "BLUETOOTH" to stringResource(R.string.discover_channel_bluetooth),
                    "NFC" to stringResource(R.string.discover_channel_nfc),
                    "USB" to stringResource(R.string.discover_channel_usb)
                ).forEach { (id, label) ->
                    FilterChip(
                        selected = sourceFilter.value == id,
                        onClick = { sourceFilter.value = id },
                        label = { Text(label) },
                        shape = CircleShape
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("الكل", "HP", "Brother", "Canon", "Samsung", "Epson", "Xerox", "Ricoh").forEach { item ->
                    FilterChip(
                        selected = vendorFilter.value == item, 
                        onClick = { vendorFilter.value = item }, 
                        label = { Text(item) },
                        shape = CircleShape
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        val updated = buildSettings(true)
                        onSaveSettings(updated)
                        requestScan(updated)
                    }, 
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = MaterialTheme.shapes.large
                ) { 
                    Icon(Icons.Default.FlashOn, null)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.discover_start_quick_scan), style = MaterialTheme.typography.titleMedium) 
                }
                
                Button(
                    onClick = {
                        val updated = buildSettings(false)
                        onSaveSettings(updated)
                        requestScan(updated)
                    }, 
                    enabled = ScanRangeInput.rangeError(start.value, end.value) == null,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary, contentColor = MaterialTheme.colorScheme.onTertiary)
                ) { 
                    Icon(Icons.AutoMirrored.Filled.ManageSearch, null)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.discover_start_deep_scan), style = MaterialTheme.typography.titleMedium) 
                }
                
                if (scanning) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(CircleShape))
                    Text(
                        stringResource(R.string.discover_scanning_status),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        if (lastError.isNotBlank()) StateBox(stringResource(R.string.common_error), lastError)

        SectionCard(stringResource(R.string.discover_summary_title)) {
            if (filteredResults.isEmpty()) {
                StateBox(stringResource(R.string.discover_no_results_title), stringResource(R.string.discover_no_results_summary_body))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoLine(stringResource(R.string.discover_devices_found), filteredResults.size.toString())
                    InfoLine(stringResource(R.string.discover_compatible_printers), filteredResults.count { it.rawSupported || it.ippSupported || it.lpdSupported }.toString())
                    groupedSummary.forEach { (vendor, count) -> InfoLine(vendor, count.toString()) }
                    channelsOrder.forEach { channel ->
                        val count = groupedByChannel[channel]?.size ?: 0
                        if (count > 0) InfoLine(stringResource(R.string.discover_source_label, getChannelLabel(channel)), count.toString())
                    }
                }
            }
        }

        SectionCard(stringResource(R.string.discover_results_by_source)) {
            when {
                scanning -> StateBox(stringResource(R.string.discover_scanning_title), stringResource(R.string.discover_scanning_body))
                filteredResults.isEmpty() -> StateBox(stringResource(R.string.discover_no_results_title), stringResource(R.string.discover_no_results_body))
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val items = filteredResults.filter { it.rawSupported || it.ippSupported || it.lpdSupported }
                            confirmSaveAllItems.value = items
                            confirmSaveAllTitle.value = confirmSaveAllTitleText
                            confirmSaveAllVisible.value = true
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(confirmSaveAllTitleText)
                        }
                    }
                    channelsOrder.forEach { channel ->
                        val items = groupedByChannel[channel].orEmpty()
                        if (items.isNotEmpty()) {
                            val channelLabel = getChannelLabel(channel)
                            SectionCard(stringResource(R.string.discover_category_source, channelLabel), stringResource(R.string.discover_source_isolated_subtitle)) {
                                val saveAllSourceTitle = stringResource(R.string.discover_save_all_source, channelLabel)
                                Button(onClick = {
                                    confirmSaveAllItems.value = items
                                    confirmSaveAllTitle.value = saveAllSourceTitle
                                    confirmSaveAllVisible.value = true
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Text(saveAllSourceTitle)
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items.forEach { printer ->
                                        val isNotice = printer.category == "Notice"
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            PrinterCard(
                                                printer = printer,
                                                selected = false,
                                                isFavorite = printer.isFavorite,
                                                expertMode = expertMode,
                                                onClick = { onOpenPrinter(printer) },
                                                onToggleFavorite = { if (!isNotice) onFavorite(printer.id) }
                                            )
                                            if (!isNotice) {
                                                val detectedProtocols = buildList {
                                                    if (printer.rawSupported) add("RAW")
                                                    if (printer.ippSupported) add("IPP")
                                                    if (printer.lpdSupported) add("LPD")
                                                }.ifEmpty { listOf(stringResource(R.string.common_unknown)) }
                                                Text("البروتوكولات المكتشفة: ${detectedProtocols.joinToString(", ")} • الإعداد المسبق: ${printer.presetName} • زمن الاستجابة: ${printer.responseTimeMs} ملي ثانية")
                                                Text(stringResource(R.string.discover_result_service, printer.serviceSummary.ifBlank { stringResource(R.string.common_unknown) }, printer.connectionType))
                                                Text("${stringResource(R.string.discover_label_channels)}: ${printer.discoveryChannels.ifBlank { "-" }} • ${stringResource(R.string.discover_label_endpoint)}: ${printer.connectionAddress.ifBlank { "-" }}")
                                                 EndpointDiagnosticsBlock(printer)
                                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Button(onClick = { onSave(printer) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_save)) }
                                                    Button(onClick = {
                                                        confirmIgnorePrinter.value = printer
                                                        confirmIgnoreVisible.value = true
                                                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_ignore)) }
                                                }
                                                Button(onClick = { onRescan(printer) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.discover_rescan_same_printer)) }
                                            } else {
                                                Text(printer.healthSummary, style = MaterialTheme.typography.labelMedium)
                                                Text(printer.lastStatusDetails, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    SweetAlertDialog(
        visible = confirmSaveAllVisible.value,
        type = SweetAlertType.QUESTION,
        title = confirmSaveAllTitle.value,
        message = stringResource(R.string.discover_save_all_message, confirmSaveAllItems.value.size),
        confirmText = stringResource(R.string.common_yes),
        dismissText = stringResource(R.string.common_cancel),
        onConfirm = {
            onSaveAll(confirmSaveAllItems.value)
            confirmSaveAllVisible.value = false
            confirmSaveAllItems.value = emptyList()
        },
        onDismiss = {
            confirmSaveAllVisible.value = false
            confirmSaveAllItems.value = emptyList()
        }
    )

    SweetAlertDialog(
        visible = confirmIgnoreVisible.value,
        type = SweetAlertType.WARNING,
        title = stringResource(R.string.discover_ignore_confirm_title),
        message = confirmIgnorePrinter.value?.let { stringResource(R.string.discover_ignore_confirm_message, it.customName.ifBlank { it.name }) } ?: "",
        confirmText = stringResource(R.string.common_ignore),
        dismissText = stringResource(R.string.common_cancel),
        onConfirm = {
            confirmIgnorePrinter.value?.let(onIgnore)
            confirmIgnoreVisible.value = false
            confirmIgnorePrinter.value = null
        },
        onDismiss = {
            confirmIgnoreVisible.value = false
            confirmIgnorePrinter.value = null
        }
    )

    SweetAlertDialog(
        visible = noticeForScan.value != null,
        type = SweetAlertType.INFO,
        title = "قبل بدء البحث",
        message = scanNotice,
        confirmText = "فهمت، ابدأ البحث",
        dismissText = "إلغاء",
        onConfirm = {
            val pending = noticeForScan.value
            noticeForScan.value = null
            if (pending != null) {
                onScanNoticeAcknowledged()
                onScan(pending)
            }
        },
        onDismiss = { noticeForScan.value = null }
    )

    SweetAlertDialog(
        visible = noticeFailure.value.isNotBlank(),
        type = SweetAlertType.WARNING,
        title = "تعذر بدء البحث",
        message = noticeFailureSentence(noticeFailure.value),
        confirmText = "حسنًا",
        confirmOnly = true,
        onConfirm = { noticeFailure.value = "" },
        onDismiss = { noticeFailure.value = "" }
    )
}

@Composable
private fun EndpointDiagnosticsBlock(printer: PrinterDevice) {
    val host = printer.endpointHost.ifBlank { printer.hostName.ifBlank { printer.ip } }.ifBlank { printer.ip }
    val port = printer.endpointPort.takeIf { it > 0 }?.toString() ?: "-"
    val path = printer.endpointPath.ifBlank { "-" }
    val serviceType = printer.endpointServiceType.ifBlank { "-" }
    val protocolGuess = printer.endpointProtocolGuess.ifBlank {
        when {
            printer.ippSupported -> "IPP"
            printer.rawSupported -> "RAW"
            printer.lpdSupported -> "LPD"
            else -> "غير معروف"
        }
    }
    val reachability = printer.endpointReachability.ifBlank {
        if (printer.lastPingOk) "قابل للوصول" else "غير معروف"
    }
    val reason = buildString {
        append(printer.endpointClassification.ifBlank { "غير معروف" })
        if (printer.endpointReason.isNotBlank()) {
            append(": ${printer.endpointReason}")
        }
    }.ifBlank { "-" }
    val details = buildString {
        appendLine("المضيف / IP: $host")
        appendLine("نوع الخدمة: $serviceType")
        appendLine("المنفذ المكتشف: $port")
        appendLine("المسار المكتشف: $path")
        appendLine("تخمين البروتوكول: $protocolGuess")
        appendLine("إمكانية الوصول: $reachability")
        append("السبب: $reason")
    }
    StateBox("تشخيصات نقطة الاتصال", details)
}

@Composable
private fun getChannelLabel(channel: String): String {
    return when (channel) {
        "LAN" -> stringResource(R.string.discover_channel_lan)
        "MDNS" -> stringResource(R.string.discover_channel_mdns)
        "WIFI_DIRECT" -> stringResource(R.string.discover_channel_wifi_direct)
        "BLUETOOTH" -> stringResource(R.string.discover_channel_bluetooth)
        "NFC" -> stringResource(R.string.discover_channel_nfc)
        "USB" -> stringResource(R.string.discover_channel_usb)
        else -> stringResource(R.string.discover_channel_other)
    }
}

@Composable
private fun DiscoveryToggle(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text(label)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun PrinterDevice.primaryDiscoveryChannel(): String {
    val first = discoveryChannels.split(',').map { it.trim() }.firstOrNull().orEmpty()
    return when {
        first.equals("LAN", true) -> "LAN"
        first.equals("MDNS", true) -> "MDNS"
        first.equals("WIFI_DIRECT", true) || connectionType.contains("Wi-Fi Direct", true) -> "WIFI_DIRECT"
        first.equals("BLUETOOTH", true) || connectionType.contains("Bluetooth", true) -> "BLUETOOTH"
        first.equals("NFC", true) || connectionType.contains("NFC", true) -> "NFC"
        first.equals("USB", true) || connectionType.contains("USB", true) -> "USB"
        else -> "OTHER"
    }
}


