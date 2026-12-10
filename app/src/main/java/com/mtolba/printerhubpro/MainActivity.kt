package com.mtolba.printerhubpro

import com.mtolba.printerhubpro.printing.isAppRefusal
import com.mtolba.printerhubpro.printing.NfcTagRow
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.mtolba.printerhubpro.printing.AndroidPrintDispatcher
import com.mtolba.printerhubpro.printing.CanonicalPreparedDocument
import com.mtolba.printerhubpro.printing.CanonicalPrintPlan
import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.PrintFlowController
import com.mtolba.printerhubpro.service.LiveStatusMonitorService
import com.mtolba.printerhubpro.service.PrintTaskService
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider
import com.mtolba.printerhubpro.ai.AiAvailabilitySnapshot
import com.mtolba.printerhubpro.ai.AiChatMessage
import com.mtolba.printerhubpro.ai.AiChatResponse
import com.mtolba.printerhubpro.ai.AiExplainResponse
import com.mtolba.printerhubpro.model.AppScreen
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.network.scanResultSentence
import com.mtolba.printerhubpro.network.sweepSentenceSuffix
import com.mtolba.printerhubpro.repo.PrinterRepository
import com.mtolba.printerhubpro.ui.screens.HealthScreen
import com.mtolba.printerhubpro.ui.screens.HomeScreen
import com.mtolba.printerhubpro.ui.screens.JobsScreen
import com.mtolba.printerhubpro.ui.screens.PrintersScreen
import com.mtolba.printerhubpro.ui.screens.PrintScreen
import com.mtolba.printerhubpro.ui.screens.PrintSetupScreen
import com.mtolba.printerhubpro.ui.screens.ScanScreen
import com.mtolba.printerhubpro.ui.screens.SettingsScreen
import com.mtolba.printerhubpro.ui.screens.InteractiveScreen
import com.mtolba.printerhubpro.ui.screens.TestLabScreen
import com.mtolba.printerhubpro.ui.screens.MoreScreen
import com.mtolba.printerhubpro.ui.screens.WebServiceScreen
import com.mtolba.printerhubpro.ui.screens.HelpSupportScreen
import com.mtolba.printerhubpro.ui.screens.AboutSystemScreen
import com.mtolba.printerhubpro.ui.screens.AlertsScreen
import com.mtolba.printerhubpro.ui.screens.WelcomeSetupScreen
import com.mtolba.printerhubpro.ui.screens.ChooseFileScreen
import com.mtolba.printerhubpro.ui.screens.PreviewScreen
import com.mtolba.printerhubpro.ui.screens.ChoosePrinterScreen
import com.mtolba.printerhubpro.ui.screens.ConfirmPrintScreen
import com.mtolba.printerhubpro.ui.screens.LiveJobScreen
import com.mtolba.printerhubpro.ui.screens.DiagnosticsScreen
import com.mtolba.printerhubpro.ui.screens.PrinterDetailsScreen
import com.mtolba.printerhubpro.ui.screens.SplashScreen
import com.mtolba.printerhubpro.ui.screens.OnboardingScreen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.IconButton
import com.mtolba.printerhubpro.ui.theme.TolbaPrintTheme
import com.mtolba.printerhubpro.ui.components.TolbaPrintLogo
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Scanner
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLDecoder

data class UsbTarget(
    val vendorId: Int,
    val productId: Int,
    val deviceId: Int?
)

fun extractUsbTarget(printer: PrinterDevice): UsbTarget? {
    val raw = listOf(printer.connectionAddress, printer.notes, printer.lastStatusDetails).joinToString(" ")
    val match = Regex("usb:(\\d+):(\\d+):(\\d+)").find(raw) ?: return null
    return UsbTarget(
        vendorId = match.groupValues[1].toIntOrNull() ?: return null,
        productId = match.groupValues[2].toIntOrNull() ?: return null,
        deviceId = match.groupValues[3].toIntOrNull()
    )
}

fun requiresLocationServicesForDiscovery(): Boolean = Build.VERSION.SDK_INT in Build.VERSION_CODES.Q..Build.VERSION_CODES.S_V2

fun PrinterDevice.isBluetoothPrinter(): Boolean {
    return connectionType.contains("Bluetooth", true) || discoveryChannels.contains("BLUETOOTH", true)
}

fun requiredBluetoothPrintPermissions(): List<String> = buildList {
    if (Build.VERSION.SDK_INT >= 31) {
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_SCAN)
    }
}

fun PrinterDevice.isUsbPrinter(): Boolean {
    return connectionType.contains("USB", true) || discoveryChannels.contains("USB", true)
}

fun requiredDiscoveryPermissions(settings: AppSettings): List<String> = buildList {
    if (settings.lanDiscoveryEnabled || settings.mdnsEnabled) {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
    }
    if (settings.bluetoothDiscoveryEnabled) {
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }
}

fun discoveryPermissionLabel(permission: String): String = when (permission) {
    Manifest.permission.ACCESS_FINE_LOCATION -> "الموقع الدقيق: مطلوب لاكتشاف الواي فاي المباشر وبعض مسارات اكتشاف الشبكة."
    Manifest.permission.ACCESS_COARSE_LOCATION -> "الموقع التقريبي: مطلوب لاكتشاف الواي فاي المباشر في إصدارات أندرويد الحديثة."
    Manifest.permission.NEARBY_WIFI_DEVICES -> "أجهزة الواي فاي القريبة: مطلوب لاكتشاف الواي فاي المباشر في إصدارات أندرويد الحديثة."
    Manifest.permission.BLUETOOTH_SCAN -> "مسح بلوتوث: مطلوب لاكتشاف أجهزة الطباعة عبر بلوتوث."
    Manifest.permission.BLUETOOTH_CONNECT -> "اتصال بلوتوث: مطلوب للاتصال بأجهزة الطباعة عبر بلوتوث."
    else -> permission
}

fun screenTitle(screen: AppScreen): String = when (screen) {
    AppScreen.WELCOME -> "التهيئة"
    AppScreen.HOME -> "TolbaPrint"
    AppScreen.PRINTERS -> "ملفات الطابعات"
    AppScreen.HEALTH -> "الحالة"
    AppScreen.TEST -> "مختبر الاختبار"
    AppScreen.SCAN -> "الاكتشاف"
    AppScreen.PRINT -> "الطباعة"
    AppScreen.PRINT_SETUP -> "إعداد الطباعة"
    AppScreen.JOBS -> "المهام"
    AppScreen.SETTINGS -> "الإعدادات"
    AppScreen.MORE -> "المزيد"
    AppScreen.WEB_SERVICE -> "خدمة الويب"
    AppScreen.HELP -> "المساعدة"
    AppScreen.ABOUT -> "حول التطبيق"
    AppScreen.ALERTS -> "التنبيهات"
    AppScreen.INTERACTIVE -> "تفاعلي"
    else -> screen.label
}

fun screenSubtitle(screen: AppScreen): String = when (screen) {
    AppScreen.WELCOME -> "تهيئة أولية سريعة مع شرح الأذونات وربطها بوظائف فعلية."
    AppScreen.HOME -> "ابدأ من لوحة بسيطة ثم افتح الأداة التي تحتاجها مباشرة."
    AppScreen.PRINTERS -> "إدارة الهوية والتحقق والافتراضيات والتشخيص لكل طابعة."
    AppScreen.HEALTH -> "متابعة الوصول والحالة والورق والمواد الاستهلاكية."
    AppScreen.TEST -> "تشغيل اختبارات عملية وإنشاء تقارير استكشاف الأعطال."
    AppScreen.SCAN -> "اكتشاف الأجهزة على الشبكة وحفظ الطابعات الحقيقية."
    AppScreen.PRINT -> "اختر الملفات والطابعة ثم اطبع أو افتح الإعدادات."
    AppScreen.PRINT_SETUP -> "عاين الصفحات، تحقق من الخيارات، وأرسل خطة طباعة موثوقة."
    AppScreen.JOBS -> "راجع نتائج دورة حياة المهام وصدّر سجل الطباعة."
    AppScreen.SETTINGS -> "التحكم في سلوك التطبيق وإعدادات التكامل."
    AppScreen.MORE -> "وصول سريع للشاشات الإدارية والتشخيصية والمساعدة."
    AppScreen.WEB_SERVICE -> "إدارة خدمة الويب المحلية والجلسات وروابط التحكم."
    AppScreen.HELP -> "إرشادات تشغيل سريعة وحلول مباشرة للمشكلات الشائعة."
    AppScreen.ABOUT -> "معلومات الإصدار وحالة المحرك والمكونات."
    AppScreen.ALERTS -> "تنبيهات مبنية على بيانات فعلية من المهام والطابعات."
    AppScreen.INTERACTIVE -> "تشخيصات تفاعلية ومساعدة موجهة."
    else -> ""
}

fun String.toArabicPageRange(): String {
    return if (equals("All", ignoreCase = true)) "الكل" else this
}

@OptIn(ExperimentalMaterial3Api::class)
/**
 * 11.8: what the person is told about a submission. A job the app refused itself is said as a refusal,
 * because "فشل: ..." tells them the printer went wrong when nothing was ever sent.
 *
 * The refusal sentence carries no reason, and that is deliberate. The message on a refusal is a bare key
 * (SCALING_UNSUPPORTED, DOCUMENT_UNREADABLE, ...), worded by the screen that owns the word table, and this
 * toast is the one surface with no table behind it. Joining a prefix to that message would put the key in
 * front of the person, which is the defect these rows are about. A real failure keeps its own sentence and
 * its own message, because a failure's message is still a sentence.
 */
internal fun submissionToastText(result: Result<*>, sent: String, refused: String): String {
    val error = result.exceptionOrNull()
    return when {
        result.isSuccess -> sent
        error.isAppRefusal() -> refused
        else -> "فشل: ${error?.message}"
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var repo: PrinterRepository
    private val incomingUrisFlow = MutableStateFlow<List<Uri>>(emptyList())
    private val usbGate by lazy(LazyThreadSafetyMode.NONE) { UsbPermissionGate(this) }

    /** The words the user reads for a USB access result. The gate itself shows nothing. */
    private fun usbResultMessage(result: UsbPermissionResult): String = when (result) {
        is UsbPermissionResult.Denied -> "لم يتم منح إذن USB. أعد توصيل الطابعة أو وافق على الإذن ثم حاول مرة أخرى."
        is UsbPermissionResult.Unavailable -> when (result.code) {
            UsbPermissionGate.CODE_NO_TARGET -> "تعذر تحديد هدف طابعة USB. أعد اكتشافها من شاشة الفحص."
            UsbPermissionGate.CODE_HOST_UNAVAILABLE -> "مضيف USB غير متاح على هذا الجهاز."
            UsbPermissionGate.CODE_NOT_CONNECTED -> "طابعة USB غير متصلة حاليًا. قم بتوصيلها ثم أعد المحاولة."
            else -> "تم إلغاء طلب إذن USB."
        }
        else -> ""
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (isNfcIntent(intent)) {
            val nfcPrinter = parseNfcPrinter(intent)
            if (nfcPrinter != null) {
                lifecycleScope.launch {
                    repo.savePrinter(nfcPrinter)
                    toast("تم التقاط ملف الطابعة عبر NFC.")
                    // §51.29: the tap is done once the row is saved. The probe runs after it, so a
                    // tag that hangs cannot hold the screen, and the row carries no capability claim
                    // while the probe is in flight.
                    launch {
                        val saved = runCatching {
                            repo.printers.first().firstOrNull { it.id == nfcPrinter.id }
                        }.getOrNull()
                        if (saved != null) {
                            val settings = runCatching { repo.settings.first() }.getOrDefault(AppSettings())
                            val probe = runCatching {
                                withContext(Dispatchers.IO) { repo.testPrinter(saved, settings) }
                            }
                            val failure = probe.exceptionOrNull()
                            if (failure != null) {
                                // The row keeps the address it was saved with, and says the probe
                                // failed instead of looking merely untested.
                                runCatching {
                                    repo.savePrinter(
                                        saved.copy(
                                            lastStatusDetails = listOf(
                                                saved.lastStatusDetails,
                                                "NFC probe failed: " +
                                                    (failure.message ?: failure.javaClass.simpleName)
                                            ).filter { it.isNotBlank() }.joinToString("\n")
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        val list = mutableListOf<Uri>()
        when (intent.action) {
            QuickPrintWidgetProvider.ACTION_QUICK_PRINT -> {
                toast("اختصار الطباعة السريعة جاهز.")
            }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (uri != null) list += uri
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                if (uris != null) list += uris
            }
            Intent.ACTION_VIEW -> {
                intent.data?.let { list += it }
            }
        }
        if (list.isNotEmpty()) incomingUrisFlow.value = list
    }

    private fun isNfcIntent(intent: Intent): Boolean {
        return intent.action == android.nfc.NfcAdapter.ACTION_TAG_DISCOVERED ||
            intent.action == android.nfc.NfcAdapter.ACTION_NDEF_DISCOVERED ||
            intent.action == android.nfc.NfcAdapter.ACTION_TECH_DISCOVERED
    }

    private fun parseNfcPrinter(intent: Intent): PrinterDevice? {
        val data = intent.data ?: return null
        if (!data.toString().startsWith("tolbaprint://printer", true)) return null
        val ip = data.getQueryParameter("ip").orEmpty()
        val name = data.getQueryParameter("name").orEmpty().ifBlank { "طابعة NFC" }
        val channel = data.getQueryParameter("channel").orEmpty().ifBlank { "NFC" }
        val endpoint = data.getQueryParameter("endpoint").orEmpty()
        val source = data.getQueryParameter("source").orEmpty()
        val decodedName = runCatching { URLDecoder.decode(name, Charsets.UTF_8.name()) }.getOrDefault(name)
        
        // If no IP is provided, treat as a Notice/Incomplete profile
        val isNotice = ip.isBlank() || ip == "0.0.0.0"

        return NfcTagRow.from(
            ip = ip,
            name = decodedName,
            channel = channel,
            endpoint = endpoint,
            source = source,
            healthSummary = if (isNotice) "ملف NFC غير مكتمل" else "تم اكتشاف ملف NFC",
            statusDetails = "القناة: $channel | نقطة الاتصال: ${endpoint.ifBlank { "-" }}"
        )
    }

    private fun tryTakePermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
    }

    private fun copyText(label: String, value: String, successMessage: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        toast(successMessage)
    }

    private fun openPrinterWeb(printer: PrinterDevice) {
        val url = printer.catalogProductUrl.ifBlank {
            printer.webUrl.ifBlank {
                if (printer.webSupported) "http://${printer.ip}" else ""
            }
        }
        if (url.isBlank()) {
            toast("لا توجد صفحة ويب أو كتالوج متاح لهذه الطابعة.")
            return
        }
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun isBluetoothEnabled(): Boolean {
        return runCatching { BluetoothAdapter.getDefaultAdapter()?.isEnabled == true }.getOrDefault(false)
    }

    private fun areLocationServicesEnabled(): Boolean {
        val manager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { manager.isLocationEnabled }.getOrDefault(false)
        } else {
            runCatching {
                manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(false)
        }
    }

    private fun openAppSettings() {
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)
            )
        )
    }

    private fun openBluetoothAccess() {
        runCatching {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }.getOrElse {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }

    private fun openLocationAccess() {
        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    }

    private fun hasBluetoothPrintPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (forwardExternalDocumentIntent(intent)) {
            finish()
            return
        }
        repo = PrinterRepository(applicationContext)
        usbGate.register()
        handleIncomingIntent(intent)
        startLiveMonitoringService()

        setContent {
            val printers by repo.printers.collectAsState(initial = emptyList())
            val jobs by repo.jobs.collectAsState(initial = emptyList())
            val settings by repo.settings.collectAsState(initial = AppSettings())
            val sharedUris by incomingUrisFlow.collectAsState()

            // 50.51: one place decides where a launch shortcut lands, so a new shortcut cannot quietly open the splash
            // and be counted as wired. See InitialScreen for what each action maps to and why.
            var currentScreen by remember { mutableStateOf(InitialScreen.forAction(intent?.action)) }
            var selectedPrinter by remember { mutableStateOf<PrinterDevice?>(null) }
            var scanResults by remember { mutableStateOf<List<PrinterDevice>>(emptyList()) }
            var scanning by remember { mutableStateOf(false) }
            var scanError by remember { mutableStateOf("") }
            var pendingExportText by remember { mutableStateOf<String?>(null) }
            var pendingExportName by remember { mutableStateOf("tolbaprint_export.txt") }
            var pendingImportKind by remember { mutableStateOf("") }
            var printInProgress by remember { mutableStateOf(false) }
            var showLaunchOverlay by remember { mutableStateOf(true) }
            var pendingScanSettings by remember { mutableStateOf<AppSettings?>(null) }
            var permissionMessage by remember { mutableStateOf("") }
            var pendingPrinterAction by remember { mutableStateOf<(() -> Unit)?>(null) }
            // 42.4: the sweep notice, obtained once and refreshed whenever a scan was refused for
            // want of it. A blank notice is a failure, never permission to scan.
            var scanNoticeText by remember { mutableStateOf("") }
            var scanNoticeFailure by remember { mutableStateOf("") }
            fun refreshScanNotice() {
                runCatching { repo.getNetworkTrust() }.onSuccess { trust ->
                    val notice = (trust["scanNotice"] as? String).orEmpty()
                    scanNoticeText = notice
                    scanNoticeFailure = if (notice.isBlank()) "TRUST_FAILED" else ""
                }.onFailure { error ->
                    android.util.Log.e("MainActivity", "network trust unavailable: ${error.message}")
                    scanNoticeText = ""
                    scanNoticeFailure = "ENGINE_UNAVAILABLE"
                }
            }
            LaunchedEffect(Unit) { refreshScanNotice() }
            var webRuntimeState by remember { mutableStateOf(repo.localWebServiceState()) }
            var webConsoleHintUrl by remember { mutableStateOf(repo.localWebConsoleHintUrl()) }
            var aiAvailabilityState by remember { mutableStateOf<AiAvailabilitySnapshot?>(null) }
            var aiExplainResponse by remember { mutableStateOf<AiExplainResponse?>(null) }
            var aiExplainLoading by remember { mutableStateOf(false) }
            var aiChatLoading by remember { mutableStateOf(false) }
            var aiChatHistory by remember { mutableStateOf<List<AiChatMessage>>(emptyList()) }
            var aiLastChatResponse by remember { mutableStateOf<AiChatResponse?>(null) }
            var aiKeyPreview by remember { mutableStateOf(repo.aiMaskedKeyPreview(settings.aiProviderId.ifBlank { "deepseek" })) }
            val packageInfo = remember {
                runCatching {
                    if (Build.VERSION.SDK_INT >= 33) {
                        packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        packageManager.getPackageInfo(packageName, 0)
                    }
                }.getOrNull()
            }
            val appVersionName = packageInfo?.versionName ?: "unknown"
            val appVersionCode = packageInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
            val scope = rememberCoroutineScope()
            val printFlowController = remember { PrintFlowController(selectedPrinter, settings) }

            LaunchedEffect(Unit) {
                delay(2100)
                showLaunchOverlay = false
                if (currentScreen == AppScreen.SPLASH) {
                    if (!settings.hasSeenOnboarding) {
                        currentScreen = AppScreen.ONBOARDING
                    } else {
                        currentScreen = AppScreen.HOME
                    }
                }
            }

            LaunchedEffect(
                settings.localWebServiceEnabled,
                settings.localWebServicePort,
                settings.localWebServicePairingRequired,
                settings.aiEnabled,
                settings.aiProviderId,
                settings.aiTimeoutMs,
                settings.aiRetryCount
            ) {
                webRuntimeState = repo.localWebServiceState()
                webConsoleHintUrl = repo.localWebConsoleHintUrl(webRuntimeState.port)
                aiKeyPreview = repo.aiMaskedKeyPreview(settings.aiProviderId.ifBlank { "deepseek" })
                aiAvailabilityState = withContext(Dispatchers.IO) { repo.checkAiAvailability(settings) }
            }

            LaunchedEffect(settings) {
                printFlowController.updateSettings(settings)
            }

            LaunchedEffect(selectedPrinter?.id) {
                aiExplainResponse = null
                aiLastChatResponse = null
                aiChatHistory = emptyList()
                printFlowController.selectPrinter(selectedPrinter)
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                toast(if (granted) "تم منح إذن الإشعارات لمهام الطباعة الأمامية." else "إذن الإشعارات ما زال غير متاح.")
            }

            val printerPermissionsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grantResults ->
                val denied = grantResults.filterValues { !it }.keys.toList()
                val action = pendingPrinterAction
                pendingPrinterAction = null
                if (denied.isEmpty()) {
                    action?.invoke()
                } else {
                    toast("بعض أذونات الطباعة المطلوبة ما زالت مرفوضة: ${denied.joinToString()}")
                }
            }

            val permissionsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grantResults ->
                val denied = grantResults.filterValues { !it }.keys.toList()
                permissionMessage = if (denied.isEmpty()) "" else denied.joinToString("\n") { discoveryPermissionLabel(it) }
                val queued = pendingScanSettings
                pendingScanSettings = null
                if (queued != null && denied.isEmpty()) {
                    if (queued.wifiDirectEnabled && requiresLocationServicesForDiscovery() && !areLocationServicesEnabled()) {
                        scanError = "اكتشاف الواي فاي المباشر يتطلب تفعيل خدمات الموقع في الجهاز."
                        toast("فعّل خدمات الموقع ثم أعد الاكتشاف.")
                    } else if (queued.bluetoothDiscoveryEnabled && !isBluetoothEnabled()) {
                        scanError = "اكتشاف البلوتوث مفعّل لكن البلوتوث مغلق. قم بتشغيله ثم أعد المحاولة."
                        toast("فعّل البلوتوث ثم أعد الاكتشاف.")
                    } else {
                        scope.launch {
                            scanning = true
                            scanError = ""
                            runCatching {
                                withContext(Dispatchers.IO) { repo.scanNow(queued) }
                            }.onSuccess {
                                scanResults = it
                                // Notices are not devices, and a truncated sweep is not a finished
                                // answer: the sentence says both, and carries no number for notices.
                                toast(scanResultSentence(it, repo.lastSweepReport))
                            }.onFailure {
                                scanError = it.message ?: "خطأ غير معروف"
                            }
                            scanning = false
                        }
                    }
                } else if (denied.isNotEmpty()) {
                    scanError = "بعض أذونات الاكتشاف ما زالت مرفوضة:\n$permissionMessage"
                    toast("امنح أذونات الاكتشاف ثم أعد المحاولة.")
                } else {
                    toast("بيئة الاكتشاف جاهزة.")
                }
            }

            fun performScan(scanSettings: AppSettings) {
                scope.launch {
                    scanning = true
                    scanError = ""
                    android.util.Log.d("MainActivity", "Scan starting with settings: LAN=${scanSettings.lanDiscoveryEnabled}, mDNS=${scanSettings.mdnsEnabled}, WiFiDirect=${scanSettings.wifiDirectEnabled}")
                    runCatching {
                        android.util.Log.d("MainActivity", "Calling repo.scanNow()...")
                        val results = withContext(Dispatchers.IO) { 
                            repo.scanNow(scanSettings)
                        }
                        android.util.Log.d("MainActivity", "Scan completed successfully with ${results.size} candidates")
                        results
                    }.onSuccess { results ->
                        android.util.Log.d("MainActivity", "Updating scanResults with ${results.size} items")
                        try {
                            scanResults = results
                            // 42.4/H9: a sweep that stopped early must say so, not look like an empty network.
                            val sweepSuffix = sweepSentenceSuffix(repo.lastSweepReport)
                            if (sweepSuffix.isNotBlank()) toast(sweepSuffix.trim())
                            android.util.Log.d("MainActivity", "scanResults state updated successfully")
                        } catch (e: Exception) {
                            android.util.Log.e("MainActivity", "CRASH: Failed to update UI state with scan results", e)
                            scanError = "تعذر تحديث نتائج الفحص في الواجهة: ${e.message}"
                        }
                    }.onFailure { error ->
                        android.util.Log.e("MainActivity", "CRASH: Scan failed", error)
                        scanError = error.message ?: "خطأ غير معروف أثناء الفحص"
                    }
                    scanning = false
                }
            }

            fun ensureNotificationPermission(): Boolean {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                    return true
                }
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                toast("امنح إذن الإشعارات حتى تعمل مهام الطباعة الأمامية بشكل موثوق.")
                return false
            }

            fun ensurePrinterReady(printer: PrinterDevice, onReady: () -> Unit) {
                if (printer.isBluetoothPrinter()) {
                    if (!isBluetoothEnabled()) {
                        toast("هذه الطابعة تعمل عبر البلوتوث. فعّل البلوتوث أولًا.")
                        openBluetoothAccess()
                        return
                    }
                    if (!hasBluetoothPrintPermissions()) {
                        pendingPrinterAction = onReady
                        printerPermissionsLauncher.launch(requiredBluetoothPrintPermissions().toTypedArray())
                        return
                    }
                }
                if (printer.isUsbPrinter()) {
                    lifecycleScope.launch {
                        val result = usbGate.ensure(printer)
                        if (result.isReady) onReady() else toast(usbResultMessage(result))
                    }
                    return
                }
                onReady()
            }

            fun ensurePrintersReady(printersToCheck: List<PrinterDevice>, onReady: () -> Unit) {
                // Every USB printer is asked, one after another, not just the first. Bluetooth access is
                // app-wide, so one Bluetooth printer stands for all of them.
                val bluetoothTarget = printersToCheck.firstOrNull { it.isBluetoothPrinter() }
                val afterUsb = {
                    if (bluetoothTarget == null) onReady() else ensurePrinterReady(bluetoothTarget, onReady)
                }
                if (printersToCheck.none { it.isUsbPrinter() }) {
                    afterUsb()
                } else {
                    lifecycleScope.launch {
                        val result = usbGate.ensureAll(printersToCheck)
                        if (result.isReady) afterUsb() else toast(usbResultMessage(result))
                    }
                }
            }

            fun resolveQuickPrinter(): PrinterDevice? {
                return printers.firstOrNull { it.id == settings.lastPrinterId }
                    ?: printers.firstOrNull { it.isDefault }
                    ?: printers.firstOrNull { it.isFavorite }
                    ?: printers.firstOrNull()
            }

            fun ensureDiscoveryEnvironment(scanSettings: AppSettings, autoScanOnReady: Boolean) {
                val denied = requiredDiscoveryPermissions(scanSettings).filter {
                    ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED
                }
                if (denied.isNotEmpty()) {
                    pendingScanSettings = scanSettings.takeIf { autoScanOnReady }
                    permissionMessage = denied.joinToString("\n") { discoveryPermissionLabel(it) }
                    scanError = "قبل الاكتشاف، امنح الأذونات المطلوبة:\n$permissionMessage"
                    permissionsLauncher.launch(denied.toTypedArray())
                    return
                }

                if (scanSettings.wifiDirectEnabled && requiresLocationServicesForDiscovery() && !areLocationServicesEnabled()) {
                    pendingScanSettings = null
                    scanError = "اكتشاف الواي فاي المباشر يتطلب تفعيل خدمات الموقع في الجهاز."
                    toast("فعّل خدمات الموقع ثم أعد الاكتشاف.")
                    return
                }

                if (scanSettings.bluetoothDiscoveryEnabled && !isBluetoothEnabled()) {
                    pendingScanSettings = null
                    scanError = "اكتشاف البلوتوث مفعّل لكن البلوتوث مغلق. قم بتشغيله ثم أعد المحاولة."
                    toast("فعّل البلوتوث ثم أعد الاكتشاف.")
                    return
                }

                pendingScanSettings = null
                permissionMessage = ""
                if (autoScanOnReady) {
                    performScan(scanSettings)
                } else {
                    scanError = ""
                    toast("بيئة الاكتشاف جاهزة.")
                }
            }

            fun startDiscovery(scanSettings: AppSettings) {
                ensureDiscoveryEnvironment(scanSettings, autoScanOnReady = true)
            }

            val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                uri?.let {
                    tryTakePermission(it)
                    incomingUrisFlow.value = listOf(it)
                    currentScreen = AppScreen.PREVIEW
                }
            }
            val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                uri?.let {
                    tryTakePermission(it)
                    incomingUrisFlow.value = listOf(it)
                    currentScreen = AppScreen.PREVIEW
                }
            }
            val filesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                uris.forEach { tryTakePermission(it) }
                incomingUrisFlow.value = uris
                if (uris.isNotEmpty()) currentScreen = AppScreen.PREVIEW
            }
            val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
                val content = pendingExportText
                if (uri != null && content != null) {
                    contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(content.toByteArray(Charsets.UTF_8))
                    }
                    toast("تم التصدير بنجاح.")
                }
                pendingExportText = null
            }
            val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                uri ?: return@rememberLauncherForActivityResult
                tryTakePermission(uri)
                scope.launch {
                    runCatching {
                        val text = withContext(Dispatchers.IO) {
                            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("تعذر قراءة الملف")
                        }
                        when (pendingImportKind) {
                            "printers" -> {
                                val count = repo.importPrintersJson(text)
                                toast("تم استيراد $count ملف طابعة.")
                            }
                            "backup" -> {
                                val restored = repo.restoreBackup(text)
                                toast("اكتملت الاستعادة: ${restored.first} طابعة و${restored.second} مهمة.")
                            }
                            else -> Unit
                        }
                    }.onFailure {
                        toast("فشل الاستيراد: ${it.message}")
                    }
                    pendingImportKind = ""
                }
            }

            LaunchedEffect(sharedUris) {
                printFlowController.loadDocuments(this@MainActivity, sharedUris)
                if (sharedUris.isNotEmpty()) currentScreen = AppScreen.PREVIEW
            }

            LaunchedEffect(printers, settings.lastPrinterId) {
                val preferred = printers.firstOrNull { it.id == settings.lastPrinterId }
                    ?: printers.firstOrNull { it.isDefault }
                    ?: printers.firstOrNull()
                if (selectedPrinter == null || printers.none { it.id == selectedPrinter?.id }) {
                    selectedPrinter = preferred
                }
            }

            fun sharePrinterInfo(printer: PrinterDevice) {
                scope.launch {
                    val text = repo.buildPrinterCardText(printer, jobs)
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }, "مشاركة بيانات الطابعة"))
                }
            }

            fun copyPrinterInfo(printer: PrinterDevice) {
                scope.launch {
                    val text = repo.buildPrinterCardText(printer, jobs)
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("بيانات الطابعة", text))
                    toast("تم نسخ بيانات الطابعة بالكامل.")
                }
            }

            fun launchGuardedPrint(task: suspend () -> Unit) {
                scope.launch {
                    if (printInProgress) {
                        toast("يوجد إرسال طباعة جارٍ بالفعل. يرجى الانتظار.")
                        return@launch
                    }
                    printInProgress = true
                    try {
                        task()
                    } finally {
                        printInProgress = false
                    }
                }
            }

            suspend fun materializeCanonicalPreparedPlan(plan: CanonicalPrintPlan): CanonicalPrintPlan {
                if (plan.preparedDocuments.isNotEmpty()) return plan
                val uris = plan.sourceUris
                if (uris.isEmpty()) return plan
                val totalPages = plan.totalPages
                val selectedPages = plan.selectedPages
                val requiresPageFiltering =
                    uris.size == 1 &&
                        totalPages > 0 &&
                        selectedPages.isNotEmpty() &&
                        !(selectedPages.size == totalPages && (1..totalPages).all { it in selectedPages })
                val prepared = withContext(Dispatchers.IO) {
                    if (requiresPageFiltering) {
                        listOfNotNull(PrintDocumentHelper.createFilteredPdfFile(this@MainActivity, uris.first(), selectedPages))
                    } else {
                        PrintDocumentHelper.buildPreparedFiles(this@MainActivity, uris)
                    }
                }
                val canonicalDocs = prepared.map { file ->
                    CanonicalPreparedDocument.fromPreparedFile(
                        file = file,
                        fromPageFiltering = requiresPageFiltering && file.tempFile != null && file.sourceUri == null
                    )
                }
                return plan.withPreparedDocuments(canonicalDocs)
            }

            fun submitCanonicalPrintPlan(plan: CanonicalPrintPlan) {
                val printer = printers.firstOrNull { it.id == plan.printerId } ?: selectedPrinter
                if (printer == null) {
                    toast("اختر طابعة قبل الطباعة.")
                    return
                }
                val submitPrint = {
                    launchGuardedPrint {
                        printFlowController.markSubmissionStarted(plan.requestId)
                        var submissionError: String? = null
                        try {
                            if (plan.limitations.isNotEmpty()) {
                                toast(plan.limitations.joinToString(" | "))
                            }
                            val preparedPlan = materializeCanonicalPreparedPlan(plan)
                            val prepared = preparedPlan.preparedFilesForSubmit()
                            if (prepared.isEmpty()) {
                                submissionError = "تعذر تجهيز المستند المحدد للطباعة."
                                toast(submissionError)
                                return@launchGuardedPrint
                            }
                            when (preparedPlan.executionPath) {
                                PrintExecutionPath.ANDROID_FRAMEWORK -> {
                                    if (prepared.size != 1) {
                                        submissionError = "مسار إطار أندرويد يدعم مستندًا مجهزًا واحدًا فقط في كل مرة. استخدم المسار المباشر للمهام متعددة الملفات."
                                        toast(submissionError)
                                        return@launchGuardedPrint
                                    }
                                    if (!ensureNotificationPermission()) {
                                        submissionError = "إذن الإشعارات مطلوب للطباعة عبر إطار أندرويد."
                                        return@launchGuardedPrint
                                    }
                                    startService(
                                        Intent(this@MainActivity, PrintTaskService::class.java)
                                            .putExtra(
                                                PrintTaskService.EXTRA_TEXT,
                                                "نافذة طباعة أندرويد: ${preparedPlan.effectivePayload.pageRange.toArabicPageRange()} / ${preparedPlan.effectivePayload.copies} نسخة"
                                            )
                                    )
                                    val frameworkAttributes = AndroidPrintDispatcher.attributesFromPayload(preparedPlan.effectivePayload)
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val file = prepared.first().tempFile
                                            if (file != null) {
                                                AndroidPrintDispatcher.printFile(
                                                    context = this@MainActivity,
                                                    file = file,
                                                    jobName = prepared.first().displayName,
                                                    attributes = frameworkAttributes,
                                                    rotationDegrees = preparedPlan.effectivePayload.rotationDegrees
                                                )
                                                file
                                            } else {
                                                AndroidPrintDispatcher.cacheAndPrintUri(
                                                    this@MainActivity,
                                                    prepared.first().sourceUri ?: error("رابط المصدر مفقود"),
                                                    prepared.first().displayName,
                                                    frameworkAttributes,
                                                    preparedPlan.effectivePayload.rotationDegrees
                                                ).getOrThrow()
                                            }
                                        }
                                    }
                                    stopService(Intent(this@MainActivity, PrintTaskService::class.java))
                                    submissionError = result.exceptionOrNull()?.message
                                    toast(if (result.isSuccess) "تم فتح إطار طباعة أندرويد." else "فشلت الطباعة: $submissionError")
                                }
                                PrintExecutionPath.DIRECT_BACKEND, PrintExecutionPath.ANDROID_PRINT_SERVICE -> {
                                    val strictSettings = settings.copy(vendorFallbackEnabled = false)
                                    val result = runCatching {
                                        withContext(Dispatchers.IO) {
                                            repo.submitCanonicalPrintPlan(
                                                printer = printer,
                                                plan = preparedPlan,
                                                currentSettings = strictSettings
                                            )
                                        }
                                    }.getOrElse { Result.failure(it) }
                                    submissionError = result.exceptionOrNull()?.message
                                    toast(if (result.isSuccess) "تم إرسال مهمة الطباعة." else "فشلت الطباعة: $submissionError")
                                }
                            }
                        } finally {
                            printFlowController.markSubmissionCompleted(plan.requestId, submissionError)
                        }
                    }
                }
                if (plan.executionPath == PrintExecutionPath.ANDROID_FRAMEWORK) {
                    submitPrint()
                } else {
                    ensurePrinterReady(printer, submitPrint)
                }
            }

            val primaryScreens = remember { listOf(AppScreen.HOME, AppScreen.PRINTERS, AppScreen.CHOOSE_FILE, AppScreen.JOBS, AppScreen.MORE) }
            val printFlowScreens = listOf(AppScreen.CHOOSE_FILE, AppScreen.PREVIEW, AppScreen.CHOOSE_PRINTER, AppScreen.CONFIRM_PRINT, AppScreen.LIVE_JOB, AppScreen.DIAGNOSTICS, AppScreen.PRINT, AppScreen.PRINT_SETUP)
            val isMainUiVisible = currentScreen !in listOf(AppScreen.SPLASH, AppScreen.ONBOARDING, AppScreen.WELCOME)

            TolbaPrintTheme(darkTheme = settings.darkMode, dynamicColor = false) {
                Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            if (isMainUiVisible) {
                TolbaPrintTopBar(
                    currentScreen = currentScreen,
                    isPrimary = currentScreen in primaryScreens,
                    advancedMode = settings.expertMode,
                    onGoHome = { currentScreen = AppScreen.HOME },
                    onToggleMode = {
                        scope.launch {
                            repo.saveSettings(settings.copy(expertMode = !settings.expertMode))
                        }
                    },
                    onOpenHelp = { currentScreen = AppScreen.HELP },
                    onOpenSearch = { currentScreen = AppScreen.SCAN }
                )
            }
        },
        bottomBar = {
            if (isMainUiVisible) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.95f),
                    tonalElevation = 8.dp
                ) {
                                primaryScreens.forEach { screen ->
                                    NavigationBarItem(
                                        selected = currentScreen == screen || (screen == AppScreen.CHOOSE_FILE && currentScreen in printFlowScreens),
                                        onClick = { currentScreen = screen },
                                        icon = { AppBottomBarIcon(screen) },
                                        label = { Text(if (screen == AppScreen.CHOOSE_FILE) "طباعة" else screen.label) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                                    )
                                )
                            }
                        }
                    }
                }
            ) { padding ->
                Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(12.dp)
                    ) {
                        AnimatedContent(
                            targetState = currentScreen,
                            transitionSpec = {
                                val forward = targetState.ordinal >= initialState.ordinal
                                val inOffset: (Int) -> Int = { full -> if (forward) full / 8 else -full / 8 }
                                val outOffset: (Int) -> Int = { full -> if (forward) -full / 10 else full / 10 }
                                (fadeIn(animationSpec = tween(320)) + slideInHorizontally(animationSpec = tween(320), initialOffsetX = inOffset))
                                    .togetherWith(
                                        fadeOut(animationSpec = tween(220)) + slideOutHorizontally(animationSpec = tween(220), targetOffsetX = outOffset)
                                    ).using(SizeTransform(clip = false))
                            },
                            label = "screen_transition"
                        ) { visibleScreen ->
                        when (visibleScreen) {
                            AppScreen.SPLASH -> SplashScreen()
                            AppScreen.ONBOARDING -> OnboardingScreen(onFinish = {
                                scope.launch {
                                    repo.saveSettings(settings.copy(hasSeenOnboarding = true))
                                    currentScreen = AppScreen.HOME
                                }
                            })
                            AppScreen.HOME -> HomeScreen(
                                printers = printers,
                                jobs = jobs,
                                settings = settings,
                                onNavigate = { currentScreen = it },
                                onFavorite = { id -> scope.launch { repo.toggleFavorite(id) } },
                                onOpenDefault = {
                                    selectedPrinter = it
                                    currentScreen = AppScreen.PRINTERS
                                }
                            )

                            AppScreen.PRINTERS -> PrintersScreen(
                                printers = printers,
                                onSelectPrinter = { 
                                    selectedPrinter = it
                                    currentScreen = AppScreen.PRINTER_DETAILS
                                },
                                onNavigateScan = { currentScreen = AppScreen.SCAN }
                            )

                            // New Print Flow Stubs
                            AppScreen.CHOOSE_FILE -> ChooseFileScreen(
                                sharedUris = sharedUris,
                                onPickPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
                                onPickImage = { imagePicker.launch(arrayOf("image/*")) },
                                onPickFiles = { filesPicker.launch(arrayOf("*/*")) },
                                onNavigateNext = { currentScreen = AppScreen.PREVIEW },
                                onCancel = { currentScreen = AppScreen.HOME }
                            )
                            AppScreen.PREVIEW -> PreviewScreen(
                                sharedUris = sharedUris,
                                controller = printFlowController,
                                onClearUris = {
                                    // There is no setSharedUris exposed right now, but we'll mock clearing by just popping screen
                                },
                                onNavigateNext = { currentScreen = AppScreen.CHOOSE_PRINTER },
                                onBack = { currentScreen = AppScreen.CHOOSE_FILE }
                            )
                            AppScreen.CHOOSE_PRINTER -> ChoosePrinterScreen(
                                printers = printers,
                                selectedPrinter = selectedPrinter,
                                onSelectPrinter = { selectedPrinter = it },
                                onNavigateNext = { currentScreen = AppScreen.PRINT_SETUP },
                                onBack = { currentScreen = AppScreen.PREVIEW },
                                onNavigateScan = { currentScreen = AppScreen.SCAN }
                            )
                            AppScreen.CONFIRM_PRINT -> ConfirmPrintScreen(
                                controller = printFlowController,
                                onSubmitPrint = { plan -> 
                                    // 30.2 stage B: this button is the human's answer to the plan it shows.
                                    submitCanonicalPrintPlan(plan.copy(confirmed = true))
                                    currentScreen = AppScreen.LIVE_JOB
                                },
                                onBack = { currentScreen = AppScreen.PRINT_SETUP }
                            )
                            AppScreen.LIVE_JOB -> LiveJobScreen(
                                controller = printFlowController,
                                onNavigateHome = { currentScreen = AppScreen.HOME },
                                onRetry = { currentScreen = AppScreen.CONFIRM_PRINT }
                            )
                            AppScreen.DIAGNOSTICS -> DiagnosticsScreen(
                                printers = printers,
                                selectedPrinter = selectedPrinter,
                                onSelectPrinter = { selectedPrinter = it },
                                onTestPrinter = { printer ->
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) { repo.testPrinter(printer, settings) }
                                        toast("تم التحديث: ${result.summary}")
                                    }
                                },
                                onPrintTestPage = { printer ->
                                    ensurePrinterReady(printer) {
                                        launchGuardedPrint {
                                            val result = withContext(Dispatchers.IO) { repo.printTestPage(printer, settings) }
                                            toast(if (result.isSuccess) "تم الإرسال." else "فشل: ${result.exceptionOrNull()?.message}")
                                        }
                                    }
                                },
                                onBack = { currentScreen = AppScreen.HOME }
                            )
                            AppScreen.PRINTER_DETAILS -> PrinterDetailsScreen(
                                printer = selectedPrinter,
                                onSetDefault = { id -> 
                                    scope.launch { 
                                        repo.setDefaultPrinter(id)
                                        toast("تم تعيين الطابعة كافتراضية")
                                    } 
                                },
                                onDeletePrinter = { id ->
                                    scope.launch {
                                        repo.deletePrinter(id)
                                        toast("تم حذف الطابعة")
                                    }
                                },
                                onSavePrinter = { printer ->
                                    scope.launch {
                                        repo.savePrinter(printer)
                                        selectedPrinter = printer
                                        toast("تم تحديث معلومات الطابعة")
                                    }
                                },
                                onBack = { currentScreen = AppScreen.PRINTERS }
                            )
                            AppScreen.HISTORY -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("سجل المهام (قريباً)") }
                            AppScreen.SAVED_PRINTERS -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("الطابعات المحفوظة (قريباً)") }
                            AppScreen.ADD_PRINTER -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("إضافة طابعة (قريباً)") }

                            AppScreen.HEALTH -> HealthScreen(
                                printers = printers,
                                selectedPrinter = selectedPrinter,
                                expertMode = settings.expertMode,
                                onSelectPrinter = { selectedPrinter = it },
                                onToggleFavorite = { id -> scope.launch { repo.toggleFavorite(id) } },
                                onRefreshPrinter = { printer ->
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) { repo.testPrinter(printer, settings) }
                                        toast("تم تحديث الحالة: ${result.summary}")
                                    }
                                },
                                onRefreshAll = {
                                    scope.launch {
                                        val count = withContext(Dispatchers.IO) { repo.refreshAllPrinters(printers, settings) }
                                        toast("تم تحديث $count ملف طابعة.")
                                    }
                                },
                                onOpenWeb = { openPrinterWeb(it) }
                            )

                            AppScreen.TEST -> TestLabScreen(
                                printers = printers,
                                jobs = jobs,
                                expertMode = settings.expertMode,
                                settings = settings,
                                selectedPrinter = selectedPrinter,
                                onSelectPrinter = { selectedPrinter = it },
                                onToggleFavorite = { id -> scope.launch { repo.toggleFavorite(id) } },
                                onRefreshPrinter = { printer ->
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) { repo.testPrinter(printer, settings) }
                                        toast("تم تحديث الحالة: ${result.summary}")
                                    }
                                },
                                onRefreshAll = {
                                    scope.launch {
                                        val count = withContext(Dispatchers.IO) { repo.refreshAllPrinters(printers, settings) }
                                        toast("تم تحديث $count ملف طابعة.")
                                    }
                                },
                                onPrintTestPage = { printer ->
                                    ensurePrinterReady(printer) {
                                        launchGuardedPrint {
                                            val result = withContext(Dispatchers.IO) { repo.printTestPage(printer, settings) }
                                            toast(submissionToastText(result, "تم إرسال صفحة الاختبار.", "رفض إرسال صفحة الاختبار."))
                                        }
                                    }
                                },
                                onPrintReport = { printer, report ->
                                    ensurePrinterReady(printer) {
                                        launchGuardedPrint {
                                            val result = withContext(Dispatchers.IO) { repo.printDiagnosticReport(printer, report, settings) }
                                            toast(if (result.isSuccess) "تم إرسال تقرير التشخيص إلى الطابعة." else "فشل: ${result.exceptionOrNull()?.message}")
                                        }
                                    }
                                },
                                onOpenWeb = { openPrinterWeb(it) }
                            )

                            AppScreen.SCAN -> ScanScreen(
                                expertMode = settings.expertMode,
                                settings = settings,
                                scanning = scanning,
                                results = scanResults.toList(),
                                lastError = scanError,
                                onSaveSettings = { scope.launch { repo.saveSettings(it) } },
                                onScan = { scanSettings -> startDiscovery(scanSettings) },
                                // 42.4: the engine's own notice text, and the acknowledgement recorded only when
                                // the user answers it. A notice that could not be obtained blocks the scan with the
                                // real cause instead of scanning into an engine refusal.
                                scanNotice = scanNoticeText,
                                scanNoticeFailure = scanNoticeFailure,
                                onScanBlocked = { refreshScanNotice() },
                                onScanNoticeAcknowledged = { repo.acknowledgeScanNotice() },
                                onPrepareEnvironment = { scanSettings -> ensureDiscoveryEnvironment(scanSettings, autoScanOnReady = false) },
                                onOpenAppSettings = { openAppSettings() },
                                onEnableBluetooth = { openBluetoothAccess() },
                                onOpenLocationSettings = { openLocationAccess() },
                                onSave = { printer ->
                                    if (printer.category == "Notice") {
                                        toast("لا يمكن حفظ عناصر التنبيه من نتائج الاكتشاف.")
                                        return@ScanScreen
                                    }
                                    scope.launch {
                                        runCatching { repo.savePrinter(printer) }
                                            .onSuccess {
                                                selectedPrinter = printers.firstOrNull { it.ip == printer.ip } ?: printer
                                                toast("تم حفظ ملف الطابعة.")
                                            }
                                            .onFailure {
                                                toast("تعذر حفظ ملف الطابعة: ${it.message}")
                                            }
                                    }
                                },
                                onFavorite = { id -> scope.launch { repo.toggleFavorite(id) } },
                                onSaveAll = { discovered ->
                                    scope.launch {
                                        val validPrinters = discovered.filter { it.category != "Notice" }
                                        if (validPrinters.isEmpty()) {
                                            toast("لا توجد طابعات صالحة للحفظ.")
                                            return@launch
                                        }
                                        var savedCount = 0
                                        validPrinters.forEach { printer ->
                                            if (runCatching { repo.savePrinter(printer) }.isSuccess) savedCount++
                                        }
                                        toast("تم حفظ $savedCount من ${validPrinters.size} طابعة.")
                                    }
                                },
                                onIgnore = { printer ->
                                    scope.launch {
                                        runCatching {
                                            repo.savePrinter(printer.copy(ignored = true, notes = (printer.notes + "\nتم تجاهله من نتائج الاكتشاف").trim()))
                                        }.onSuccess {
                                            toast("تم تجاهل الجهاز.")
                                        }.onFailure {
                                            toast("تعذر تجاهل الجهاز: ${it.message}")
                                        }
                                    }
                                },
                                onRescan = { printer ->
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) { repo.rescanPrinter(printer, settings) }
                                        }.onSuccess {
                                            toast("إعادة فحص: ${it.summary}")
                                        }.onFailure {
                                            toast("فشلت إعادة الفحص: ${it.message}")
                                        }
                                    }
                                },
                                onOpenPrinter = { printer ->
                                    selectedPrinter = printer
                                    currentScreen = AppScreen.PRINTERS
                                }
                            )

                            AppScreen.PRINT -> PrintScreen(
                                printers = printers,
                                selectedPrinter = selectedPrinter,
                                expertMode = settings.expertMode,
                                settings = settings,
                                sharedUris = sharedUris,
                                onSelectPrinter = {
                                    selectedPrinter = it
                                    printFlowController.selectPrinter(it)
                                },
                                onToggleFavorite = { id -> scope.launch { repo.toggleFavorite(id) } },
                                onOpenPrinterDetails = {
                                    selectedPrinter = it
                                    currentScreen = AppScreen.PRINTERS
                                },
                                onPickPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
                                onPickImage = { imagePicker.launch(arrayOf("image/*")) },
                                onPickFiles = { filesPicker.launch(arrayOf("application/pdf", "image/*", "text/*", "application/octet-stream")) },
                                onOpenPrintSetup = { currentScreen = AppScreen.PRINT_SETUP },
                                onQuickPrint = { text ->
                                    resolveQuickPrinter()?.let { quickPrinter ->
                                        ensurePrinterReady(quickPrinter) {
                                            launchGuardedPrint {
                                                val result = withContext(Dispatchers.IO) { repo.quickPrintText(text, printers, settings) }
                                                toast(if (result.isSuccess) "تم إرسال الطباعة السريعة." else "فشل: ${result.exceptionOrNull()?.message}")
                                            }
                                        }
                                    } ?: toast("لا توجد طابعة جاهزة للطباعة السريعة.")
                                },
                                onPrintTestPage = { printer ->
                                    ensurePrinterReady(printer) {
                                        launchGuardedPrint {
                                            val result = withContext(Dispatchers.IO) { repo.printTestPage(printer, settings) }
                                            toast(submissionToastText(result, "تم إرسال صفحة الاختبار.", "رفض إرسال صفحة الاختبار."))
                                        }
                                    }
                                },
                                onReprintLast = {
                                    resolveQuickPrinter()?.let { quickPrinter ->
                                        ensurePrinterReady(quickPrinter) {
                                            launchGuardedPrint {
                                                val result = withContext(Dispatchers.IO) { repo.reprintLastJob(printers, settings) }
                                                toast(submissionToastText(result, "تم إرسال إعادة الطباعة.", "رفضت إعادة الطباعة."))
                                            }
                                        }
                                    } ?: toast("لا توجد طابعة لديها مهمة مكتملة حديثًا لإعادة الطباعة.")
                                }
                            )

                            AppScreen.PRINT_SETUP -> PrintSetupScreen(
                                printers = printers,
                                controller = printFlowController,
                                expertMode = settings.expertMode,
                                onNavigateNext = { currentScreen = AppScreen.CONFIRM_PRINT },
                                onBack = { currentScreen = AppScreen.CHOOSE_PRINTER }
                            )

                            AppScreen.JOBS -> JobsScreen(
                                jobs = jobs,
                                expertMode = settings.expertMode,
                                onDeleteJob = { id -> scope.launch { repo.deleteJob(id) } },
                                onClearJobs = { scope.launch { repo.clearJobs(); toast("تم مسح سجل المهام.") } },
                                onExportCsv = {
                                    scope.launch {
                                        pendingExportText = withContext(Dispatchers.IO) { repo.exportJobsCsv(jobs) }
                                        pendingExportName = "tolbaprint_jobs.csv"
                                        createDocument.launch(pendingExportName)
                                    }
                                },
                                onExportJson = {
                                    scope.launch {
                                        pendingExportText = withContext(Dispatchers.IO) { repo.exportJobsJson(jobs) }
                                        pendingExportName = "tolbaprint_jobs.json"
                                        createDocument.launch(pendingExportName)
                                    }
                                },
                                onExportHtml = {
                                    scope.launch {
                                        pendingExportText = withContext(Dispatchers.IO) { repo.exportJobsHtmlReport(jobs) }
                                        pendingExportName = "tolbaprint_jobs_report.html"
                                        createDocument.launch(pendingExportName)
                                    }
                                }
                            )

                            AppScreen.MORE -> MoreScreen(
                                onOpenHistory = { currentScreen = AppScreen.JOBS },
                                onOpenDiagnostics = { currentScreen = AppScreen.DIAGNOSTICS },
                                onOpenWebService = { currentScreen = AppScreen.WEB_SERVICE },
                                onOpenSettings = { currentScreen = AppScreen.SETTINGS },
                                onOpenHelp = { currentScreen = AppScreen.HELP },
                                onOpenAbout = { currentScreen = AppScreen.ABOUT },
                                onOpenAlerts = { currentScreen = AppScreen.ALERTS },
                                onOpenWelcome = { currentScreen = AppScreen.WELCOME }
                            )

                            AppScreen.WELCOME -> WelcomeSetupScreen(
                                onPrepareEnvironment = { ensureDiscoveryEnvironment(settings, autoScanOnReady = false) },
                                onOpenAppSettings = { openAppSettings() },
                                onOpenDiscovery = { currentScreen = AppScreen.SCAN },
                                onContinue = { currentScreen = AppScreen.HOME },
                                onSkip = { currentScreen = AppScreen.HOME }
                            )

                            AppScreen.WEB_SERVICE -> WebServiceScreen(
                                settings = settings,
                                runtimeState = webRuntimeState,
                                webConsoleHintUrl = webConsoleHintUrl,
                                onSaveSettings = { newSettings ->
                                    scope.launch {
                                        repo.saveSettings(newSettings)
                                        webRuntimeState = repo.localWebServiceState()
                                        webConsoleHintUrl = repo.localWebConsoleHintUrl(webRuntimeState.port)
                                        toast("تم تحديث إعدادات خدمة الويب.")
                                    }
                                },
                                onOpenConsole = { url ->
                                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
                                        .onFailure { toast("تعذر فتح الرابط المحلي: ${it.message}") }
                                },
                                onOpenSettings = { currentScreen = AppScreen.SETTINGS }
                            )

                            AppScreen.HELP -> HelpSupportScreen(
                                onOpenDiscovery = { currentScreen = AppScreen.SCAN },
                                onOpenPrintSetup = { currentScreen = AppScreen.PRINT_SETUP },
                                onOpenDiagnostics = { currentScreen = AppScreen.DIAGNOSTICS },
                                onOpenWebService = { currentScreen = AppScreen.WEB_SERVICE },
                                onOpenSettings = { currentScreen = AppScreen.SETTINGS },
                                onBack = { currentScreen = AppScreen.MORE }
                            )

                            AppScreen.ABOUT -> AboutSystemScreen(
                                appVersionName = appVersionName,
                                appVersionCode = appVersionCode,
                                rustRuntimeStatus = com.mtolba.printerhubpro.nativecore.RustNetBridge.runtimeStatus(),
                                webRuntimeState = webRuntimeState,
                                lastUpdatedText = java.text.SimpleDateFormat(
                                    "yyyy-MM-dd HH:mm",
                                    java.util.Locale.US
                                ).format(java.util.Date()),
                                onCopyReport = { report ->
                                    copyText("TolbaPrint System Report", report, "تم نسخ تقرير النظام.")
                                },
                                onOpenDiagnostics = { currentScreen = AppScreen.TEST }
                            )

                            AppScreen.ALERTS -> AlertsScreen(
                                printers = printers,
                                jobs = jobs,
                                expertMode = settings.expertMode,
                                onOpenPrinters = { currentScreen = AppScreen.PRINTERS },
                                onOpenDiagnostics = { currentScreen = AppScreen.TEST },
                                onOpenPrintSetup = { currentScreen = AppScreen.PRINT_SETUP },
                                onOpenDiscovery = { currentScreen = AppScreen.SCAN }
                            )

                            AppScreen.SETTINGS -> SettingsScreen(
                                settings = settings,
                                webRuntimeState = webRuntimeState,
                                webConsoleHintUrl = webConsoleHintUrl,
                                aiAvailability = aiAvailabilityState,
                                aiKeyPreview = aiKeyPreview,
                                onSave = { newSettings ->
                                    scope.launch {
                                        repo.saveSettings(newSettings)
                                        webRuntimeState = repo.localWebServiceState()
                                        webConsoleHintUrl = repo.localWebConsoleHintUrl(webRuntimeState.port)
                                        aiAvailabilityState = withContext(Dispatchers.IO) { repo.checkAiAvailability(newSettings) }
                                        toast("تم حفظ الإعدادات.")
                                    }
                                },
                                onSaveAiApiKey = { key, providerId ->
                                    val result = repo.saveAiApiKey(key, providerId)
                                    if (result.isSuccess) {
                                        aiKeyPreview = repo.aiMaskedKeyPreview(providerId.ifBlank { "deepseek" })
                                        toast("تم حفظ مفتاح الذكاء الاصطناعي بأمان")
                                    } else {
                                        toast("فشل حفظ مفتاح الذكاء الاصطناعي: ${result.exceptionOrNull()?.message}")
                                    }
                                },
                                onClearAiApiKey = { providerId ->
                                    val result = repo.clearAiApiKey(providerId)
                                    if (result.isSuccess) {
                                        aiKeyPreview = repo.aiMaskedKeyPreview(providerId.ifBlank { "deepseek" })
                                        aiAvailabilityState = null
                                        toast("تم مسح مفتاح الذكاء الاصطناعي")
                                    } else {
                                        toast("فشل مسح مفتاح الذكاء الاصطناعي: ${result.exceptionOrNull()?.message}")
                                    }
                                },
                                onRunAiHealthCheck = { settingsCandidate ->
                                    scope.launch {
                                        aiAvailabilityState = withContext(Dispatchers.IO) {
                                            repo.runAiHealthCheck(settingsCandidate)
                                        }
                                        val availability = aiAvailabilityState
                                        toast(
                                            if (availability?.available == true) {
                                                "مزود الذكاء الاصطناعي يعمل بشكل سليم (${availability.providerId})"
                                            } else {
                                                "الذكاء الاصطناعي غير متاح: ${availability?.reason ?: "غير معروف"}"
                                            }
                                        )
                                    }
                                },
                                onExportPrinters = {
                                    scope.launch {
                                        pendingExportText = withContext(Dispatchers.IO) { repo.exportPrintersJson(printers) }
                                        pendingExportName = "tolbaprint_printers.json"
                                        createDocument.launch(pendingExportName)
                                    }
                                },
                                onImportPrinters = {
                                    pendingImportKind = "printers"
                                    openDocument.launch(arrayOf("application/json", "text/plain"))
                                },
                                onBackup = {
                                    scope.launch {
                                        pendingExportText = withContext(Dispatchers.IO) { repo.exportBackup(printers, jobs, settings) }
                                        pendingExportName = "tolbaprint_backup.json"
                                        createDocument.launch(pendingExportName)
                                    }
                                },
                                onRestore = {
                                    pendingImportKind = "backup"
                                    openDocument.launch(arrayOf("application/json", "text/plain"))
                                }
                            )

                            AppScreen.INTERACTIVE -> InteractiveScreen(
                                printers = printers,
                                jobs = jobs,
                                selectedPrinter = selectedPrinter,
                                expertMode = settings.expertMode,
                                aiAvailability = aiAvailabilityState,
                                aiResponse = aiExplainResponse,
                                aiLoading = aiExplainLoading,
                                chatHistory = aiChatHistory,
                                lastChatResponse = aiLastChatResponse,
                                chatLoading = aiChatLoading,
                                onSelectPrinter = { selectedPrinter = it },
                                onRequestAiHelp = { printer ->
                                    scope.launch {
                                        aiExplainLoading = true
                                        val result = withContext(Dispatchers.IO) {
                                            repo.aiExplainPrinter(printer, settings)
                                        }
                                        aiExplainResponse = result.getOrNull()
                                        if (result.isFailure) {
                                            toast("فشل الشرح بالذكاء الاصطناعي: ${result.exceptionOrNull()?.message}")
                                        }
                                        aiExplainLoading = false
                                    }
                                },
                                onSendChat = { message ->
                                    scope.launch {
                                        val userTurn = AiChatMessage(role = "user", text = message.trim())
                                        aiChatHistory = aiChatHistory + userTurn
                                        aiChatLoading = true
                                        val result = withContext(Dispatchers.IO) {
                                            repo.aiChatWithPrinter(selectedPrinter, message, aiChatHistory, settings)
                                        }
                                        if (result.isSuccess) {
                                            val response = result.getOrNull()
                                            aiLastChatResponse = response
                                            if (response != null) {
                                                aiChatHistory = aiChatHistory + AiChatMessage(role = "assistant", text = response.answer)
                                            }
                                        } else {
                                            toast("فشل الشات بالذكاء الاصطناعي: ${result.exceptionOrNull()?.message}")
                                        }
                                        aiChatLoading = false
                                    }
                                }
                            )
                        }
                    }
                    // AnimatedVisibility(visible = showLaunchOverlay) {
                    //     LaunchOverlay()
                    // }
                }
            }
        }
    }
    }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (forwardExternalDocumentIntent(intent)) {
            finish()
            return
        }
        handleIncomingIntent(intent)
    }

    /**
     * External apps should enter the same Flutter print flow as in-app files.
     * The legacy Compose host remains available for its internal/quick-print
     * surface, but must not create a second, divergent external-file journey.
     */
    private fun forwardExternalDocumentIntent(incoming: Intent?): Boolean {
        if (incoming == null) return false
        val action = incoming.action
        if (action != Intent.ACTION_SEND &&
            action != Intent.ACTION_SEND_MULTIPLE &&
            action != Intent.ACTION_VIEW
        ) return false
        val hasUri = incoming.data != null || incoming.hasExtra(Intent.EXTRA_STREAM) || incoming.clipData != null
        if (!hasUri) return false
        val target = Intent(this, FlutterFrontendActivity::class.java).apply {
            this.action = action
            data = incoming.data
            incoming.extras?.let { putExtras(it) }
            clipData = incoming.clipData
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching { startActivity(target) }.isSuccess
    }


    private fun startLiveMonitoringService() {
        val intent = Intent(this, LiveStatusMonitorService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(this, intent)
        } else {
            startService(intent)
        }
    }

    override fun onDestroy() {
        usbGate.unregister()
        super.onDestroy()
    }
}

@Composable
fun AppAnimatedBackground() {
    val transition = rememberInfiniteTransition(label = "bg")
    val colors = MaterialTheme.colorScheme
    val glow = transition.animateFloat(
        initialValue = 0.12f,
        targetValue = 0.34f,
        animationSpec = infiniteRepeatable(
            animation = tween(2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow"
    )
    val driftX = transition.animateFloat(
        initialValue = 180f,
        targetValue = 1040f,
        animationSpec = infiniteRepeatable(
            animation = tween(10000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "driftX"
    )
    val driftY = transition.animateFloat(
        initialValue = 220f,
        targetValue = 1720f,
        animationSpec = infiniteRepeatable(
            animation = tween(11500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "driftY"
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.background,
                        colors.surfaceContainerLowest,
                        colors.surfaceContainerLow
                    )
                )
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(colors.primary.copy(alpha = glow.value), Color.Transparent),
                        center = Offset(driftX.value, driftY.value),
                        radius = 920f
                    )
                )
                .alpha(0.88f)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(colors.secondary.copy(alpha = glow.value * 0.8f), Color.Transparent),
                        center = Offset(1200f - driftX.value / 2f, 1800f - driftY.value / 2f),
                        radius = 1000f
                    )
                )
                .alpha(0.55f)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            colors.tertiary.copy(alpha = 0.06f),
                            Color.Transparent
                        )
                    )
                )
        )
    }
}

@Composable
fun LaunchOverlay() {
    val transition = rememberInfiniteTransition(label = "launch")
    val colors = androidx.compose.material3.MaterialTheme.colorScheme
    
    val scale by transition.animateFloat(
        initialValue = 0.97f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(animation = tween(1200, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "scale"
    )
    
    val glow by transition.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.45f,
        animationSpec = infiniteRepeatable(animation = tween(1800, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "glow"
    )

    var contentVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(150)
        contentVisible = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.surface,
                        colors.primaryContainer.copy(alpha = 0.7f),
                        colors.primary.copy(alpha = 0.9f)
                    )
                )
            ),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(colors.secondary.copy(alpha = glow), Color.Transparent),
                        radius = 1200f
                    )
                )
        )
        
        AnimatedVisibility(
            visible = contentVisible,
            enter = androidx.compose.animation.fadeIn(tween(900)) + androidx.compose.animation.expandVertically(tween(900))
        ) {
            androidx.compose.foundation.layout.Column(
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp)
            ) {
                Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(140.dp)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(colors.primary, colors.secondary)
                                ),
                                CircleShape
                            )
                            .scale(scale * 1.2f)
                    )
                    Icon(
                        imageVector = Icons.Rounded.Print,
                        contentDescription = null,
                        tint = colors.onPrimary,
                        modifier = Modifier
                            .size(80.dp)
                            .scale(scale)
                    )
                }
                androidx.compose.foundation.layout.Column(
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "TolbaPrint",
                        color = colors.onPrimary,
                        style = androidx.compose.material3.MaterialTheme.typography.displaySmall,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold,
                        letterSpacing = 2.sp
                    )
                    Text(
                        text = "مركز طباعة احترافي",
                        color = colors.onPrimary.copy(alpha = 0.85f),
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                    )
                }
                androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier
                        .width(180.dp)
                        .padding(top = 20.dp)
                        .clip(CircleShape),
                    color = colors.secondary,
                    trackColor = colors.onPrimary.copy(alpha = 0.2f)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TolbaPrintTopBar(
    currentScreen: AppScreen,
    isPrimary: Boolean,
    advancedMode: Boolean,
    onGoHome: () -> Unit,
    onToggleMode: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenSearch: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    androidx.compose.material3.Surface(
        color = colors.surface.copy(alpha = 0.95f),
        tonalElevation = 8.dp,
        shadowElevation = 8.dp,
        modifier = Modifier.clip(RoundedCornerShape(bottomStart = 26.dp, bottomEnd = 26.dp))
    ) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                titleContentColor = colors.onSurface
            ),
            navigationIcon = {
                if (!isPrimary) {
                    IconButton(onClick = onGoHome) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "رجوع للرئيسية",
                            tint = colors.primary
                        )
                    }
                } else {
                    TolbaPrintLogo(
                        modifier = Modifier
                            .padding(start = 12.dp)
                            .size(34.dp)
                    )
                }
            },
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = screenTitle(currentScreen),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = screenSubtitle(currentScreen),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            actions = {
                FilterChip(
                    selected = advancedMode,
                    onClick = onToggleMode,
                    label = {
                        Text(
                            text = if (advancedMode) "متقدم" else "مبسط",
                            style = MaterialTheme.typography.labelMedium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = if (advancedMode) colors.primary else colors.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.padding(end = 4.dp),
                    shape = RoundedCornerShape(50)
                )
                IconButton(onClick = onOpenSearch) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "بحث سريع",
                        tint = colors.onSurfaceVariant
                    )
                }
                IconButton(onClick = onOpenHelp) {
                    Icon(
                        imageVector = Icons.Rounded.HelpOutline,
                        contentDescription = "مساعدة سياقية",
                        tint = colors.onSurfaceVariant
                    )
                }
            }
        )
    }
}

@Composable
fun AppBottomBarIcon(screen: AppScreen) {
    when (screen) {
        AppScreen.WELCOME -> Icon(Icons.Rounded.Home, contentDescription = null)
        AppScreen.HOME -> Icon(Icons.Rounded.Home, contentDescription = null)
        AppScreen.PRINTERS -> Icon(Icons.Rounded.Print, contentDescription = null)
        AppScreen.PRINT, AppScreen.PRINT_SETUP, AppScreen.CHOOSE_FILE -> Icon(Icons.Rounded.Print, contentDescription = null)
        AppScreen.JOBS -> Icon(Icons.AutoMirrored.Rounded.ViewList, contentDescription = null)
        AppScreen.SETTINGS, AppScreen.ABOUT -> Icon(Icons.Rounded.Settings, contentDescription = null)
        AppScreen.MORE -> Icon(Icons.Rounded.MoreHoriz, contentDescription = null)
        AppScreen.WEB_SERVICE, AppScreen.ALERTS, AppScreen.SCAN, AppScreen.HEALTH -> Icon(Icons.Rounded.Wifi, contentDescription = null)
        AppScreen.HELP, AppScreen.INTERACTIVE -> Icon(Icons.AutoMirrored.Rounded.ViewList, contentDescription = null)
        AppScreen.TEST -> Icon(Icons.Rounded.Print, contentDescription = null)
        else -> Icon(Icons.Rounded.Folder, contentDescription = null)
    }
}
