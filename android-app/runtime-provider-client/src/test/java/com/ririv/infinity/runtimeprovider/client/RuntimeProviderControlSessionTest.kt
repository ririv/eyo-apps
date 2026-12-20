package com.ririv.infinity.runtimeprovider.client

import java.io.BufferedReader
import java.io.Closeable
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.charset.StandardCharsets
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import kotlin.concurrent.thread
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeProviderControlSessionTest {
    @Test
    fun correlatesResponsesThatArriveOutOfOrder() = runBlocking {
        DuplexFixture().use { fixture ->
            val session = RuntimeProviderControlSession(fixture.client)
            val server = thread {
                val first = JSONObject(fixture.serverReader.readLine())
                val second = JSONObject(fixture.serverReader.readLine())
                fixture.respond(second.getLong("id"), "{\"name\":\"second\"}")
                fixture.respond(first.getLong("id"), "{\"name\":\"first\"}")
            }

            val first = async { session.request(RuntimeProviderRequest.Describe) }
            val second = async {
                session.request(RuntimeProviderRequest.CommandExec(program = "pwd"))
            }

            assertEquals(
                "{\"name\":\"first\"}",
                (first.await() as RuntimeProviderCallResult.Success).resultJson,
            )
            assertEquals(
                "{\"name\":\"second\"}",
                (second.await() as RuntimeProviderCallResult.Success).resultJson,
            )
            server.join()
            session.close()
        }
    }

    @Test
    fun preservesStructuredProviderFailure() = runBlocking {
        DuplexFixture().use { fixture ->
            val session = RuntimeProviderControlSession(fixture.client)
            val server = thread {
                val request = JSONObject(fixture.serverReader.readLine())
                fixture.serverOutput.write(
                    ("{\"jsonrpc\":\"2.0\",\"id\":${request.getLong("id")}," +
                        "\"error\":{\"code\":-32001,\"message\":\"能力不可用\"}}\n")
                        .toByteArray(StandardCharsets.UTF_8),
                )
                fixture.serverOutput.flush()
            }

            val result = session.request(RuntimeProviderRequest.Describe)

            assertTrue(result is RuntimeProviderCallResult.Failure)
            result as RuntimeProviderCallResult.Failure
            assertEquals(-32001, result.code)
            assertEquals("能力不可用", result.message)
            server.join()
            session.close()
        }
    }

    private class DuplexFixture : Closeable {
        private val clientInput = PipedInputStream()
        val serverOutput = PipedOutputStream(clientInput)
        private val serverInput = PipedInputStream()
        private val clientOutput = PipedOutputStream(serverInput)
        val serverReader = BufferedReader(serverInput.reader(StandardCharsets.UTF_8))
        val client = object : RuntimeProviderTransport {
            override val input = clientInput
            override val output = clientOutput

            override fun close() {
                input.close()
                output.close()
            }
        }

        fun respond(id: Long, result: String) {
            serverOutput.write(
                "{\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":$result}\n"
                    .toByteArray(StandardCharsets.UTF_8),
            )
            serverOutput.flush()
        }

        override fun close() {
            runCatching { serverReader.close() }
            runCatching { serverOutput.close() }
            runCatching { client.close() }
        }
    }
}
