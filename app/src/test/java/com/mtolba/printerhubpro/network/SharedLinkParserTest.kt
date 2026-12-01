package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedLinkParserTest {
    @Test fun `extracts the first valid link and trims punctuation`() {
        assertEquals("https://x.com/a.pdf", SharedLinkParser.firstLink("Please print https://x.com/a.pdf."))
        assertEquals("http://10.0.0.2/f.pdf", SharedLinkParser.firstLink("see (http://10.0.0.2/f.pdf), thanks"))
    }

    @Test fun `skips rejected links and plain text`() {
        assertEquals("https://ok.com/z.png", SharedLinkParser.firstLink("http://localhost/a https://ok.com/z.png"))
        assertNull(SharedLinkParser.firstLink("no link here"))
        assertNull(SharedLinkParser.firstLink(""))
        assertNull(SharedLinkParser.firstLink(null))
        assertNull(SharedLinkParser.firstLink("https://user:pw@host.com/a.pdf"))
    }
}
