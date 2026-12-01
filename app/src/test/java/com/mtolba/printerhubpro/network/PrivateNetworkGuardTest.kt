package com.mtolba.printerhubpro.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plain-HTTP printing and scanning may only reach a private LAN address, and loopback is not one of them:
 * 16a14 refuses 127/8, ::1 and "localhost", because the device itself is never a printer. Link-local stays
 * accepted on purpose: a printer on a USB-C Ethernet adapter really does get 169.254.x.x.
 */
class PrivateNetworkGuardTest {

    @Test
    fun loopbackIsNotAPrinter() {
        listOf("127.0.0.1", "127.5.5.5", "127.255.255.254", "::1", "[::1]", "localhost", "  LocalHost  ")
            .forEach { assertFalse(it, PrivateNetworkGuard.isPrivateLanHost(it)) }
    }

    @Test
    fun linkLocalStaysAcceptedBecauseAUsbPrinterGetsOne() {
        listOf("169.254.10.20", "169.254.0.1", "fe80::1").forEach {
            assertTrue(it, PrivateNetworkGuard.isPrivateLanHost(it))
        }
    }
    @Test
    fun privateIpv4RangesAreAllowed() {
        listOf("10.0.0.5", "172.16.0.1", "172.31.255.254", "192.168.1.20", "169.254.10.10")
            .forEach { assertTrue(it, PrivateNetworkGuard.isPrivateLanHost(it)) }
    }

    @Test
    fun publicIpv4IsRejected() {
        listOf("8.8.8.8", "172.15.0.1", "172.32.0.1", "192.169.1.1", "11.0.0.1", "1.2.3")
            .forEach { assertFalse(it, PrivateNetworkGuard.isPrivateLanHost(it)) }
    }

    @Test
    fun localNamesAreAllowedAndInternetNamesRejected() {
        assertTrue(PrivateNetworkGuard.isPrivateLanHost("hp-printer.local"))
        assertTrue(PrivateNetworkGuard.isPrivateLanHost("hp-printer"))
        assertTrue(PrivateNetworkGuard.isPrivateLanHost("printer.lan"))
        assertFalse(PrivateNetworkGuard.isPrivateLanHost("example.com"))
        assertFalse(PrivateNetworkGuard.isPrivateLanHost(""))
    }

    @Test
    fun ipv6UniqueLocalAndLinkLocalAreAllowed() {
        assertTrue(PrivateNetworkGuard.isPrivateLanHost("fe80::1%wlan0"))
        assertTrue(PrivateNetworkGuard.isPrivateLanHost("fd12:3456::1"))
        assertFalse(PrivateNetworkGuard.isPrivateLanHost("2001:4860:4860::8888"))
    }
}
