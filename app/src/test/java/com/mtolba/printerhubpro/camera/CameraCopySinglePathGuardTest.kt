package com.mtolba.printerhubpro.camera

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 52.27: the final output of the camera copy flow is an ordinary print job through the same submission
 * engine, with no special path around the capability checks.
 *
 * This fails the day the copy flow grows its own send. It reads source on purpose, like
 * PrinterAdoptionSourceGuardTest: a behaviour test stays green while a second send path is added next to the
 * first, so this scans the files and names the one it finds.
 *
 * What it proves: WIRING, by reading source. It does not prove behaviour, and it does not prove that the shared
 * engine checks capabilities; other tests own that.
 *
 * Three facts it pins:
 *  1. the camera package cannot send: it imports nothing from this app (no repository, no native bridge, no
 *     network) and names no submission entry;
 *  2. the document-scan result is handed to preparePrintSourceSession, the one entry every other print source
 *     uses, and the handler names no submission entry itself;
 *  3. PrintEngineGate's implementations send nothing themselves. ScanPageSet.submit hands the accepted pages to
 *     one, and the only place a copy page set becomes a print job is the submitCopyPages op, which goes through
 *     repo.submitPrint - the shared entry every other print uses. When this test first ran there was no
 *     implementation at all; it now pins the one there is, as it said it would.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class CameraCopySinglePathGuardTest {
    private val root = "src/main/java/com/mtolba/printerhubpro"
    private val activity = "$root/FlutterFrontendActivity.kt"

    /** Anything that means "send a document to a printer from here". */
    private val sendTokens = listOf(
        "RustNetBridge", "PrinterRepository", "submitPrintJob", "submitPrintPlan", "ippPrintJob", "printJob("
    )

    @Test
    fun theCameraPackageCannotSendAnything() {
        val dir = resolve("$root/camera")
        val files = dir.listFiles { f -> f.extension == "kt" }.orEmpty()
        assertTrue("no camera sources found in ${dir.absolutePath}", files.isNotEmpty())
        val found = mutableListOf<String>()
        for (file in files.sortedBy { it.name }) {
            file.readLines().forEachIndexed { i, line ->
                val appImport = line.trim().startsWith("import com.mtolba.printerhubpro.") &&
                    !line.trim().startsWith("import com.mtolba.printerhubpro.camera.")
                if (appImport) found += "${file.name}:${i + 1}: app import: ${line.trim()}"
                for (t in sendTokens) if (line.contains(t)) found += "${file.name}:${i + 1}: names $t"
            }
        }
        assertTrue("the camera package grew its own way to send:\n" + found.joinToString("\n"), found.isEmpty())
    }

    @Test
    fun theDocumentScanResultGoesToTheSharedPrintSourceEntry() {
        val text = resolve(activity).readText()
        val start = text.indexOf("private fun handleDocumentScanResult")
        assertTrue("handleDocumentScanResult is gone from the activity", start >= 0)
        val end = listOf("\n    /**", "\n    private fun ", "\n    private suspend fun ")
            .map { text.indexOf(it, start + 10) }.filter { it > 0 }.minOrNull() ?: text.length
        val body = text.substring(start, end)
        assertTrue("the scan result no longer reaches preparePrintSourceSession", body.contains("preparePrintSourceSession("))
        val named = sendTokens.filter { body.contains(it) }
        assertTrue("the scan result handler sends by itself: $named", named.isEmpty())
        // The shared entry is shared: other print sources call it too, so this is not a private path of the scan.
        val callers = Regex("preparePrintSourceSession\\(").findAll(text).count() - 1 // minus the declaration
        assertTrue("preparePrintSourceSession has only $callers caller", callers >= 2)
    }

    /**
     * The gate now has exactly one implementation, and it sends nothing: CopyJob's recorder only captures what
     * ScanPageSet.submit accepted, so the op can compose and send exactly that. The send itself is the shared
     * entry, which the second half of this test pins. A second implementation is a second path and fails here.
     */
    @Test
    fun theCopyEngineGateImplementationsSendNothingThemselves() {
        val implementers = mutableListOf<String>()
        resolve(root).walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            file.readLines().forEachIndexed { i, line ->
                val t = line.trim()
                // A supertype, not a parameter: `engine: PrintEngineGate` must not match.
                if (implementsGate.any { it.containsMatchIn(t) }) implementers += "${file.name}:${i + 1}"
            }
        }
        assertEquals(
            "PrintEngineGate must have exactly one implementation, the recorder that sends nothing:\n" +
                implementers.joinToString("\n"),
            1, implementers.size
        )
        assertTrue(
            "the one implementation must be CopyJob's recorder, not a second path: ${implementers.single()}",
            implementers.single().startsWith("CopyJob.kt")
        )
        val text = resolve(activity).readText()
        val block = text.substringAfter("METHOD_SUBMIT_COPY_PAGES").substringBefore("METHOD_SAVE_APP_SETTINGS")
        assertTrue(
            "the copy page set must become a print job through the shared submit entry",
            block.contains("repo.submitPrint(")
        )
    }

    private val implementsGate = listOf(
        Regex("\\bclass\\s+\\w+\\s*(<[^>]*>)?\\s*(\\([^)]*\\))?\\s*:\\s*[^{=]*\\bPrintEngineGate\\b"),
        Regex("\\bobject\\s*(\\w+\\s*)?:\\s*[^{=]*\\bPrintEngineGate\\b")
    )

    private fun resolve(relative: String): File {
        val start = File(System.getProperty("user.dir") ?: ".").absoluteFile
        val bases = generateSequence(start as File?) { it?.parentFile }.take(5)
        for (base in bases) {
            for (candidate in listOf(base, File(base, "app"))) {
                val f = File(candidate, relative)
                if (f.exists()) return f
            }
        }
        throw AssertionError("could not find $relative from ${start.absolutePath}")
    }
}
