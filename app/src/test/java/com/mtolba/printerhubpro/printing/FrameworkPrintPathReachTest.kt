package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Why this file exists, and what it guards now.
 *
 * It used to guard a live hazard: the app could print through the platform's print dialog instead of its own
 * transport, from one expert switch on a Compose screen, and that path printed through the framework with none of
 * the options the screen had filled in. The guard then said "there is exactly one door into that path, and no
 * screen can open it".
 *
 * The path has since left the tree. It was reachable by nothing: the only caller of the framework's print entry
 * was a dispatcher object that no code constructed, and the repository refused a framework plan outright. Deleting
 * it was the honest move, and this file is the guard that keeps it deleted. Its subject is now an absence, which is
 * a weaker thing to test than a behaviour, so it is written to fail loudly if the absence stops being true: the
 * framework print API may not appear anywhere in this app's sources, and the three classes that made up the path
 * may not come back under their old names.
 *
 * What it does not prove: that no future path could hand a document to the platform by another route (a share
 * intent, a content provider, PrintHelper). Those would not name these tokens. The behaviour guard for printing is
 * elsewhere - the transport tests and the document-identity gate on the live road - and this one only keeps this
 * particular door from reopening quietly.
 */
class FrameworkPrintPathReachTest {

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(vararg candidates: String): File {
        val tried = candidates.flatMap { listOf("app/$it", it) }.map(::File)
        val found = tried.firstOrNull { it.isFile }
        assertNotNull("guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}", found)
        return found!!
    }

    private fun sourceDir(relative: String): File {
        val found = listOf("app/$relative", relative).map(::File).firstOrNull { it.isDirectory }
        assertNotNull("guard must find the directory $relative from ${File(".").absolutePath}", found)
        return found!!
    }

    /**
     * The names the deleted path used. A comment may not carry them either: the next reader would follow it.
     *
     * PrintManager itself is not on this list, and that is deliberate: PrintServiceDirectory asks the platform
     * which print services are installed, which is intake, not printing. What is forbidden is the call that hands
     * a document to the dialog, the class that made that call, and the switch that chose it.
     */
    private val frameworkTokens = listOf(
        "PrintManager.print",
        "PrintDocumentAdapter",
        "PrintDocumentInfo",
        "AndroidPrintDispatcher",
        "PrintFlowController",
        "ANDROID_FRAMEWORK",
        "useFrameworkPath",
        "setUseFramework",
    )

    @Test
    fun `the framework print api is not in this app's sources`() {
        val main = sourceDir("src/main")
        val offenders = main.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .mapNotNull { file ->
                val text = file.readText()
                val hit = frameworkTokens.firstOrNull { text.contains(it) }
                if (hit == null) null else "${file.name} names $hit"
            }
            .toList()
        assertEquals(
            "The framework print path was deleted because nothing could reach it. A file that names one of its " +
                "classes is either rebuilding it or explaining it: rebuild means this guard has to be rewritten " +
                "around the new path, and an explanation belongs in a commit message, not in the sources.",
            emptyList<String>(),
            offenders,
        )
    }

    @Test
    fun `the three classes that made up the path are gone`() {
        val printing = sourceDir("src/main/java/com/mtolba/printerhubpro/printing")
        val names = printing.listFiles { f -> f.isFile }?.map { it.name }.orEmpty().toSet()
        listOf("AndroidPrintDispatcher.kt", "PrintFlowController.kt", "TolbaPrintDocumentAdapter.kt").forEach { gone ->
            assertFalse(
                "$gone is back in printing/. If a framework print path is wanted again, the row that asks for it " +
                    "comes first and this guard is rewritten around it, not deleted.",
                names.contains(gone),
            )
        }
    }

    @Test
    fun `no Flutter route can select a framework print path`() {
        val bridge = source("src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
        val dart = source(
            "../flutter_ui/lib/src/bridge/tolba_bridge.dart",
            "flutter_ui/lib/src/bridge/tolba_bridge.dart"
        ).readText()
        // The switch that used to select the path is named here too: it was a boolean on the print setup state,
        // and a boolean is what a future author would reach for first.
        listOf("useFrameworkPath", "setUseFramework").forEach { token ->
            assertFalse(
                "FlutterFrontendActivity.kt names $token. The Flutter app prints over this app's own transports; a " +
                    "Flutter route into the platform's print dialog would print with none of the options the screen " +
                    "offered. Give the Flutter user a control for it first, then this guard.",
                bridge.contains(token),
            )
            assertFalse(
                "tolba_bridge.dart names $token, so the Flutter side can ask for the platform print path.",
                dart.contains(token),
            )
        }
    }

    /**
     * Row 51.62 asked a question rather than stating a defect: which of our classes does the framework load, and
     * who loads them - app code or the system? The two tests below are the answer, written so the answer cannot
     * drift: the system instantiates exactly one class of ours in this area, and it is the print service, which
     * receives other apps' spooled jobs. It does not instantiate a document adapter: a PrintDocumentAdapter is
     * only ever the object an app hands to PrintManager.print, and this app no longer has one to hand over.
     */
    @Test
    fun `the framework binds one class of ours, and only the print service`() {
        val manifest = source("src/main/AndroidManifest.xml").readText()
        // The framework's own permission is what makes this class system-instantiated: the system binds the
        // service, app code never constructs it. Exactly one of our services may carry it.
        assertEquals(
            "exactly one of this app's classes may be bound by the framework as a print service. A second one " +
                "would be a second inbound door nobody reviewed.",
            1,
            Regex("android\\.permission\\.BIND_PRINT_SERVICE").findAll(manifest).count(),
        )
        assertTrue(
            "TolbaPrintPrintService is no longer declared as the framework's print service.",
            manifest.contains("android:name=\".service.TolbaPrintPrintService\""),
        )
        // The action string appears twice on purpose: once inside <queries> so the app can list installed print
        // services (row 3.1), and once in the service's own filter. A third would mean another service declared.
        assertEquals(
            "the print-service action should appear in <queries> for intake and in the service's filter, and " +
                "nowhere else. More than two means another class of ours answers to the framework.",
            2,
            Regex("android\\.printservice\\.PrintService").findAll(manifest).count(),
        )
        assertFalse(
            "the manifest names a PrintDocumentAdapter, so something of ours is being handed to the platform's " +
                "print dialog again.",
            manifest.contains("PrintDocumentAdapter"),
        )
    }

    @Test
    fun `the print service receives jobs and hands nothing out`() {
        val service = source("src/main/java/com/mtolba/printerhubpro/service/TolbaPrintPrintService.kt").readText()
        // The receiving contract, named so the direction is asserted and not assumed: the framework calls these
        // with a job another app spooled, and the app reads it. Nothing here writes back into the platform.
        listOf(
            ": PrintService()",
            "override fun onPrintJobQueued(",
            "override fun onRequestCancelPrintJob(",
            "spoolToTempFile(",
        ).forEach { token ->
            assertTrue(
                "TolbaPrintPrintService no longer carries \"$token\": the inbound half of the framework changed " +
                    "shape, and this guard is what says so before a person finds out by printing.",
                service.contains(token),
            )
        }
        assertFalse(
            "the print service names a document adapter, so the inbound door has grown an outbound one.",
            service.contains("PrintDocumentAdapter"),
        )
    }

    @Test
    fun `the receiving half of the framework is still the print service`() {
        // The one framework door the app keeps: another app's print dialog hands this app a spooled document.
        // Deleting the outbound half must not take this with it.
        val service = source("src/main/java/com/mtolba/printerhubpro/service/TolbaPrintPrintService.kt").readText()
        assertTrue(
            "TolbaPrintPrintService is no longer a PrintService: the app stopped being a printer to other apps.",
            service.contains("class TolbaPrintPrintService : PrintService()"),
        )
        val manifest = source("src/main/AndroidManifest.xml").readText()
        assertTrue(
            "the print service is no longer declared with the print-service action, so no other app can reach it.",
            manifest.contains("android.printservice.PrintService"),
        )
    }
}
