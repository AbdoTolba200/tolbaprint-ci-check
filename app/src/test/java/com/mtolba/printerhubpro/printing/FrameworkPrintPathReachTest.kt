package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Why this file exists: useFrameworkPath is set by one Compose switch, ui/screens/PrintSetupScreen.kt:151,
 * and no Flutter path can ever reach it. The app that ships is the Flutter front end, and it prints
 * DIRECT_BACKEND raw bytes; the framework path hands the job to PrintManager.print instead, which prints
 * through the platform and knows nothing about the direct payload the screen filled in (scaling, fit/fill,
 * quality). So the day someone wires a Flutter route to the framework path without giving the Flutter user
 * a control for it, these tests fail and say so, rather than the change landing quietly and the options on
 * the screen meaning something else than what gets printed.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class FrameworkPrintPathReachTest {

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(vararg candidates: String): File {
        val tried = candidates.flatMap { listOf("app/$it", it) }.map(::File)
        val found = tried.firstOrNull { it.isFile }
        assertNotNull("guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}", found)
        return found!!
    }

    private fun sourceDir(relative: String): File {
        val found = listOf("app/$relative", relative).map(::File).firstOrNull { it.isDirectory }
        assertNotNull("guard must find the directory $relative from ${File(".").absolutePath}", found)
        return found!!
    }

    private val frameworkTokens =
        listOf("useFrameworkPath", "setUseFramework", "AndroidPrintDispatcher", "PrintManager")

    @Test
    fun `no Flutter route can select the framework print path`() {
        val bridge = source("src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
        val dart = source(
            "../flutter_ui/lib/src/bridge/tolba_bridge.dart",
            "flutter_ui/lib/src/bridge/tolba_bridge.dart"
        ).readText()

        // This case is a name check on two files: the four tokens below are the names the framework path
        // used. A framework path reached through PrintDocumentAdapter directly, or PrintHelper for images,
        // or the same flag under a new name, would pass it. The case after this one is the guard - it
        // enumerates the printing directory and asserts the exact set of files that know PrintManager.
        frameworkTokens.forEach { token ->
            assertFalse(
                "FlutterFrontendActivity.kt names $token. The Flutter app prints DIRECT_BACKEND raw bytes; a " +
                    "Flutter route into the framework path would print through PrintManager with none of the " +
                    "options the screen offered. Give the Flutter user a control for it first, then this guard.",
                bridge.contains(token)
            )
            assertFalse(
                "tolba_bridge.dart names $token, so the Flutter side can ask for the framework path. Same trap " +
                    "as above: the options the Flutter screen filled in are not what PrintManager would print.",
                dart.contains(token)
            )
        }
    }

    @Test
    fun `the framework print path has exactly one door`() {
        val dir = sourceDir("src/main/java/com/mtolba/printerhubpro/printing")
        val files = dir.listFiles { f -> f.isFile && f.extension == "kt" }?.toList().orEmpty()
        assertTrue("guard must see the printing sources under ${dir.absolutePath}", files.size > 20)

        assertEquals(
            "PrintManager.print must be called from AndroidPrintDispatcher.printFile alone. A second call site " +
                "is a second door into the framework path that no screen controls and no other test would see.",
            listOf("AndroidPrintDispatcher.kt"),
            files.filter { it.readText().contains("manager.print(") }.map { it.name }
        )
        assertEquals(
            "Only AndroidPrintDispatcher may know PrintManager at all: anything else reaching for it is building " +
                "the framework path somewhere the expert switch does not govern.",
            listOf("AndroidPrintDispatcher.kt"),
            files.filter { it.readText().contains("PrintManager") }.map { it.name }
        )
    }

    @Test
    fun `nothing turns the framework path on`() {
        // The one control that could switch printing to PrintManager was the expert switch in
        // ui/screens/PrintSetupScreen.kt. That screen is gone with the rest of the Compose print journey, and the
        // framework path now has no door at all - which is the strongest form of the rule this guard exists for:
        // no screen can move printing away from the direct path without the user knowing what it changes.
        val setupScreen = listOf(
            "app/src/main/java/com/mtolba/printerhubpro/ui/screens/PrintSetupScreen.kt",
            "src/main/java/com/mtolba/printerhubpro/ui/screens/PrintSetupScreen.kt",
        ).map(::File)
        assertTrue(
            "PrintSetupScreen.kt is back. If a screen offers the framework path again, this guard has to be " +
                "rewritten around it, not deleted.",
            setupScreen.none { it.exists() },
        )
        val ui = sourceDir("src/main/java/com/mtolba/printerhubpro/ui")
        val offenders = ui.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().let { t -> t.contains("setUseFramework(") || t.contains("useFrameworkPath") } }
            .map { it.name }.toList()
        assertEquals(
            "no Compose screen may turn the framework print path on: it prints through PrintManager with none of " +
                "the options the screen offers.",
            emptyList<String>(),
            offenders,
        )
        val activity = source("src/main/java/com/mtolba/printerhubpro/MainActivity.kt").readText()
        assertFalse("MainActivity sets the framework path itself.", activity.contains("setUseFramework("))
    }

}
