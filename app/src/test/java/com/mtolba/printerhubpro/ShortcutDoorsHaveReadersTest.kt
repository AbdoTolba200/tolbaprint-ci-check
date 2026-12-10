package com.mtolba.printerhubpro

import com.mtolba.printerhubpro.core.LaunchRequest
import com.mtolba.printerhubpro.core.OpenSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Row 50.56: every shortcut reaches something a person can act on, and the app is tested with the
 * app closed and open.
 *
 * The row's failure is not that a known shortcut misbehaves - it is that `res/xml/shortcuts.xml` is
 * a list the launcher reads and nothing else does. A shortcut declared there with an action no
 * reader serves opens the app on whatever screen it happened to start on, under a label that
 * promises something else: the scan shortcut used to open the home screen while calling itself
 * "start a scan".
 *
 * So this test does not assert that the three shortcuts we know about work. It walks the file, and
 * fails on any entry the host cannot read - including one added tomorrow by someone who edited the
 * XML and stopped there. That is the mistake this row keeps producing.
 *
 * Two rules per declared shortcut:
 *  1. [LaunchRequest.read] turns its action and its section extra into a request that asks for
 *     something. `asksForNothing` is the host's own word for "a door with no reading".
 *  2. It points at the activity that reads a launch request, so the door cannot be aimed at a shell
 *     that ignores it.
 *
 * What this cannot prove, and does not claim: the "two steps or fewer" half of the row is a count of
 * taps from the launcher to a printed job, and that needs a device. The cold/warm half is the
 * one-shot rule in FlutterFrontendActivity (a section is read on a fresh launch and delivered once),
 * which needs an activity, not a JVM.
 */
class ShortcutDoorsHaveReadersTest {

    /** Unit tests run with the app module as the working directory, as Row47_TheBudgetHasOneCopyTest assumes. */
    private fun moduleRoot(): File = if (File("src/main").isDirectory) File(".") else File("..")

    private fun elements(parent: Element): List<Element> =
        (0 until parent.childNodes.length)
            .map { parent.childNodes.item(it) }
            .filterIsInstance<Element>()

    private fun shortcuts(): List<Element> {
        val file = File(moduleRoot(), "src/main/res/xml/shortcuts.xml")
        assertTrue("shortcuts.xml not found at ${file.absolutePath}", file.isFile)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("shortcut")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    @Test
    fun everyDeclaredShortcutIsOneTheHostReads() {
        val doors = shortcuts()
        assertTrue("res/xml/shortcuts.xml declares no shortcut at all", doors.isNotEmpty())

        for (door in doors) {
            val id = door.getAttribute("android:shortcutId")
            val intent = elements(door).firstOrNull { it.tagName == "intent" }
            assertTrue("shortcut '$id' has no <intent>", intent != null)

            val action = intent!!.getAttribute("android:action")
            val target = intent.getAttribute("android:targetClass")
            val section = elements(intent)
                .filter { it.tagName == "extra" && it.getAttribute("android:name") == OpenSection.EXTRA }
                .map { it.getAttribute("android:value") }
                .firstOrNull()

            val request = LaunchRequest.read(action, null, section)
            assertFalse(
                "shortcut '$id' is declared in res/xml/shortcuts.xml and nothing reads it " +
                    "(action='$action', section='$section'): the launcher would open the app on " +
                    "whatever screen it starts on, under a name that promises something else. " +
                    "Either give it a reading in LaunchRequest.read or remove it from the XML.",
                request.asksForNothing
            )
            assertEquals(
                "shortcut '$id' points at '$target', which does not read a launch request; " +
                    "the door would open the app and ask it for nothing",
                "com.mtolba.printerhubpro.FlutterFrontendActivity",
                target
            )
        }
    }
}
