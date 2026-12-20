package com.ririv.infinity.termux

import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.SecureRandom

/** Owns the common authenticated loopback endpoint used by Termux bridges. */
internal object TermuxAuthenticatedLoopback {
    fun listen(): Listener {
        val tokenBytes = ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes)
        val token = tokenBytes.joinToString(separator = "") { byte -> "%02x".format(byte) }
        val serverSocket = ServerSocket().apply {
            reuseAddress = false
            bind(InetSocketAddress(IPV4_LOOPBACK, 0), 1)
        }
        return Listener(serverSocket = serverSocket, token = token)
    }

    fun readAuthenticationLine(input: InputStream): String {
        val bytes = ArrayList<Byte>()
        while (bytes.size <= MAX_AUTHENTICATION_LINE_BYTES) {
            val value = input.read()
            check(value >= 0) { "Termux 回环通道认证数据提前结束" }
            if (value == '\n'.code) {
                return bytes.toByteArray().toString(Charsets.US_ASCII)
            }
            bytes += value.toByte()
        }
        error("Termux 回环通道认证数据过长")
    }

    data class Listener(
        val serverSocket: ServerSocket,
        val token: String,
    ) {
        val port: Int = serverSocket.localPort
    }

    private const val TOKEN_BYTES = 32
    private const val MAX_AUTHENTICATION_LINE_BYTES = TOKEN_BYTES * 2
    private val IPV4_LOOPBACK = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
}
