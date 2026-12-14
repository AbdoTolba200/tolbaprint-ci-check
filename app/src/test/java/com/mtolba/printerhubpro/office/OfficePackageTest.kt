package com.mtolba.printerhubpro.office

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The archive bounds, each one exercised by the case that trips it.
 *
 * These are the limits that stand between a phone and a package that expands to gigabytes, so each
 * refusal is pinned by its own code rather than by "something went wrong". The random parts are
 * deliberately incompressible: a part of zeros would trip the expansion ratio first, which is a
 * different guard and is tested separately.
 */
class OfficePackageTest {

    private fun zipOf(parts: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun random(bytes: Int): ByteArray {
        val data = ByteArray(bytes)
        Random(42).nextBytes(data)
        return data
    }

    private fun refusal(bytes: ByteArray, wanted: Set<String> = setOf("word/document.xml")): String {
        val result = OfficePackage.read(bytes, wanted)
        assertTrue("expected a refusal, got $result", result is OfficePackage.Result.Refused)
        return (result as OfficePackage.Result.Refused).code
    }

    @Test
    fun `a file larger than the input bound is refused before it is opened`() {
        // The size check runs first, so no zip is needed to reach it.
        assertEquals("FILE_TOO_LARGE", refusal(ByteArray(OfficePackage.MAX_FILE_BYTES + 1)))
    }

    @Test
    fun `a part larger than the part bound is refused while it is read`() {
        val big = random(OfficePackage.MAX_ENTRY_BYTES + 1024)
        assertEquals("PART_TOO_LARGE", refusal(zipOf(listOf("word/document.xml" to big))))
    }

    @Test
    fun `parts that together expand past the total bound are refused`() {
        // Only the parts a reader asks for are expanded, which is what the wanted set is for, so
        // this case asks for all four and the total is what trips.
        val chunk = random(6_500_000)
        val names = (1..4).map { "word/part$it.xml" }
        assertEquals(
            "PACKAGE_EXPANDS_TOO_FAR",
            refusal(zipOf(names.map { it to chunk }), names.toSet())
        )
    }

    @Test
    fun `a package that expands far past its compressed size is refused`() {
        // Two megabytes of zeros compresses to a couple of kilobytes: well past the ratio guard,
        // and under both size bounds, so this is the ratio guard's own case.
        val zeros = ByteArray(2 * 1024 * 1024)
        assertEquals("PACKAGE_EXPANSION_RATIO", refusal(zipOf(listOf("word/document.xml" to zeros))))
    }

    @Test
    fun `a heavy part the document does not need is drained, not refused`() {
        // A real Word file can carry a twelve megabyte image in a part this reader never looks at.
        // The drain budget is deliberately looser than the retained-part budget so that document is
        // not refused for a part nobody asked for.
        val heavy = random(12 * 1024 * 1024)
        val zip = zipOf(
            listOf(
                "word/media/image1.png" to heavy,
                "word/document.xml" to "<w:document/>".toByteArray()
            )
        )
        val result = OfficePackage.read(zip, setOf("word/document.xml"))
        assertTrue("expected the wanted part, got $result", result is OfficePackage.Result.Ok)
    }

    @Test
    fun `a part this reader keeps has the tighter bound`() {
        // The same size, this time in a part that is kept in memory.
        val heavy = random(12 * 1024 * 1024)
        val zip = zipOf(listOf("word/document.xml" to heavy))
        assertEquals("PART_TOO_LARGE", refusal(zip))
    }

    @Test
    fun `a drained part is still bounded by the total`() {
        val huge = random(30 * 1024 * 1024)
        val zip = zipOf(
            listOf(
                "word/media/image1.png" to huge,
                "word/document.xml" to "<w:document/>".toByteArray()
            )
        )
        assertEquals("PACKAGE_EXPANDS_TOO_FAR", refusal(zip))
    }

    @Test
    fun `a bomb in an unwanted part trips the ratio guard, not the heap`() {
        // The shape a bomb actually takes: 30 MB of zeros in a part nobody asked for. It is refused
        // by the expansion ratio after about a megabyte, which is the whole point of the guard.
        val bomb = ByteArray(30 * 1024 * 1024)
        val zip = zipOf(
            listOf(
                "word/bomb.xml" to bomb,
                "word/document.xml" to "<w:document/>".toByteArray()
            )
        )
        assertEquals("PACKAGE_EXPANSION_RATIO", refusal(zip))
    }

    @Test
    fun `many unwanted parts trip the total budget`() {
        // Each part is under the per-part bound; together they pass the total one.
        val chunk = random(7 * 1024 * 1024)
        val names = (1..4).map { "word/skip$it.xml" }
        val parts = names.map { it to chunk } + ("word/document.xml" to "<w:document/>".toByteArray())
        assertEquals("PACKAGE_EXPANDS_TOO_FAR", refusal(zipOf(parts)))
    }

    @Test
    fun `a modest unwanted part costs nothing and the wanted one still reads`() {
        val zip = zipOf(
            listOf(
                "word/styles.xml" to random(1024 * 1024),
                "word/document.xml" to "<w:document/>".toByteArray()
            )
        )
        val result = OfficePackage.read(zip, setOf("word/document.xml"))
        assertTrue("expected the wanted part, got $result", result is OfficePackage.Result.Ok)
        assertEquals(
            "<w:document/>",
            (result as OfficePackage.Result.Ok).entries["word/document.xml"]?.toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `indexed access never inflates the parts it does not want`() {
        // The same package that the streaming read must refuse: indexed access seeks past the bomb
        // and never opens it, so the wanted part reads.
        val bomb = ByteArray(30 * 1024 * 1024)
        val zip = zipOf(
            listOf(
                "word/bomb.xml" to bomb,
                "word/document.xml" to "<w:document/>".toByteArray()
            )
        )
        val file = File.createTempFile("office-package", ".zip")
        try {
            file.writeBytes(zip)
            val result = OfficePackage.readFile(file, setOf("word/document.xml"))
            assertTrue("expected the wanted part, got $result", result is OfficePackage.Result.Ok)
            assertEquals(
                "<w:document/>",
                (result as OfficePackage.Result.Ok).entries["word/document.xml"]
                    ?.toString(Charsets.UTF_8)
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun `indexed access keeps the per-part bound on a part it does want`() {
        val big = random(OfficePackage.MAX_ENTRY_BYTES + 1024)
        val file = File.createTempFile("office-package", ".zip")
        try {
            file.writeBytes(zipOf(listOf("word/document.xml" to big)))
            val result = OfficePackage.readFile(file, setOf("word/document.xml"))
            assertTrue("expected a refusal, got $result", result is OfficePackage.Result.Refused)
            assertEquals("PART_TOO_LARGE", (result as OfficePackage.Result.Refused).code)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `indexed access says there is no file rather than calling it empty`() {
        val missing = File("/tmp/office-does-not-exist-${System.nanoTime()}.zip")
        val result = OfficePackage.readFile(missing, setOf("word/document.xml"))
        assertTrue(result is OfficePackage.Result.Refused)
        assertEquals("PACKAGE_NO_FILE", (result as OfficePackage.Result.Refused).code)
    }

    @Test
    fun `something that is not a zip is refused as unreadable`() {
        assertEquals("PACKAGE_UNREADABLE", refusal("this is not a zip at all".toByteArray()))
    }

    @Test
    fun `a package without the part asked for says so`() {
        val result = OfficePackage.read(
            zipOf(listOf("word/styles.xml" to "<styles/>".toByteArray())),
            setOf("word/document.xml")
        )
        assertTrue(result is OfficePackage.Result.Refused)
        assertEquals("PACKAGE_HAS_NO_WANTED_PART", (result as OfficePackage.Result.Refused).code)
    }
}
