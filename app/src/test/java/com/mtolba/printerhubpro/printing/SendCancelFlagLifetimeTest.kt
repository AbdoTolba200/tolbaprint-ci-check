package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 50.13 lifetime: the flag's address is read by the send on one thread and by the cancel path on another, and
 * either may finish first. These cases hold both orderings still with latches, so each rule fails the moment it
 * stops holding rather than when the race happens to lose.
 */
class SendCancelFlagLifetimeTest {

    /** Records what the engine was asked to do, and lets a case hold a call open on purpose. */
    private class FakeNative(
        private val newAddress: Long = 0x1000L,
        private val setGate: CountDownLatch? = null,
        private val setEntered: CountDownLatch? = null
    ) : SendCancelFlag.Native {
        private val lock = Any()
        private val events = mutableListOf<String>()

        @Volatile
        var freed = false

        @Volatile
        var writesAfterFree = 0

        override fun newPointer(): Long = newAddress

        override fun set(pointer: Long) {
            setEntered?.countDown()
            setGate?.await(5, TimeUnit.SECONDS)
            synchronized(lock) {
                if (freed) writesAfterFree += 1
                events += "set"
            }
        }

        override fun free(pointer: Long) {
            synchronized(lock) {
                events += "free"
                freed = true
            }
        }

        fun events(): List<String> = synchronized(lock) { events.toList() }
    }

    private fun flag(native: FakeNative): SendCancelFlag {
        val created = SendCancelFlag.createWith(native)
        assertNotNull("the flag should be created over a fake engine", created)
        return created!!
    }

    private fun await(latch: CountDownLatch, what: String) {
        if (!latch.await(5, TimeUnit.SECONDS)) fail("timed out waiting for $what")
    }

    @Test
    fun aCancelDuringASendReachesTheEngineAndTheFreeWaitsForBoth() {
        val sendEntered = CountDownLatch(1)
        val releaseSend = CountDownLatch(1)
        val native = FakeNative()
        val handle = flag(native)

        val send = thread {
            handle.withAddress { address ->
                assertEquals(0x1000L, address)
                sendEntered.countDown()
                releaseSend.await(5, TimeUnit.SECONDS)
            }
        }
        await(sendEntered, "the send to take its use")

        // The cancel arrives while the send is still inside the engine: it must reach the engine, not be blocked.
        handle.cancel()
        assertEquals(listOf("set"), native.events())

        // Closing now must not free under the send. It is freed when the send gives its use back.
        handle.close()
        assertEquals("the free must wait for the send", listOf("set"), native.events())

        releaseSend.countDown()
        send.join(5000)
        assertEquals(listOf("set", "free"), native.events())
    }

    @Test
    fun aCancelAlreadyInsideTheEngineIsNotFreedUnder() {
        val setEntered = CountDownLatch(1)
        val releaseSet = CountDownLatch(1)
        val native = FakeNative(setGate = releaseSet, setEntered = setEntered)
        val handle = flag(native)

        val canceller = thread { handle.cancel() }
        await(setEntered, "the cancel to enter the engine")

        // The close races the write. It must not free the address the engine is writing through.
        handle.close()
        assertFalse("the free must wait for the cancel inside the engine", native.freed)
        assertEquals(emptyList<String>(), native.events())

        releaseSet.countDown()
        canceller.join(5000)
        assertEquals(listOf("set", "free"), native.events())
        assertEquals("no write may land after the free", 0, native.writesAfterFree)
    }

    @Test
    fun aSendGivenAClosedFlagFailsWithoutSending() {
        val native = FakeNative()
        val handle = flag(native)
        handle.close()
        assertEquals(listOf("free"), native.events())

        var sent = false
        try {
            handle.withAddress { sent = true }
            fail("a send handed a closed flag must not proceed uncancellable")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("uncancellable"))
        }
        assertFalse("no byte may go out through a closed flag", sent)
        assertEquals("the engine was asked to do nothing", listOf("free"), native.events())
    }

    @Test
    fun aCancelAfterCloseNeverReachesTheEngine() {
        val native = FakeNative()
        val handle = flag(native)
        handle.close()
        handle.cancel()
        handle.cancel()
        assertEquals(listOf("free"), native.events())
        assertEquals(0, native.writesAfterFree)
    }

    @Test
    fun aSecondCloseFreesNothing() {
        val native = FakeNative()
        val handle = flag(native)
        handle.close()
        handle.close()
        assertEquals(listOf("free"), native.events())
    }

    @Test
    fun manyCancelsRacingOneCloseNeverWriteAfterTheFree() {
        repeat(100) {
            val native = FakeNative()
            val handle = flag(native)
            val start = CountDownLatch(1)
            val cancels = (0 until 4).map {
                thread { start.await(5, TimeUnit.SECONDS); handle.cancel() }
            }
            start.countDown()
            handle.close()
            cancels.forEach { it.join(5000) }
            assertEquals("no write may land after the free", 0, native.writesAfterFree)
            assertEquals("freed exactly once per flag", 1, native.events().count { it == "free" })
        }
    }

    @Test
    fun aFlagTheEngineDidNotHandOutIsNotCreated() {
        val none = SendCancelFlag.createWith(object : SendCancelFlag.Native {
            override fun newPointer(): Long = 0L
            override fun set(pointer: Long) = Unit
            override fun free(pointer: Long) = Unit
        })
        assertEquals(null, none)
    }
}
