package com.ririv.infinity.agentviewport

import android.os.ParcelFileDescriptor
import com.ririv.infinity.guibridge.WaylandAgentInput
import com.ririv.infinity.guibridge.WaylandWireProxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

sealed interface WaylandClientChannel {
    data object NoSession : WaylandClientChannel

    data class Connected(
        val descriptor: ParcelFileDescriptor,
    ) : WaylandClientChannel
}

sealed interface WaylandWireProxyResult {
    data object NoSession : WaylandWireProxyResult

    data class Connected(
        val proxy: WaylandWireProxy,
    ) : WaylandWireProxyResult
}

/** Owns compositor sessions by logical display and authorizes threads explicitly. */
class WaylandSessionRegistry {
    private val lock = Any()
    private val sessions = mutableMapOf<AgentDisplayId, RegisteredSession>()

    fun declare(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
    ) {
        synchronized(lock) {
            val session = sessions.getOrPut(displayId) {
                RegisteredSession(
                    owners = mutableSetOf(),
                    state = SessionState.Pending(CountDownLatch(1)),
                )
            }
            session.owners += threadId
        }
    }

    fun bind(
        displayId: AgentDisplayId,
        createChannel: () -> ParcelFileDescriptor,
        createWireProxy: (Long) -> WaylandWireProxy,
        dispatchAgentInput: (WaylandAgentInput) -> Unit = {
            error("Wayland 副屏未绑定 Agent 输入通道")
        },
        readWindowSnapshot: () -> String? = { null },
        focusWindow: (Int) -> Boolean = { false },
    ): AutoCloseable {
        val token = Any()
        synchronized(lock) {
            val session = sessions[displayId]
                ?: throw IllegalStateException(
                    "Wayland 显示器尚未声明：${displayId.stableValue}",
                )
            val current = session.state
            session.state = SessionState.Ready(
                token,
                createChannel,
                createWireProxy,
                dispatchAgentInput,
                readWindowSnapshot,
                focusWindow,
            )
            if (current is SessionState.Pending) current.ready.countDown()
        }
        return AutoCloseable {
            synchronized(lock) {
                val session = sessions[displayId] ?: return@synchronized
                val current = session.state
                if (current is SessionState.Ready && current.token === token) {
                    session.state = SessionState.Pending(CountDownLatch(1))
                }
            }
        }
    }

    fun dispatchAgentInput(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
        input: WaylandAgentInput,
    ) {
        val state = synchronized(lock) {
            sessions[displayId]
                ?.takeIf { threadId in it.owners }
                ?.state
        } as? SessionState.Ready
            ?: error("Wayland 副屏尚未就绪或当前会话无权操作")
        state.dispatchAgentInput(input)
    }

    fun readWindowSnapshot(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
    ): String? {
        val state = synchronized(lock) {
            sessions[displayId]
                ?.takeIf { threadId in it.owners }
                ?.state
        } as? SessionState.Ready
            ?: error("Wayland 副屏尚未就绪或当前会话无权读取窗口")
        return state.readWindowSnapshot()
    }

    fun focusWindow(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
        surfaceId: Int,
    ): Boolean {
        val state = synchronized(lock) {
            sessions[displayId]
                ?.takeIf { threadId in it.owners }
                ?.state
        } as? SessionState.Ready
            ?: error("Wayland 副屏尚未就绪或当前会话无权切换窗口")
        return state.focusWindow(surfaceId)
    }

    fun openClientChannel(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
        timeoutMillis: Long,
    ): WaylandClientChannel {
        require(timeoutMillis > 0) { "timeoutMillis 必须大于 0" }
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            val state = synchronized(lock) {
                sessions[displayId]
                    ?.takeIf { threadId in it.owners }
                    ?.state
            }
                ?: return WaylandClientChannel.NoSession
            when (state) {
                is SessionState.Ready -> {
                    return WaylandClientChannel.Connected(state.createChannel())
                }
                is SessionState.Pending -> {
                    val remainingNanos = deadlineNanos - System.nanoTime()
                    check(remainingNanos > 0 && state.ready.await(remainingNanos, TimeUnit.NANOSECONDS)) {
                        "等待 Wayland 副屏初始化超时：${displayId.stableValue}"
                    }
                }
            }
        }
    }

    fun openWireProxy(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
        timeoutMillis: Long,
    ): WaylandWireProxyResult = when (
        val state = awaitReady(displayId, threadId, timeoutMillis)
    ) {
        null -> WaylandWireProxyResult.NoSession
        else -> WaylandWireProxyResult.Connected(state.createWireProxy(timeoutMillis))
    }

    fun awaitBinding(displayId: AgentDisplayId, threadId: AgentViewportThreadId, timeoutMillis: Long): Boolean =
        awaitReady(displayId, threadId, timeoutMillis) != null

    fun isBound(displayId: AgentDisplayId, threadId: AgentViewportThreadId): Boolean =
        boundState(displayId, threadId) != null

    /** Opens a proxy only on an already bound display; does not wait for UI mounting. */
    fun openBoundWireProxy(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
        timeoutMillis: Long,
    ): WaylandWireProxyResult = when (val state = boundState(displayId, threadId)) {
        null -> WaylandWireProxyResult.NoSession
        else -> WaylandWireProxyResult.Connected(state.createWireProxy(timeoutMillis))
    }

    private fun boundState(displayId: AgentDisplayId, threadId: AgentViewportThreadId): SessionState.Ready? =
        synchronized(lock) {
            sessions[displayId]?.takeIf { threadId in it.owners }?.state as? SessionState.Ready
        }

    fun release(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
    ) {
        val pendingToWake = synchronized(lock) {
            val session = sessions[displayId] ?: return@synchronized null
            if (!session.owners.remove(threadId)) return@synchronized null
            val pending = session.state as? SessionState.Pending
            if (pending != null) {
                session.state = SessionState.Pending(CountDownLatch(1))
            }
            pending
        }
        pendingToWake?.ready?.countDown()
    }

    fun clear() {
        val removed = synchronized(lock) {
            sessions.values.toList().also { sessions.clear() }
        }
        removed.map(RegisteredSession::state)
            .filterIsInstance<SessionState.Pending>()
            .forEach { it.ready.countDown() }
    }

    private data class RegisteredSession(
        val owners: MutableSet<AgentViewportThreadId>,
        var state: SessionState,
    )

    private sealed interface SessionState {
        data class Pending(val ready: CountDownLatch) : SessionState

        data class Ready(
            val token: Any,
            val createChannel: () -> ParcelFileDescriptor,
            val createWireProxy: (Long) -> WaylandWireProxy,
            val dispatchAgentInput: (WaylandAgentInput) -> Unit,
            val readWindowSnapshot: () -> String?,
            val focusWindow: (Int) -> Boolean,
        ) : SessionState
    }

    private fun awaitReady(
        displayId: AgentDisplayId,
        threadId: AgentViewportThreadId,
        timeoutMillis: Long,
    ): SessionState.Ready? {
        require(timeoutMillis > 0) { "timeoutMillis 必须大于 0" }
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            when (
                val state = synchronized(lock) {
                    sessions[displayId]
                        ?.takeIf { threadId in it.owners }
                        ?.state
                }
            ) {
                null -> return null
                is SessionState.Ready -> return state
                is SessionState.Pending -> {
                    val remainingNanos = deadlineNanos - System.nanoTime()
                    check(
                        remainingNanos > 0 &&
                            state.ready.await(remainingNanos, TimeUnit.NANOSECONDS),
                    ) {
                        "等待 Wayland 副屏初始化超时：${displayId.stableValue}"
                    }
                }
            }
        }
    }
}
