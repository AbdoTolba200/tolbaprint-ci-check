package com.mtolba.printerhubpro.acceptance

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Debug
import android.os.SystemClock
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile

/**
 * Observation, not a class reference: the APK runs its normal launcher and Android's PrintManager
 * opens printer discovery. ART's HPROF class table tells us which classes were resolved in this
 * process. Neither candidate is imported or looked up by reflection. Neither outcome is required.
 * Run this alone in a fresh process, without tests that themselves create either candidate.
 */
@RunWith(AndroidJUnit4::class)
class Row51_62FrameworkClassLoadTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val context = instrument.targetContext
    private val pkg = context.packageName
    private val service = "$pkg.service.TolbaPrintPrintService"
    private val launcher = "$pkg.FlutterFrontendActivity"
    private val discovery = "$pkg.service.TolbaPrintDiscoverySession"
    private val candidates = setOf("$pkg.printing.AndroidPrintDispatcher", "$pkg.printing.PrintFlowController")
    private val observed = candidates + setOf(service, launcher, discovery)

    @Test
    fun observeFrameworkClassLoads() {
        assumeTrue("Run Row51_62FrameworkClassLoadTest alone in a fresh emulator app process",
            InstrumentationRegistry.getArguments().getString("row5162Isolated") == "true")
        val baseline = snapshot()
        emit("before-launch", baseline)
        val intent = requireNotNull(context.packageManager.getLaunchIntentForPackage(pkg))
        ActivityScenario.launch<Activity>(intent).use { scenario ->
            val beforePrint = snapshot()
            emit("after-launch", beforePrint)
            assertTrue("BLOCKED 51.62 at launcher: control missing from ART class table. A checkpoint not reached is not evidence of absence.", launcher in beforePrint)
            withServiceEnabled {
                scenario.onActivity { activity ->
                    val manager = activity.getSystemService(Context.PRINT_SERVICE) as PrintManager
                    // The framework wants an adapter even just to open its chooser. Use a test
                    // adapter, not the app dispatcher under observation. Do not submit a job.
                    manager.print("Row 51.62 class-load observation", object : PrintDocumentAdapter() {
                        override fun onLayout(
                            before: PrintAttributes?, after: PrintAttributes?, signal: CancellationSignal?,
                            callback: LayoutResultCallback, extras: Bundle?
                        ) {
                            callback.onLayoutFinished(PrintDocumentInfo.Builder("Row5162.pdf")
                                .setPageCount(1).build(), false)
                        }
                        override fun onWrite(
                            pages: Array<out android.print.PageRange>?,
                            destination: android.os.ParcelFileDescriptor?, signal: CancellationSignal?,
                            callback: WriteResultCallback
                        ) = callback.onWriteFailed("Observation only; do not submit")
                    }, null)
                }
                try {
                    val (sawChooser, afterDiscovery) = observeSystemChooser()
                    emit("after-system-chooser", afterDiscovery)
                    assertTrue("BLOCKED 51.62 at system chooser: no chooser observed. A checkpoint not reached is not evidence of absence.",
                        sawChooser)
                    assertTrue("BLOCKED 51.62 at service discovery: service/session transition not observed. A checkpoint not reached is not evidence of absence.",
                        service !in beforePrint && discovery !in beforePrint &&
                            service in afterDiscovery && discovery in afterDiscovery)
                    val result = candidates.sorted().joinToString("; ") { name ->
                        val state = when {
                            name in baseline -> "already resolved before launch (cannot attribute)"
                            name in beforePrint -> "resolved by launcher checkpoint"
                            name in afterDiscovery -> "resolved by Android print discovery checkpoint"
                            else -> "not observed in any of the three snapshots"
                        }
                        "${name.substringAfterLast('.')}=$state"
                    }
                    report("RESULT (launcher + Android print discovery; no app setup or job submission): $result")
                } finally {
                    instrument.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                }
            }
        }
    }

    private fun withServiceEnabled(action: () -> Unit) {
        val component = "$pkg/$service"
        val shortComponent = "$pkg/.service.TolbaPrintPrintService"
        val old = shell("settings get secure disabled_print_services").trim()
        val disabled = old.takeUnless { it == "null" }.orEmpty().split(':').filter(String::isNotBlank)
        val updated = disabled.filterNot { it == component || it == shortComponent }
        try {
            if (updated != disabled) writeDisabled(updated.joinToString(":"))
            action()
        } finally {
            if (updated != disabled) writeDisabled(old)
        }
    }

    private fun writeDisabled(value: String) {
        require(value.matches(Regex("[A-Za-z0-9_./:$-]*"))) { "Unexpected print setting format" }
        if (value.isEmpty()) shell("settings delete secure disabled_print_services")
        else shell("settings put secure disabled_print_services $value")
    }

    private fun observeSystemChooser(): Pair<Boolean, Set<String>> {
        val deadline = SystemClock.elapsedRealtime() + 25_000
        var sawChooser = false
        var openedAllPrinters = false
        while (SystemClock.elapsedRealtime() < deadline) {
            val root = instrument.uiAutomation.rootInActiveWindow
            if (root?.packageName?.toString() == "com.android.printspooler") {
                sawChooser = true
                if (!openedAllPrinters) {
                    openedAllPrinters = clickLabel(root, "All printers…") ||
                        clickLabel(root, "All printers...") || clickLabel(root, "All printers")
                    if (!openedAllPrinters) {
                        root.findAccessibilityNodeInfosByViewId("com.android.printspooler:id/destination_spinner")
                            .firstOrNull { it.isVisibleToUser }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                }
            }
            SystemClock.sleep(1000)
            if (sawChooser) {
                val names = snapshot()
                if (service in names && discovery in names) return true to names
            }
        }
        return sawChooser to snapshot()
    }

    @Test
    fun observeAppPrintEntryClassLoads() {
        assumeTrue("Run the app observer alone in a fresh emulator app process",
            InstrumentationRegistry.getArguments().getString("row5162Isolated") == "true")
        val baseline = snapshot()
        emit("before-app-print-entry", baseline)
        // The app's own Quick Print shortcut resolves to PRINT_SOURCE, its normal first
        // step. Do not tap Print on the share card: that can submit a real job.
        val intent = Intent("$pkg.action.QUICK_PRINT").apply {
            component = ComponentName(pkg, launcher)
        }
        ActivityScenario.launch<Activity>(intent).use {
            val reached = awaitPrintSource()
            val names = snapshot()
            emit("after-app-print-entry", names)
            assertTrue("BLOCKED 51.62 at app print entry: Print Source heading or launcher class missing. A checkpoint not reached is not evidence of absence.",
                reached != null && launcher in names)
            val result = candidates.sorted().joinToString("; ") { name ->
                val state = when {
                    name in baseline -> "already resolved before entry (cannot attribute)"
                    name in names -> "resolved by Print Source checkpoint"
                    else -> "not observed through Print Source"
                }
                "${name.substringAfterLast('.')}=$state"
            }
            report("RESULT (app Quick Print → Print Source; heading=$reached; no document, setup or submission): $result")
        }
    }

    private fun awaitPrintSource(): String? {
        val deadline = SystemClock.elapsedRealtime() + 35_000
        val headings = listOf("Step 1: choose a file", "الخطوة 1: اختيار الملف")
        while (SystemClock.elapsedRealtime() < deadline) {
            val root = instrument.uiAutomation.rootInActiveWindow
            if (root?.packageName?.toString() == pkg) {
                for (heading in headings) {
                    if (root.findAccessibilityNodeInfosByText(heading).any {
                        it.isVisibleToUser && (it.text?.toString()?.contains(heading) == true ||
                            it.contentDescription?.toString()?.contains(heading) == true)
                    }) return heading
                }
            }
            SystemClock.sleep(500)
        }
        return null
    }

    private fun clickLabel(root: AccessibilityNodeInfo, label: String): Boolean {
        val hit = root.findAccessibilityNodeInfosByText(label).firstOrNull {
            it.text?.toString()?.trim() == label && it.isVisibleToUser
        } ?: return false
        var node: AccessibilityNodeInfo? = hit
        repeat(5) {
            val current = node ?: return false
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            node = current.parent
        }
        return false
    }

    private fun shell(command: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(
        instrument.uiAutomation.executeShellCommand(command)
    ).bufferedReader().use { it.readText() }

    private fun snapshot(): Set<String> {
        val file = File.createTempFile("row5162-", ".hprof", context.cacheDir)
        return try {
            Debug.dumpHprofData(file.absolutePath)
            resolvedNames(file, observed)
        } finally {
            file.delete() // Heap contents stay on the emulator, never in CI artifacts.
        }
    }

    private fun emit(stage: String, names: Set<String>) = report("$stage pid=${android.os.Process.myPid()} " +
        observed.sorted().joinToString(" ") { "${it.substringAfterLast('.')}=${it in names}" })

    private fun report(line: String) = instrument.sendStatus(0, Bundle().apply {
        putString("stream", "\nROW51_62 $line\n")
    })

    /** Join top-level LOAD_CLASS name IDs to STRING records, not arbitrary substrings in the heap. */
    private fun resolvedNames(file: File, wanted: Set<String>): Set<String> = RandomAccessFile(file, "r").use { input ->
        val header = StringBuilder()
        repeat(32) {
            if (!header.endsWith('\u0000')) header.append(input.readUnsignedByte().toChar())
        }
        require(header.startsWith("JAVA PROFILE 1.0.") && header.endsWith('\u0000')) { "Bad HPROF header" }
        val idWidth = input.readInt()
        require(idWidth == 4 || idWidth == 8) { "Bad HPROF id width $idWidth" }
        fun readId() = if (idWidth == 4) input.readInt().toLong() and 0xffffffffL else input.readLong()
        input.readLong() // Timestamp.
        val names = mutableMapOf<Long, String>()
        val classNames = mutableSetOf<Long>()
        val maxLength = wanted.maxOf { it.length } + 2 // Also accept the Lpackage/Class; form.
        while (input.filePointer < input.length()) {
            val tag = input.readUnsignedByte()
            input.readInt() // Time delta.
            val size = input.readInt().toLong() and 0xffffffffL
            val next = input.filePointer + size
            require(next <= input.length()) { "Truncated HPROF record" }
            when (tag) {
                1 -> if (size in idWidth.toLong()..(idWidth + maxLength).toLong()) {
                    val id = readId()
                    val bytes = ByteArray(size.toInt() - idWidth).also { input.readFully(it) }
                    val raw = bytes.toString(Charsets.UTF_8)
                    val name = (if (raw.startsWith('L') && raw.endsWith(';')) raw.substring(1, raw.length - 1)
                        else raw).replace('/', '.')
                    if (name in wanted) names[id] = name
                }
                2 -> {
                    require(size == 8L + 2 * idWidth) { "Unexpected LOAD_CLASS record size" }
                    input.readInt() // Class serial.
                    readId() // Class object ID.
                    input.readInt() // Stack trace serial.
                    classNames.add(readId())
                }
            }
            input.seek(next)
        }
        require(classNames.isNotEmpty()) { "HPROF contains no class records" }
        classNames.mapNotNull(names::get).toSet()
    }
}
