package com.mtolba.printerhubpro.dev

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The printer-sim harness's plaintext-allowance seam must not reach a release build.
 *
 * Gate run 48233528967 cleared spec 42.3's network question and was then refused by the
 * PLAINTEXT_DOCUMENT_BLOCKED rule: the stub device answers on plain ipp:// and this printer had never
 * been allowed, so nothing could reach it. The scenario answers that the way a person does, by turning
 * the printer's "send unencrypted" switch on - from a debug-only entry point that makes the same
 * repository call. So the seam has to be absent from a release build rather than present and inert.
 * Same two halves as the printer seed and the network confirm: the source layout, and the manifests.
 */
class AllowPlaintextReceiverDebugOnlyTest {

    private fun file(path: String): File {
        val f = File(path)
        assertTrue("expected ${f.absolutePath} to exist (unit tests run in the app module)", f.isFile)
        return f
    }

    @Test
    fun theMainManifestCarriesNeitherTheAllowReceiverNorItsAction() {
        val main = file("src/main/AndroidManifest.xml").readText()
        assertFalse(
            "the main manifest must not declare AllowPlaintextReceiver: a release APK would carry an " +
                "exported receiver that turns the plaintext guard off for a printer on a broadcast",
            main.contains("AllowPlaintextReceiver")
        )
        assertFalse(
            "the main manifest must not declare the ALLOW_PLAINTEXT action",
            main.contains("ALLOW_PLAINTEXT")
        )
    }

    @Test
    fun theDebugManifestDeclaresTheReceiverAndItsAction() {
        val debug = file("src/debug/AndroidManifest.xml").readText()
        assertTrue(debug.contains(".dev.AllowPlaintextReceiver"))
        assertTrue(debug.contains("com.mtolba.printerhubpro.ALLOW_PLAINTEXT"))
    }

    @Test
    fun theClassIsCompiledOnlyFromTheDebugSourceSet() {
        assertFalse(
            "AllowPlaintextReceiver must not live in src/main: it would be compiled into a release build",
            File("src/main/java/com/mtolba/printerhubpro/dev/AllowPlaintextReceiver.kt").exists()
        )
        assertTrue(
            "AllowPlaintextReceiver must live in src/debug",
            File("src/debug/java/com/mtolba/printerhubpro/dev/AllowPlaintextReceiver.kt").isFile
        )
    }

    @Test
    fun noOtherSourceSetDeclaresTheAllowAction() {
        File("src").listFiles()?.filter { it.isDirectory && it.name != "debug" }?.forEach { set ->
            val manifest = File(set, "AndroidManifest.xml")
            if (manifest.isFile) {
                assertFalse(
                    "${manifest.path} must not declare the ALLOW_PLAINTEXT action",
                    manifest.readText().contains("ALLOW_PLAINTEXT")
                )
            }
        }
    }
}
