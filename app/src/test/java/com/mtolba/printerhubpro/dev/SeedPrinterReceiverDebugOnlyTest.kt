package com.mtolba.printerhubpro.dev

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The printer-sim harness's seed seam must not reach a release build.
 *
 * Main, 20:03: put SeedPrinterReceiver in the debug source set's manifest so it does not exist in a
 * release build at all, rather than existing and doing nothing, and add the assertion so the guard is
 * proved rather than described.
 *
 * This test proves the source layout that produces that guarantee: the receiver and its action live
 * only in src/debug, the class is not compiled from src/main, and no other source set declares them.
 * Unit tests run with the app module as their working directory.
 */
class SeedPrinterReceiverDebugOnlyTest {

    private fun file(path: String): File {
        val f = File(path)
        assertTrue("expected ${f.absolutePath} to exist (unit tests run in the app module)", f.isFile)
        return f
    }

    @Test
    fun theMainManifestCarriesNeitherTheSeedReceiverNorItsAction() {
        val main = file("src/main/AndroidManifest.xml").readText()
        assertFalse(
            "the main manifest must not declare SeedPrinterReceiver: a release APK would carry an " +
                "exported receiver that answers a broadcast",
            main.contains("SeedPrinterReceiver")
        )
        assertFalse(
            "the main manifest must not declare the SEED_PRINTER action",
            main.contains("SEED_PRINTER")
        )
    }

    @Test
    fun theDebugManifestDeclaresTheReceiverAndItsAction() {
        val debug = file("src/debug/AndroidManifest.xml").readText()
        assertTrue(debug.contains(".dev.SeedPrinterReceiver"))
        assertTrue(debug.contains("com.mtolba.printerhubpro.SEED_PRINTER"))
    }

    @Test
    fun theClassIsCompiledOnlyFromTheDebugSourceSet() {
        assertFalse(
            "SeedPrinterReceiver must not live in src/main: it would be compiled into a release build",
            File("src/main/java/com/mtolba/printerhubpro/dev/SeedPrinterReceiver.kt").exists()
        )
        assertTrue(
            "SeedPrinterReceiver must live in src/debug",
            File("src/debug/java/com/mtolba/printerhubpro/dev/SeedPrinterReceiver.kt").isFile
        )
    }

    @Test
    fun noOtherSourceSetDeclaresTheSeedAction() {
        File("src").listFiles()?.filter { it.isDirectory && it.name != "debug" }?.forEach { set ->
            val manifest = File(set, "AndroidManifest.xml")
            if (manifest.isFile) {
                assertFalse(
                    "${manifest.path} must not declare the SEED_PRINTER action",
                    manifest.readText().contains("SEED_PRINTER")
                )
            }
        }
    }
}
