package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.network.PrivateLanHostCorpus
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.65: the private-range rule has one owner, and the app's door answers with it.
 *
 * The rule was written three times: PrinterWebInterface.isPrivate, PrinterRepository.isPrivateNetworkLiteral and the
 * engine's is_private_lan_host. The two app copies already disagreed - loopback was private to the repository and not
 * to the web interface, IPv6 was private to the repository and not to the web interface, and a .local name was
 * private to the web interface and not to the repository - and nothing failed when they did.
 *
 * This witnesses the web-interface half after it was pointed at the engine: for every host the engine has an opinion
 * about, the door gives the engine's answer, including the two cases the deleted copy got wrong (loopback refused,
 * a single-label name accepted). The engine's answers come from PrivateLanHostCorpus, the same fixture the engine's
 * own Rust test is held to, because a JVM cannot load the native library.
 *
 * What this does NOT prove: that PrinterRepository's copy is gone. It is still there, in a file this lane does not
 * edit, and until it goes the rule still has two owners. The scan that fails while any Kotlin file carries the range
 * arithmetic belongs with that half, not with this one.
 *
 * Mutation: put the deleted copy back (10/8, 192.168/16, 172.16-31, 169.254/16, .local) and the loopback and
 * single-label assertions red; route the door at anything other than the engine and the ULA assertion reds too.
 */
class Row51_65PrivateRangeHasOneOwnerTest {

    @After
    fun dropTheOverride() {
        RustNetBridge.privateLanHostOverrideForTest = null
    }

    private fun doorAnsweringTheEngine() {
        RustNetBridge.privateLanHostOverrideForTest = PrivateLanHostCorpus::answer
    }

    @Test
    fun `the web interface gives the engine's answer for the hosts the engine has an opinion about`() {
        doorAnsweringTheEngine()

        // Every host here has a row in tools/fixtures/private_lan_hosts.json, which is the corpus the engine's own
        // test is held to. The corpus refuses an unknown host rather than guessing, so a new case means a new row.
        // The corpus keys are its own: a link-local literal is listed there in brackets, the way a URI carries it, and
        // the engine strips them. Asking for a key the corpus does not hold throws by design, which is what this test
        // did the first time - so every host is checked against the corpus before it is asked about.
        val private = listOf("10.0.0.1", "172.16.0.1", "192.168.1.42", "169.254.10.20",
            "[fe80::1]", "fd00::1", "printer.local", "printer.lan", "hp-printer")
        private.forEach { host ->
            assertTrue("the corpus has no row for $host, so this assertion would prove nothing", PrivateLanHostCorpus.knows(host))
            assertTrue("the engine calls $host private and the web interface must too", PrinterWebInterface.isPrivate(host))
        }

        val notPrivate = listOf("8.8.8.8", "172.32.0.1", "172.15.0.1", "127.0.0.1", "::1", "localhost", "example.com")
        notPrivate.forEach { host ->
            assertTrue("the corpus has no row for $host, so this assertion would prove nothing", PrivateLanHostCorpus.knows(host))
            assertFalse(
                "the engine refuses $host on purpose and the web interface must not call it private",
                PrinterWebInterface.isPrivate(host)
            )
        }
    }
}
