package com.mtolba.printerhubpro.service

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The print service sends; it does not open. A job that arrives from another app's print dialog is
 * spooled and sent behind the scenes, and the user never leaves the dialog they printed from - so
 * nothing on that path may start an activity, on success or on any failure branch. A screen that
 * appeared while someone was printing from Word would read as the app taking the job over.
 *
 * This is a source guard rather than a behaviour test because the thing being prevented is the
 * absence of a call: no test can observe a screen that never appears, and the branch that would
 * show one is the branch nobody exercises (a spool that failed, a printer that vanished between the
 * dialog and the send). So the whole file is checked, and the notification path is checked
 * separately: its launch intent is a tap target, which is the user's choice, not the app's.
 */
class PrintServiceOpensNothingTest {

    private fun source(vararg candidates: String): File {
        val tried = candidates.flatMap { listOf("app/$it", it) }.map(::File)
        val found = tried.firstOrNull { it.isFile }
        assertNotNull("guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}", found)
        return found!!
    }

    private val service by lazy {
        source("src/main/java/com/mtolba/printerhubpro/service/TolbaPrintPrintService.kt").readText()
    }

    @Test
    fun `the queued-job path starts no activity`() {
        // Six names, checked as absent. A service that reached a screen through a broadcast and a
        // receiver would not name any of them. This case is worth keeping because the direct call is the
        // one that has actually happened; the failJob count in the next case is the part that cannot be
        // renamed around.
        listOf(
            "startActivity" to "starting an activity from the print service would put a screen in front of " +
                "another app's print dialog",
            "startActivities" to "same rule: the service opens nothing",
            "PendingIntent" to "the service builds no intents of its own; a pending intent here is a launch " +
                "waiting for a branch to fire",
            "Intent(" to "no Intent may be constructed in the service: every one of them is a door",
            "MainActivity" to "the Compose activity must not be reachable from the service",
            "FlutterFrontendActivity" to "the Flutter activity must not be reachable from the service either",
        ).forEach { (token, why) ->
            assertFalse(
                "TolbaPrintPrintService.kt names $token - $why. The service declares a printer and sends the " +
                    "job; the app does not open.",
                service.contains(token),
            )
        }
    }

    @Test
    fun `the failure branches say it on the job and stop there`() {
        // Every refusal in the service is a status line plus printJob.fail, never a screen. If a failure grows a
        // UI, this fails by name.
        val failCalls = Regex("failJob\\(").findAll(service).count()
        assertTrue("the service must still report failures on the job itself", failCalls >= 5)
        assertTrue(
            "a failed job reports through printJob.fail, which the dialog and the notification show",
            service.contains("printJob.fail("),
        )
        assertTrue(
            "a completed job reports through printJob.complete",
            service.contains("printJob.complete()"),
        )
    }

    @Test
    fun `the notification's launch intent is a tap target, not a launch`() {
        val notifications = source("src/main/java/com/mtolba/printerhubpro/service/PrinterEventNotifications.kt").readText()
        assertFalse(
            "the notification helper must not start an activity itself: it attaches a tap target and the user " +
                "decides whether to open the app",
            notifications.contains("startActivity"),
        )
        assertTrue(
            "the only launch in that file is the notification's content intent",
            notifications.contains("PendingIntent.getActivity("),
        )
        assertTrue(
            "and it is built from the launcher intent, so it opens the app the way the icon does",
            notifications.contains("getLaunchIntentForPackage"),
        )
    }

    @Test
    fun `the service's settings hooks open the app the user already uses`() {
        val xml = source("src/main/res/xml/tolbaprint_printservice.xml").readText()
        listOf("settingsActivity", "addPrintersActivity", "advancedPrintOptionsActivity").forEach { hook ->
            assertTrue(
                "the print service's $hook must open FlutterFrontendActivity: the Compose activity is no longer " +
                    "an entry point, and a hook pointing at it would open a shell with no way back to the flow",
                xml.contains("android:$hook=\"com.mtolba.printerhubpro.FlutterFrontendActivity\""),
            )
        }
        assertFalse(
            "no print-service hook may point at the Compose activity",
            xml.contains("MainActivity"),
        )
    }
}
