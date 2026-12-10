package com.mtolba.printerhubpro.repo

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 5.1: the bare favicon guess is built from the address the device answered on, never from the name
 * it calls itself.
 *
 * The emulator run (androidtest 15) reported "PICTURE candidates=2:
 * http://TolbaPrint Lab LP-100/favicon.ico http://TolbaPrint Lab LP-100:631/favicon.ico". The model
 * name had been substituted into the host position: two candidates, and no HTTP client can fetch
 * either. Written against the real signatures; compiled and run by CI, not by the author.
 */
class DeviceIconSourcesFaviconTest {

    @Test
    fun `the candidate host is the address the device answered on`() {
        val urls = DeviceIconSources.faviconCandidates("10.0.2.2", 631)
        assertEquals(
            listOf("http://10.0.2.2/favicon.ico", "http://10.0.2.2:631/favicon.ico"),
            urls
        )
        urls.forEach { assertEquals("10.0.2.2", URI(it).host) }
    }

    @Test
    fun `a model name in the host position produces no candidate at all`() {
        assertTrue(DeviceIconSources.faviconCandidates("TolbaPrint Lab LP-100", 631).isEmpty())
        assertTrue(DeviceIconSources.faviconCandidates("TolbaPrint Lab LP-100:631", 631).isEmpty())
    }

    @Test
    fun `no candidate can contain a space`() {
        val model = "TolbaPrint Lab LP-100"
        listOf(model, " $model", "$model ", "10.0.2.2 $model").forEach { bad ->
            assertTrue(
                "a URL was built from '$bad'",
                DeviceIconSources.faviconCandidates(bad, 631).isEmpty()
            )
        }
        assertFalse(DeviceIconSources.faviconCandidates("10.0.2.2", 631).any { it.contains(' ') })
    }

    @Test
    fun `the default port is not repeated and a secure scheme uses its own`() {
        assertEquals(
            listOf("http://10.0.2.2/favicon.ico"),
            DeviceIconSources.faviconCandidates("10.0.2.2", 80)
        )
        assertEquals(
            listOf("https://10.0.2.2/favicon.ico"),
            DeviceIconSources.faviconCandidates("10.0.2.2", 443, "https")
        )
        assertEquals(
            listOf("https://10.0.2.2/favicon.ico"),
            DeviceIconSources.faviconCandidates("10.0.2.2", 0, "IPPS")
        )
    }

    @Test
    fun `no address means no candidate`() {
        assertTrue(DeviceIconSources.faviconCandidates("", 631).isEmpty())
        assertTrue(DeviceIconSources.faviconCandidates("   ", 631).isEmpty())
    }

    @Test
    fun `a hostname the device answered on is still a host`() {
        assertEquals(
            listOf("http://lp100.local/favicon.ico", "http://lp100.local:631/favicon.ico"),
            DeviceIconSources.faviconCandidates("lp100.local", 631)
        )
    }

    @Test
    fun `an ipv6 literal goes in brackets`() {
        assertEquals(
            listOf("http://[fe80::1]/favicon.ico"),
            DeviceIconSources.faviconCandidates("fe80::1", 80)
        )
    }

    @Test
    fun `the ssdp search is not sent at a name either`() {
        assertTrue(DeviceIconSources.ssdpUnicastLocations("TolbaPrint Lab LP-100", 400, "").isEmpty())
    }
}
