package com.mtolba.printerhubpro.network

import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 34.19: the replacement-link record says what it could not read, instead of reading as shorter.
 *
 * Four behaviours, all provable without Android, a printer or the network, because the store takes its
 * file as a constructor argument and does nothing but read and append it:
 * an unreadable file is not an empty list, a corrupt line is counted while the good ones survive, a
 * failed append is reported, and a write whose duplicate check was blind is flagged so nothing
 * downstream treats the list as proof that a job was never linked.
 */
class ReplacementJobLinksTest {
    private val root = File(System.getProperty("java.io.tmpdir") ?: ".", "rjl-test-" + UUID.randomUUID())
    private val file = File(root, "replacement-job-links.jsonl")

    @After
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun link(original: String, replacement: String) =
        ReplacementJobLinks.Link(1_700_000_000_000L, original, replacement, "p1", "p2")

    @Test
    fun anUnreadableFileIsNotAnEmptyList() {
        // A directory where the record should be: the file exists, and reading it cannot work.
        file.mkdirs()
        val read = ReplacementJobLinks(file).read()
        assertTrue(read.links.isEmpty())
        assertTrue("the reason must be named", read.unreadable.isNotBlank())
        assertFalse("an unreadable file is not a complete read", read.complete)
        // The lossy accessor still returns a list; that is exactly why it is not the accessor used here.
        assertTrue(ReplacementJobLinks(file).all().isEmpty())
    }

    @Test
    fun aCorruptLineIsCountedAndTheGoodOnesSurvive() {
        root.mkdirs()
        file.writeText(
            """
            {"at":1,"original":"a","replacement":"b","from":"p1","to":"p2"}
            this is not a link
            {"at":2,"original":"c","replacement":"d","from":"p1","to":"p2"}
            """.trimIndent() + "\n"
        )
        val read = ReplacementJobLinks(file).read()
        assertEquals(2, read.links.size)
        assertEquals(listOf("a", "c"), read.links.map { it.originalJobId })
        assertEquals(1, read.skippedLines)
        assertFalse(read.complete)
    }

    @Test
    fun theWriterTrailingNewlineIsNotACorruptLine() {
        val store = ReplacementJobLinks(file)
        assertEquals(ReplacementJobLinks.Append.Appended, store.append(link("a", "b")))
        assertEquals(ReplacementJobLinks.Append.Appended, store.append(link("c", "d")))
        val read = store.read()
        assertEquals(2, read.links.size)
        assertEquals("an empty last line is normal, not corrupt", 0, read.skippedLines)
        assertTrue(read.complete)
    }

    @Test
    fun aFailedAppendIsReportedAndTheLossyFormSaysFalse() {
        file.mkdirs()
        val store = ReplacementJobLinks(file)
        assertTrue(store.append(link("a", "b")) is ReplacementJobLinks.Append.Failed)
        assertFalse(store.add(link("a", "b")))
    }

    @Test
    fun aWrittenButUncheckedAppendIsBlind() {
        // A plain file cannot be made to fail a read and succeed a write on demand, so the decision is
        // proved where it is made: an unreadable file plus a write that did not throw is blind.
        val outcome = ReplacementJobLinks.outcomeOf(
            ReplacementJobLinks.Read(emptyList(), unreadable = "Is a directory"),
            writeFailure = null
        )
        assertTrue(
            "the link is on disk even though it could not be checked",
            outcome is ReplacementJobLinks.Append.AppendedBlind
        )
        assertEquals("Is a directory", (outcome as ReplacementJobLinks.Append.AppendedBlind).reason)
    }

    @Test
    fun aWriteThatThrewIsFailedAndNotBlind() {
        val outcome = ReplacementJobLinks.outcomeOf(
            ReplacementJobLinks.Read(emptyList(), unreadable = "Is a directory"),
            writeFailure = "No space left on device"
        )
        assertEquals(ReplacementJobLinks.Append.Failed("No space left on device"), outcome)
    }

    @Test
    fun theBlindFlagReachesTheRead() {
        val store = ReplacementJobLinks(file)
        assertFalse(store.read().dedupeBlind)
        store.blindAppends = 1
        assertTrue("a reader must not trust this list as a duplicate gate", store.read().dedupeBlind)
    }

    @Test
    fun theSamePairTwiceWritesNothingAndIsNotAnError() {
        val store = ReplacementJobLinks(file)
        assertEquals(ReplacementJobLinks.Append.Appended, store.append(link("a", "b")))
        assertEquals(ReplacementJobLinks.Append.Duplicate, store.append(link("a", "b")))
        assertTrue(store.add(link("a", "b")))
        assertEquals(1, store.read().links.size)
        assertEquals(1, file.readLines().count { it.isNotBlank() })
    }
}
