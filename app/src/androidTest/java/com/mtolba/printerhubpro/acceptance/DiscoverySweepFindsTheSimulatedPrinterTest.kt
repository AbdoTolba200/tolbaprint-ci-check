package com.mtolba.printerhubpro.acceptance

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.network.ActiveNetworkInfo
import com.mtolba.printerhubpro.network.AndroidDiscoveryTools
import com.mtolba.printerhubpro.network.NetworkInterfaceFacts
import com.mtolba.printerhubpro.repo.PrinterRepository
import com.mtolba.printerhubpro.security.ScanNoticeStore
import com.mtolba.printerhubpro.security.TrustedNetworks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The row nobody could answer from a unit test: does the app, running on a device, find the simulated
 * printer on the network and read what it is - and does it get a picture of it.
 *
 * The twenty instrumented tests that ran before this one add a printer by hand. They never dial, which is
 * why the rig's claim A and claim B were both zero on every run up to 11, and why "the app was tested
 * against the simulator" was not true when it was said. This test dials: it runs the app's real discovery
 * chain, which sweeps the subnet the engine derives from the emulator's own interface list, probes every
 * host that answers, and classifies what it finds.
 *
 * The emulator's guest network is 10.0.2.15/24 with the host machine at 10.0.2.2, and the rig's harness
 * binds 631, 6631, 161, 515 and 9100 on that host. So the sweep reaches the harness at 10.0.2.2 if it
 * reaches anything, and the classification that comes back is the app's own answer, not the harness's.
 *
 * What this test asserts and what it only reports:
 * - asserts: the LAN channel ran and was not refused, and the harness host was found at all.
 * - reports: everything else, in lines tagged SWEEP and PICTURE that survive in the rig's logcat artifact,
 *   because a zero has to carry its reason. "Found nothing" with no explanation is the one result that is
 *   worse than a red test: it looks like the app failing when it may be the network, the gate, the harness
 *   or the deadline.
 *
 * The picture half follows the owner's order and the code's: the printer's own icon from IPP
 * printer-icons, then the other protocols' icon sources (mDNS TXT, UPnP iconList, the web page links),
 * then a bare favicon.ico guess, then the catalog image, then a user photo. A PICTURE zero line names which
 * of those it stopped at and why.
 *
 * Status: first run is the rig's next dispatch. There is no Android SDK in the applier's sandbox, so this
 * file's first compile is CI.
 *
 * The trust claim is split in two, because half of it depends on where the emulator sits. The device can
 * carry this much: the production reader reads the device's real network and produces a verdict with a
 * network id and a kind, whatever that verdict is, and the sweep then runs through the production consent
 * path. It cannot carry the guard's refusal on every network - on 10.0.2.x the engine reads a private
 * network, so there is no confirmation to prove - so anUnconfirmedNetworkIsRefusedBeforeAnyScan skips
 * with that reason rather than reding with it, and the refusal is proved where it can be driven: the Rust
 * seam tests at scan_policy.rs:286 (public), :293 (untrusted) and :462 (private kind), which hand
 * authorize_sweep an injected ScanConsent. If the emulator ever sits on a network that needs confirmation,
 * the skipped case runs and proves the device path as well.
 */
@RunWith(AndroidJUnit4::class)
class DiscoverySweepFindsTheSimulatedPrinterTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** The emulator's alias for the machine running it, which is where the rig's harness listens. */
    private val harnessHost = "10.0.2.2"

    /**
     * The gate the app enforces before any sweep, opened the way the app opens it.
     *
     * Spec 42.3/42.4: `authorize_sweep` refuses a network that needs confirmation until the user confirms
     * it, and refuses again until the pre-scan notice is acknowledged. Both are recorded here through the
     * same stores the UI writes - `TrustedNetworks.confirm` with the id the engine itself computed, and
     * `ScanNoticeStore.acknowledge` - so the sweep below runs through the production path rather than
     * around it. Nothing is faked: if the engine cannot read this network, this throws instead.
     */
    private fun confirmThisNetworkAndAcknowledgeNotice(): String {
        TrustedNetworks.attach(context)
        ScanNoticeStore.attach(context)
        val facts = ActiveNetworkInfo.read(context)
        val trust = RustNetBridge.evaluateNetworkTrust(
            hasIpv4Lan = facts.hasIpv4Lan,
            localAddress = facts.localAddress,
            prefixLength = facts.prefixLength,
            gateway = facts.gateway,
            confirmedNetworkIds = TrustedNetworks.confirmed()
        )
        // What this device can prove is that the production reader read the device's network and produced
        // a verdict. Which verdict it produces depends on where the emulator sits - on 10.0.2.x the engine
        // reads a private network and answers ALLOW - so the assertion is that a verdict exists, with a
        // network id and a kind, not that it says any particular thing. The guard's own refusal is proved
        // against an injected verdict in Rust, at scan_policy.rs:286, :293 and :462; see the class comment.
        assertTrue("the reader produced no verdict for this network", trust.decision.isNotEmpty())
        assertTrue("the reader produced no network id", trust.networkId.isNotEmpty())
        assertTrue("the reader produced no network kind", trust.sweepNetworkKind.isNotEmpty())
        // A network that needs no confirmation has nothing to confirm, and asking the store to confirm it
        // would fail for a reason that has nothing to do with the sweep below.
        val neededConfirmation = trust.evaluated && trust.sweepNetworkKind != "private"
        if (neededConfirmation) {
            check(TrustedNetworks.confirm(trust.networkId)) { "could not confirm network ${trust.networkId}" }
        }
        check(ScanNoticeStore.acknowledge()) { "could not record the pre-scan notice" }
        Log.i(
            TAG,
            "SWEEP consent: networkId=${trust.networkId} kind=${trust.sweepNetworkKind} " +
                "decision=${trust.decision} evaluated=${trust.evaluated} " +
                "confirmed=${neededConfirmation} noticeAcknowledged=true"
        )
        return trust.sweepNetworkKind
    }

    @Test
    fun theAppFindsTheSimulatedPrinterOnTheNetworkAndSaysWhatItSaw(): Unit = runBlocking {
        // The sweep's own view of the network, printed before any count. If the range is wrong, or there
        // is no usable interface, this line says so and nothing below it can be read as "the app failed".
        val interfaces = NetworkInterfaceFacts.toJson(NetworkInterfaceFacts.read(context))
        Log.i(TAG, "SWEEP interfaces: $interfaces")

        // Before anything dials: open the two gates the app itself enforces, through its own stores.
        confirmThisNetworkAndAcknowledgeNotice()

        val result = AndroidDiscoveryTools.discoverAll(context = context, settings = AppSettings())
        val sweep = result.lanSweep

        if (sweep == null) {
            Log.i(TAG, "SWEEP lan: no sweep ran (LAN discovery disabled, or the channel threw before returning)")
        } else {
            Log.i(
                TAG,
                "SWEEP lan: refused=${sweep.refused} refusalCode='${sweep.refusalCode}' " +
                    "refusalDetail='${sweep.refusalDetail}' truncated=${sweep.truncated} " +
                    "hostsInRange=${sweep.hostsInRange} hostsNotReached=${sweep.hostsNotReached} " +
                    "coverage=${sweep.coverage}"
            )
        }
        Log.i(TAG, "SWEEP devices: ${result.devices.size}")
        result.devices.forEach { device ->
            Log.i(
                TAG,
                "SWEEP device ip=${device.ip} kind=${device.deviceKind} services=${device.serviceSummary} " +
                    "model='${device.modelHint}' modelInferred=${device.modelHintInferred} " +
                    "truth=${device.capabilityTruth} colours='${device.supportedColorModes}' " +
                    "sizes='${device.supportedPaperSizes}' sources='${device.supportedPaperSources}' " +
                    "qualities='${device.supportedQualities}' duplex='${device.supportedDuplexModes}'"
            )
        }

        // The claim: the app found the harness. Everything above is the reason if it did not.
        assertNotNull("no sweep ran at all - see the SWEEP lan line", sweep)
        assertFalse(
            "the LAN sweep was refused, so nothing was scanned: ${sweep!!.refusalCode} ${sweep.refusalDetail}",
            sweep.refused
        )
        assertTrue("the sweep covered no hosts at all: hostsInRange=${sweep.hostsInRange}", sweep.hostsInRange > 0)

        val found = result.devices.firstOrNull { it.ip == harnessHost }
        assertNotNull(
            "the simulated printer at $harnessHost was not found. What the sweep saw: " +
                "hostsInRange=${sweep.hostsInRange} hostsNotReached=${sweep.hostsNotReached} " +
                "truncated=${sweep.truncated} coverage=${sweep.coverage} " +
                "devices=${result.devices.map { it.ip }}",
            found
        )

        // The picture half. Reported in one greppable line with its reason, never left as a bare zero.
        val repo = PrinterRepository(context)
        val icons = try {
            repo.probePrinterDeviceIconCandidates(found!!)
        } catch (error: Exception) {
            Log.i(TAG, "PICTURE: the app threw while asking the printer for its icon: ${error.message}")
            emptyList()
        }
        if (icons.isEmpty()) {
            Log.i(
                TAG,
                "PICTURE zero: the app asked the printer for its icon and got no usable candidate. " +
                    "Reasons, in the order the app tries them: IPP printer-icons answered nothing, " +
                    "the other protocol sources (mDNS TXT, UPnP iconList, web page links) offered nothing, " +
                    "and the bare favicon guess produced nothing. If the harness offered an icon, this is " +
                    "the app's answer; if it offered none, this is the harness's."
            )
        } else {
            Log.i(TAG, "PICTURE candidates=${icons.size}: ${icons.joinToString(" ")}")
        }
    }

    /**
     * The other half of the gate, so nobody can delete it and keep a green suite.
     *
     * Same device, same settings, no confirmation: the engine has to refuse before it touches a host, and
     * the refusal has to be the consent one rather than a generic failure. On a network the engine calls
     * private there is nothing to confirm, so the case is skipped with the reason printed - a skip that
     * says why is honest; a pass that proves nothing is not.
     */
    @Test
    fun anUnconfirmedNetworkIsRefusedBeforeAnyScan(): Unit = runBlocking {
        TrustedNetworks.attach(context)
        ScanNoticeStore.attach(context)
        // The notice is recorded here, by this test, the way the UI records it. Without this line the
        // refusal below could be NOTICE_NOT_ACKNOWLEDGED instead of the consent one, and the case would
        // only pass when another test had acknowledged the notice first - which is exactly the order
        // dependence this test used to have.
        check(ScanNoticeStore.acknowledge()) { "could not record the pre-scan notice" }
        val facts = ActiveNetworkInfo.read(context)
        // The verdict is still the engine's; only its input is explicit. It used to read
        // TrustedNetworks.confirmed(), so its answer depended on what another test had confirmed, and
        // clearing the store to fix that made it depend on this test running last. An empty set asks the
        // engine the question this case is about: what does it say about a network nobody confirmed?
        val trust = RustNetBridge.evaluateNetworkTrust(
            hasIpv4Lan = facts.hasIpv4Lan,
            localAddress = facts.localAddress,
            prefixLength = facts.prefixLength,
            gateway = facts.gateway,
            confirmedNetworkIds = emptySet()
        )
        Log.i(TAG, "SWEEP guard: kind=${trust.sweepNetworkKind} evaluated=${trust.evaluated} confirmedInput=explicitEmpty")
        // This case used to fail rather than skip, on the reasoning that a guard which skips itself reads
        // green and guards nothing. The failure it produced was the wrong statement, though: on 10.0.2.x
        // the engine reads a private network, so there is no confirmation to prove, and the case reds for
        // a reason unrelated to the guard. The refusal itself is proved against an injected verdict in
        // Rust - scan_policy.rs:286 (public), :293 (untrusted) and :462 (private kind) - so this case is
        // kept for the device path and skips, out loud, where the device cannot carry it. If the emulator
        // ever sits on a network that needs confirmation, it runs and proves the device path again.
        org.junit.Assume.assumeTrue(
            "skipped: the engine read this network as '${trust.sweepNetworkKind}' " +
                "(evaluated=${trust.evaluated}), so there is no confirmation to prove on this device. " +
                "The refusal is carried by the Rust seam tests at scan_policy.rs:286, :293 and :462.",
            trust.evaluated && trust.sweepNetworkKind != "private"
        )

        // The decision is handed in, so the sweep below answers the question above instead of reading the
        // store again and getting whatever another test left there.
        val result = AndroidDiscoveryTools.discoverAll(
            context = context,
            settings = AppSettings(),
            trustDecision = trust
        )
        val sweep = result.lanSweep
        Log.i(TAG, "SWEEP guard: refused=${sweep?.refused} code='${sweep?.refusalCode}'")
        assertNotNull("no sweep ran at all, so the guard could not be read", sweep)
        assertTrue("the sweep ran on a network that was never confirmed", sweep!!.refused)
        assertEquals("NETWORK_NEEDS_CONFIRMATION", sweep.refusalCode)
    }

    private companion object {
        const val TAG = "TolbaSweep"
    }
}
