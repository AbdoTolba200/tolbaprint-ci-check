package com.mtolba.printerhubpro.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.ai.AiAvailabilitySnapshot
import com.mtolba.printerhubpro.ai.AiProviderCatalog
import com.mtolba.printerhubpro.core.web.LocalWebServiceBackend
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.defaultPresets
import com.mtolba.printerhubpro.ui.components.DashboardHero
import com.mtolba.printerhubpro.ui.components.SectionCard
import com.mtolba.printerhubpro.ui.components.SettingsToggleRow
import com.mtolba.printerhubpro.ui.components.StateBox
import com.mtolba.printerhubpro.ui.components.ToolActionRow

import androidx.compose.foundation.ExperimentalFoundationApi

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    webRuntimeState: LocalWebServiceBackend.RuntimeState,
    webConsoleHintUrl: String,
    aiAvailability: AiAvailabilitySnapshot?,
    aiKeyPreview: String,
    onSave: (AppSettings) -> Unit,
    onSaveAiApiKey: (String, String) -> Unit,
    onClearAiApiKey: (String) -> Unit,
    onRunAiHealthCheck: (AppSettings) -> Unit,
    onExportPrinters: () -> Unit,
    onImportPrinters: () -> Unit,
    onBackup: () -> Unit,
    onRestore: () -> Unit
) {
    val context = LocalContext.current
    val selectedTab = remember { mutableIntStateOf(0) }

    val subnet = remember(settings.defaultSubnet) { mutableStateOf(settings.defaultSubnet) }
    val start = remember(settings.scanStart) { mutableStateOf(settings.scanStart.toString()) }
    val end = remember(settings.scanEnd) { mutableStateOf(settings.scanEnd.toString()) }
    val timeout = remember(settings.timeoutMs) { mutableStateOf(settings.timeoutMs.toString()) }
    val dark = remember(settings.darkMode) { mutableStateOf(settings.darkMode) }
    val lanDiscovery = remember(settings.lanDiscoveryEnabled) { mutableStateOf(settings.lanDiscoveryEnabled) }
    val mdns = remember(settings.mdnsEnabled) { mutableStateOf(settings.mdnsEnabled) }
    val wifiDirect = remember(settings.wifiDirectEnabled) { mutableStateOf(settings.wifiDirectEnabled) }
    val bluetoothDiscovery = remember(settings.bluetoothDiscoveryEnabled) { mutableStateOf(settings.bluetoothDiscoveryEnabled) }
    val nfcDiscovery = remember(settings.nfcDiscoveryEnabled) { mutableStateOf(settings.nfcDiscoveryEnabled) }
    val usbDiscovery = remember(settings.usbDiscoveryEnabled) { mutableStateOf(settings.usbDiscoveryEnabled) }
    val snmp = remember(settings.snmpEnabled) { mutableStateOf(settings.snmpEnabled) }
    val snmpCommunity = remember(settings.snmpCommunity) { mutableStateOf(settings.snmpCommunity) }
    val vendorFallback = remember(settings.vendorFallbackEnabled) { mutableStateOf(settings.vendorFallbackEnabled) }
    val webFingerprint = remember(settings.advancedWebFingerprint) { mutableStateOf(settings.advancedWebFingerprint) }
    val quickText = remember(settings.quickTextTemplate) { mutableStateOf(settings.quickTextTemplate) }
    val useLastSettings = remember(settings.useLastSettings) { mutableStateOf(settings.useLastSettings) }
    val saveRecentFiles = remember(settings.saveRecentFiles) { mutableStateOf(settings.saveRecentFiles) }
    val securityLock = remember(settings.securityLockEnabled) { mutableStateOf(settings.securityLockEnabled) }
    val privacyLog = remember(settings.privacyLogEnabled) { mutableStateOf(settings.privacyLogEnabled) }
    val foreground = remember(settings.foregroundFriendlyTasks) { mutableStateOf(settings.foregroundFriendlyTasks) }
    val preferredVendor = remember(settings.preferredVendorFilter) { mutableStateOf(settings.preferredVendorFilter) }
    val previewBeforePrint = remember(settings.previewBeforePrint) { mutableStateOf(settings.previewBeforePrint) }
    val pdfPreset = remember(settings.pdfPresetName) { mutableStateOf(settings.pdfPresetName) }
    val imagePreset = remember(settings.imagePresetName) { mutableStateOf(settings.imagePresetName) }
    val textPreset = remember(settings.textPresetName) { mutableStateOf(settings.textPresetName) }

    val localWebEnabled = remember(settings.localWebServiceEnabled) { mutableStateOf(settings.localWebServiceEnabled) }
    val localWebPort = remember(settings.localWebServicePort) { mutableStateOf(settings.localWebServicePort.toString()) }
    val localWebPairing = remember(settings.localWebServicePairingRequired) { mutableStateOf(settings.localWebServicePairingRequired) }
    val ippPolling = remember(settings.ippJobPollingEnabled) { mutableStateOf(settings.ippJobPollingEnabled) }
    val ippSelfSignedTls = remember(settings.ippAllowSelfSignedTls) { mutableStateOf(settings.ippAllowSelfSignedTls) }

    val aiEnabled = remember(settings.aiEnabled) { mutableStateOf(settings.aiEnabled) }
    val aiProvider = remember(settings.aiProviderId) { mutableStateOf(settings.aiProviderId.ifBlank { "deepseek" }) }
    val aiTimeoutMs = remember(settings.aiTimeoutMs) { mutableStateOf(settings.aiTimeoutMs.toString()) }
    val aiRetryCount = remember(settings.aiRetryCount) { mutableStateOf(settings.aiRetryCount.toString()) }
    val aiRawDocuments = remember(settings.aiAllowRawDocumentContent) { mutableStateOf(settings.aiAllowRawDocumentContent) }
    val apiKeyInput = remember { mutableStateOf("") }

    fun buildSettings(): AppSettings {
        return settings.copy(
            darkMode = dark.value,
            defaultSubnet = subnet.value,
            // 51.64: the same rule ScanScreen uses, read from the same object rather than copied.
            // A value the engine would refuse is not stored under another name: the stored range
            // stays as it was and the field says why, instead of a typed 300 becoming a sweep to 254.
            scanStart = ScanRangeInput.value(start.value) ?: settings.scanStart,
            scanEnd = ScanRangeInput.value(end.value) ?: settings.scanEnd,
            timeoutMs = timeout.value.toIntOrNull() ?: 350,
            lanDiscoveryEnabled = lanDiscovery.value,
            mdnsEnabled = mdns.value,
            wifiDirectEnabled = wifiDirect.value,
            bluetoothDiscoveryEnabled = bluetoothDiscovery.value,
            nfcDiscoveryEnabled = nfcDiscovery.value,
            usbDiscoveryEnabled = usbDiscovery.value,
            snmpEnabled = snmp.value,
            snmpCommunity = snmpCommunity.value.ifBlank { "public" },
            vendorFallbackEnabled = vendorFallback.value,
            advancedWebFingerprint = webFingerprint.value,
            useLastSettings = useLastSettings.value,
            saveRecentFiles = saveRecentFiles.value,
            preferredVendorFilter = preferredVendor.value,
            securityLockEnabled = securityLock.value,
            privacyLogEnabled = privacyLog.value,
            foregroundFriendlyTasks = foreground.value,
            previewBeforePrint = previewBeforePrint.value,
            localWebServiceEnabled = localWebEnabled.value,
            localWebServicePort = localWebPort.value.toIntOrNull()?.coerceIn(1025, 65535) ?: 18737,
            localWebServicePairingRequired = localWebPairing.value,
            ippJobPollingEnabled = ippPolling.value,
            ippAllowSelfSignedTls = ippSelfSignedTls.value,
            aiEnabled = aiEnabled.value,
            aiProviderId = aiProvider.value.ifBlank { "deepseek" },
            aiTimeoutMs = aiTimeoutMs.value.toIntOrNull()?.coerceIn(1500, 30_000) ?: 7000,
            aiRetryCount = aiRetryCount.value.toIntOrNull()?.coerceIn(0, 3) ?: 1,
            aiAllowRawDocumentContent = aiRawDocuments.value,
            pdfPresetName = pdfPreset.value,
            imagePresetName = imagePreset.value,
            textPresetName = textPreset.value,
            quickTextTemplate = quickText.value
        )
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.verticalScroll(rememberScrollState())
    ) {
        DashboardHero(
            eyebrow = "الإعدادات",
            title = "التحكم الأساسي بالنظام",
            subtitle = "التحكم في الاكتشاف ومسار الطباعة وتفعيل الذكاء الاصطناعي والويب المحلي.",
            metrics = listOf(
                "المظهر" to if (dark.value) "داكن" else "فاتح",
                "خدمة الويب" to if (localWebEnabled.value) "مفعّلة" else "متوقفة",
                "الذكاء الاصطناعي" to if (aiEnabled.value) "مفعّل" else "متوقف"
            )
        )

        TabRow(
            selectedTabIndex = selectedTab.intValue,
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.25f),
            divider = {}
        ) {
            listOf("عام", "الاكتشاف", "الذكاء الاصطناعي + الويب", "الأدوات").forEachIndexed { index, label ->
                Tab(
                    selected = selectedTab.intValue == index,
                    onClick = { selectedTab.intValue = index },
                    text = { Text(label) }
                )
            }
        }

        when (selectedTab.intValue) {
            0 -> {
                SectionCard(title = "عام", icon = Icons.Rounded.Palette) {
                    OutlinedTextField(
                        value = quickText.value,
                        onValueChange = { quickText.value = it },
                        label = { Text("قالب نص الطباعة السريعة") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    SettingsToggleRow("الوضع الداكن", "استخدم مظهرًا داكنًا للتطبيق", dark.value) { dark.value = it }
                    SettingsToggleRow("معاينة قبل الطباعة", "إظهار المعاينة والتحكم في الصفحات قبل الإرسال", previewBeforePrint.value) { previewBeforePrint.value = it }
                    SettingsToggleRow("إعادة استخدام آخر إعدادات", "ابدأ بآخر بروتوكول وخيارات ورق مستخدمة", useLastSettings.value) { useLastSettings.value = it }
                    SettingsToggleRow("حفظ الملفات الأخيرة", "الاحتفاظ بقائمة محلية للملفات الأخيرة", saveRecentFiles.value) { saveRecentFiles.value = it }
                    SettingsToggleRow("متابعة مهام IPP", "متابعة حالة المهمة مباشرة من الطابعة عبر IPP بدل التقدير الزمني", ippPolling.value) { ippPolling.value = it }
                }

                SectionCard(title = "الإعدادات المسبقة للملفات", icon = Icons.Rounded.SettingsEthernet) {
                    Text("النص", style = MaterialTheme.typography.titleSmall)
                    PresetChooser(current = textPreset.value) { textPreset.value = it }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("PDF", style = MaterialTheme.typography.titleSmall)
                    PresetChooser(current = pdfPreset.value) { pdfPreset.value = it }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("الصورة", style = MaterialTheme.typography.titleSmall)
                    PresetChooser(current = imagePreset.value) { imagePreset.value = it }
                }
            }

            1 -> {
                SectionCard(title = "الاكتشاف", icon = Icons.Rounded.NetworkCheck) {
                    OutlinedTextField(
                        value = subnet.value,
                        onValueChange = { subnet.value = it },
                        label = { Text("الشبكة الافتراضية (مثال: 192.168.1)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = start.value,
                            onValueChange = { start.value = it },
                            label = { Text("بداية النطاق") },
                            isError = ScanRangeInput.startError(start.value) != null,
                            supportingText = {
                                ScanRangeInput.startError(start.value)?.let { Text(it) }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp)
                        )
                        OutlinedTextField(
                            value = end.value,
                            onValueChange = { end.value = it },
                            label = { Text("نهاية النطاق") },
                            isError = ScanRangeInput.error(end.value) != null,
                            supportingText = {
                                ScanRangeInput.error(end.value)?.let { Text(it) }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp)
                        )
                    }
                    // 51.64: an inverted range is refused in the engine's own words, not swapped
                    // into another range. Null when a field already carries its own message.
                    ScanRangeInput.errorPair(start.value, end.value)?.let { reason ->
                        Text(
                            reason,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = timeout.value,
                        onValueChange = { timeout.value = it },
                        label = { Text("مهلة الانتظار (ملي ثانية)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    SettingsToggleRow("اكتشاف LAN", "فحص النطاق والاختبار المباشر للأجهزة", lanDiscovery.value) { lanDiscovery.value = it }
                    SettingsToggleRow("mDNS / DNS-SD", "اكتشاف Bonjour وخدمات الشبكة", mdns.value) { mdns.value = it }
                    SettingsToggleRow("واي فاي مباشر", "فحص Wi-Fi Direct على أندرويد", wifiDirect.value) { wifiDirect.value = it }
                    SettingsToggleRow("بلوتوث", "اكتشاف طابعات البلوتوث", bluetoothDiscovery.value) { bluetoothDiscovery.value = it }
                    SettingsToggleRow("NFC", "قراءة ملفات تعريف NFC", nfcDiscovery.value) { nfcDiscovery.value = it }
                    SettingsToggleRow("USB", "اكتشاف الطابعات المتصلة عبر USB", usbDiscovery.value) { usbDiscovery.value = it }
                }

                SectionCard(title = "تحسينات الاكتشاف", icon = Icons.Rounded.Build) {
                    OutlinedTextField(
                        value = snmpCommunity.value,
                        onValueChange = { snmpCommunity.value = it },
                        label = { Text("مجتمع SNMP") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    SettingsToggleRow("SNMP", "تفعيل قراءة القدرات والحالة عبر SNMP", snmp.value) { snmp.value = it }
                    SettingsToggleRow("بروفايلات الشركات البديلة", "تطبيق بروفايلات معروفة للأجهزة المحدودة", vendorFallback.value) { vendorFallback.value = it }
                    SettingsToggleRow("بصمة متقدمة", "تحليل أعمق لنقاط الاتصال", webFingerprint.value) { webFingerprint.value = it }
                }
            }

            2 -> {
                SectionCard(title = "الذكاء الاصطناعي (اختياري)", icon = Icons.Rounded.SmartToy) {
                    SettingsToggleRow(
                        "تفعيل المساعد الذكي",
                        "طبقة استشارية فقط. الحقيقة الأساسية تأتي من الاكتشاف وIPP وSNMP وPJL.",
                        aiEnabled.value
                    ) { aiEnabled.value = it }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AiProviderCatalog.all.forEach { provider ->
                            FilterChip(
                                selected = aiProvider.value == provider.id,
                                onClick = { aiProvider.value = provider.id },
                                label = { Text(provider.label) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = aiTimeoutMs.value,
                        onValueChange = { aiTimeoutMs.value = it },
                        label = { Text("مهلة الذكاء الاصطناعي (ملي ثانية)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = aiRetryCount.value,
                        onValueChange = { aiRetryCount.value = it },
                        label = { Text("عدد محاولات إعادة الذكاء الاصطناعي (0-3)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsToggleRow(
                        "السماح بإرسال محتوى المستند الخام للذكاء الاصطناعي",
                        "متوقف افتراضيًا. لا تفعّله إلا عند موافقة المستخدم بشكل صريح.",
                        aiRawDocuments.value
                    ) { aiRawDocuments.value = it }

                    OutlinedTextField(
                        value = apiKeyInput.value,
                        onValueChange = { apiKeyInput.value = it },
                        label = { Text("مفتاح API للمزوّد الحالي (${aiProvider.value})") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    )
                    if (aiKeyPreview.isNotBlank()) {
                        Text(
                            text = "المفتاح المخزن: $aiKeyPreview",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "لا يوجد مفتاح مخزن.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                val key = apiKeyInput.value.trim()
                                if (key.isNotBlank()) {
                                    onSaveAiApiKey(aiProvider.value, key)
                                    apiKeyInput.value = ""
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("حفظ المفتاح")
                        }
                        FilledTonalButton(
                            onClick = { onClearAiApiKey(aiProvider.value) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("مسح المفتاح")
                        }
                    }
                    FilledTonalButton(
                        onClick = { onRunAiHealthCheck(buildSettings()) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("تشغيل فحص جاهزية الذكاء الاصطناعي")
                    }
                    aiAvailability?.let { availability ->
                        StateBox(
                            title = "حالة الذكاء الاصطناعي",
                            message = buildString {
                                appendLine("مفعّل: ${availability.enabled}")
                                appendLine("مفعل بموافقة: ${availability.optedIn}")
                                appendLine("المزوّد: ${availability.providerId}")
                                appendLine("يوجد مفتاح: ${availability.hasApiKey}")
                                appendLine("سليم: ${availability.healthy}")
                                appendLine("متاح: ${availability.available}")
                                appendLine("السبب: ${availability.reason}")
                                if (availability.lastLatencyMs >= 0) {
                                    append("زمن الاستجابة: ${availability.lastLatencyMs} ملي ثانية")
                                }
                            }
                        )
                    }
                    StateBox(
                        title = "نطاق المساعد الذكي داخل التطبيق",
                        message = "المساعد الذكي هنا ليس شات عامًا. هو مقيّد بسياق TolbaPrint فقط: الطابعات، الاكتشاف، التشخيص، إعدادات الطباعة، وخدمة الويب المحلية."
                    )
                }

                SectionCard(title = "وحدة الويب المحلية", icon = Icons.Rounded.SettingsEthernet) {
                    SettingsToggleRow(
                        "تفعيل خدمة الويب المحلية",
                        "متوقفة افتراضيًا. شغّلها فقط عند الحاجة.",
                        localWebEnabled.value
                    ) { localWebEnabled.value = it }
                    OutlinedTextField(
                        value = localWebPort.value,
                        onValueChange = { localWebPort.value = it },
                        label = { Text("منفذ الخدمة") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    )
                    SettingsToggleRow(
                        "طلب الاقتران/الجلسة",
                        "موصى به عند الوصول من الهاتف أو أي جهاز على الشبكة المحلية.",
                        localWebPairing.value
                    ) { localWebPairing.value = it }
                    StateBox(
                        title = "وقت التشغيل",
                        message = buildString {
                            appendLine("يعمل الآن: ${webRuntimeState.running}")
                            appendLine("مفعّل: ${webRuntimeState.enabled}")
                            appendLine("المنفذ: ${webRuntimeState.port}")
                            appendLine("الجلسات النشطة: ${webRuntimeState.activeSessions}")
                            if (webRuntimeState.pairingCode.isNotBlank()) {
                                appendLine("رمز الاقتران: ${webRuntimeState.pairingCode}")
                            }
                            appendLine("رابط وحدة التحكم المقترح: $webConsoleHintUrl")
                            if (webRuntimeState.lastError.isNotBlank()) {
                                append("آخر خطأ: ${webRuntimeState.lastError}")
                            }
                        }
                    )
                }

                SectionCard(title = "الأمان والخصوصية", icon = Icons.Rounded.Security) {
                    SettingsToggleRow("قفل الحقول الحساسة", "حماية بيانات اعتماد الطابعات داخل الواجهة", securityLock.value) { securityLock.value = it }
                    SettingsToggleRow("سجلات خصوصية", "الاحتفاظ بسجلات تشخيص منقحة", privacyLog.value) { privacyLog.value = it }
                    SettingsToggleRow("مهام تعمل بالمقدمة", "تشغيل المهام المهمة مع دورة حياة مرئية", foreground.value) { foreground.value = it }
                    SettingsToggleRow("السماح بشهادات IPP موقعة ذاتيًا", "لتوافق الطابعات التي تستخدم HTTPS بشهادة غير موثوقة — يعطّل التحقق من الشهادات (غير مستحسن)", ippSelfSignedTls.value) { ippSelfSignedTls.value = it }
                }
            }

            else -> {
                SectionCard(title = "الأدوات", icon = Icons.Rounded.Build) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolActionRow("تصدير", "تصدير الطابعات", "تصدير جميع الطابعات بصيغة JSON", onExportPrinters)
                        ToolActionRow("استيراد", "استيراد الطابعات", "استيراد الطابعات من JSON", onImportPrinters)
                        ToolActionRow("نسخة احتياطية", "نسخ احتياطي كامل", "تصدير الطابعات/المهام/الإعدادات", onBackup)
                        ToolActionRow("استعادة", "استعادة نسخة احتياطية", "دمج النسخة الاحتياطية مع البيانات الحالية", onRestore)
                        ToolActionRow(
                            "خدمة النظام",
                            "فتح إعدادات طباعة أندرويد",
                            "تفعيل خدمة TolbaPrint للطباعة على مستوى النظام.",
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_PRINT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }.onFailure {
                                    context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                            }
                        )
                    }
                }
            }
        }

        FilledTonalButton(
            onClick = { onSave(buildSettings()) },
            modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp)
        ) {
            Text("حفظ الإعدادات")
        }
    }
}

@Composable
private fun PresetChooser(current: String, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        defaultPresets.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { preset ->
                    FilledTonalButton(
                        onClick = { onPick(preset.name) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(if (preset.name == current) "✓ ${preset.name}" else preset.name)
                    }
                }
                if (row.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
