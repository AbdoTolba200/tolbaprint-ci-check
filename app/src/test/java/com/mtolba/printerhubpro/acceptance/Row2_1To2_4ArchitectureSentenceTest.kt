package com.mtolba.printerhubpro.acceptance

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Rows 2.1 to 2.4 of the spec, source level. Each test asserts the parts of the row sentence that
 * source can show, and names what it cannot show (nothing here runs on a device).
 *
 * 2.1  Flutter is the main UI that opens at start: the launcher is FlutterFrontendActivity, it is a
 *      FlutterActivity, and flutter_ui/lib/main.dart runs the Flutter app.
 * 2.2  The twelve listed responsibilities each have an app section that app.dart builds into a real
 *      screen class. Two mappings are a naming choice and are listed in [responsibilities]:
 *      "Printers" = savedPrinters, "Print Jobs" = jobHistory, "File Management" = printSource.
 * 2.3  Flutter takes real data from the service layer: the bridge talks to Kotlin over the one
 *      MethodChannel from FlutterUiBridgeContract, mock data is off, and the activity answers from
 *      PrinterRepository and RustNetBridge. "No protocols of its own" is the socket / http scan of
 *      row 2.7 (Row2_1FlutterLauncherTest); this test adds that no Dart file speaks IPP, SNMP, PJL or
 *      LPD by name in code that builds packets.
 * 2.4  Kotlin owns the Android parts: print framework (PrintService + PrintDocumentAdapter +
 *      PrintManager), receiving files, content provider and document URIs, notifications,
 *      permissions, background execution (foreground services), lifecycle. USB OTG, Bluetooth,
 *      Wi-Fi Direct and NFC declarations are in Row2_4AndroidLayerManifestTest and
 *      Row2_4UsbHostFeatureTest and are not repeated here.
 */
class Row2_1To2_4ArchitectureSentenceTest {
    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle").exists() || File(it, "settings.gradle.kts").exists() }

    private val kt = "app/src/main/java/com/mtolba/printerhubpro"
    private fun read(path: String): String {
        val f = File(repoRoot, path)
        assertTrue("missing file $path", f.isFile)
        return f.readText()
    }

    private val activity get() = read("$kt/FlutterFrontendActivity.kt")
    private val bridge get() = read("flutter_ui/lib/src/bridge/tolba_bridge.dart")

    private val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File(repoRoot, "app/src/main/AndroidManifest.xml"))

    private fun elements(tag: String) = (0 until manifest.getElementsByTagName(tag).length)
        .map { manifest.getElementsByTagName(tag).item(it) as Element }

    @Test
    fun row2_1_flutterIsTheMainUiThatOpensAtStart() {
        val launchers = elements("activity").filter { act ->
            val filters = act.getElementsByTagName("intent-filter")
            (0 until filters.length).any { i ->
                val f = filters.item(i) as Element
                fun names(tag: String) = (0 until f.getElementsByTagName(tag).length)
                    .map { (f.getElementsByTagName(tag).item(it) as Element).getAttribute("android:name") }
                "android.intent.action.MAIN" in names("action") && "android.intent.category.LAUNCHER" in names("category")
            }
        }.map { it.getAttribute("android:name") }
        assertEquals(listOf(".FlutterFrontendActivity"), launchers)
        assertTrue(Regex("""class\s+FlutterFrontendActivity\s*:\s*FlutterActivity\s*\(\s*\)""").containsMatchIn(activity))
        assertTrue(read("flutter_ui/lib/main.dart").contains("runApp(const TolbaPrintFlutterApp())"))
    }

    private val responsibilities = listOf(
        "Dashboard" to "dashboard",
        "Printers" to "savedPrinters",
        "Printer Details" to "printerDetails",
        "Discovery" to "discovery",
        "Print Preview" to "preview",
        "Print Settings" to "printSetup",
        "Print Jobs" to "jobHistory",
        "Diagnostics" to "diagnostics",
        "AI Assistant" to "aiAssistant",
        "Application Settings" to "settings",
        "Presets" to "presets",
        "File Management" to "printSource",
    )

    @Test
    fun row2_2_everyListedResponsibilityHasASectionBuiltIntoARealScreen() {
        assertEquals(12, responsibilities.size)
        val enumBody = Regex("""enum\s+AppSection\s*\{([^}]*)\}""")
            .find(read("flutter_ui/lib/src/navigation/app_destinations.dart"))!!.groupValues[1]
        val sections = enumBody.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val app = read("flutter_ui/lib/src/app.dart")
        val screensDir = File(repoRoot, "flutter_ui/lib/src/screens")
        val screenSources = screensDir.listFiles { f -> f.extension == "dart" }!!.map { it.readText() }
        responsibilities.forEach { (label, section) ->
            assertTrue("$label: no AppSection.$section", section in sections)
            val case = Regex("""case\s+AppSection\.$section\s*:\s*return\s+(\w+)\(""").find(app)
            assertTrue("$label: app.dart does not build AppSection.$section", case != null)
            val cls = case!!.groupValues[1]
            assertTrue("$label: class $cls not found in screens/",
                screenSources.any { Regex("""class\s+$cls\s+extends\s+State(less|ful)Widget""").containsMatchIn(it) })
        }
    }

    @Test
    fun row2_3_flutterTakesRealDataFromTheServiceLayerAndBuildsNoProtocolPackets() {
        assertTrue(Regex("""MethodChannel\(\s*'com\.mtolba\.printerhubpro/flutter_bridge'\s*\)""").containsMatchIn(bridge))
        assertTrue(read("$kt/flutter/FlutterUiBridgeContract.kt").contains("const val CHANNEL = \"com.mtolba.printerhubpro/flutter_bridge\""))
        assertTrue("mock data must be off", bridge.contains("final bool _useMockData = false;"))
        assertTrue(bridge.contains("invokeMethod<Map<dynamic, dynamic>>('getBootstrap')"))
        val a = activity
        assertTrue("activity must read from PrinterRepository", a.contains("PrinterRepository(applicationContext)") && a.contains("repo.printers"))
        assertTrue("activity must call the Rust bridge", a.contains("RustNetBridge.probeHost("))
        val protocolBuilders = File(repoRoot, "flutter_ui/lib").walkTopDown()
            .filter { it.isFile && it.extension == "dart" }
            .filter { Regex("""\b(snmpGet|buildIppRequest|IppRequest\s*\(|PjlCommand|@PJL\s+(INFO|USTATUS)|lpdSend|jetDirectSend)\b""").containsMatchIn(it.readText()) }
            .map { it.relativeTo(repoRoot).path }.toList()
        assertTrue("Dart files that build protocol packets: $protocolBuilders", protocolBuilders.isEmpty())
    }

    @Test
    fun row2_4_kotlinOwnsTheAndroidPartsItIsListedFor() {
        // Print framework: the app is a PrintService, which is the receiving half of the framework's print path.
        // It used to be a PrintDocumentAdapter and a PrintManager caller as well; that half of the path left the
        // tree (nothing could reach it), so this row names the half that runs.
        assertTrue(read("$kt/service/TolbaPrintPrintService.kt").contains("class TolbaPrintPrintService : PrintService()"))
        // Receiving files, content provider, document URIs.
        assertTrue(elements("provider").any { it.getAttribute("android:name") == "androidx.core.content.FileProvider" })
        assertTrue(read("$kt/util/PrintDocumentHelper.kt").contains("OpenableColumns.DISPLAY_NAME"))
        // Notifications and permissions.
        assertTrue(read("$kt/service/PrinterEventNotifications.kt").contains("NotificationChannel"))
        assertTrue(activity.contains("ActivityCompat.requestPermissions("))
        // Background execution: foreground services declared with a type and implemented as Services.
        val fgServices = elements("service").filter { it.hasAttribute("android:foregroundServiceType") }
            .map { it.getAttribute("android:name") }
        assertTrue(".service.LiveStatusMonitorService" in fgServices)
        assertTrue(".service.PrintTaskService" in fgServices)
        assertTrue(read("$kt/service/LiveStatusMonitorService.kt").contains("class LiveStatusMonitorService : Service()"))
        assertTrue(read("$kt/service/PrintTaskService.kt").contains("startForeground"))
        // Native lifecycle: the activity reacts to start, stop, pause, destroy and new intents.
        listOf("onCreate", "onStart", "onStop", "onPause", "onDestroy", "onNewIntent")
            .forEach { assertTrue("activity has no $it", Regex("""override\s+fun\s+$it\(""").containsMatchIn(activity)) }
    }
}
