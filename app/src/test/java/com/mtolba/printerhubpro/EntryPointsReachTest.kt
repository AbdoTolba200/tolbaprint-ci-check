package com.mtolba.printerhubpro

import com.mtolba.printerhubpro.core.LaunchRequest
import com.mtolba.printerhubpro.core.OpenSection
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
        // The link and the tag carry the same URI, checked as a scheme/host pair inside the filter that
        // declares it rather than as one substring: a manifest reformatted so the two attributes sit on
        // separate lines, or in the other order, is not a defect and must not turn this red.
        val linkFilter = intentFilters(flutter).firstOrNull {
            it.contains("android.intent.action.VIEW") && it.contains("android.intent.category.BROWSABLE")
        }
        assertNotNull("the manifest must declare a VIEW filter for the tolbaprint link", linkFilter)
        assertTrue(
            "the tolbaprint://printer link must carry scheme tolbaprint and host printer on the same <data> " +
                "element, in either order",
            dataPairs(linkFilter!!).contains("tolbaprint" to "printer"),
        )
        val nfcFilter = intentFilters(flutter).firstOrNull { it.contains("android.nfc.action.NDEF_DISCOVERED") }
        assertNotNull("the manifest must declare an NDEF_DISCOVERED filter for an NFC tag", nfcFilter)
        assertTrue(
            "an NFC tag must carry the same tolbaprint://printer URI the link does",
            dataPairs(nfcFilter!!).contains("tolbaprint" to "printer"),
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
        val action = "com.mtolba.printerhubpro.action.QUICK_PRINT"
        val cold = LaunchRequest.onColdStart(false, action, null, null)
        val warm = LaunchRequest.onNewIntent(action, null, null)
        assertEquals(listOf(OpenSection.PRINT_SOURCE, OpenSection.PRINT_SOURCE), listOf(cold?.section, warm?.section))
        assertEquals("a recreate does not deliver a request", null, LaunchRequest.onColdStart(true, action, null, null))

        // The plain JVM rule can be run here, but it cannot prove the Activity wires its real intent
        // or its Flutter listener to the rule. Read just those lifecycle connections; the behavioral
        // no-read witness for both share doors lives in LaunchDoorOneShotTest.
        val create = activity.substringAfter("override fun onCreate(", "").substringBefore("private fun requestNotificationPermissionOnce(")
        val newIntent = activity.substringAfter("override fun onNewIntent(", "").substringBefore("private fun flushPendingLaunch(")
        // 51.61 renamed the call into a helper, and this scan used to pin the old name: it red on a rename that
        // changed no behaviour, which is the shape of witness this file keeps producing and the project keeps
        // removing. What it asserts now is the structure rather than a spelling: find the one function that holds
        // the door call, then require each lifecycle entry to reach it exactly once. Rename the helper and this
        // still passes; stop calling it from either path, or lose the door call itself, and it fails and says
        // which. What it still cannot do is run the Activity - behaviour is LaunchDoorOneShotTest's, and this
        // remains a wiring scan over the source.
        // The nearest function declared before the door call is the one that holds it - walking backwards from
        // the call, not forwards from the top of the file, so the answer is the enclosing function and not the
        // first one that happens to precede it.
        val holdAt = activity.indexOf("launchDoor.hold(")
        assertTrue("the Activity no longer holds the launch door at all", holdAt > 0)
        val holder = Regex("(?:private|internal) fun (\\w+)\\(")
            .findAll(activity.substring(0, holdAt)).lastOrNull()?.groupValues?.get(1)
        assertNotNull("no function in the Activity encloses the launch door call", holder)
        // The declaration of the holder itself sits between onNewIntent and the next function, so a plain count
        // sees two; the lookbehind keeps calls only. What is asserted is calls per lifecycle entry, which is the
        // fact the door depends on.
        fun callsIn(section: String): Int =
            Regex("(?<!fun )\\b" + Regex.escape(holder!!) + "\\(").findAll(section).count()
        assertEquals("onCreate must reach the door's holder exactly once: $holder", 1, callsIn(create))
        assertEquals("onNewIntent must reach the door's holder exactly once: $holder", 1, callsIn(newIntent))
        assertTrue("the cold request uses the actual saved-state flag", create.contains("savedStatePresent = savedInstanceState != null"))
        for (read in listOf("extractExternalUris", "extractSharedLink")) {
            assertTrue(
                "the Activity must defer $read until the cold-start guard accepts the intent",
                Regex("onColdStart\\(savedInstanceState != null\\)\\s*\\{\\s*$read\\(intent\\)").containsMatchIn(create),
            )
        }
        assertTrue("the warm Activity offers the request to the listener", newIntent.contains("flushPendingLaunch()"))
        val listen = activity.substringAfter("override fun onListen(", "").substringBefore("override fun onCancel(")
        assertTrue("a late listener receives the pending request", listen.contains("flushPendingLaunch()"))
        val delivery = activity.substringAfter("private fun flushPendingLaunch(", "").substringBefore("private fun saveTaggedPrinter(")
        val ready = delivery.indexOf("eventSink ?: return")
        val consumed = delivery.indexOf("launchDoor.take()")
        val emitted = delivery.indexOf("EVENT_TYPE_LAUNCH_REQUEST")
        assertTrue("wait for the listener, consume once, then emit launch_request", ready >= 0 && consumed > ready && emitted > consumed)
        // This assertion, the one below it, and the AppScreen.CHOOSE_FILE check in the case above are
        // name-absence checks: they catch a behaviour coming back under the name it had before, and a
        // rename defeats them. They are kept because a revert is far more likely than a rename, and this
        // comment is here so the next reader knows what they do and do not cover.
        assertFalse(
            "the Compose activity must not decide a launch destination any more; InitialScreen is gone",
            composeActivity.contains("InitialScreen"),
        )
        assertTrue(
            "nothing may open the Compose activity to print: openNativePrint opened the Compose print screen",
            !activity.contains("METHOD_OPEN_NATIVE_PRINT"),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Bounding the component list, rather than reading it.
    //
    // Every case above asks about a component it already knows by name: the tile, the widget, the two
    // activities, the shortcuts. None of them would notice a component nobody has named yet. A third
    // activity declared with a LAUNCHER filter, an <activity-alias> pointing at MainActivity and
    // exported, or a fourth exported component are all doors that leave every assertion above green.
    // These three cases bound the list instead.
    // ---------------------------------------------------------------------------------------------

    private data class Component(val tag: String, val name: String, val exported: String?, val block: String)

    private val componentOpen = Regex("<(activity-alias|activity|service|receiver|provider)(?=[\\s/>])")

    /** Every component the manifest declares, in document order, with the body of its element. */
    private fun components(): List<Component> {
        val found = mutableListOf<Component>()
        componentOpen.findAll(manifest).forEach { m ->
            val tag = m.groupValues[1]
            val open = manifest.indexOf('>', m.range.first)
            assertTrue("the manifest's <$tag element must be closed", open > m.range.first)
            val openTag = manifest.substring(m.range.first, open + 1)
            val block: String
            if (openTag.trimEnd().endsWith("/>")) {
                block = openTag
            } else {
                val close = manifest.indexOf("</$tag>", open)
                assertTrue("the manifest's <$tag block must be closed", close > open)
                block = manifest.substring(m.range.first, close)
            }
            val name = Regex("android:name=\"([^\"]+)\"").find(block)?.groupValues?.get(1) ?: ""
            val exported = Regex("android:exported=\"([^\"]+)\"").find(block)?.groupValues?.get(1)
            found += Component(tag, name, exported, block)
        }
        assertTrue("guard must see the manifest's components, saw ${found.size}", found.size >= 5)
        return found
    }

    /** The intent filters a component declares, each on its own, so a door can be read per filter. */
    private fun intentFilters(block: String): List<String> =
        Regex("<intent-filter\\b.*?</intent-filter>", RegexOption.DOT_MATCHES_ALL)
            .findAll(block).map { it.value }.toList()

    /** The scheme/host pairs a block declares, each taken from one <data> element, attribute order free. */
    private fun dataPairs(block: String): Set<Pair<String, String>> =
        Regex("<data\\b[^>]*>").findAll(block).mapNotNull { m ->
            val scheme = Regex("android:scheme=\"([^\"]+)\"").find(m.value)?.groupValues?.get(1)
            val host = Regex("android:host=\"([^\"]+)\"").find(m.value)?.groupValues?.get(1)
            if (scheme != null && host != null) scheme to host else null
        }.toSet()

    @Test
    fun `the manifest declares exactly two activities and no aliases`() {
        val all = components()
        assertEquals(
            "the app must declare exactly two activities: FlutterFrontendActivity, which every door opens, " +
                "and the Compose shell it still carries. A third activity is a screen reachable by a path " +
                "nothing in this file looks at, because every other case here reads a component it already " +
                "knows by name.",
            listOf(".FlutterFrontendActivity", ".MainActivity"),
            all.filter { it.tag == "activity" }.map { it.name },
        )
        assertTrue(
            "no <activity-alias> may be declared. An alias carries its own exported flag and its own intent " +
                "filters, so it is a door that leaves the activity it points at looking clean - the exact " +
                "shape of the hole this case exists to close.",
            all.none { it.tag == "activity-alias" },
        )
    }

    @Test
    fun `exactly three components are exported, and they are the three that must be`() {
        val exported = components().filter { it.exported == "true" }.map { "${it.tag} ${it.name}" }.sorted()
        assertEquals(
            "three components are exported, each for its own reason: FlutterFrontendActivity is the app the " +
                "launcher and every other door starts; TolbaPrintPrintService is bound by the system's print " +
                "framework behind BIND_PRINT_SERVICE; QuickPrintTileService is bound by the tile host behind " +
                "BIND_QUICK_SETTINGS_TILE. A fourth exported component is a door any app on the device can " +
                "open by name, and no other test in the tree would see it.",
            listOf(
                "activity .FlutterFrontendActivity",
                "service .service.TolbaPrintPrintService",
                "service .tile.QuickPrintTileService",
            ).sorted(),
            exported,
        )
    }

    @Test
    fun `no component other than the Flutter activity carries a filter that opens the app`() {
        val doorActions = listOf(
            "android.intent.action.MAIN",
            "android.intent.action.VIEW",
            "android.intent.action.SEND",
            "android.nfc.action.NDEF_DISCOVERED",
            "com.mtolba.printerhubpro.action.QUICK_PRINT",
        )
        val offenders = components()
            .filter { it.name != ".FlutterFrontendActivity" }
            .filter { c -> doorActions.any { c.block.contains(it) } }
            .map { "${it.tag} ${it.name}" }
        assertEquals(
            "only FlutterFrontendActivity may receive an intent that opens the app. Every other component " +
                "either listens for something the system sends it (a tile update, an appwidget update, a " +
                "print service bind) or is not exported at all. A door on any other component is a second " +
                "way in, and the cases above would not see it because none of them reads that component.",
            emptyList<String>(),
            offenders,
        )
    }

}
