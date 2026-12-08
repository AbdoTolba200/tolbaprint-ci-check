package com.mtolba.printerhubpro.acceptance

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The share that launches the app.
 *
 * printer-sim run 38 measured the defect this test exists for: the drive force-stopped the app,
 * sent ACTION_SEND with a content:// PDF, the app cold-started in 3.3s and stayed on Home. The
 * preview wait's own dump showed the five-tab bar and nothing else, for four minutes, until the
 * drive's own timeout ended the run. Every warm-path share test passed throughout, because a warm
 * app has already mounted the share card and the question is answered differently.
 *
 * What "cold" means here, precisely: the flag that broke this is per activity instance
 * (quickPrintCardAvailable starts false on every FlutterFrontendActivity), so a fresh
 * ActivityScenario with the SEND intent reproduces the state exactly. The test does NOT
 * force-stop the app - the instrumentation runs inside that process, so stopping it would kill
 * the test - and it does not need to: the state that mattered was never the process, it was the
 * unmounted card.
 *
 * What this proves: a SEND intent delivered to a fresh shell reaches the preview screen, with the
 * screen itself as the evidence. What it does not prove: that the process was not running before
 * it started (that is run 38's measurement and the sim's job), or that the print goes through
 * after the preview.
 */
@RunWith(AndroidJUnit4::class)
class ColdStartShareIntakeTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    /**
     * A genuinely first launch, which is the case a new user is in.
     *
     * This test used to clear first-run state instead, because run 18 failed here with the screen
     * saying "Allow TolbaPrint to send you notifications? | Allow | Don't allow". That narrowing is
     * gone: a share now pre-empts first-run - the preview comes first whatever the app's start-up
     * state, and POST_NOTIFICATIONS is not requested at launch at all but when a job is first
     * submitted. Onboarding is left unseen here on purpose, so this test fails if either of those
     * ever comes back in front of a shared document.
     */
    @Before
    fun aGenuinelyFirstLaunch() {
        context.getSharedPreferences("flutter_ui_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("has_seen_onboarding", false)
            .commit()
    }

    @Test
    fun aSendIntentIntoAFreshShellReachesTheShareCard() {
        ActivityScenario.launch<Activity>(aSendIntent()).use {
            val sawRoot = awaitRoot(timeoutMs = 45_000)
            assertTrue(
                "no accessibility root at all after 45s: the semantics tree never came up, so this " +
                    "test cannot say whether the preview appeared",
                sawRoot
            )
            // Two things, because either alone can be a coincidence: the shared document's own name
            // proves the app has the file in hand, and the card's own control proves this is the card
            // and not, say, the Files list. Run 19 is why the assertion is the card and not the
            // preview: the share landed on "Back to Home | Jobs | tolba-test.pdf | Page count not
            // known yet | No default printer, pick one first | Add a printer | Print | Edit | Cancel",
            // which is the right screen and the step before the preview. Asserting the preview header
            // there asserted a screen the user has not asked for yet.
            val sawFile = awaitAnyOf(listOf(SHARED_FILE_NAME), timeoutMs = 45_000)
            val sawCard = awaitAnyOf(CARD_MARKERS, timeoutMs = 15_000)
            assertTrue(
                "the shared document's name never appeared: the app does not have the file. The " +
                    "screen was: " + describeScreen(),
                sawFile != null
            )
            assertTrue(
                "the shared document is held but the share card is not on screen. The screen was: " +
                    describeScreen(),
                sawCard != null
            )
        }
    }

    /**
     * The card answers the question the person is actually holding: how much paper is this.
     *
     * Run 42 measured the card saying "Page count not known yet" about a PDF it had just been handed,
     * and that sentence is worse than nothing - it asks the reader to open the file and count. The
     * fixture here is one page, so the card must say a count, and it must say it before the document
     * is opened: the count is read at intake precisely so that the person does not have to press Edit
     * to find out what they are about to print.
     *
     * This is the one thing the simulator cannot reach. A shell cannot insert into MediaStore on
     * API 29+, so every sim run hands the app an unreadable path and the sim's own page line is a
     * statement about the harness, not about the app. Here the app is handed a real content:// URI
     * from its own provider and reads the count through the platform's own renderer.
     */
    @Test
    fun theCardSaysHowManyPagesBeforeTheFileIsOpened() {
        ActivityScenario.launch<Activity>(aSendIntent()).use {
            val sawCard = awaitAnyOf(CARD_MARKERS, timeoutMs = 45_000)
            assertTrue(
                "the share card never appeared, so this test cannot say anything about the page line. " +
                    "The screen was: " + describeScreen(),
                sawCard != null
            )
            // A count, not a state. The wait covers the moment between the card mounting and the
            // intake count landing; anything still uncounted after this is the defect.
            val sawCount = awaitAnyOf(PAGE_COUNT_MARKERS, timeoutMs = 30_000)
            val said = describeScreen()
            assertTrue(
                "the card is on screen but does not say how many pages it has. The fixture is a " +
                    "one-page PDF the app can open, so the line must read \"1 pages\" (or \"1 صفحة\"). " +
                    "The screen was: " + said,
                sawCount != null
            )
            for (notACount in NOT_A_COUNT_MARKERS) {
                assertTrue(
                    "the card says \"" + notACount + "\" about a one-page PDF it can read. A count it " +
                        "has is a count it must show. The screen was: " + said,
                    !said.contains(notACount)
                )
            }
        }
    }

    private fun aSendIntent(): Intent {
        val uri = aPdfTheAppCanRead()
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setClassName(context, "com.mtolba.printerhubpro.FlutterFrontendActivity")
        }
    }

    /**
     * The same one-page PDF the simulator scenario shares (tools/sim/fixtures/tolba-test.pdf, copied
     * into the test assets), so this test and printer-sim run 38 hand the app identical bytes. A
     * hand-written minimal PDF would have been a second fixture with a second chance of being
     * rejected by the renderer, and a rejection would have read as "the preview never appeared".
     */
    private fun aPdfTheAppCanRead(): Uri {
        val dir = File(context.cacheDir, "scans").apply { mkdirs() }
        val file = File(dir, "tolba-test.pdf")
        instrumentation.context.assets.open("tolba-test.pdf").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    }

    private fun awaitRoot(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (instrumentation.uiAutomation.rootInActiveWindow != null) return true
            Thread.sleep(500)
        }
        return false
    }

    private fun awaitAnyOf(markers: List<String>, timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            if (root != null) {
                for (marker in markers) {
                    if (find(root, marker)) return marker
                }
            }
            Thread.sleep(500)
        }
        return null
    }

    private fun find(node: AccessibilityNodeInfo, needle: String): Boolean {
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        if (text.contains(needle) || desc.contains(needle)) return true
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (find(child, needle)) return true
        }
        return false
    }

    /** Everything the root's own children say, so a failure names the screen instead of the timeout. */
    private fun describeScreen(): String {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return "(no root)"
        val said = mutableListOf<String>()
        fun walk(node: AccessibilityNodeInfo) {
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let { said.add(it) }
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { said.add(it) }
            for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it) }
        }
        walk(root)
        return said.take(40).joinToString(" | ")
    }

    private companion object {
        /** The fixture's name, as the card shows it. */
        const val SHARED_FILE_NAME = "tolba-test.pdf"

        /**
         * The share card's own control, in both languages the app ships. "Back to Home" is on the card
         * and nowhere else; the card's other controls ("Print", "Add a printer") also appear in the
         * settings list, so they cannot carry this on their own.
         */
        val CARD_MARKERS = listOf("Back to Home", "عودة للرئيسية")

        /**
         * The count, as the card words it for a one-page document (quickPrintText 'pages' -> "{n} pages",
         * and its Arabic counterpart). Deliberately the count itself: a sentence that only mentions
         * pages would pass on "Page count not known yet" too.
         */
        val PAGE_COUNT_MARKERS = listOf("1 pages", "1 صفحة")

        /** The three sentences the card uses when it has no count. None may appear for a readable PDF. */
        val NOT_A_COUNT_MARKERS = listOf(
            "Page count not known yet",
            "عدد الصفحات غير معروف بعد",
            "This file's page count could not be read.",
            "The page count is read when the document is opened."
        )
    }
}
