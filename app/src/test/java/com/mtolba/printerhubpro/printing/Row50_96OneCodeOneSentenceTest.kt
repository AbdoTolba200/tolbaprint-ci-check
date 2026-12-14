package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Row 50.96: one code, one sentence, and the sentence lives on the screen.
 *
 * The defect this guards was real and is gone: SCALING_UNSUPPORTED carried an Arabic sentence in
 * PrintDecisionEngine.kt and an English one behind the same key in PrinterRepository.kt, so the same
 * refusal spoke whichever language its file happened to be written in. The fix removed both sentences
 * and the code now travels as a key with its values. A key can be worded once, in the language on
 * screen; a sentence in a host file cannot be worded at all.
 *
 * What this proves: no string literal in app/src/main starts with a refusal key this build has words
 * for and then carries prose of its own, and the one exception still cannot be reached. The keys are
 * read from the Dart word table, so the set guarded is exactly the set the screen words - a code the
 * table does not know is not this row's business.
 *
 * What it does not prove: that the wording is right, that a screen calls the table, or anything about
 * a sentence passed as a variable (`error(msg)`) or built by interpolation. It also does not read
 * English or Arabic text that sits beside a key in some other shape; it fails on the shape the defect
 * had, which is the key followed by prose in one literal.
 *
 * The exception is deliberate and self-cancelling. PrintSubmitGuard.refusal builds
 * "PLAN_INCOMPATIBLE: <detail>" out of the host's own finding messages, and nothing in app/src/main
 * calls it, so that string reaches no screen today. The second test asserts the producer is still
 * unreachable: the day someone wires it, this suite reds and the exception has to be earned again
 * rather than outliving its reason.
 */
class Row50_96OneCodeOneSentenceTest {

    private val module: File = if (File("src/main").isDirectory) File(".") else File("app")
    private val repo: File = if (File("flutter_ui").isDirectory) File(".") else File("..")
    private val vocabulary = File(repo, "flutter_ui/lib/src/models/refusal_vocabulary.dart")
    private val hostSources = File(module, "src/main/java")

    /** A string literal that opens with a key and then carries prose after a colon. */
    private val keyWithSentence = Regex("\"([A-Z][A-Z0-9_]{4,}):\\s+([^\"]{4,})")

    private data class Found(val path: String, val line: Int, val key: String, val text: String)

    /** The keys the screen has wording for, read from the word table rather than restated here. */
    private fun dartKeys(): Set<String> {
        assertTrue("the word table is not where this test expects it: ${vocabulary.path}", vocabulary.isFile)
        return Regex("'([A-Z][A-Z0-9_]+)'\\s*:")
            .findAll(vocabulary.readText())
            .map { it.groupValues[1] }
            .toSet()
    }

    private fun hostFiles(): List<File> =
        hostSources.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    /** A commented-out literal is not a refusal: the tree cites keys in prose in several files. */
    private fun isComment(line: String): Boolean {
        val trimmed = line.trimStart()
        return trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")
    }

    private fun keyWithSentenceIn(files: List<File>, keys: Set<String>): List<Found> {
        val found = mutableListOf<Found>()
        for (file in files) {
            file.readLines().forEachIndexed { index, line ->
                if (isComment(line)) return@forEachIndexed
                for (match in keyWithSentence.findAll(line)) {
                    val key = match.groupValues[1]
                    if (key in keys) {
                        found += Found(file.path, index + 1, key, match.value)
                    }
                }
            }
        }
        return found
    }

    @Test
    fun `no host string carries a refusal key and a sentence of its own`() {
        val keys = dartKeys()
        assertTrue(
            "the word table was read as ${keys.size} keys - the reader is broken, not the tree",
            keys.size >= 50
        )
        val files = hostFiles()
        assertTrue("no Kotlin sources under ${hostSources.path}", files.isNotEmpty())

        val found = keyWithSentenceIn(files, keys)
        val unexpected = found.filterNot { it.path.endsWith("printing/PrintSubmitGuard.kt") && it.key == "PLAN_INCOMPATIBLE" }

        assertEquals(
            "a refusal key carries a sentence of its own in a host file, so the screen cannot word it: " +
                unexpected.joinToString { "${it.path}:${it.line} ${it.key} -> ${it.text}" },
            emptyList<Found>(),
            unexpected
        )
        assertTrue(
            "the PrintSubmitGuard exception no longer matches anything; delete it instead of keeping a " +
                "rule nobody can check",
            found.any { it.key == "PLAN_INCOMPATIBLE" && it.path.endsWith("printing/PrintSubmitGuard.kt") }
        )
    }

    @Test
    fun `the one exception is still unreachable`() {
        val callers = hostFiles().flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                if (!isComment(line) && line.contains("PrintSubmitGuard.refusal(")) "${file.path}:${index + 1}" else null
            }
        }
        assertEquals(
            "PrintSubmitGuard.refusal is called now, so its PLAN_INCOMPATIBLE sentence reaches a person: " +
                "the exception in this suite has to be re-earned, not inherited",
            emptyList<String>(),
            callers
        )
    }
}
