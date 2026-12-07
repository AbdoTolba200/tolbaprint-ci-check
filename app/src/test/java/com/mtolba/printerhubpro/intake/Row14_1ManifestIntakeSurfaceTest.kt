package com.mtolba.printerhubpro.intake

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 14.1-14.3. This checks only that the entry points are DECLARED. An intent filter is not
 * evidence that the journey (receive, preview, printer choice, settings, confirm, send) works;
 * that needs a device. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row14_1ManifestIntakeSurfaceTest {
    private val manifest: String by lazy {
        val candidates = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        File(candidates.first { File(it).exists() }).readText()
    }

    @Test fun declaresPrintServiceWithBindPermission() {
        assertTrue(manifest.contains("android.printservice.PrintService"))
        assertTrue(manifest.contains("android.permission.BIND_PRINT_SERVICE"))
    }

    @Test fun declaresShareAndOpenWithEntryPoints() {
        listOf("android.intent.action.SEND\"", "android.intent.action.SEND_MULTIPLE", "android.intent.action.VIEW")
            .forEach { assertTrue(it, manifest.contains(it)) }
    }

    @Test fun declaresQuickPrintAndNfc() {
        assertTrue(manifest.contains("com.mtolba.printerhubpro.action.QUICK_PRINT"))
        assertTrue(manifest.contains("android.nfc.action.NDEF_DISCOVERED"))
        assertTrue(manifest.contains("android.permission.NFC"))
    }

    @Test fun declaresPackageVisibilityForPrintServiceListing() {
        assertTrue(manifest.contains("<queries>"))
    }
}
