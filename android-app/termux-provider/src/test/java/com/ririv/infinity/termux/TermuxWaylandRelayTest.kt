package com.ririv.infinity.termux

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TermuxWaylandRelayTest {
    @Test
    fun readsAuthenticationTokenWithoutConsumingFollowingPayload() {
        val payload = ByteArrayInputStream("token\nwayland".toByteArray())

        assertEquals("token", TermuxAuthenticatedLoopback.readAuthenticationLine(payload))
        assertEquals('w'.code, payload.read())
    }

    @Test
    fun rejectsAuthenticationTokenWithoutTerminator() {
        val error = assertThrows(IllegalStateException::class.java) {
            TermuxAuthenticatedLoopback.readAuthenticationLine(
                ByteArrayInputStream("token".toByteArray()),
            )
        }

        assertEquals("Termux 回环通道认证数据提前结束", error.message)
    }

    @Test
    fun rejectsAuthenticationTokenLargerThanProtocolLimit() {
        val overlongToken = "a".repeat(65) + "\n"

        val error = assertThrows(IllegalStateException::class.java) {
            TermuxAuthenticatedLoopback.readAuthenticationLine(
                ByteArrayInputStream(overlongToken.toByteArray()),
            )
        }

        assertEquals("Termux 回环通道认证数据过长", error.message)
    }
}
