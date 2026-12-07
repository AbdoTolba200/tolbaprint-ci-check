package com.mtolba.printerhubpro.data

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.PresetAdjustment
import com.mtolba.printerhubpro.printing.PresetAdjustmentsCodec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Spec 7.3 / v17 -> v18. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). The adjustments belong to the JOB: two jobs for one
 * printer keep their own, and a job from before v18 reads "not recorded", never "none".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row7_3PresetAdjustmentsPerJobTests {

    private val duplexAdj = PresetAdjustment("duplexMode", "DUPLEX_LONG", "SIMPLEX", "no duplex reported")
    private val colourAdj = PresetAdjustment("colorMode", "COLOR", "MONO", "mono printer")

    private fun payload(adj: List<PresetAdjustment>) = PrintPayload(
        protocol = PrinterProtocol.AUTO, paperSource = PaperSource.AUTO, copies = 1,
        orientation = PageOrientation.PORTRAIT, paperSize = PaperSize.UNKNOWN, quality = PrintQuality.UNKNOWN,
        colorMode = ColorMode.AUTO, duplexMode = DuplexMode.AUTO, margins = "", presetAdjustments = adj
    )

    private fun job(id: String, p: PrintPayload) = PrintJob(
        id = id, printerId = "p1", printerName = "P", printerIp = "1.1.1.1", documentName = "d", protocolUsed = "IPP",
        presetAdjustmentsJson = PresetAdjustmentsCodec.toJson(p.presetAdjustments)
    )

    @Test fun codecRoundTripsAndKeepsNoneApartFromNotRecorded() {
        assertEquals(listOf(duplexAdj, colourAdj), PresetAdjustmentsCodec.fromJson(PresetAdjustmentsCodec.toJson(listOf(duplexAdj, colourAdj))))
        assertEquals("[]", PresetAdjustmentsCodec.toJson(emptyList()))
        assertEquals(emptyList<PresetAdjustment>(), PresetAdjustmentsCodec.fromJson("[]"))
        assertNull(PresetAdjustmentsCodec.fromJson(null))
        assertNull(PresetAdjustmentsCodec.fromJson(""))
        assertNull(PresetAdjustmentsCodec.fromJson("not json"))
    }

    @Test fun twoBuildsForTheSamePrinterKeepSeparateAdjustmentsPerJob() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            runBlocking {
                val dao = room.printJobDao()
                val first = payload(listOf(duplexAdj))
                val second = payload(listOf(colourAdj))
                val third = payload(emptyList())
                assertTrue(first.presetAdjustments != second.presetAdjustments)
                dao.upsert(job("job-1", first))
                dao.upsert(job("job-2", second))
                dao.upsert(job("job-3", third))
                assertEquals(listOf(duplexAdj), PresetAdjustmentsCodec.fromJson(dao.getById("job-1")?.presetAdjustmentsJson))
                assertEquals(listOf(colourAdj), PresetAdjustmentsCodec.fromJson(dao.getById("job-2")?.presetAdjustmentsJson))
                assertEquals(emptyList<PresetAdjustment>(), PresetAdjustmentsCodec.fromJson(dao.getById("job-3")?.presetAdjustmentsJson))
                assertNull(PresetAdjustmentsCodec.fromJson(dao.getById("no-such-job")?.presetAdjustmentsJson))
            }
        } finally { room.close() }
    }

    @Test fun migrationAddsOneNullableColumnAndOldRowsReadNotRecorded() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name("v17-jobs.db")
                .callback(object : SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE print_jobs (id TEXT NOT NULL PRIMARY KEY)")
                        db.execSQL("INSERT INTO print_jobs VALUES ('old')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        val db = helper.writableDatabase
        AppDatabase.MIGRATION_17_18.migrate(db)
        db.query("PRAGMA table_info(`print_jobs`)").use { c ->
            val row = buildList { while (c.moveToNext()) if (c.getString(1) == "presetAdjustmentsJson") add(listOf(c.getString(2), c.getInt(3).toString(), c.getString(4) ?: "NULL")) }
            assertEquals(listOf(listOf("TEXT", "0", "NULL")), row)
        }
        db.query("SELECT presetAdjustmentsJson FROM print_jobs WHERE id = 'old'").use { it.moveToFirst(); assertTrue(it.isNull(0)) }
        db.close()
        assertEquals(17 to 18, AppDatabase.MIGRATIONS.single { it.startVersion == 17 }.let { it.startVersion to it.endVersion })
    }
}
