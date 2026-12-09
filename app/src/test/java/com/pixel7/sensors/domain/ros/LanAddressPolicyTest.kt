package com.pixel7.sensors.domain.ros

import org.junit.Assert.assertTrue
import org.junit.Test

class LanAddressPolicyTest {

    @Test
    fun `allows loopback RFC1918 link-local ULA and mDNS local hosts`() {
        val allowedHosts = listOf(
            "127.0.0.1",
            "127.0.1.1",
            "localhost",
            "10.0.0.1",
            "10.255.255.254",
            "172.16.0.1",
            "172.31.255.254",
            "192.168.0.1",
            "192.168.1.42",
            "169.254.10.20",
            "::1",
            "[::1]",
            "fe80::1",
            "fe80::1%wlan0",
            "fd00::1234",
            "fc00::abcd",
            "turtlebot.local",
            "pixel-ros.local",
        )
        for (host in allowedHosts) {
            val result = LanAddressPolicy.validateHostString(host)
            assertTrue("Expected ALLOW for '$host' but got $result", result is LanValidationResult.Allowed)
        }
    }

    @Test
    fun `hard-blocks public IPv4 public IPv6 IPv4-mapped bypass and public domains`() {
        val blockedHosts = listOf(
            "",
            "   ",
            "8.8.8.8",
            "1.1.1.1",
            "172.15.255.255",
            "172.32.0.1",
            "192.167.1.1",
            "192.169.1.1",
            "2001:4860:4860::8888",
            "::ffff:8.8.8.8",
            "google.com",
            "robot.example.com",
            "evil.local.attacker.com",
            "http://192.168.1.5",
            "192.168.1.5/ws",
            "100.64.0.1", // Blocked unless CGNAT VPN opt-in is enabled
        )
        for (host in blockedHosts) {
            val result = LanAddressPolicy.validateHostString(host, allowCgnatVpn = false)
            assertTrue("Expected REJECT for '$host' but got $result", result is LanValidationResult.Rejected)
        }
    }

    @Test
    fun `allows RFC6598 CGNAT range only when allowCgnatVpn toggle is enabled`() {
        assertTrue(LanAddressPolicy.validateHostString("100.64.0.1", allowCgnatVpn = false) is LanValidationResult.Rejected)
        assertTrue(LanAddressPolicy.validateHostString("100.100.50.12", allowCgnatVpn = true) is LanValidationResult.Allowed)
        assertTrue(LanAddressPolicy.validateHostString("100.128.0.1", allowCgnatVpn = true) is LanValidationResult.Rejected)
    }

    @Test
    fun `validates port range strictly`() {
        assertTrue(LanAddressPolicy.validatePort(9090) is LanValidationResult.Allowed)
        assertTrue(LanAddressPolicy.validatePort(1) is LanValidationResult.Allowed)
        assertTrue(LanAddressPolicy.validatePort(65535) is LanValidationResult.Allowed)
        assertTrue(LanAddressPolicy.validatePort(0) is LanValidationResult.Rejected)
        assertTrue(LanAddressPolicy.validatePort(-1) is LanValidationResult.Rejected)
        assertTrue(LanAddressPolicy.validatePort(65536) is LanValidationResult.Rejected)
    }

    @Test
    fun `post-DNS IPv4-mapped IPv6 byte validation rejects public targets`() {
        val publicMapped = byteArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0xFF.toByte(), 0xFF.toByte(),
            8, 8, 8, 8,
        )
        assertTrue(LanAddressPolicy.isAllowedIpBytes(publicMapped) is LanValidationResult.Rejected)

        val lanMapped = byteArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0xFF.toByte(), 0xFF.toByte(),
            192.toByte(), 168.toByte(), 1, 50,
        )
        assertTrue(LanAddressPolicy.isAllowedIpBytes(lanMapped) is LanValidationResult.Allowed)
    }
}
