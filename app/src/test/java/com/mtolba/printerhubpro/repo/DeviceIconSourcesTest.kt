package com.mtolba.printerhubpro.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceIconSourcesTest {

    @Test
    fun `txt parsing lowercases keys and extracts airprint representation and adminurl`() {
        val txt = DeviceIconSources.parseTxt("ADMINURL=http://10.0.0.5/;rp=ipp/print;representation=http://10.0.0.5/icon.png;ty=HP LaserJet")
        assertEquals("ipp/print", txt["rp"])
        val hints = DeviceIconSources.txtHints(txt)
        assertEquals(listOf("http://10.0.0.5/icon.png"), hints.imageUrls)
        assertEquals(listOf("http://10.0.0.5/"), hints.pageUrls)
        assertTrue(DeviceIconSources.parseTxt("").isEmpty())
    }

    @Test
    fun `html links are ordered touch icon then icon then og then logo`() {
        val html = """
            <html><head>
            <link rel="shortcut icon" href="/favicon.ico">
            <link rel='apple-touch-icon' href='/touch.png'>
            <meta property="og:image" content="/og.jpg">
            </head><body><img src="/img/company-logo.png" alt="x"><img src="/spacer.gif"></body></html>
        """
        assertEquals(
            listOf("/touch.png", "/favicon.ico", "/og.jpg", "/img/company-logo.png"),
            DeviceIconSources.htmlIconLinks(html)
        )
        assertTrue(DeviceIconSources.htmlIconLinks("").isEmpty())
    }

    @Test
    fun `upnp icons are sorted widest first`() {
        val xml = """
            <root><device><iconList>
              <icon><mimetype>image/png</mimetype><width>48</width><url>/i48.png</url></icon>
              <icon><width>120</width><url>/i120.png</url></icon>
            </iconList></device></root>
        """
        assertEquals(listOf("/i120.png", "/i48.png"), DeviceIconSources.upnpIconPaths(xml))
        assertTrue(DeviceIconSources.upnpIconPaths("<root/>").isEmpty())
    }

    @Test
    fun `url resolution against the description location`() {
        // The LOCATION header parse moved to the engine with the search that produces it
        // (`native/printer_core/tests/ssdp_wire.rs`, every_location_header_of_a_reply_is_
        // returned_in_order). What stays here is URL resolution against that location.
        assertEquals("http://10.0.0.5:5200/i.png", DeviceIconSources.resolve("http://10.0.0.5:5200/desc.xml", "/i.png"))
        assertEquals("http://10.0.0.5/a/b.png", DeviceIconSources.resolve("http://10.0.0.5/a/", "b.png"))
        assertNull(DeviceIconSources.resolve("http://10.0.0.5/", "data:image/png;base64,AAAA"))
        assertNull(DeviceIconSources.resolve("http://10.0.0.5/", ""))
    }
}
