package com.mtolba.printerhubpro.core

import android.content.Context
import com.mtolba.printerhubpro.FlutterFrontendActivity
import com.mtolba.printerhubpro.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.xmlpull.v1.XmlPullParser

/**
 * 50.55: «كل اختصار يفتح رحلة حقيقية قابلة للتنفيذ، ولا يوجد اختصار بلا وظيفة أو اختصار يفتح شاشة فارغة.»
 *
 * The shortcuts are declarations, so the witness reads the declarations the app actually ships -
 * res/xml/shortcuts.xml as the build merges it - and runs each one through the same reader the activity
 * runs it through (LaunchRequest.read). A shortcut whose action nothing reads, or whose section the shell
 * does not know, comes back as a launch that asks for nothing: that is the empty screen this row is about,
 * and it is a red here instead of a person tapping a shortcut and watching nothing happen.
 *
 * What this does not prove: that the journey behind the section renders. That is the shell's, and a
 * shortcut declaration cannot answer it.
 */
@RunWith(RobolectricTestRunner::class)
class Row50_55ShortcutsOpenARealJourneyTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    private data class Shortcut(
        val id: String,
        val action: String,
        val targetClass: String,
        val section: String?
    )

    private fun shippedShortcuts(): List<Shortcut> {
        // RuntimeEnvironment rather than ApplicationProvider: androidx.test:core is an androidTest
        // dependency in this build, so it is not on the unit-test classpath.
        val context: Context = RuntimeEnvironment.getApplication()
        val parser = context.resources.getXml(R.xml.shortcuts)
        val shortcuts = mutableListOf<Shortcut>()
        var id = ""
        var action = ""
        var targetClass = ""
        var section: String? = null
        var inIntent = false

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "shortcut" -> {
                        id = parser.getAttributeValue(androidNs, "shortcutId").orEmpty()
                        action = ""
                        targetClass = ""
                        section = null
                    }
                    "intent" -> {
                        inIntent = true
                        action = parser.getAttributeValue(androidNs, "action").orEmpty()
                        targetClass = parser.getAttributeValue(androidNs, "targetClass").orEmpty()
                    }
                    "extra" -> if (inIntent) {
                        val name = parser.getAttributeValue(androidNs, "name").orEmpty()
                        if (name == OpenSection.EXTRA) {
                            section = parser.getAttributeValue(androidNs, "value")
                        }
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "intent" -> inIntent = false
                    "shortcut" -> shortcuts += Shortcut(id, action, targetClass, section)
                }
            }
        }
        return shortcuts
    }

    @Test
    fun everyShippedShortcutAsksForSomethingTheAppServes() {
        val shortcuts = shippedShortcuts()

        // The set is named, not counted: a fourth shortcut has to be considered here before it ships,
        // which is the only way a test can notice a journey nobody wired.
        assertEquals(
            "the shipped shortcuts changed; each new one needs a journey and a line here",
            setOf("quick_print", "print_last_document", "start_scan"),
            shortcuts.map { it.id }.toSet()
        )

        for (shortcut in shortcuts) {
            assertTrue("${shortcut.id} names no action", shortcut.action.isNotBlank())
            assertEquals(
                "${shortcut.id} must open the app's one print flow, not another activity",
                FlutterFrontendActivity::class.java.name,
                shortcut.targetClass
            )

            val request = LaunchRequest.read(
                action = shortcut.action,
                dataUri = null,
                openSection = shortcut.section
            )
            assertFalse(
                "${shortcut.id} opens a launch that asks for nothing: action=${shortcut.action} " +
                    "section=${shortcut.section}",
                request.asksForNothing
            )
        }
    }

    @Test
    fun aSectionAShortcutNamesIsOneTheShellKnows() {
        val named = shippedShortcuts().mapNotNull { it.section }
        assertTrue("no shortcut names a section, so this check proves nothing", named.isNotEmpty())
        for (section in named) {
            assertTrue(
                "the shortcut asks for section '$section', which the shell does not know, so it opens nothing",
                section in OpenSection.KNOWN
            )
        }
    }
}
