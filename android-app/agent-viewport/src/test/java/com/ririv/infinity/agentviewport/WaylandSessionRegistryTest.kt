package com.ririv.infinity.agentviewport

import com.ririv.infinity.guibridge.WaylandSurfaceSize
import com.ririv.infinity.guibridge.WaylandWireProxy
import org.junit.Assert.assertTrue
import org.junit.Test

class WaylandSessionRegistryTest {
    @Test
    fun returnsNoSessionForUnrelatedThread() {
        val registry = WaylandSessionRegistry()
        val owner = AgentViewportThreadId("owner")
        registry.declare(AgentDisplayId.Default, owner)

        assertTrue(
            registry.openClientChannel(
                AgentDisplayId.Default,
                AgentViewportThreadId("other"),
                10,
            ) ===
                WaylandClientChannel.NoSession,
        )
    }

    @Test
    fun invokesBoundChannelFactory() {
        val registry = WaylandSessionRegistry()
        val threadId = AgentViewportThreadId("thread")
        registry.declare(AgentDisplayId.Default, threadId)
        val marker = IllegalStateException("factory called")
        val binding = registry.bind(
            AgentDisplayId.Default,
            createChannel = { throw marker },
            createWireProxy = { throw AssertionError("wire proxy factory should not run") },
        )

        try {
            registry.openClientChannel(AgentDisplayId.Default, threadId, 10)
            throw AssertionError("channel factory should fail")
        } catch (error: IllegalStateException) {
            assertTrue(error === marker)
        } finally {
            binding.close()
        }
    }

    @Test
    fun opensBoundWireProxyWithoutWaitingForPendingDisplay() {
        val registry = WaylandSessionRegistry()
        val threadId = AgentViewportThreadId("thread")
        registry.declare(AgentDisplayId.Default, threadId)
        assertTrue(
            registry.openBoundWireProxy(AgentDisplayId.Default, threadId, 0) === WaylandWireProxyResult.NoSession,
        )
        val marker = object : WaylandWireProxy {
            override val socketPath = "/private/wire.sock"
            override val surfaceSize = WaylandSurfaceSize(1080, 1920)
            override fun close() = Unit
        }
        val binding = registry.bind(
            AgentDisplayId.Default,
            createChannel = { throw AssertionError("channel factory should not run") },
            createWireProxy = { marker },
        )

        try {
            val result = registry.openBoundWireProxy(AgentDisplayId.Default, threadId, 10)
            assertTrue(result is WaylandWireProxyResult.Connected && result.proxy === marker)
        } finally {
            binding.close()
        }
    }

    @Test
    fun sharedDisplayAuthorizesMultipleThreadsAgainstOneBinding() {
        val registry = WaylandSessionRegistry()
        val firstThread = AgentViewportThreadId("first")
        val secondThread = AgentViewportThreadId("second")
        registry.declare(AgentDisplayId.Default, firstThread)
        registry.declare(AgentDisplayId.Default, secondThread)
        val marker = IllegalStateException("shared factory called")
        val binding = registry.bind(
            AgentDisplayId.Default,
            createChannel = { throw marker },
            createWireProxy = { throw AssertionError("wire proxy factory should not run") },
        )

        try {
            registry.openClientChannel(AgentDisplayId.Default, secondThread, 10)
            throw AssertionError("channel factory should fail")
        } catch (error: IllegalStateException) {
            assertTrue(error === marker)
        } finally {
            binding.close()
        }
    }

    @Test
    fun releasingOneOwnerKeepsTheSharedDisplayAvailableToTheOther() {
        val registry = WaylandSessionRegistry()
        val firstThread = AgentViewportThreadId("first")
        val secondThread = AgentViewportThreadId("second")
        registry.declare(AgentDisplayId.Default, firstThread)
        registry.declare(AgentDisplayId.Default, secondThread)
        val marker = IllegalStateException("remaining owner reached factory")
        val binding = registry.bind(
            AgentDisplayId.Default,
            createChannel = { throw marker },
            createWireProxy = { throw AssertionError("wire proxy factory should not run") },
        )
        registry.release(AgentDisplayId.Default, firstThread)

        try {
            registry.openClientChannel(AgentDisplayId.Default, secondThread, 10)
            throw AssertionError("channel factory should fail")
        } catch (error: IllegalStateException) {
            assertTrue(error === marker)
        } finally {
            binding.close()
        }
    }

    @Test
    fun releasingAllOwnersKeepsTheSharedBindingForTheNextThread() {
        val registry = WaylandSessionRegistry()
        val firstThread = AgentViewportThreadId("first")
        val nextThread = AgentViewportThreadId("next")
        registry.declare(AgentDisplayId.Default, firstThread)
        val marker = IllegalStateException("retained factory called")
        val binding = registry.bind(
            AgentDisplayId.Default,
            createChannel = { throw marker },
            createWireProxy = { throw AssertionError("wire proxy factory should not run") },
        )
        registry.release(AgentDisplayId.Default, firstThread)
        registry.declare(AgentDisplayId.Default, nextThread)

        try {
            assertTrue(
                registry.openClientChannel(AgentDisplayId.Default, firstThread, 10) ===
                    WaylandClientChannel.NoSession,
            )
            registry.openClientChannel(AgentDisplayId.Default, nextThread, 10)
            throw AssertionError("channel factory should fail")
        } catch (error: IllegalStateException) {
            assertTrue(error === marker)
        } finally {
            binding.close()
        }
    }

    @Test
    fun clearingRemovesTheSharedDisplayAuthorization() {
        val registry = WaylandSessionRegistry()
        val threadId = AgentViewportThreadId("thread")
        registry.declare(AgentDisplayId.Default, threadId)

        registry.clear()

        assertTrue(
            registry.openClientChannel(AgentDisplayId.Default, threadId, 10) ===
                WaylandClientChannel.NoSession,
        )
    }
}
