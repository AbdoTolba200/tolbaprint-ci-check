package com.mtolba.printerhubpro.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateNetworkGuardTest {
    @Test
    fun privateIpv4RangesAreAllowed() {
        listOf("10.0.0.5", "172.16.0.1", "172.31.255.254", "192.168.1.20", "169.254.10.10", "127.0.0.1")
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
        assertTrue(PrivateNetworkGuard.isPrivateLanHost("[::1]"))
        assertFalse(PrivateNetworkGuard.isPrivateLanHost("2001:4860:4860::8888"))
    }
}
