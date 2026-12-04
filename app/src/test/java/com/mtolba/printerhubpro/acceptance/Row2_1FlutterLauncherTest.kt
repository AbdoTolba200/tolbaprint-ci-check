package com.mtolba.printerhubpro.acceptance

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Rows 2.1 and 2.7 as far as source can show them: the launcher activity is the Flutter one, and the
 * Flutter code opens no sockets of its own (protocols stay in Rust and Kotlin behind the bridge).
 * The second test scans flutter_ui/lib and fails with the file names if it finds one, so a red result
 * is a real finding. Neither test shows what opens on a device.
 *
 * Status: written, not compiled, not run.
 */
class Row2_1FlutterLauncherTest {

    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle").exists() || File(it, "settings.gradle.kts").exists() }

    @Test
    fun row2_1_theLauncherActivityIsFlutterFrontendActivity() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(repoRoot, "app/src/main/AndroidManifest.xml"))
        val launchers = (0 until doc.getElementsByTagName("activity").length)
            .map { doc.getElementsByTagName("activity").item(it) as Element }
            .filter { act ->
                val filters = act.getElementsByTagName("intent-filter")
                (0 until filters.length).any { i ->
                    val f = filters.item(i) as Element
                    fun names(tag: String) = (0 until f.getElementsByTagName(tag).length)
                        .map { (f.getElementsByTagName(tag).item(it) as Element).getAttribute("android:name") }
                    "android.intent.action.MAIN" in names("action") && "android.intent.category.LAUNCHER" in names("category")
                }
            }
            .map { it.getAttribute("android:name") }
        assertEquals(listOf(".FlutterFrontendActivity"), launchers)
    }

    @Test
    fun row2_7_flutterCodeOpensNoSocketsOrHttpClients() {
        val lib = File(repoRoot, "flutter_ui/lib")
        assertTrue("flutter_ui/lib exists", lib.isDirectory)
        val pattern = Regex("""\b(RawSocket|RawDatagramSocket|Socket\.connect|HttpClient\s*\(|ServerSocket)\b|package:http/|package:dio/""")
        val hits = lib.walkTopDown().filter { it.isFile && it.extension == "dart" }
            .filter { pattern.containsMatchIn(it.readText()) }
            .map { it.relativeTo(repoRoot).path }.toList()
        assertTrue("Dart files with their own network code: $hits", hits.isEmpty())
    }
}
