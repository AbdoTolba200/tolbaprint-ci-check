package com.mtolba.printerhubpro.dev

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The printer-sim harness's network-confirmation seam must not reach a release build.
 *
 * Spec 42.3 refuses a direct print to a private printer on a network the user has not confirmed, and
 * the engine's decision for the emulator's network is ASK_USER (gate run 48227347229). The scenario
 * answers that question through the same repository call the settings confirm action makes, from a
 * debug-only entry point - so the seam has to be absent from a release build rather than present and
 * inert. Same two halves as the printer seed: the source layout, and the manifests.
 */
class ConfirmNetworkReceiverDebugOnlyTest {

    private fun file(path: String): File {
        val f = File(path)
        assertTrue("expected ${f.absolutePath} to exist (unit tests run in the app module)", f.isFile)
        return f
    }

    @Test
    fun theMainManifestCarriesNeitherTheConfirmReceiverNorItsAction() {
        val main = file("src/main/AndroidManifest.xml").readText()
        assertFalse(
            "the main manifest must not declare ConfirmNetworkReceiver: a release APK would carry an " +
                "exported receiver that confirms the network on a broadcast",
            main.contains("ConfirmNetworkReceiver")
        )
        assertFalse(
            "the main manifest must not declare the CONFIRM_NETWORK action",
            main.contains("CONFIRM_NETWORK")
        )
    }

    @Test
    fun theDebugManifestDeclaresTheReceiverAndItsAction() {
        val debug = file("src/debug/AndroidManifest.xml").readText()
        assertTrue(debug.contains(".dev.ConfirmNetworkReceiver"))
        assertTrue(debug.contains("com.mtolba.printerhubpro.CONFIRM_NETWORK"))
    }

    @Test
    fun theClassIsCompiledOnlyFromTheDebugSourceSet() {
        assertFalse(
            "ConfirmNetworkReceiver must not live in src/main: it would be compiled into a release build",
            File("src/main/java/com/mtolba/printerhubpro/dev/ConfirmNetworkReceiver.kt").exists()
        )
        assertTrue(
            "ConfirmNetworkReceiver must live in src/debug",
            File("src/debug/java/com/mtolba/printerhubpro/dev/ConfirmNetworkReceiver.kt").isFile
        )
    }

    @Test
    fun noOtherSourceSetDeclaresTheConfirmAction() {
        File("src").listFiles()?.filter { it.isDirectory && it.name != "debug" }?.forEach { set ->
            val manifest = File(set, "AndroidManifest.xml")
            if (manifest.isFile) {
                assertFalse(
                    "${manifest.path} must not declare the CONFIRM_NETWORK action",
                    manifest.readText().contains("CONFIRM_NETWORK")
                )
            }
        }
    }
}
