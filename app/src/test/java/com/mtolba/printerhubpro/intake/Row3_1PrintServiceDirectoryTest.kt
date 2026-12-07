package com.mtolba.printerhubpro.intake

import android.util.Xml
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Row 3.1, print service enumeration. The XML parse runs under Robolectric because Xml.newPullParser
 * is an android.jar stub. Opening a real service screen needs a device with a third-party print service.
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
@RunWith(RobolectricTestRunner::class)
class Row3_1PrintServiceDirectoryTest {
    private fun parse(xml: String, pkg: String = "com.vendor.print"): String? {
        val p = Xml.newPullParser()
        p.setFeature("http://xmlpull.org/v1/doc/features.html#process-namespaces", true)
        p.setInput(StringReader(xml))
        return PrintServiceDirectory.addPrintersActivityFrom(p, pkg)
    }

    private val ns = "xmlns:android=\"http://schemas.android.com/apk/res/android\""

    @Test fun relativeActivityNameIsQualifiedWithServicePackage() {
        assertEquals("com.vendor.print.AddPrinters", parse("<print-service $ns android:addPrintersActivity=\".AddPrinters\"/>"))
    }

    @Test fun fullyQualifiedNameIsKept() {
        assertEquals("com.other.Add", parse("<print-service $ns android:addPrintersActivity=\"com.other.Add\"/>"))
    }

    @Test fun serviceWithoutAttributeAdvertisesNothing() {
        assertNull(parse("<print-service $ns android:settingsActivity=\".S\"/>"))
    }

    @Test fun wrongRootElementAdvertisesNothing() {
        assertNull(parse("<something $ns android:addPrintersActivity=\".A\"/>"))
    }

    @Test fun entryReportsAdvertisesFlagFromActivity() {
        val with = PrintServiceEntry("id", "n", "p", "p.A", false, false)
        val without = PrintServiceEntry("id", "n", "p", null, false, false)
        assertTrue(with.toMap()["advertisesAddPrinters"] as Boolean)
        assertFalse(without.toMap()["advertisesAddPrinters"] as Boolean)
        assertNull(PrintServiceDirectory.addPrintersIntent(without))
        assertEquals("p.A", PrintServiceDirectory.addPrintersIntent(with)?.component?.className)
    }
}
