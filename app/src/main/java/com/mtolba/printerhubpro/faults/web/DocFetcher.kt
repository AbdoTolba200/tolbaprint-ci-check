package com.mtolba.printerhubpro.faults.web

/**
 * Fetches a documentation page as HTML. Injected so the parsers and the matching can be tested against saved pages
 * without a network, and so the app keeps its own HTTP stack (the app already has no HTML or scraping dependency).
 */
interface DocFetcher {
    /** Returns the page body, or null when it could not be fetched. Never throws for a network failure. */
    suspend fun fetch(url: String): String?
}
