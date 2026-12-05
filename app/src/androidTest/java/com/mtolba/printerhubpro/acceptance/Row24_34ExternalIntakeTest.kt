package com.mtolba.printerhubpro.acceptance

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec 24.34: receive a file from an external app through the Android Print Framework and
 * the share/open intents. The emulator half proves the app DECLARES the entry points and
 * that the system resolves them to this app. It does not prove a document arrives and
 * prints: that is the hardware half, human-observed from another app.
 *
 * Status: written, not compiled, not run.
 */
@RunWith(AndroidJUnit4::class)
class Row24_34ExternalIntakeTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val pm = context.packageManager

    @Test
    fun sharedPdfResolvesToThisApp() {
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf").setPackage(context.packageName)
        assertTrue("ACTION_SEND application/pdf resolves to the app", pm.queryIntentActivities(send, 0).isNotEmpty())
    }

    @Test
    fun openWithPdfResolvesToThisApp() {
        val view = Intent(Intent.ACTION_VIEW).setType("application/pdf").setPackage(context.packageName)
            .addCategory(Intent.CATEGORY_DEFAULT)
        assertTrue("ACTION_VIEW application/pdf resolves to the app", pm.queryIntentActivities(view, 0).isNotEmpty())
    }

    @Test
    fun printServiceIsDeclaredAndProtectedByTheSystemBindPermission() {
        val svc = Intent("android.printservice.PrintService").setPackage(context.packageName)
        val found = pm.queryIntentServices(svc, 0)
        assertEquals("exactly one print service", 1, found.size)
        val info = found.first().serviceInfo
        assertTrue(info.name.endsWith("TolbaPrintPrintService"))
        assertEquals("android.permission.BIND_PRINT_SERVICE", info.permission)
    }

    @Ignore(
        "Requires a physical device and a real printer: open a PDF in another app (Files, " +
            "Chrome, Gmail), choose Print, pick TolbaPrint's service, and confirm the job " +
            "reaches the printer. Human-verified; see docs/ACCEPTANCE_HARNESS.md."
    )
    @Test
    fun aDocumentFromAnotherAppPrintsThroughTheFramework() {
        // Nothing to assert in code: the observation is paper from a real printer.
    }
}
