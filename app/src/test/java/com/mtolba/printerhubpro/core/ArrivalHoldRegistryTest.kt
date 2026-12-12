package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 50.32 to 50.37, the host half. Pure JVM: a fake store, a fake queue and a fake clock, so no
 * Context is needed. Each negative claim has a test that fails if its guard is deleted; the comment on
 * each says which line.
 *
 * Written, not run: there is no Kotlin toolchain where this was written. CI is the first execution.
 */
class ArrivalHoldRegistryTest {

    private class FakeStore(var text: String? = null, var failWrites: Boolean = false) : ArrivalHoldStore {
        var writes = 0
        override fun read(): String? = text
        override fun write(text: String): Boolean {
            if (failWrites) return false
            writes++
            this.text = text
            return true
        }
    }

    /** One job per id. state: "waiting", "paused", "running", "canceled". reason set while paused. */
    private class FakeQueue(val store: FakeStore) : ArrivalHoldQueue {
        val state = HashMap<String, String>()
        val reasons = HashMap<String, String>()
        var holdCalls = 0
        var releaseCalls = 0
        var cancelCalls = 0
        var recordWasWrittenBeforeHold: Boolean? = null

        override fun hold(jobId: String, reason: String): Boolean {
            holdCalls++
            recordWasWrittenBeforeHold = store.text?.contains(jobId) == true
            if (state[jobId] != "waiting") return false
            state[jobId] = "paused"
            reasons[jobId] = reason
            return true
        }

        override fun isHeldFor(jobId: String, reason: String) =
            state[jobId] == "paused" && reasons[jobId] == reason

        /** 51.87: the device refuses the release while this is true. */
        var refuseRelease = false

        override fun releaseHeldFor(jobId: String, reason: String): Boolean {
            if (refuseRelease) return false
            if (!isHeldFor(jobId, reason)) return false
            releaseCalls++
            state[jobId] = "running"
            reasons.remove(jobId)
            return true
        }

        override fun replaceReason(jobId: String, expected: String, newReason: String): Boolean {
            if (!isHeldFor(jobId, expected)) return false
            reasons[jobId] = newReason
            return true
        }

        override fun cancel(jobId: String): Boolean {
            if (state[jobId] != "paused") return false
            cancelCalls++
            state[jobId] = "canceled"
            reasons.remove(jobId)
            return true
        }
    }

    private class Fixture(failWrites: Boolean = false, store: FakeStore? = null) {
        val store = store ?: FakeStore(failWrites = failWrites)
        val queue = FakeQueue(this.store).also { it.state["j1"] = "waiting" }
        var now = 1_000_000L
        var reading: SsidReading = SsidReading.NoNetwork
        val events = ArrayList<Map<String, Any?>>()
        var ids = 0
        val registry = ArrivalHoldRegistry(
            store = this.store,
            queue = queue,
            ssid = ArrivalSsidReader { reading },
            clock = { now },
            newId = { "H${++ids}" },
        ).also { it.emitter = { e -> events.add(e) } }

        fun minutes(m: Int) = m * 60_000L
        fun network(timeout: Int = 60) =
            registry.create("j1", "network", "Office", null, timeout, "Waiting for Office")
    }

    private val met = ArrivalHoldRegistry.MODE_CONDITION_MET
    private val sendNow = ArrivalHoldRegistry.MODE_SEND_NOW

    @Test
    fun `the record is on disk before the queue hold is taken`() {
        val f = Fixture()
        val o = f.network()
        assertTrue(o.ok)
        // Fails if create() takes the queue hold before writeAll(): the record would not exist yet.
        assertEquals(true, f.queue.recordWasWrittenBeforeHold)
        assertEquals("paused", f.queue.state["j1"])
    }

    @Test
    fun `a hold whose record cannot be written is refused and the job is untouched`() {
        val f = Fixture(failWrites = true)
        val o = f.network()
        assertFalse(o.ok)
        assertEquals(ArrivalHoldRegistry.CODE_PERSIST_FAILED, o.code)
        // Fails if the persist check is removed: the queue hold would be taken with no record.
        assertEquals(0, f.queue.holdCalls)
        assertEquals("waiting", f.queue.state["j1"])
        assertTrue(f.registry.getHolds().isEmpty())
    }

    @Test
    fun `a job that is not waiting is refused and leaves no record`() {
        val f = Fixture()
        f.queue.state["j1"] = "running"
        val o = f.network()
        assertFalse(o.ok)
        assertEquals(ArrivalHoldRegistry.CODE_JOB_NOT_WAITING, o.code)
        assertEquals("", f.store.text)
        assertTrue(f.registry.getHolds().isEmpty())
    }

    @Test
    fun `a place hold is refused with its reason and nothing is held`() {
        val f = Fixture()
        val o = f.registry.create("j1", "place", "Home", null, 60)
        assertFalse(o.ok)
        assertEquals(ArrivalHoldRegistry.CODE_PLACE_NOT_SUPPORTED, o.code)
        assertEquals(0, f.queue.holdCalls)
    }

    @Test
    fun `a time in the past or a missing time is refused`() {
        val f = Fixture()
        assertEquals(
            ArrivalHoldRegistry.CODE_TIME_NOT_FUTURE,
            f.registry.create("j1", "time", "", f.now - 1, 60).code
        )
        assertEquals(ArrivalHoldRegistry.CODE_BAD_CONDITION, f.registry.create("j1", "time", "", null, 60).code)
        assertEquals(ArrivalHoldRegistry.CODE_BAD_CONDITION, f.registry.create("j1", "network", "  ", null, 60).code)
        assertEquals(0, f.queue.holdCalls)
    }

    @Test
    fun `a release without a mode is refused and sends nothing`() {
        val f = Fixture()
        val id = f.network().holdId
        f.reading = SsidReading.Name("Office")
        val o = f.registry.release(id, "")
        assertEquals(ArrivalHoldRegistry.CODE_MODE_REQUIRED, o.code)
        // Fails if the mode check is removed or defaulted to a send.
        assertEquals(0, f.queue.releaseCalls)
        assertEquals("paused", f.queue.state["j1"])
    }

    @Test
    fun `a claim before the condition is true is refused and the job stays held`() {
        val f = Fixture()
        val id = f.network().holdId
        f.reading = SsidReading.Name("Home")
        repeat(5) {
            val o = f.registry.release(id, met)
            assertEquals(ArrivalHoldRegistry.CODE_CONDITION_NOT_MET, o.code)
        }
        f.reading = SsidReading.NoNetwork
        assertEquals(ArrivalHoldRegistry.CODE_CONDITION_NOT_MET, f.registry.release(id, met).code)
        // Fails if release() stops re-checking the condition: the first claim would release.
        assertEquals(0, f.queue.releaseCalls)
        assertEquals("paused", f.queue.state["j1"])
        assertEquals(1, f.registry.getHolds().size)
    }

    @Test
    fun `an unreadable network name never matches`() {
        val f = Fixture()
        val id = f.network().holdId
        f.reading = SsidReading.Unreadable("LOCATION_SERVICES_OFF")
        assertEquals(ArrivalHoldRegistry.CODE_CONDITION_NOT_MET, f.registry.release(id, met).code)
        assertEquals(0, f.queue.releaseCalls)
        val hold = f.registry.getHolds().single()
        assertEquals(false, hold["ssidReadable"])
        assertEquals("LOCATION_SERVICES_OFF", hold["ssidProblem"])
    }

    @Test
    fun `a true condition releases once and a second claim sends nothing more`() {
        val f = Fixture()
        val id = f.network().holdId
        f.reading = SsidReading.Name("\"office\"")
        assertTrue(f.registry.release(id, met).ok)
        assertEquals(1, f.queue.releaseCalls)
        val again = f.registry.release(id, met)
        assertFalse(again.ok)
        assertEquals(ArrivalHoldRegistry.CODE_NOT_HELD, again.code)
        assertFalse(f.registry.release(id, sendNow).ok)
        // Fails if the live check on the entry is removed: the second claim would release again.
        assertEquals(1, f.queue.releaseCalls)
        assertTrue(f.registry.getHolds().isEmpty())
    }

    @Test
    fun `a release the device refuses leaves a refused hold, not a waiting one`() {
        val f = Fixture()
        val id = f.network().holdId
        f.reading = SsidReading.Name("Office")
        f.queue.refuseRelease = true
        val o = f.registry.release(id, met)
        assertFalse(o.ok)
        assertEquals(ArrivalHoldRegistry.CODE_CLAIM_REFUSED, o.code)
        // Fails if the refusal is reported as "waiting": the app draws a hold waiting for a condition
        // that already came true, and the person has no way to tell it from a hold still waiting.
        assertEquals("refused", f.registry.getHolds().single()["status"])
        // The job is stopped: a device that refused this claim will not release it later, and a job left
        // paused would sit in the queue until a person cancelled it.
        assertEquals(ArrivalHoldRegistry.STOPPED_REASON, f.queue.reasons["j1"])
        // A second claim cannot send it: there is nothing held to release any more.
        f.queue.refuseRelease = false
        assertFalse(f.registry.release(id, met).ok)
        // The record is still there, saying refused, until the person clears it.
        assertEquals("refused", f.registry.getHolds().single()["status"])
        assertTrue(f.registry.cancel(id).ok)
        assertTrue(f.registry.getHolds().isEmpty())
    }

    @Test
    fun `a refused hold can still be cancelled`() {
        val f = Fixture()
        val id = f.network().holdId
        f.reading = SsidReading.Name("Office")
        f.queue.refuseRelease = true
        assertFalse(f.registry.release(id, met).ok)
        // The job is already stopped, so cancelling clears the refusal record rather than the job.
        assertTrue(f.registry.cancel(id).ok)
        assertTrue(f.registry.getHolds().isEmpty())
    }

    @Test
    fun `expiry comes first, a matching network after the deadline is not a signal`() {
        val f = Fixture()
        val id = f.network(timeout = 60).holdId
        f.now += f.minutes(61)
        f.reading = SsidReading.Name("Office")
        val o = f.registry.release(id, met)
        assertEquals(ArrivalHoldRegistry.CODE_HOLD_EXPIRED, o.code)
        // Fails if expireIfDue() is moved after the condition check: the matching name would release.
        assertEquals(0, f.queue.releaseCalls)
        assertEquals("needsDecision", f.registry.getHolds().single()["status"])
        // The user's answer is the only thing that releases it.
        assertTrue(f.registry.release(id, sendNow).ok)
        assertEquals(1, f.queue.releaseCalls)
    }

    @Test
    fun `tick reports a signal but never releases by itself`() {
        val f = Fixture()
        f.network()
        f.reading = SsidReading.Name("Office")
        repeat(10) { f.registry.tick() }
        val signals = f.events.filter { it["type"] == "hold_signal" }
        assertEquals(10, signals.size)
        assertEquals("Office", signals.first()["name"])
        // Fails if tick() starts releasing: a host that sends on its own breaks "the app decides".
        assertEquals(0, f.queue.releaseCalls)
        assertEquals("paused", f.queue.state["j1"])
    }

    @Test
    fun `tick at the deadline asks and reports no signal`() {
        val f = Fixture()
        f.network(timeout = 30)
        f.reading = SsidReading.Name("Office")
        f.now += f.minutes(30)
        f.registry.tick()
        assertTrue(f.events.none { it["type"] == "hold_signal" })
        assertEquals("needsDecision", f.registry.getHolds().single()["status"])
        assertEquals(0, f.queue.releaseCalls)
        f.registry.tick()
        assertTrue(f.events.none { it["type"] == "hold_signal" })
    }

    @Test
    fun `send now before the deadline is refused`() {
        val f = Fixture()
        val id = f.network(timeout = 60).holdId
        f.now += f.minutes(59)
        assertEquals(ArrivalHoldRegistry.CODE_NOT_EXPIRED, f.registry.release(id, sendNow).code)
        // Fails if the send_now branch stops requiring the expired state.
        assertEquals(0, f.queue.releaseCalls)
    }

    @Test
    fun `a time hold releases at its time, not by the deadline, and not before`() {
        val f = Fixture()
        val at = f.now + f.minutes(180)
        val id = f.registry.create("j1", "time", "", at, 60, "Held until 18:00").holdId
        f.now += f.minutes(120)
        f.registry.tick()
        assertTrue(f.events.none { it["type"] == "hold_signal" })
        assertEquals(ArrivalHoldRegistry.CODE_CONDITION_NOT_MET, f.registry.release(id, met).code)
        assertEquals(0, f.queue.releaseCalls)
        f.now += f.minutes(60)
        f.registry.tick()
        // The catch-up releases it here, at the registry's first look after the moment.
        assertEquals(1, f.queue.releaseCalls)
        val released = f.events.single { it["type"] == "hold_state" && it["status"] == "released" }
        assertEquals(ArrivalHoldRegistry.CODE_OK, released["code"])
        assertTrue(f.registry.getHolds().isEmpty())
        // Fails if the entry survives the catch-up: the app would claim a second release and send twice.
        assertEquals(ArrivalHoldRegistry.CODE_NOT_HELD, f.registry.release(id, met).code)
        assertEquals(1, f.queue.releaseCalls)
    }

    @Test
    fun `a time hold whose moment passed while nothing evaluated is caught up on the next tick`() {
        val f = Fixture()
        val at = f.now + f.minutes(30)
        val id = f.registry.create("j1", "time", "", at, 60, "Held until 07:00").holdId
        // The process was alive but nothing looked for two hours.
        f.now += f.minutes(120)
        assertEquals(0, f.queue.releaseCalls)
        f.registry.tick()
        // Fails if a due time hold still waits for a claim: nothing would print until a screen opened.
        assertEquals(1, f.queue.releaseCalls)
        assertEquals("running", f.queue.state["j1"])
        assertEquals("released", f.events.single { it["type"] == "hold_state" }["status"])
        assertFalse(f.registry.release(id, met).ok)
        assertEquals(1, f.queue.releaseCalls)
        assertEquals("", f.store.text)
    }

    @Test
    fun `a network hold at its deadline is never caught up by the host`() {
        val f = Fixture()
        f.network(timeout = 30)
        f.reading = SsidReading.Name("Office")
        f.now += f.minutes(30)
        repeat(3) { f.registry.tick() }
        // Fails if the catch-up is applied to every kind: a network hold would print unclaimed.
        assertEquals(0, f.queue.releaseCalls)
        assertEquals("paused", f.queue.state["j1"])
        assertEquals("needsDecision", f.registry.getHolds().single()["status"])
    }

    @Test
    fun `a job released elsewhere drops the hold and the registry never touches it`() {
        val f = Fixture()
        val id = f.network().holdId
        // The user released the job by hand, then held it again with their own reason.
        f.queue.state["j1"] = "paused"
        f.queue.reasons["j1"] = "my own reason"
        f.reading = SsidReading.Name("Office")
        f.registry.tick()
        val dropped = f.events.single { it["type"] == "hold_state" && it["status"] == "dropped" }
        assertEquals(ArrivalHoldRegistry.CODE_JOB_NO_LONGER_HELD, dropped["code"])
        val o = f.registry.release(id, met)
        assertFalse(o.ok)
        // Fails if isHeldFor is not checked: the registry would release the user's own hold.
        assertEquals(0, f.queue.releaseCalls)
        assertEquals("my own reason", f.queue.reasons["j1"])
        assertTrue(f.registry.getHolds().isEmpty())
    }

    @Test
    fun `cancel cancels the job so nothing is sent`() {
        val f = Fixture()
        val id = f.network().holdId
        assertTrue(f.registry.cancel(id).ok)
        assertEquals(1, f.queue.cancelCalls)
        assertEquals("canceled", f.queue.state["j1"])
        f.reading = SsidReading.Name("Office")
        assertFalse(f.registry.release(id, met).ok)
        assertEquals(0, f.queue.releaseCalls)
        assertEquals("", f.store.text)
    }

    @Test
    fun `an unreadable name is reported once as a state change and the hold still expires`() {
        val f = Fixture()
        f.network(timeout = 30)
        f.reading = SsidReading.Unreadable("LOCATION_PERMISSION_DENIED")
        repeat(3) { f.registry.tick() }
        val problems = f.events.filter { it["type"] == "hold_state" && it["ssidReadable"] == false }
        assertEquals(1, problems.size)
        assertEquals("LOCATION_PERMISSION_DENIED", problems.single()["ssidProblem"])
        assertTrue(f.events.none { it["type"] == "hold_signal" })
        f.now += f.minutes(30)
        f.registry.tick()
        assertEquals("needsDecision", f.registry.getHolds().single()["status"])
        assertEquals(0, f.queue.releaseCalls)
    }

    @Test
    fun `a record left by a dead process is returned once and never lost by a new hold`() {
        val old = "OLD1\toldjob\tnetwork\tCafe\t-1\t5\t60"
        val f = Fixture(store = FakeStore(text = old))
        // A new hold is taken before the old record is read out: it must not erase it.
        assertTrue(f.network().ok)
        assertTrue(f.store.text!!.contains("OLD1"))
        val dropped = f.registry.takeDropped()
        assertEquals(1, dropped.size)
        assertEquals("OLD1", dropped.single()["holdId"])
        assertEquals(false, dropped.single()["printed"])
        assertTrue(f.registry.takeDropped().isEmpty())
        assertFalse(f.store.text!!.contains("OLD1"))
        assertTrue(f.store.text!!.contains("H1"))
    }

    @Test
    fun `a job can have only one live hold`() {
        val f = Fixture()
        assertTrue(f.network().ok)
        val second = f.network()
        assertFalse(second.ok)
        assertEquals(ArrivalHoldRegistry.CODE_ALREADY_HELD, second.code)
        assertEquals(1, f.queue.holdCalls)
    }

    @Test
    fun `iso time parsing is exact and refuses what it cannot read`() {
        assertEquals(1_700_000_000_000L, ArrivalHoldRegistry.parseIsoUtc("2023-11-14T22:13:20.000Z"))
        assertEquals(1_700_000_000_000L, ArrivalHoldRegistry.parseIsoUtc("2023-11-14T22:13:20Z"))
        assertEquals(1_700_000_000_000L, ArrivalHoldRegistry.parseIsoUtc("2023-11-14T22:13:20.123456Z"))
        assertNull(ArrivalHoldRegistry.parseIsoUtc(null))
        assertNull(ArrivalHoldRegistry.parseIsoUtc(""))
        assertNull(ArrivalHoldRegistry.parseIsoUtc("tomorrow"))
        assertNull(ArrivalHoldRegistry.parseIsoUtc("2023-11-14T22:13:20+02:00"))
        assertNull(ArrivalHoldRegistry.parseIsoUtc("2023-13-40T22:13:20Z"))
    }
}
