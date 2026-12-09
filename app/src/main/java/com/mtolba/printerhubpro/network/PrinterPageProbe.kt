package com.mtolba.printerhubpro.network

import java.util.Locale

/**
 * Asks a printer's own web page whether a printer is answering there.
 *
 * This is the step between "there is an address to try" and "a printer answered": a Wi-Fi Direct peer, or a
 * discovered host, gives an address, and nothing else. The page is the only thing that can turn that address
 * into a printer, and the page is also where a router's login screen lives - which is why the rules here are
 * conservative and why "we could not tell" is a verdict rather than a pass.
 *
 * The transport is injected, and the only transport main has is
 * [PrinterNetworkTools.pageProbeTransport], which sends the GET through the same read-only page request the
 * discovery scan sends: through DiscoveryProbeGuard, the probe budget and CleartextPolicy, recorded. There is
 * no second socket in this file, so no probe site can appear here for the row-51.18 scan to miss.
 */
fun interface PageTransport {
    /** GET [url]. Returns the status and body, or a failure reason - never invents a body. */
    fun get(url: String, timeoutMs: Int): PageAnswer
}

/** What came back, or why nothing did. [failure] non-null means the request itself did not complete. */
data class PageAnswer(val status: Int?, val body: String?, val failure: String?)

sealed class PageVerdict {
    /** A printer answered. [evidence] is the word on the page that decided it, never a guess. */
    data class Printer(val evidence: String) : PageVerdict()
    /** Something answered and it is not a printer - someone else's login screen, a web server's index. */
    data class NotAPrinter(val reason: String) : PageVerdict()
    /** Something answered with nothing usable in it. */
    object Nothing : PageVerdict()
    /** Nothing answered: refused, timed out, or the request never completed. */
    data class NoAnswer(val reason: String) : PageVerdict()
}

class PrinterPageProbe(private val transport: PageTransport) {

    fun probe(url: String, timeoutMs: Int = 4000): PageVerdict = judge(transport.get(url, timeoutMs))

    companion object {
        /**
         * Words that only a printer's own page carries. Deliberately narrow: "print" alone appears on a
         * hundred pages that are not printers, so it is not here, and "supplies" is, because a printer's
         * page lists them and a router's does not.
         */
        private val PRINTER_WORDS = listOf(
            "toner", "cartridge", "printhead", "fuser", "drum unit", "ink level", "supplies status",
            "laserjet", "officejet", "deskjet", "page count", "printer status", "mfp"
        )

        /** Words that say "somebody else's box", used only when nothing printer-specific is on the page. */
        private val OTHER_WORDS = listOf(
            "router", "firmware", "broadband", "dsl", "gateway", "access point", "sign in", "log in",
            "login", "username", "password"
        )

        /** The decision, pure, so the same function serves the app and the test. */
        fun judge(answer: PageAnswer): PageVerdict {
            if (answer.failure != null) return PageVerdict.NoAnswer(answer.failure)
            val status = answer.status ?: return PageVerdict.NoAnswer("no status")
            if (status == 401 || status == 403) return PageVerdict.NotAPrinter("HTTP $status: it wants credentials")
            if (status !in 200..299) return PageVerdict.NoAnswer("HTTP $status")
            val text = (answer.body ?: "").lowercase(Locale.ROOT)
            if (text.isBlank()) return PageVerdict.Nothing
            val printer = PRINTER_WORDS.firstOrNull { text.contains(it) }
            if (printer != null) return PageVerdict.Printer(printer)
            val other = OTHER_WORDS.firstOrNull { text.contains(it) }
            if (other != null) return PageVerdict.NotAPrinter("a page that mentions \"$other\" and nothing about printing")
            return PageVerdict.Nothing
        }
    }
}

/**
 * The page verdict for a claimed peer, or null when the peer gave nothing to ask. Null is not a verdict and
 * does not become one: a peer with no address has not been asked, and its row says so.
 */
fun probeClaim(claim: WifiDirectPeerIdentity.Claim?, probe: PrinterPageProbe): PageVerdict? =
    claim?.let { probe.probe(it.webAddress) }
