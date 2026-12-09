package com.pixel7.sensors.domain.ros

/**
 * Pure-Kotlin LAN-only / USB-loopback security policy for the robotics flavor.
 *
 * Prevents outbound connections to public internet IP addresses or public hostnames.
 * Enforced BOTH on raw user-entered host strings AND post-DNS-resolution IP byte arrays
 * to eliminate DNS rebinding and accidental cloud exfiltration.
 */
sealed interface LanValidationResult {
    data object Allowed : LanValidationResult
    data class Rejected(val reason: String) : LanValidationResult
}

object LanAddressPolicy {

    private val MDNS_LABEL_REGEX = Regex("^[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$")

    fun validatePort(port: Int): LanValidationResult =
        if (port in 1..65535) {
            LanValidationResult.Allowed
        } else {
            LanValidationResult.Rejected("Port must be between 1 and 65535 (got $port).")
        }

    /**
     * Validates a user-entered host string (IPv4 literal, IPv6 literal, 'localhost', or '*.local' mDNS).
     * Rejects all public IPs and non-.local domains immediately.
     */
    fun validateHostString(
        rawHost: String,
        allowCgnatVpn: Boolean = false,
    ): LanValidationResult {
        val trimmed = rawHost.trim().removeSurrounding("[", "]")
        if (trimmed.isEmpty()) {
            return LanValidationResult.Rejected("Host address cannot be empty.")
        }
        if (trimmed.any { it.isWhitespace() || it == '/' || it == '@' || it == '?' || it == '#' }) {
            return LanValidationResult.Rejected("Host must be a bare IP or .local hostname without scheme/path.")
        }

        if (trimmed.equals("localhost", ignoreCase = true)) {
            return LanValidationResult.Allowed
        }

        // Check IPv4 literal
        parseIpv4Bytes(trimmed)?.let { ipv4 ->
            return isAllowedIpBytes(ipv4, allowCgnatVpn)
        }

        // Check IPv6 literal (strip optional %zone interface suffix)
        val withoutZone = trimmed.substringBefore('%')
        if (withoutZone.contains(':')) {
            val ipv6 = parseIpv6Bytes(withoutZone)
                ?: return LanValidationResult.Rejected("Invalid IPv6 address literal: '$trimmed'.")
            return isAllowedIpBytes(ipv6, allowCgnatVpn)
        }

        // Only allow RFC 6762 mDNS hostnames (*.local)
        val lower = trimmed.lowercase().trimEnd('.')
        if (lower.endsWith(".local")) {
            val labels = lower.split('.')
            if (labels.size >= 2 && labels.all { MDNS_LABEL_REGEX.matches(it) }) {
                return LanValidationResult.Allowed
            }
            return LanValidationResult.Rejected("Invalid mDNS hostname: '$trimmed'.")
        }

        return LanValidationResult.Rejected(
            "Blocked by LAN-only policy: '$trimmed' is not a private LAN IP, loopback, or .local host.",
        )
    }

    /**
     * Validates raw resolved IPv4 (4 bytes) or IPv6 (16 bytes) address bytes.
     * MUST be called again after DNS/mDNS resolution before socket.connect().
     */
    fun isAllowedIpBytes(
        addressBytes: ByteArray,
        allowCgnatVpn: Boolean = false,
    ): LanValidationResult = when (addressBytes.size) {
        4 -> validateIpv4Bytes(addressBytes, allowCgnatVpn)
        16 -> validateIpv6Bytes(addressBytes, allowCgnatVpn)
        else -> LanValidationResult.Rejected("Unsupported IP byte length: ${addressBytes.size}.")
    }

    private fun validateIpv4Bytes(b: ByteArray, allowCgnatVpn: Boolean): LanValidationResult {
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        val allowed = when {
            b0 == 127 -> true // 127.0.0.0/8 Loopback (USB adb reverse)
            b0 == 10 -> true // 10.0.0.0/8 RFC 1918
            b0 == 172 && b1 in 16..31 -> true // 172.16.0.0/12 RFC 1918
            b0 == 192 && b1 == 168 -> true // 192.168.0.0/16 RFC 1918
            b0 == 169 && b1 == 254 -> true // 169.254.0.0/16 Link-local
            allowCgnatVpn && b0 == 100 && b1 in 64..127 -> true // 100.64.0.0/10 Tailscale/VPN opt-in
            else -> false
        }
        return if (allowed) {
            LanValidationResult.Allowed
        } else {
            val ip = "${b0}.${b1}.${b[2].toInt() and 0xFF}.${b[3].toInt() and 0xFF}"
            val hint = if (b0 == 100 && b1 in 64..127) " Enable CGNAT/VPN toggle for 100.64.0.0/10." else ""
            LanValidationResult.Rejected("Blocked public/non-LAN IPv4 address: $ip.$hint")
        }
    }

    private fun validateIpv6Bytes(b: ByteArray, allowCgnatVpn: Boolean): LanValidationResult {
        // Guard against IPv4-mapped IPv6 bypass (::ffff:a.b.c.d)
        var isV4Mapped = true
        for (i in 0..9) {
            if (b[i].toInt() != 0) {
                isV4Mapped = false
                break
            }
        }
        if (isV4Mapped && (b[10].toInt() and 0xFF) == 0xFF && (b[11].toInt() and 0xFF) == 0xFF) {
            return validateIpv4Bytes(b.copyOfRange(12, 16), allowCgnatVpn)
        }

        // Loopback ::1
        val isLoopback = (0..14).all { b[it].toInt() == 0 } && (b[15].toInt() and 0xFF) == 1
        if (isLoopback) return LanValidationResult.Allowed

        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        // Link-local fe80::/10
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return LanValidationResult.Allowed
        // Unique Local Address (ULA) fc00::/7
        if ((b0 and 0xFE) == 0xFC) return LanValidationResult.Allowed

        return LanValidationResult.Rejected("Blocked non-local IPv6 address (only ::1, fe80::/10, fc00::/7 allowed).")
    }

    internal fun parseIpv4Bytes(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0..3) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return null
            if (part.length > 1 && part[0] == '0') return null
            val num = part.toIntOrNull() ?: return null
            if (num !in 0..255) return null
            out[i] = num.toByte()
        }
        return out
    }

    internal fun parseIpv6Bytes(host: String): ByteArray? {
        if (host.isEmpty()) return null
        val doubleColonIdx = host.indexOf("::")
        if (doubleColonIdx != -1 && host.indexOf("::", doubleColonIdx + 2) != -1) {
            return null // Multiple '::' compressions invalid
        }

        val leftGroups = if (doubleColonIdx == -1) {
            host.split(':')
        } else {
            val left = host.substring(0, doubleColonIdx)
            if (left.isEmpty()) emptyList() else left.split(':')
        }

        val rightGroups = if (doubleColonIdx == -1) {
            emptyList()
        } else {
            val right = host.substring(doubleColonIdx + 2)
            if (right.isEmpty()) emptyList() else right.split(':')
        }

        // Handle trailing IPv4 embedded suffix (e.g. ::ffff:192.168.1.5)
        var embeddedV4: ByteArray? = null
        val normalizedRight = rightGroups.toMutableList()
        val normalizedLeft = leftGroups.toMutableList()
        if (normalizedRight.isNotEmpty() && normalizedRight.last().contains('.')) {
            embeddedV4 = parseIpv4Bytes(normalizedRight.removeAt(normalizedRight.lastIndex)) ?: return null
        } else if (doubleColonIdx == -1 && normalizedLeft.isNotEmpty() && normalizedLeft.last().contains('.')) {
            embeddedV4 = parseIpv4Bytes(normalizedLeft.removeAt(normalizedLeft.lastIndex)) ?: return null
        }

        val v4GroupCount = if (embeddedV4 != null) 2 else 0
        val totalExplicit = normalizedLeft.size + normalizedRight.size + v4GroupCount
        val zeroFill = if (doubleColonIdx == -1) {
            if (totalExplicit != 8) return null
            0
        } else {
            if (totalExplicit >= 8) return null
            8 - totalExplicit
        }

        val out = ByteArray(16)
        var byteCursor = 0

        fun writeHexGroup(group: String): Boolean {
            if (group.isEmpty() || group.length > 4) return false
            val v = group.toIntOrNull(16) ?: return false
            out[byteCursor++] = ((v ushr 8) and 0xFF).toByte()
            out[byteCursor++] = (v and 0xFF).toByte()
            return true
        }

        for (g in normalizedLeft) if (!writeHexGroup(g)) return null
        byteCursor += zeroFill * 2
        for (g in normalizedRight) if (!writeHexGroup(g)) return null
        if (embeddedV4 != null) {
            for (b in embeddedV4) out[byteCursor++] = b
        }
        return if (byteCursor == 16) out else null
    }
}
