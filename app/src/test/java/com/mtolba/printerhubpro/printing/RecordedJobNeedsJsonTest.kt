package com.mtolba.printerhubpro.printing

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec 32/34: one stored shape for a job's needs.
 *
 * The checkpoint and the decision record are two records of the same job. They are written from one
 * type and one writer ([writeNeeds]), so what one says the job needed the other cannot contradict -
 * and a field nobody decided is absent from both, never written as a null that reads back as a value.
 */
@RunWith(RobolectricTestRunner::class) // real org.json, as the other journal tests
class RecordedJobNeedsJsonTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fields(o: JSONObject): Map<String, String> =
        o.keys().asSequence().associateWith { o.get(it).toString() }

    @Test fun `a JobNeeds converts to a record field for field`() {
        val needs = JobNeeds(
            pages = 4,
            copies = 2,
            colorContent = true,
            wantsDuplex = true,
            mediaSize = "a4",
            mediaType = "Glossy",
            quality = "high",
            selectedPages = 3
        )

        assertEquals(RecordedJobNeeds(4, 2, true, true, "a4", "Glossy", "high", 3), RecordedJobNeeds.from(needs))
        assertEquals(needs, RecordedJobNeeds.from(needs).toJobNeeds())
    }

    @Test fun `the decision record and the checkpoint store write the same needs JSON`() {
        val record = RecordedJobNeeds.from(
            JobNeeds(
                pages = 4,
                copies = 2,
                colorContent = true,
                wantsDuplex = true,
                mediaSize = "a4",
                mediaType = "Glossy",
                quality = "high",
                selectedPages = 3
            )
        )
        val file = File(tmp.root, "checkpoints.json")
        val journal = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L })
        journal.begin("k", "p1")
        journal.recordNeeds("k", record)
        val stored = JSONArray(file.readText()).optJSONObject(0)!!.optJSONObject("needs")!!

        assertEquals(fields(writeNeeds(record)), fields(stored))
    }

    @Test fun `a field nobody decided is absent from the JSON, not written as null`() {
        val o = writeNeeds(RecordedJobNeeds(pages = 5))

        assertEquals(setOf("pages"), o.keys().asSequence().toSet())
        assertFalse(o.isNull("pages"))
        assertFalse("copies were never decided, so the key is absent", o.has("copies"))
    }

    @Test fun `a record that decided nothing writes an empty object, not invented fields`() {
        val o = writeNeeds(RecordedJobNeeds())

        assertEquals(0, o.keys().asSequence().count())
    }
}
