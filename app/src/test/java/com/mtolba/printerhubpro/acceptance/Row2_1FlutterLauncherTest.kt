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
 * Status: row 2.7 reworked per the owner (web layer excluded and pinned, see its own comment).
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

    /**
     * Row 2.7. Scope, as decided by the owner: the postponed WEB layer is excluded, nothing else.
     * The web layer is not a separate source tree. It lives inside TolbaBridge (the same file the
     * Android build uses), as the `kIsWeb` branch that reads the local web service over http. So the
     * one file below is allowed to import package:http, and only for that branch. The test pins the
     * exclusion down so it cannot grow:
     *  - every other Dart file under flutter_ui/lib must match none of the socket / http patterns;
     *  - in the bridge file, the only pattern hit is the single package:http import line;
     *  - the bridge file makes exactly one http call, inside _getJson, and _getJson and
     *    _getJsonListFromEnvelope are called only from _hydrateFromHttp;
     *  - every call of _hydrateFromHttp is inside an `if (kIsWeb)` branch (checked on the lines
     *    just before it), so no non-web path can reach it.
     * Any new socket or http client in the non-web code, or a new http call outside that branch, fails.
     */
    @Test
    fun row2_7_flutterCodeOpensNoSocketsOrHttpClients() {
        val lib = File(repoRoot, "flutter_ui/lib")
        assertTrue("flutter_ui/lib exists", lib.isDirectory)
        val webExcluded = "flutter_ui/lib/src/bridge/tolba_bridge.dart"
        val pattern = Regex("""\b(RawSocket|RawDatagramSocket|Socket\.connect|HttpClient\s*\(|ServerSocket)\b|package:http/|package:dio/""")
        val dart = lib.walkTopDown().filter { it.isFile && it.extension == "dart" }.toList()
        assertTrue("found Dart files to scan", dart.size > 10)
        val bridge = dart.single { it.relativeTo(repoRoot).invariantSeparatorsPath == webExcluded }

        val hits = dart.filter { it != bridge }
            .filter { pattern.containsMatchIn(it.readText()) }
            .map { it.relativeTo(repoRoot).path }
        assertTrue("Dart files with their own network code: $hits", hits.isEmpty())

        val lines = bridge.readLines()
        val bridgeHits = lines.withIndex().filter { pattern.containsMatchIn(it.value) }.map { it.value.trim() }
        assertEquals(listOf("import 'package:http/http.dart' as http;"), bridgeHits)

        val text = lines.joinToString("\n")
        val httpCalls = Regex("""\bhttp\s*\.\s*\w+\s*\(""").findAll(text).toList()
        assertEquals("exactly one http call in the bridge", 1, httpCalls.size)
        val getJsonStart = text.indexOf("Future<Map<String, dynamic>?> _getJson(")
        val getJsonEnd = text.indexOf("Future<List<dynamic>> _getJsonListFromEnvelope(")
        assertTrue(getJsonStart in 0 until getJsonEnd)
        assertTrue("the http call is inside _getJson", httpCalls[0].range.first in getJsonStart until getJsonEnd)

        val hydrateStart = text.indexOf("Future<void> _hydrateFromHttp()")
        assertTrue(hydrateStart > 0)
        val hydrateEnd = text.indexOf("\n  }\n", hydrateStart)
        assertTrue(hydrateEnd > hydrateStart)
        val getJsonCallers = Regex("""_getJson(ListFromEnvelope)?\(""").findAll(text)
            .map { it.range.first }
            .filter { it !in getJsonStart until text.indexOf("Future<void> bootstrap()") }
            .toList()
        assertTrue("_getJson callers exist", getJsonCallers.isNotEmpty())
        assertTrue("_getJson is called outside _hydrateFromHttp: $getJsonCallers",
            getJsonCallers.all { it in hydrateStart until hydrateEnd })

        val callSites = lines.withIndex().filter { it.value.contains("_hydrateFromHttp()") && !it.value.contains("Future<void>") }
        assertTrue("_hydrateFromHttp has callers", callSites.isNotEmpty())
        callSites.forEach { site ->
            val before = lines.subList(maxOf(0, site.index - 6), site.index).joinToString("\n")
            assertTrue("_hydrateFromHttp at line ${site.index + 1} is not under if (kIsWeb)", before.contains("if (kIsWeb)"))
        }
    }
}
