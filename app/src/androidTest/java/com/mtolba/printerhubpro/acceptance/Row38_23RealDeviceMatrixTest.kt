package com.mtolba.printerhubpro.acceptance

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.JobStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec row 38.23: the app is tested on multiple real devices.
 *
 * This clause is satisfied by nothing until something prints on a real printer. There is no
 * emulator half: an emulator can run the other rows' hermetic tests, but 38.23 is the row
 * that requires hardware, so every test here is @Ignore with its device requirement named.
 * The named device set and the per-clause observations live in docs/ACCEPTANCE_HARNESS.md
 * (38.23); this test is the gate that refuses to pass without their evidence.
 *
 * Status: written, compiled and run by CI's androidtest job (run 47529121474, green: 20 tests, 0 failed, 9 skipped).
 */
@RunWith(AndroidJUnit4::class)
class Row38_23RealDeviceMatrixTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Ignore(
        "Requires the named device set of docs/ACCEPTANCE_HARNESS.md 38.23: at least two " +
            "physical printers of different vendors reachable from at least one physical " +
            "Android device, with the scenario list driven by a human. Until a real print " +
            "reaches a printer-evidenced state, 38.23 is satisfied by nothing."
    )
    @Test
    fun acceptanceMatrixRunsOnTheNamedDeviceSet() = runBlocking {
        val db = AppDatabase.get(context)

        val printers = db.printerDao().getAllOnce()
        assertTrue(
            "the named device set is not on this device (need >= 2 real printers) - see 38.23",
            printers.size >= 2
        )

        val jobs = db.printJobDao().getAllOnce()
        assertTrue(
            "nothing has printed on a real printer yet: 38.23 stays satisfied by nothing",
            jobs.any { it.lifecycleState == JobStatus.COMPLETED.name }
        )
        Unit
    }
}
