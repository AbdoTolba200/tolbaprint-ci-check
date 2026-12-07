package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

// Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green), which was its first answer.
class JobThumbnailStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val bytes = byteArrayOf(1, 2, 3, 4, 5)

    @Test fun unknownJobReadsNoneNotFailed() {
        val s = JobThumbnailStore(File(tmp.root, "t"))
        assertTrue(s.read("JOB_1") is JobThumbnailStore.Read.None)
    }

    @Test fun savedImageSurvivesANewStoreOnTheSameDir() {
        val dir = File(tmp.root, "t")
        assertTrue(JobThumbnailStore(dir).save("JOB_1", bytes).isSuccess)
        val r = JobThumbnailStore(dir).read("JOB_1")
        assertTrue(r is JobThumbnailStore.Read.Saved)
        assertArrayEquals(bytes, (r as JobThumbnailStore.Read.Saved).bytes)
    }

    @Test fun failedSaveThenRecordedFailureReadsFailedNotNone() {
        val blocker = tmp.newFile("notadir") // a file where the directory should be
        val s = JobThumbnailStore(blocker)
        val res = s.save("JOB_2", bytes)
        assertTrue(res.isFailure)
        s.recordFailure("JOB_2", res.exceptionOrNull()?.message.orEmpty())
        val r = s.read("JOB_2")
        assertTrue("a failure to keep must not read as none", r is JobThumbnailStore.Read.Failed)
        assertEquals("STORAGE_UNAVAILABLE", (r as JobThumbnailStore.Read.Failed).reason)
    }

    @Test fun failureNoteSurvivesRestart() {
        val dir = File(tmp.root, "t")
        JobThumbnailStore(dir).recordFailure("JOB_3", "RENDER_FAILED")
        val r = JobThumbnailStore(dir).read("JOB_3")
        assertEquals("RENDER_FAILED", (r as JobThumbnailStore.Read.Failed).reason)
    }

    @Test fun emptyFileOnDiskReadsFailed() {
        val dir = tmp.newFolder("t")
        File(dir, "JOB_4.png").writeBytes(ByteArray(0))
        assertTrue(JobThumbnailStore(dir).read("JOB_4") is JobThumbnailStore.Read.Failed)
    }

    @Test fun unusableTraceIdIsRefusedNotRewritten() {
        val s = JobThumbnailStore(File(tmp.root, "t"))
        assertTrue(s.save("../evil", bytes).isFailure)
        assertTrue(s.read("../evil") is JobThumbnailStore.Read.None)
    }

    @Test fun deleteRemovesImageAndFailureNote() {
        val dir = File(tmp.root, "t")
        val s = JobThumbnailStore(dir)
        s.save("JOB_6", bytes)
        s.recordFailure("JOB_7", "X")
        assertTrue(s.delete("JOB_6").isSuccess)
        assertTrue(s.delete("JOB_7").isSuccess)
        assertTrue(s.read("JOB_6") is JobThumbnailStore.Read.None)
        assertTrue(s.read("JOB_7") is JobThumbnailStore.Read.None)
        assertTrue(!s.hasImage("JOB_6"))
    }

    @Test fun deleteAllClearsOrphansAndReportsCount() {
        val dir = File(tmp.root, "t")
        val s = JobThumbnailStore(dir)
        s.save("A", bytes); s.save("B", bytes); s.recordFailure("C", "X")
        val n = s.deleteAll()
        assertEquals(3, n.getOrNull())
        assertTrue(s.read("A") is JobThumbnailStore.Read.None)
        assertTrue(s.read("C") is JobThumbnailStore.Read.None)
    }

    @Test fun hasImageIsTrueOnlyForASavedImage() {
        val s = JobThumbnailStore(File(tmp.root, "t"))
        assertTrue(!s.hasImage("Z"))
        s.save("Z", bytes)
        assertTrue(s.hasImage("Z"))
    }

    @Test fun laterSuccessClearsEarlierFailure() {
        val dir = File(tmp.root, "t")
        val s = JobThumbnailStore(dir)
        s.recordFailure("JOB_5", "X")
        assertTrue(s.save("JOB_5", bytes).isSuccess)
        assertTrue(s.read("JOB_5") is JobThumbnailStore.Read.Saved)
    }
}
