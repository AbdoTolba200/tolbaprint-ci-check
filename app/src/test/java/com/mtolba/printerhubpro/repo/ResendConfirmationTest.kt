package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * The resend confirmation has one writer (confirmUncertainResend) and is consumed once.
 * COMPILE-RED before the fix: confirmUncertainResend and consumeConfirmedResend do not exist.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ResendConfirmationTest {

    private fun newRepo() =
        PrinterRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun `nothing is confirmed unless the user confirmed it`() {
        assertFalse(newRepo().consumeConfirmedResend("never-confirmed"))
    }

    @Test
    fun `a confirmation is consumed once`() {
        val repo = newRepo()
        repo.confirmUncertainResend("k1")
        assertTrue(repo.consumeConfirmedResend("k1"))
        assertFalse(repo.consumeConfirmedResend("k1"))
    }

    @Test
    fun `a confirmation is for its own key only`() {
        val repo = newRepo()
        repo.confirmUncertainResend("k2")
        assertFalse(repo.consumeConfirmedResend("other-key"))
        assertTrue(repo.consumeConfirmedResend("k2"))
    }

    @Test
    fun `a confirmation expires after sixty seconds`() {
        val repo = newRepo()
        val before = System.currentTimeMillis()
        repo.confirmUncertainResend("k3")
        assertTrue(repo.consumeConfirmedResend("k3", now = before + 59_000L))
        repo.confirmUncertainResend("k4")
        assertFalse(repo.consumeConfirmedResend("k4", now = System.currentTimeMillis() + 61_000L))
    }

    @Test
    fun `a blank key is never confirmed`() {
        val repo = newRepo()
        repo.confirmUncertainResend("")
        assertFalse(repo.consumeConfirmedResend(""))
    }
}
