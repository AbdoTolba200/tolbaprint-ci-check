package com.mtolba.printerhubpro

import com.mtolba.printerhubpro.model.AppScreen
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 50.51: the bottom bar is four doors, and none of them is a print screen.
 *
 * Why this file exists: the print journey left the Compose shell for the one Flutter flow, and the
 * bar used to carry its own door into that journey - CHOOSE_FILE, whose label is "اختيار ملف". Deleting
 * the journey deleted the item, but nothing asserted what the bar holds, so a fifth door could be put
 * back with no test going red, and a bar item that opens a Compose print screen would be a second print
 * path behind the same words. That is the shape of defect this file exists to catch.
 *
 * The removal is the point: the bar shows Home, Printers, Jobs and More, in that order, and printing
 * happens in the Flutter flow every door opens. There is no tab labelled "الطباعة" and no bar item that
 * opens a print screen, because there is no Compose print screen left to open.
 *
 * Written against the real files; compiled and run by CI's Kotlin unit-test job.
 */
class BottomBarDoorsTest {

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(vararg candidates: String): File {
        val tried = candidates.flatMap { listOf("app/$it", it) }.map(::File)
        val found = tried.firstOrNull { it.isFile }
        assertNotNull("guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}", found)
        return found!!
    }

    private val activity by lazy { source("src/main/java/com/mtolba/printerhubpro/MainActivity.kt").readText() }

    /** The items the bar renders, read from the one list the bar is built from. */
    private fun primaryScreens(): List<String> {
        val marker = "val primaryScreens = remember { listOf("
        val start = activity.indexOf(marker)
        assertTrue("MainActivity must build the bottom bar from a primaryScreens list", start >= 0)
        val open = start + marker.length
        val close = activity.indexOf(')', open)
        assertTrue("the primaryScreens list must be closed", close > open)
        return activity.substring(open, close).split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    @Test
    fun `the bar has four doors and no print door among them`() {
        assertEquals(
            "the bottom bar is Home, Printers, Jobs and More - in that order, and nothing else. " +
                "A fifth item here is a second way through the app, which is the thing this spec removed.",
            listOf("AppScreen.HOME", "AppScreen.PRINTERS", "AppScreen.JOBS", "AppScreen.MORE"),
            primaryScreens(),
        )
    }

    @Test
    fun `the labels on those four doors are the app's own`() {
        // The bar renders screen.label, so the label a user reads is the enum's, and these are the four.
        assertTrue(
            "the bar must render each screen's own label; a hard-coded string here would drift from the enum",
            activity.contains("label = { Text(screen.label) }"),
        )
        val bar = primaryScreens().map { name ->
            val screen = AppScreen.entries.first { "AppScreen.${it.name}" == name }
            screen.label
        }
        assertEquals(
            "the bar reads الرئيسية, الطابعات, المهام, المزيد. Printing is not one of them: the print " +
                "journey is the Flutter flow, and a bar item that opened a Compose print screen would be " +
                "the second path this change removed.",
            listOf("الرئيسية", "الطابعات", "المهام", "المزيد"),
            bar,
        )
    }

    @Test
    fun `no Compose print screen is an AppScreen any more`() {
        val gone = listOf(
            "PRINT", "PRINT_SETUP", "CHOOSE_FILE", "CHOOSE_PRINTER", "PREVIEW", "CONFIRM_PRINT", "LIVE_JOB",
        )
        gone.forEach { name ->
            assertTrue(
                "AppScreen.$name must not exist: its screen was deleted with the Compose print journey, and " +
                    "a screen constant that survives is a door someone can wire back up",
                AppScreen.entries.none { it.name == name },
            )
        }
        assertTrue(
            "the old file-chooser tab is gone by name as well",
            !activity.contains("AppScreen.CHOOSE_FILE"),
        )
    }
}
