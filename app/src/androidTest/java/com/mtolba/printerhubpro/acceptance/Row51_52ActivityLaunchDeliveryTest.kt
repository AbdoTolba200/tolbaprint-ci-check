package com.mtolba.printerhubpro.acceptance

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Android delivers the intent to the shipping activity and Flutter renders the result.
 * No call to LaunchRequest, onNewIntent, or the event channel from this test. An unwired
 * cold dispatch leaves Home instead of the requested screen; an unwired warm dispatch
 * leaves the existing activity on Home. Share/open exercise their own URI path.
 */
@RunWith(AndroidJUnit4::class)
class Row51_52ActivityLaunchDeliveryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val pkg = context.packageName
    private val component = ComponentName(pkg, "$pkg.FlutterFrontendActivity")
    private val prefs = context.getSharedPreferences("flutter_ui_prefs", Context.MODE_PRIVATE)
    private val pdfs = mutableListOf<File>()
    private var priorOnboarding: Boolean? = null

    @Before fun setUp() {
        priorOnboarding = if (prefs.contains("has_seen_onboarding"))
            prefs.getBoolean("has_seen_onboarding", false) else null
        assertTrue(prefs.edit().putBoolean("has_seen_onboarding", true).commit())
    }

    @After fun tearDown() {
        prefs.edit().apply {
            val prior = priorOnboarding
            if (prior == null) remove("has_seen_onboarding") else putBoolean("has_seen_onboarding", prior)
        }.commit()
        pdfs.forEach(File::delete)
    }

    @Test fun shortcutAndTaggedIntentsReachTheFlutterShellColdAndWarm() {
        verifyDoor("scan shortcut", { intent("$pkg.action.START_SCAN")
            .putExtra("$pkg.extra.OPEN_SECTION", "scanCenter") }, scan)
        // Tile, widget and Quick Print shortcut send the same payload at the activity boundary.
        verifyDoor("Quick Print (tile/widget/shortcut payload)",
            { intent("$pkg.action.QUICK_PRINT") }, source)
        verifyDoor("print-last shortcut", { intent("$pkg.action.PRINT_LAST_DOCUMENT") },
            listOf(lastDocumentOutcome))
        for ((label, action) in listOf("printer link" to Intent.ACTION_VIEW,
                                      "NFC delivery" to "android.nfc.action.NDEF_DISCOVERED")) {
            verifyDoor(label, { intent(action).setData(Uri.parse("tolbaprint://printer?name=Row5152")) }, source)
        }
    }

    @Test fun documentIntentsReachTheShareCardColdAndWarm() {
        for ((label, action) in listOf("share" to Intent.ACTION_SEND, "open" to Intent.ACTION_VIEW,
                                      "share multiple" to Intent.ACTION_SEND_MULTIPLE)) {
            val filename = "row5152-${action.substringAfterLast('.').lowercase()}.pdf"
            val file = File(context.cacheDir, "scans/$filename").also { pdfs.add(it) }
            file.parentFile!!.mkdirs()
            instrumentation.context.assets.open("tolba-test.pdf").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            val uri = FileProvider.getUriForFile(context, "$pkg.fileprovider", file)
            verifyDoor(label, {
                intent(action).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    when (action) {
                        Intent.ACTION_VIEW -> setDataAndType(uri, "application/pdf")
                        Intent.ACTION_SEND_MULTIPLE -> {
                            type = "application/pdf"
                            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(uri))
                        }
                        else -> { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri) }
                    }
                }
            }, listOf(listOf(filename), listOf("Back to Home", "عودة للرئيسية")))
        }
    }

    @Test fun rebuildingTheActivityDoesNotReplayAConsumedDoor() {
        val shortcut = intent("$pkg.action.START_SCAN").putExtra("$pkg.extra.OPEN_SECTION", "scanCenter")
        ActivityScenario.launch<Activity>(shortcut).use { scenario ->
            await("recreate setup: scan intent reached", scan)
            assertTrue("Cannot leave scan through Home: ${visibleText()}", tap(listOf("Home", "الرئيسية")))
            await("recreate setup: left scan", home)
            scenario.recreate()
            await("recreate: normal Home", home)
            val end = SystemClock.elapsedRealtime() + 3000
            while (SystemClock.elapsedRealtime() < end) {
                assertFalse("REPLAY: scan shortcut rendered again after activity recreation", matches(visibleText(), scan))
                SystemClock.sleep(150)
            }
            report("recreate: Home remained; no repeated scan landing")
        }
    }

    private fun verifyDoor(label: String, makeIntent: () -> Intent, expected: List<List<String>>) {
        ActivityScenario.launch<Activity>(makeIntent()).use { await("cold $label", expected) }
        ActivityScenario.launch<Activity>(intent(Intent.ACTION_MAIN)).use { scenario ->
            await("warm $label baseline", home)
            lateinit var original: Activity
            scenario.onActivity { activity ->
                original = activity
                activity.startActivity(makeIntent().addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            await("warm $label", expected)
            scenario.onActivity { assertSame("Warm $label did not reuse the activity", original, it) }
        }
    }

    private fun intent(action: String) = Intent(action).setComponent(component)

    private fun await(stage: String, groups: List<List<String>>) {
        val end = SystemClock.elapsedRealtime() + 35_000
        var labels: List<String>
        do {
            labels = visibleText()
            if (matches(labels, groups)) {
                report("$stage: ${groups.map { group -> group.first { word -> labels.any { it.contains(word) } } }}")
                return
            }
            SystemClock.sleep(150)
        } while (SystemClock.elapsedRealtime() < end)
        val message = "$stage: expected $groups, activity screen said ${labels.take(45)}"
        report(message)
        throw AssertionError(message)
    }

    private fun matches(labels: List<String>, groups: List<List<String>>) =
        groups.all { group -> labels.any { label -> group.any(label::contains) } }

    private fun visibleText(): List<String> = buildList {
        walk { node ->
            if (node.isVisibleToUser) {
                node.text?.toString()?.takeIf(String::isNotBlank)?.let(::add)
                node.contentDescription?.toString()?.takeIf(String::isNotBlank)?.let(::add)
            }
            false
        }
    }

    private fun tap(labels: List<String>): Boolean = walk { node ->
        if (!node.isVisibleToUser ||
            (node.text?.toString() !in labels && node.contentDescription?.toString() !in labels)) false
        else {
            var current: AccessibilityNodeInfo? = node
            var clicked = false
            repeat(6) {
                if (!clicked) {
                    val candidate = current
                    if (candidate?.isClickable == true) clicked =
                        candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    current = candidate?.parent
                }
            }
            clicked
        }
    }

    private fun walk(visit: (AccessibilityNodeInfo) -> Boolean): Boolean {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        fun traverse(node: AccessibilityNodeInfo): Boolean {
            if (visit(node)) return true
            return (0 until node.childCount).any { i -> node.getChild(i)?.let(::traverse) == true }
        }
        return traverse(root)
    }

    private fun report(message: String) = instrumentation.sendStatus(0, Bundle().apply {
        putString("stream", "\nRow51_52ActivityLaunchDeliveryTest: $message\n")
    })

    private companion object {
        val home = listOf(listOf("Good morning", "Good evening", "صباح الخير", "مساء الخير"))
        val scan = listOf(listOf("Actual scanner capabilities", "إمكانيات المسح الفعلية"))
        val source = listOf(listOf("Step 1: choose a file", "الخطوة 1: اختيار الملف"))
        // The automatic last-document action must leave an effect beyond opening Print Source.
        val lastDocumentOutcome = listOf("There is no earlier document yet", "لا يوجد مستند سابق بعد",
            "The last document is no longer on the device", "آخر مستند لم يعد موجودًا على الجهاز",
            "Document preview", "معاينة المستند")
    }
}
