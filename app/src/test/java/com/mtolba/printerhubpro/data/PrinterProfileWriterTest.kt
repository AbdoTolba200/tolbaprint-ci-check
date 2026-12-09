package com.mtolba.printerhubpro.data

import com.mtolba.printerhubpro.model.PrinterProfileEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Spec 50.27: the photo of the place, the note and the room or role are saved inside the printer's own
 * profile, and nothing else is touched. The photo half is the one that can quietly go wrong - the
 * camera writes into the cache - so these tests check the copy, not just the path: a profile that
 * stores the cache path passes a "is a path set" test and loses the photo on the next launch.
 */
class PrinterProfileWriterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeDao : PrinterProfileDao {
        val rows = LinkedHashMap<String, PrinterProfileEntity>()
        var upserts = 0

        override suspend fun get(printerId: String): PrinterProfileEntity? = rows[printerId]

        override suspend fun getAll(): List<PrinterProfileEntity> = rows.values.toList()

        override suspend fun upsert(profile: PrinterProfileEntity) {
            upserts++
            rows[profile.printerId] = profile
        }

        override suspend fun deleteForPrinter(printerId: String): Int =
            if (rows.remove(printerId) == null) 0 else 1
    }

    private fun cachePhoto(bytes: String = "jpeg-bytes"): File {
        // One cache folder, a new file in it per call: the camera writes every capture into the same
        // directory, and TemporaryFolder refuses a folder name it has already made. The first run of
        // this class died there (48366001770: "a folder with the path 'cache' already exists") on the
        // one test that captures twice - a defect in this fixture, not in the writer, which never asks
        // for a folder twice. The assertion that test makes is untouched: two printers, two files.
        val cache = File(tmp.root, "cache").apply { mkdirs() }
        val name = "capture-%d.jpg".format((cache.listFiles()?.size ?: 0) + 1)
        return File(cache, name).apply { writeBytes(bytes.toByteArray()) }
    }

    private fun writer(dao: PrinterProfileDao, now: () -> Long = { 1_700_000_000_000L }): PrinterProfileWriter =
        PrinterProfileWriter(dao, File(tmp.newFolder(), "printer_photos"), now)

    @Test
    fun `a place photo is copied out of the cache and the copy is what the profile stores`() = runBlocking {
        val dao = FakeDao()
        val cache = cachePhoto()
        val stored = writer(dao).save(printerId = "p1", placePhotoSource = cache.path)

        val storedPath = stored?.placePhotoPath
        assertTrue("a photo path is stored", storedPath != null)
        assertNotEquals("the cache path is not what is stored", cache.path, storedPath)
        val copy = File(storedPath!!)
        assertTrue("the copy exists", copy.isFile)
        assertEquals("the copy is the photo", "jpeg-bytes", copy.readText())
        assertTrue("the camera's own file is left alone", cache.isFile)
        assertEquals(storedPath, dao.rows["p1"]?.placePhotoPath)
    }

    @Test
    fun `the note and the room are trimmed and a blank clears what was stored`() = runBlocking {
        val dao = FakeDao()
        val w = writer(dao)
        w.save(printerId = "p1", note = "  beside the copier  ", roomOrRole = " Reception ")
        assertEquals("beside the copier", dao.rows["p1"]?.note)
        assertEquals("Reception", dao.rows["p1"]?.roomOrRole)

        // The person empties the room: null is stored, and the note they did not touch stays.
        w.save(printerId = "p1", roomOrRole = "")
        assertNull(dao.rows["p1"]?.roomOrRole)
        assertEquals("beside the copier", dao.rows["p1"]?.note)
    }

    @Test
    fun `a printer with nothing added gets no profile row`() = runBlocking {
        val dao = FakeDao()
        val stored = writer(dao).save(printerId = "p1", note = "   ", roomOrRole = "")
        assertNull("nothing to write", stored)
        assertEquals("no row was written", 0, dao.upserts)
        assertNull(dao.rows["p1"])
    }

    @Test
    fun `a photo whose source is gone still saves the printer, with no photo`() = runBlocking {
        val dao = FakeDao()
        val stored = writer(dao).save(
            printerId = "p1",
            note = "second floor",
            placePhotoSource = File(tmp.root, "never-written.jpg").path
        )
        assertEquals("the printer's other facts are saved", "second floor", stored?.note)
        assertNull("no photo path is invented", stored?.placePhotoPath)
        assertNull(dao.rows["p1"]?.placePhotoPath)
    }

    @Test
    fun `a later edit of the room keeps the stored photo and the note`() = runBlocking {
        val dao = FakeDao()
        val w = writer(dao)
        val first = w.save(printerId = "p1", note = "by the window", placePhotoSource = cachePhoto().path)
        val photo = first?.placePhotoPath

        val second = w.save(printerId = "p1", roomOrRole = "Lab")
        assertEquals("the photo survives", photo, second?.placePhotoPath)
        assertEquals("the note survives", "by the window", second?.note)
        assertEquals("Lab", second?.roomOrRole)
        assertTrue("the copy is still on disk", File(photo!!).isFile)
    }

    @Test
    fun `removing the photo deletes the copy and keeps the rest`() = runBlocking {
        val dao = FakeDao()
        val w = writer(dao)
        val first = w.save(printerId = "p1", note = "hallway", placePhotoSource = cachePhoto().path)
        val copy = File(first!!.placePhotoPath!!)
        assertTrue(copy.isFile)

        val second = w.save(printerId = "p1", placePhotoSource = "")
        assertNull("the profile keeps no photo path", second?.placePhotoPath)
        assertTrue("the copy is deleted with it", !copy.exists())
        assertEquals("hallway", second?.note)
    }

    @Test
    fun `two printers never share a photo file and a blank id writes nothing`() = runBlocking {
        val dao = FakeDao()
        val w = writer(dao)
        val a = w.save(printerId = "p1", placePhotoSource = cachePhoto("first").path)
        val b = w.save(printerId = "p2", placePhotoSource = cachePhoto("second").path)

        assertNotEquals(a?.placePhotoPath, b?.placePhotoPath)
        assertEquals("first", File(a!!.placePhotoPath!!).readText())
        assertEquals("second", File(b!!.placePhotoPath!!).readText())

        val before = dao.upserts
        assertNull(w.save(printerId = "   ", note = "nowhere"))
        assertEquals("a blank id writes nothing", before, dao.upserts)
    }

    @Test
    fun `the profile write keeps a model image it does not own`() = runBlocking {
        val dao = FakeDao()
        dao.rows["p1"] = PrinterProfileEntity(
            printerId = "p1",
            modelImagePath = "/files/model.png",
            updatedAt = 1L
        )
        val stored = writer(dao).save(printerId = "p1", roomOrRole = "Reception")
        assertEquals("the model image is not dropped", "/files/model.png", stored?.modelImagePath)
        assertEquals("Reception", dao.rows["p1"]?.roomOrRole)
    }
}
