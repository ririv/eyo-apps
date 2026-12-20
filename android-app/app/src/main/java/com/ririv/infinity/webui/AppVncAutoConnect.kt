package com.ririv.infinity.webui

import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.AgentVncAuthentication
import com.ririv.infinity.agentviewport.AgentVncRoute
import com.ririv.infinity.agentviewport.AgentVncTarget
import com.ririv.infinity.agentviewport.AgentVncTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Opens the opted-in desktop after SSH connects and links it to the conversation using that host. */
internal class AppVncAutoConnect(
    private val scope: CoroutineScope,
    private val viewport: AgentViewportViewModel,
    private val openTransport: suspend (AgentVncTarget) -> AgentVncTransport,
) {
    private val connectedTargets = mutableMapOf<String, AgentVncTarget>()
    private val pendingThreads = mutableMapOf<AgentViewportThreadId, String>()

    init {
        scope.launch(Dispatchers.Main.immediate) {
            viewport.state.map { it.activeThreadId }.distinctUntilChanged().collect { thread ->
                if (thread != null) present(thread)
            }
        }
    }

    fun observeNotification(event: JSONObject) {
        if (event.optString("method") != "host/executionProviderConnected") return
        val params = event.optJSONObject("params") ?: return
        val provider = params.optJSONObject("provider") ?: return
        scope.launch(Dispatchers.Main.immediate) {
            connected(provider)
            attach(params.optString("threadId"), provider.optString("environmentId"))
        }
    }

    fun observeResponse(request: JSONObject, reply: JSONObject) {
        val result = reply.optJSONObject("result") ?: return
        scope.launch(Dispatchers.Main.immediate) {
            when (request.optString("method")) {
                "ext/ssh/connect" -> connected(result)
                "ext/ssh/connectConfigured" -> result.optJSONObject("provider")?.let { connected(it) }
                "thread/start", "turn/start" -> {
                    val params = request.optJSONObject("params") ?: return@launch
                    val environment = params.optJSONArray("environments")?.optJSONObject(0)
                        ?.optString("environmentId") ?: return@launch
                    val thread = result.optJSONObject("thread")?.optString("id")
                        ?: params.optString("threadId")
                    attach(thread, environment)
                }
            }
        }
    }

    private suspend fun connected(provider: JSONObject) {
        val environment = provider.optString("environmentId")
        if (environment.isBlank()) return
        val port = provider.optInt("remoteDesktopPort")
        if (port in 1..65535) {
            val target = AgentVncTarget("127.0.0.1", port, AgentVncAuthentication.AUTO, AgentVncRoute.Ssh(environment))
            connectedTargets[environment] = target
            viewport.requestProfileVnc(target) { openTransport(target) }
        } else {
            connectedTargets.remove(environment)
        }
    }

    private suspend fun attach(threadId: String, environment: String) {
        if (threadId.isBlank() || environment !in connectedTargets) return
        val thread = AgentViewportThreadId(threadId)
        pendingThreads[thread] = environment
        present(thread)
    }

    private suspend fun present(thread: AgentViewportThreadId) {
        if (viewport.state.value.activeThreadId != thread) return
        val environment = pendingThreads.remove(thread) ?: return
        val target = connectedTargets[environment] ?: return
        viewport.adoptProfileVnc(thread, target)
    }
}
