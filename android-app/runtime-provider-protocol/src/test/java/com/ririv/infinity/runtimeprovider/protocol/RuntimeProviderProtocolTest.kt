package com.ririv.infinity.runtimeprovider.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeProviderProtocolTest {
    @Test
    fun displayLaunchRoundTripsExplicitTargets() {
        for (target in listOf(
            RuntimeProviderDisplayTarget.Executable("/system/bin/sh"),
            RuntimeProviderDisplayTarget.VirglX11("glxgears"),
            RuntimeProviderDisplayTarget.ChromiumX11("a".repeat(64)),
        )) {
            val request = RuntimeProviderRequest.DisplayLaunch(
                sessionId = RuntimeProviderSessionId("display-a"),
                target = target,
                arguments = listOf("--version"),
            )
            val line = RuntimeProviderWireCodec.encodeRequest(9, request)
            assertEquals(request, RuntimeProviderWireCodec.decodeRequest(line).request)
        }
    }

    @Test
    fun commandExecKeepsDisplayAsExplicitSessionParameter() {
        val line = RuntimeProviderWireCodec.encodeRequest(
            id = 7,
            request = RuntimeProviderRequest.CommandExec(
                program = "python3",
                arguments = listOf("-c", "print(1)"),
                display = RuntimeProviderDisplay.Session(RuntimeProviderSessionId("session-a")),
            ),
        )

        assertTrue(line.contains("\"jsonrpc\":\"2.0\""))
        assertTrue(line.contains("\"method\":\"command.exec\""))
        assertTrue(line.contains("\"program\":\"python3\""))
        assertTrue(line.contains("\"sessionId\":\"session-a\""))
        assertTrue(line.endsWith("\n"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyProgramIsNotRepresentable() {
        RuntimeProviderRequest.CommandExec(program = "")
    }

    @Test
    fun requestAndResponseRoundTripPreserveSumTypes() {
        val request = RuntimeProviderWireCodec.decodeRequest(
            RuntimeProviderWireCodec.encodeRequest(
                8,
                RuntimeProviderRequest.DisplayFocus(RuntimeProviderSessionId("display-a"), 42),
            ),
        )
        assertEquals(
            RuntimeProviderRequest.DisplayFocus(RuntimeProviderSessionId("display-a"), 42),
            request.request,
        )

        val response = RuntimeProviderWireCodec.decodeResponse(
            RuntimeProviderWireCodec.encodeResponse(
                8,
                RuntimeProviderCallResult.Failure(-32004, "窗口不存在", "{\"windowId\":42}"),
            ),
        )
        assertEquals(
            RuntimeProviderCallResult.Failure(-32004, "窗口不存在", "{\"windowId\":42}"),
            response.result,
        )
    }

    @Test
    fun descriptionKeepsUnknownCapabilitiesExplicit() {
        val description = RuntimeProviderWireCodec.decodeDescription(
            "{\"protocolVersion\":1,\"provider\":\"test\"," +
                "\"providerVersion\":\"1.2.3\",\"architecture\":\"aarch64\"," +
                "\"capabilities\":[\"command.exec\",\"future.method\"]}",
        )

        assertEquals("1.2.3", description.providerVersion)
        assertEquals("aarch64", description.architecture)
        assertEquals(
            linkedSetOf(
                RuntimeProviderCapability.CommandExec,
                RuntimeProviderCapability.Unknown("future.method"),
            ),
            description.capabilities,
        )
    }
}
