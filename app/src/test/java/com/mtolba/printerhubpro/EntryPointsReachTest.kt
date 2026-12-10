package com.mtolba.printerhubpro

import com.mtolba.printerhubpro.core.LaunchRequest
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 50.51 / row 50.56: every door the app publishes opens the app's one print flow, and the door
 * itself is the only thing that decides which flow that is.
 *
 * Why this file exists: the doors are declared in four places that no compiler ties together - the
 * manifest, res/xml/shortcuts.xml, the Quick Settings tile and the widget - and each of them names a
 * target activity by hand. A door that still names the Compose activity opens a second app's print
 * path: the screens are the same words over a different flow, so it looks wired and is not. These
 * tests fail by name when a door is pointed back at MainActivity, when a shortcut's action is one
 * the host does not read, when the activity stops reading its launch intent at all, or when the
 * Compose activity is left exported so that something outside the app can still open it by name.
 *
 * Written against the real files; compiled and run by CI's Kotlin unit-test job.
 */
class EntryPointsReachTest {

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(vararg candidates: String): File {
        val tried = candidates.flatMap { listOf("app/$it", it) }.map(::File)
        val found = tried.firstOrNull { it.isFile }
        assertNotNull("guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}", found)
        return found!!
    }

    private val manifest by lazy { source("src/main/AndroidManifest.xml").readText() }
    private val shortcuts by lazy { source("src/main/res/xml/shortcuts.xml").readText() }
    private val activity by lazy { source("src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText() }
    private val composeActivity by lazy { source("src/main/java/com/mtolba/printerhubpro/MainActivity.kt").readText() }

    private fun activityBlock(name: String): String {
        val start = manifest.indexOf("android:name=\".$name\"")
        assertTrue("the manifest must declare .$name", start >= 0)
        val open = manifest.indexOf('>', start)
        assertTrue("the manifest's .$name element must be closed", open > start)
        // A component with no intent filters is one self-closing tag; one with filters has a body.
        if (manifest.substring(start, open).trimEnd().endsWith("/")) return manifest.substring(start, open)
        val end = manifest.indexOf("</activity>", open)
        assertTrue("the manifest's .$name block must be closed", end > open)
        return manifest.substring(start, end)
    }

    @Test
    fun `the tile opens the Flutter activity`() {
        val tile = source("src/main/java/com/mtolba/printerhubpro/tile/QuickPrintTileService.kt").readText()
        assertTrue(
            "the Quick Settings tile must open FlutterFrontendActivity: its print flow is the only print flow",
            tile.contains("Intent(this, FlutterFrontendActivity::class.java)"),
        )
        assertFalse("the tile must not open the Compose activity", tile.contains("MainActivity::class.java"))
        assertTrue(
            "the tile's action is the one LaunchRequest reads as the print flow",
            tile.contains("QuickPrintWidgetProvider.ACTION_QUICK_PRINT"),
        )
    }

    @Test
    fun `the widget opens the Flutter activity`() {
        val widget = source("src/main/java/com/mtolba/printerhubpro/widget/QuickPrintWidgetProvider.kt").readText()
        assertTrue(
            "the home-screen widget must open FlutterFrontendActivity",
            widget.contains("Intent(context, FlutterFrontendActivity::class.java)"),
        )
        assertFalse("the widget must not open the Compose activity", widget.contains("MainActivity::class.java"))
        assertTrue(widget.contains("ACTION_QUICK_PRINT"))
    }

    @Test
    fun `every published shortcut targets the Flutter activity`() {
        val targets = Regex("android:targetClass=\"([^\"]+)\"").findAll(shortcuts).map { it.groupValues[1] }.toList()
        assertEquals(
            "every shortcut in res/xml/shortcuts.xml opens FlutterFrontendActivity; one that names another " +
                "activity opens another flow",
            listOf("com.mtolba.printerhubpro.FlutterFrontendActivity"),
            targets.distinct(),
        )
        assertEquals("all three shortcuts must be checked, not just the first", 3, targets.size)
    }

    @Test
    fun `each shortcut's action is one the host reads`() {
        val actions = Regex("android:action=\"([^\"]+)\"").findAll(shortcuts).map { it.groupValues[1] }.toSet()
        val request = source("src/main/java/com/mtolba/printerhubpro/core/LaunchRequest.kt").readText()
        val widget = source("src/main/java/com/mtolba/printerhubpro/widget/QuickPrintWidgetProvider.kt").readText()
        assertTrue(
            "the Quick Print shortcut's action must be the one the parser reads",
            actions.contains("com.mtolba.printerhubpro.action.QUICK_PRINT"),
        )
        assertTrue(widget.contains("com.mtolba.printerhubpro.action.QUICK_PRINT"))
        assertTrue(
            "print-the-last-document must be the action LaunchRequest recognises, or the shortcut opens the " +
                "document step without taking its action",
            actions.contains(LaunchRequest.ACTION_PRINT_LAST_DOCUMENT),
        )
        assertTrue(request.contains("ACTION_PRINT_LAST_DOCUMENT"))
        assertTrue(
            "the scan shortcut names a section; a shortcut that names none would open the flow's first step",
            actions.contains("com.mtolba.printerhubpro.action.START_SCAN"),
        )
        assertTrue(shortcuts.contains("com.mtolba.printerhubpro.extra.OPEN_SECTION"))
    }

    @Test
    fun `the manifest gives the doors to the Flutter activity and leaves none on the Compose one`() {
        val flutter = activityBlock("FlutterFrontendActivity")
        val compose = activityBlock("MainActivity")
        listOf(
            "android.intent.action.VIEW",
            "android.nfc.action.NDEF_DISCOVERED",
            "com.mtolba.printerhubpro.action.QUICK_PRINT",
        ).forEach { action ->
            assertTrue(
                "FlutterFrontendActivity must receive $action: every door opens the app's one print flow",
                flutter.contains(action),
            )
            assertFalse(
                "MainActivity must not receive $action any more: it opens the Compose print path, which is " +
                    "a second flow behind the same words",
                compose.contains(action),
            )
        }
        assertTrue(
            "the tolbaprint://printer link and an NFC tag carry the same URI",
            flutter.contains("android:scheme=\"tolbaprint\" android:host=\"printer\""),
        )
        assertTrue(
            "the launcher shortcuts belong to the activity the launcher starts",
            flutter.contains("android.app.shortcuts"),
        )
        assertFalse(
            "the Compose activity has no door left: it is not an entry point",
            compose.contains("<intent-filter>"),
        )
    }

    @Test
    fun `the Compose activity is not exported, so nothing outside the app can open it`() {
        // Exported is a door even with no intent filter on it: any app on the device can start an exported
        // component by name, without a filter, and land the user in the Compose shell. "No entry point" and
        // "no way in" are different claims, and only the second one is true of this activity.
        val compose = activityBlock("MainActivity")
        val flutter = activityBlock("FlutterFrontendActivity")
        assertTrue(
            "MainActivity must be android:exported=\"false\": an exported activity is reachable by name " +
                "from any other app, which is a door with no filter on it",
            compose.contains("android:exported=\"false\""),
        )
        assertFalse(
            "MainActivity must not be exported",
            compose.contains("android:exported=\"true\""),
        )
        assertTrue(
            "FlutterFrontendActivity must stay exported: it is the app, and the launcher, the shortcuts, " +
                "the tile, the widget, the tolbaprint link and other apps' print intents all reach it",
            flutter.contains("android:exported=\"true\""),
        )
    }

    @Test
    fun `the three Compose doors that offered printing hand the user to the Flutter flow`() {
        // These are paths a person actually takes inside the Compose shell: the home screen's "print a new file",
        // Help's print entry, and Alerts' print entry. Each one used to open a Compose print screen; each one now
        // asks the Flutter activity for the flow's first step. A door that kept its old destination would open a
        // route with no next step, which is the defect this whole change exists to remove.
        val home = source("src/main/java/com/mtolba/printerhubpro/ui/screens/HomeScreen.kt").readText()
        assertTrue(
            "the home screen's print control must call onStartPrint, not navigate to a screen that no longer exists",
            home.contains("onClick = onStartPrint"),
        )
        assertFalse("the home screen must not name a Compose print screen", home.contains("AppScreen.CHOOSE_FILE"))
        listOf(
            "HomeScreen" to "onStartPrint = { openFlutterPrint() }",
            "HelpSupportScreen" to "onOpenPrintSetup = { openFlutterPrint() }",
            "AlertsScreen" to "onOpenPrintSetup = { openFlutterPrint() }",
        ).forEach { (screen, wiring) ->
            assertTrue(
                "$screen's print entry must be wired to openFlutterPrint in MainActivity: it is a door into the " +
                    "one flow, not a second journey",
                composeActivity.contains(wiring),
            )
        }
        // And the door it opens is the same request a shortcut produces.
        assertTrue(
            "openFlutterPrint must start FlutterFrontendActivity, the activity every other door opens",
            composeActivity.contains("Intent(this, com.mtolba.printerhubpro.FlutterFrontendActivity::class.java)"),
        )
        assertTrue(
            "openFlutterPrint must ask for the print flow's first step by its OpenSection name",
            composeActivity.contains("com.mtolba.printerhubpro.core.OpenSection.PRINT_SOURCE"),
        )
    }

    @Test
    fun `the Flutter activity reads its launch intent and delivers one request`() {
        assertTrue(
            "the activity must read the intent through LaunchRequest, the one place the doors are read",
            activity.contains("LaunchRequest.from(intent)"),
        )
        assertTrue(
            "the request must be delivered as launch_request, the event the shell listens for",
            activity.contains("EVENT_TYPE_LAUNCH_REQUEST"),
        )
        assertTrue(
            "a recreate must not replay a launch the user already left",
            activity.contains("if (savedInstanceState == null)"),
        )
        assertFalse(
            "the Compose activity must not decide a launch destination any more; InitialScreen is gone",
            composeActivity.contains("InitialScreen"),
        )
        assertTrue(
            "nothing may open the Compose activity to print: openNativePrint opened the Compose print screen",
            !activity.contains("METHOD_OPEN_NATIVE_PRINT"),
        )
    }
}
