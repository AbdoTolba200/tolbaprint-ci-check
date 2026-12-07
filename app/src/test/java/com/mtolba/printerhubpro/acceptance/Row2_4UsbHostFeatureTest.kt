package com.mtolba.printerhubpro.acceptance

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/**
 * Row 2.4, USB OTG clause, declaration only: the manifest declares usb.host as an OPTIONAL feature
 * (required=false), because the USB transport in PrinterNetworkTools uses UsbManager. This does not
 * show that USB printing works or that the permission is ever granted (no requestPermission flow was
 * found; assigned to area D). Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row2_4UsbHostFeatureTest {
    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle").exists() || File(it, "settings.gradle.kts").exists() }

    @Test fun `usb host is declared and optional`() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(repoRoot, "app/src/main/AndroidManifest.xml"))
        val usb = (0 until doc.getElementsByTagName("uses-feature").length)
            .map { doc.getElementsByTagName("uses-feature").item(it) as Element }
            .filter { it.getAttribute("android:name") == "android.hardware.usb.host" }
        assertEquals(1, usb.size)
        assertEquals("false", usb.single().getAttribute("android:required"))
    }
}
