package com.mtolba.printerhubpro.repo

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.65: the private-range rule has one owner, and no Kotlin file keeps a copy of it.
 *
 * The rule was written five times: PrinterWebInterface.isPrivate, PrinterRepository.isPrivateNetworkLiteral,
 * UrlPrintFetcher, DocUrlPolicy and the engine's is_private_lan_host. The copies disagreed - loopback was private to
 * the repository and not to the web interface, a .local name was private to the web interface and not to the
 * repository, and the two file-fetch policies each carried their own arithmetic - and nothing failed when they did.
 *
 * This scan covers the two doors consolidated here, the web interface and the repository, and it is the half of the
 * guard that a behaviour test cannot give: a behaviour test goes green again the moment someone routes the door at a
 * fresh local copy, while this one reds on the copy itself. It reads the source rather than the classpath on purpose.
 *
 * What it does NOT cover, and this is a finding rather than a gap in the test: UrlPrintFetcher.kt and DocUrlPolicy.kt
 * still carry the rule at this head, in files this lane does not own, so the rule still has owners beyond the engine.
 * The scan is written against the two files it can guard, and it should grow to every Kotlin file the day those two
 * are consolidated.
 *
 * Mutation: put any private-range arithmetic back in either file - the 172.16/12 test is the cheapest - and this
 * reds naming the file.
 */
class Row51_65NoSecondCopyOfTheRangeRuleTest {

    private val root: File = File("").absoluteFile.let { start ->
        generateSequence(start) { it.parentFile }.first { File(it, "settings.gradle").exists() }
    }

    private fun source(path: String): String {
        val f = File(root, path)
        assertTrue("must exist: ${f.path}", f.isFile)
        return f.readText()
    }

    /** The arithmetic each deleted copy carried: the 172.16/12 band, and the 169.254 link-local test. */
    private fun copiesIn(text: String): List<String> {
        val found = mutableListOf<String>()
        if (text.contains("16..31")) found += "the 172.16/12 band (16..31)"
        if (Regex("""==\s*169\s*&&""").containsMatchIn(text)) found += "the 169.254 link-local test"
        if (text.contains("isPrivateNetworkLiteral")) found += "isPrivateNetworkLiteral itself"
        return found
    }

    @Test
    fun `neither consolidated door carries the range rule any more`() {
        val doors = listOf(
            "app/src/main/java/com/mtolba/printerhubpro/repo/PrinterEditRules.kt",
            "app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt"
        )
        val offenders = doors.mapNotNull { path ->
            val copies = copiesIn(source(path))
            if (copies.isEmpty()) null else "$path still carries ${copies.joinToString(", ")}"
        }
        assertTrue(
            "a second copy of the private-range rule is back, so the app can disagree with the engine again: $offenders",
            offenders.isEmpty()
        )
    }

    @Test
    fun `both doors ask the engine`() {
        val web = source("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterEditRules.kt")
        val repo = source("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt")
        assertTrue("the web interface must ask the engine", web.contains("RustNetBridge.isPrivateLanHost("))
        assertTrue("the repository must ask the engine", repo.contains("RustNetBridge.isPrivateLanHost("))
    }
}
