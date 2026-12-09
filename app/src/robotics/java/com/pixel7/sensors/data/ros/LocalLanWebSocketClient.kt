package com.pixel7.sensors.data.ros

import com.pixel7.sensors.domain.ros.LanAddressPolicy
import com.pixel7.sensors.domain.ros.LanValidationResult
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class LanPolicyViolationException(message: String) : IOException(message)

/**
 * Minimal, zero-dependency RFC 6455 WebSocket client restricted strictly to local LAN &
 * USB-loopback endpoints via [LanAddressPolicy].
 *
 * Security invariants:
 *  - Validates both raw host string AND every DNS-resolved IP byte array BEFORE socket.connect().
 *  - Hard-blocks all public internet IPs and external domains (defeats DNS rebinding).
 *  - Supports ws:// (LAN / adb reverse) and wss:// (TLS via platform SSLSocketFactory).
 *  - Sets TCP_NODELAY = true for low-jitter 50-100 Hz IMU telemetry.
 */
class LocalLanWebSocketClient {

    private val writeLock = Any()
    private val rng = SecureRandom()

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var input: BufferedInputStream? = null

    @Volatile
    private var output: BufferedOutputStream? = null

    @Volatile
    var isConnected: Boolean = false
        private set

    @Throws(IOException::class)
    fun connect(
        rawHost: String,
        port: Int,
        useTls: Boolean,
        allowCgnatVpn: Boolean,
    ) {
        val portCheck = LanAddressPolicy.validatePort(port)
        if (portCheck is LanValidationResult.Rejected) {
            throw LanPolicyViolationException(portCheck.reason)
        }
        val hostCheck = LanAddressPolicy.validateHostString(rawHost, allowCgnatVpn)
        if (hostCheck is LanValidationResult.Rejected) {
            throw LanPolicyViolationException(hostCheck.reason)
        }

        val cleanHost = rawHost.trim().removeSurrounding("[", "]")
        val resolvedAddresses = InetAddress.getAllByName(cleanHost)
        if (resolvedAddresses.isEmpty()) {
            throw IOException("Unable to resolve local host '$cleanHost'.")
        }

        // Post-resolution LAN validation prevents DNS/mDNS rebinding to public internet IPs.
        for (addr in resolvedAddresses) {
            val ipCheck = LanAddressPolicy.isAllowedIpBytes(addr.address, allowCgnatVpn)
            if (ipCheck is LanValidationResult.Rejected) {
                throw LanPolicyViolationException("Resolved address rejected: ${ipCheck.reason}")
            }
        }

        val targetAddr = resolvedAddresses.first()
        val rawSocket = Socket()
        rawSocket.tcpNoDelay = true
        rawSocket.connect(InetSocketAddress(targetAddr, port), CONNECT_TIMEOUT_MS)
        rawSocket.soTimeout = READ_TIMEOUT_MS

        val activeSocket: Socket = if (useTls) {
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(rawSocket, cleanHost, port, true) as SSLSocket
            ssl.tcpNoDelay = true
            ssl.soTimeout = READ_TIMEOUT_MS
            ssl.startHandshake()
            ssl
        } else {
            rawSocket
        }

        val inStream = BufferedInputStream(activeSocket.getInputStream(), 8192)
        val outStream = BufferedOutputStream(activeSocket.getOutputStream(), 16384)

        try {
            performHandshake(cleanHost, port, inStream, outStream)
        } catch (e: IOException) {
            runCatching { activeSocket.close() }
            throw e
        }

        socket = activeSocket
        input = inStream
        output = outStream
        isConnected = true
    }

    @Throws(IOException::class)
    fun sendText(payload: String): Int {
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        return sendFrame(OPCODE_TEXT, bytes)
    }

    @Throws(IOException::class)
    fun sendPing() {
        sendFrame(OPCODE_PING, ByteArray(0))
    }

    /**
     * Reads incoming WebSocket control/data frames until EOF, Close frame, or fatal error.
     * On read timeout (normal for publish-only streams), sends an RFC 6455 Ping to detect dead links.
     */
    fun runReaderLoop() {
        val stream = input ?: return
        while (isConnected) {
            try {
                val b0 = stream.read()
                if (b0 == -1) {
                    isConnected = false
                    return
                }
                val b1 = readByteOrEof(stream)
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var payloadLen = (b1 and 0x7F).toLong()

                if (payloadLen == 126L) {
                    val hi = readByteOrEof(stream)
                    val lo = readByteOrEof(stream)
                    payloadLen = ((hi shl 8) or lo).toLong()
                } else if (payloadLen == 127L) {
                    var len = 0L
                    for (i in 0 until 8) {
                        len = (len shl 8) or readByteOrEof(stream).toLong()
                    }
                    payloadLen = len
                }

                if (payloadLen < 0L || payloadLen > MAX_INCOMING_FRAME_BYTES) {
                    throw IOException("Server sent oversized WebSocket frame ($payloadLen bytes).")
                }

                val maskKey = if (masked) ByteArray(4).also { readFully(stream, it) } else null
                val payload = ByteArray(payloadLen.toInt())
                if (payload.isNotEmpty()) {
                    readFully(stream, payload)
                    if (maskKey != null) {
                        for (i in payload.indices) {
                            payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                        }
                    }
                }

                when (opcode) {
                    OPCODE_CLOSE -> {
                        runCatching { sendCloseFrame() }
                        isConnected = false
                        return
                    }

                    OPCODE_PING -> {
                        runCatching { sendFrame(OPCODE_PONG, payload) }
                    }

                    OPCODE_PONG, OPCODE_TEXT, OPCODE_BINARY, OPCODE_CONTINUATION -> {
                        // Server ack/status frames ignored; keepalive verified.
                    }
                }
            } catch (_: SocketTimeoutException) {
                // Publish-only sessions rarely receive server text frames; verify liveness via Ping.
                try {
                    sendPing()
                } catch (_: IOException) {
                    isConnected = false
                    return
                }
            } catch (_: IOException) {
                isConnected = false
                return
            }
        }
    }

    fun closeGracefully() {
        val wasConnected = isConnected
        isConnected = false
        if (wasConnected) {
            runCatching { sendCloseFrame() }
        }
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    private fun performHandshake(
        host: String,
        port: Int,
        inStream: BufferedInputStream,
        outStream: BufferedOutputStream,
    ) {
        val nonce = ByteArray(16).also { rng.nextBytes(it) }
        val wsKey = Base64.getEncoder().encodeToString(nonce)
        val expectedAccept = computeAcceptKey(wsKey)

        val hostHeader = if (host.contains(':')) "[$host]:$port" else "$host:$port"
        val request = buildString {
            append("GET / HTTP/1.1\r\n")
            append("Host: ").append(hostHeader).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("\r\n")
        }
        outStream.write(request.toByteArray(StandardCharsets.US_ASCII))
        outStream.flush()

        val statusLine = readHttpLine(inStream)
            ?: throw IOException("WebSocket handshake failed: empty HTTP response.")
        if (!statusLine.startsWith("HTTP/1.1 101") && !statusLine.startsWith("HTTP/1.0 101")) {
            throw IOException("WebSocket upgrade rejected by server: $statusLine")
        }

        var acceptHeader: String? = null
        var headerCount = 0
        while (headerCount < 64) {
            val line = readHttpLine(inStream) ?: throw EOFException("Truncated HTTP handshake headers.")
            if (line.isEmpty()) break
            headerCount++
            val sep = line.indexOf(':')
            if (sep > 0) {
                val name = line.substring(0, sep).trim()
                if (name.equals("Sec-WebSocket-Accept", ignoreCase = true)) {
                    acceptHeader = line.substring(sep + 1).trim()
                }
            }
        }
        if (acceptHeader != expectedAccept) {
            throw IOException("Invalid Sec-WebSocket-Accept from rosbridge server.")
        }
    }

    private fun sendCloseFrame() {
        val closeCode = byteArrayOf(0x03, 0xE8.toByte()) // 1000 Normal Closure
        sendFrame(OPCODE_CLOSE, closeCode)
    }

    @Throws(IOException::class)
    private fun sendFrame(opcode: Int, payload: ByteArray): Int {
        val len = payload.size
        val headerSize = when {
            len < 126 -> 2
            len <= 65535 -> 4
            else -> 10
        }
        val frame = ByteArray(headerSize + 4 + len)
        frame[0] = (0x80 or (opcode and 0x0F)).toByte() // FIN = 1

        var offset = 1
        when {
            len < 126 -> {
                frame[offset++] = (0x80 or len).toByte()
            }

            len <= 65535 -> {
                frame[offset++] = (0x80 or 126).toByte()
                frame[offset++] = ((len ushr 8) and 0xFF).toByte()
                frame[offset++] = (len and 0xFF).toByte()
            }

            else -> {
                frame[offset++] = (0x80 or 127).toByte()
                val longLen = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    frame[offset++] = ((longLen ushr shift) and 0xFFL).toByte()
                }
            }
        }

        val mask = ByteArray(4).also { rng.nextBytes(it) }
        frame[offset++] = mask[0]
        frame[offset++] = mask[1]
        frame[offset++] = mask[2]
        frame[offset++] = mask[3]

        for (i in 0 until len) {
            frame[offset + i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        }

        synchronized(writeLock) {
            val out = output ?: throw IOException("WebSocket is not connected.")
            out.write(frame)
            out.flush()
        }
        return frame.size
    }

    private fun readHttpLine(stream: BufferedInputStream): String? {
        val sb = StringBuilder(128)
        while (sb.length < 4096) {
            val ch = stream.read()
            if (ch == -1) return if (sb.isEmpty()) null else sb.toString()
            if (ch == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') {
                    sb.setLength(sb.length - 1)
                }
                return sb.toString()
            }
            sb.append(ch.toChar())
        }
        throw IOException("HTTP response header line exceeded maximum length.")
    }

    private fun readByteOrEof(stream: BufferedInputStream): Int {
        val v = stream.read()
        if (v == -1) throw EOFException("Unexpected EOF reading WebSocket frame.")
        return v
    }

    private fun readFully(stream: BufferedInputStream, dest: ByteArray) {
        var read = 0
        while (read < dest.size) {
            val n = stream.read(dest, read, dest.size - read)
            if (n == -1) throw EOFException("Unexpected EOF inside WebSocket payload.")
            read += n
        }
    }

    private fun computeAcceptKey(wsKey: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val digest = sha1.digest((wsKey + WS_GUID).toByteArray(StandardCharsets.US_ASCII))
        return Base64.getEncoder().encodeToString(digest)
    }

    companion object {
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val CONNECT_TIMEOUT_MS = 4_000
        private const val READ_TIMEOUT_MS = 12_000
        private const val MAX_INCOMING_FRAME_BYTES = 65_536L

        private const val OPCODE_CONTINUATION = 0x0
        private const val OPCODE_TEXT = 0x1
        private const val OPCODE_BINARY = 0x2
        private const val OPCODE_CLOSE = 0x8
        private const val OPCODE_PING = 0x9
        private const val OPCODE_PONG = 0xA
    }
}
