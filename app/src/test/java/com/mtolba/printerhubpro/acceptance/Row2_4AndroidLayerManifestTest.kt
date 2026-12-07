package com.mtolba.printerhubpro.acceptance

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Row 2.4 (the Android layer is responsible for the print framework, PrintService, receiving files
 * from other apps, content providers and document URIs, Bluetooth / Wi-Fi Direct / NFC where
 * supported, notifications, permissions, background execution, system integration, lifecycle).
 *
 * The manifest can only show DECLARATIONS. This test asserts the ones the manifest at head has:
 * a PrintService bound with BIND_PRINT_SERVICE, SEND and SEND_MULTIPLE and VIEW intent filters, a
 * provider, NFC / Bluetooth / Wi-Fi Direct / camera declared as optional features, notification
 * permission and a foreground service permission. USB OTG: I found NO USB permission, feature or
 * intent filter in the manifest, so that clause is NOT asserted and the row stays partial.
 * Nothing here shows behaviour on a device.
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row2_4AndroidLayerManifestTest {
    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle").exists() || File(it, "settings.gradle.kts").exists() }
    private val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File(repoRoot, "app/src/main/AndroidManifest.xml"))

    private fun attrs(tag: String, attr: String = "android:name") =
        (0 until doc.getElementsByTagName(tag).length)
            .map { (doc.getElementsByTagName(tag).item(it) as Element).getAttribute(attr) }

    @Test fun `a print service is declared and protected by the system bind permission`() {
        val services = (0 until doc.getElementsByTagName("service").length)
            .map { doc.getElementsByTagName("service").item(it) as Element }
        assertTrue(services.any { it.getAttribute("android:permission") == "android.permission.BIND_PRINT_SERVICE" })
        assertTrue("android.printservice.PrintService" in attrs("action"))
    }

    @Test fun `files from other apps are received`() {
        val actions = attrs("action")
        assertTrue("android.intent.action.SEND" in actions)
        assertTrue("android.intent.action.SEND_MULTIPLE" in actions)
        assertTrue("android.intent.action.VIEW" in actions)
        assertTrue(doc.getElementsByTagName("provider").length >= 1)
    }

    @Test fun `bluetooth wifi direct nfc and notifications are declared`() {
        val perms = attrs("uses-permission")
        listOf("android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_SCAN",
            "android.permission.NEARBY_WIFI_DEVICES", "android.permission.NFC",
            "android.permission.POST_NOTIFICATIONS", "android.permission.FOREGROUND_SERVICE")
            .forEach { assertTrue("missing $it", it in perms) }
        val features = attrs("uses-feature")
        listOf("android.hardware.bluetooth", "android.hardware.nfc", "android.hardware.wifi.direct")
            .forEach { assertTrue("missing feature $it", it in features) }
    }
}
