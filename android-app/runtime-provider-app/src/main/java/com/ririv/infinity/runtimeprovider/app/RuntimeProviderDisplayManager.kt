package com.ririv.infinity.runtimeprovider.app

import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderCallResult
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderRequest
import com.ririv.infinity.runtimeprovider.protocol.RuntimeProviderSessionId
import com.ririv.infinity.runtimeprovider.service.RuntimeProviderCaller
import android.os.ParcelFileDescriptor
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

/** 维护 Provider 图形会话归属，并为每个进程取得独立 Wayland fd。 */
internal class RuntimeProviderDisplayManager(
    private val channelProvider: RuntimeProviderWaylandChannelProvider,
    private val launchProcess: (RuntimeProviderRequest.DisplayLaunch, ParcelFileDescriptor) -> RuntimeProviderCallResult,
) : AutoCloseable {
    private val sessions = ConcurrentHashMap<RuntimeProviderSessionId, Session>()

    fun open(
        caller: RuntimeProviderCaller,
        request: RuntimeProviderRequest.DisplayOpen,
    ): RuntimeProviderCallResult {
        val sessionId = RuntimeProviderSessionId(UUID.randomUUID().toString())
        sessions[sessionId] = Session(caller, request.ownerId)
        return RuntimeProviderCallResult.Success(
            JSONObject().put("sessionId", sessionId.value).toString(),
        )
    }

    fun launch(
        caller: RuntimeProviderCaller,
        request: RuntimeProviderRequest.DisplayLaunch,
    ): RuntimeProviderCallResult {
        val session = sessions[request.sessionId]
            ?.takeIf { existing -> existing.caller == caller }
            ?: return missingSession(request.sessionId)
        val channel = channelProvider.open(caller, session.ownerId)
        return launchProcess(request, channel)
    }

    fun close(
        caller: RuntimeProviderCaller,
        request: RuntimeProviderRequest.DisplayClose,
    ): RuntimeProviderCallResult {
        val session = sessions[request.sessionId]
            ?.takeIf { existing -> existing.caller == caller }
            ?: return missingSession(request.sessionId)
        return if (sessions.remove(request.sessionId, session)) {
            RuntimeProviderCallResult.Success("{}")
        } else missingSession(request.sessionId)
    }

    override fun close() {
        sessions.clear()
    }

    private fun missingSession(sessionId: RuntimeProviderSessionId) =
        RuntimeProviderCallResult.Failure(
            code = SESSION_NOT_FOUND,
            message = "Runtime Provider 图形会话不存在或不属于当前调用方",
            dataJson = JSONObject().put("sessionId", sessionId.value).toString(),
        )

    private data class Session(
        val caller: RuntimeProviderCaller,
        val ownerId: String,
    )

    private companion object {
        const val SESSION_NOT_FOUND = -32004
    }
}

internal fun interface RuntimeProviderWaylandChannelProvider {
    fun open(caller: RuntimeProviderCaller, ownerId: String): ParcelFileDescriptor
}
