package com.ririv.infinity.webui

import android.content.Context
import android.util.Log
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.webui.agenttools.AndroidPlatformTools
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import uniffi.infinity_app_host.CodexEngine
import uniffi.infinity_app_host.AndroidShellCallback
import uniffi.infinity_app_host.NativeExecutionDiscoveryCallback
import uniffi.infinity_app_host.NativeExecutionDiscoveryResult
import uniffi.infinity_app_host.NativeExecutionProviderCandidate
import uniffi.infinity_app_host.JsonRpcEventCallback
import uniffi.infinity_app_host.LocalProcessSpawnCallback

private val EXECUTION_CONTEXT_METHODS = setOf(
    "ext/ssh/connect", "ext/ssh/connectConfigured", "thread/start", "turn/start",
)

/** Owns embedded engine startup, execution providers and native tool transport. */
class AndroidAgentHost(
    context: Context,
    private val scope: CoroutineScope,
    private val executionRuntime: AppExecutionRuntime,
    private val codexHome: File,
    private val prepareCodexHome: (File) -> Unit,
    providers: List<AndroidPlatformTools.Provider>,
    observeNativeNotification: (JSONObject) -> Unit,
    private val observeClientResponse: (JSONObject, JSONObject) -> Unit = { _, _ -> },
    pendingLocalInteractions: (String) -> List<JSONObject>,
    private val androidShell: AndroidShellCallback? = null,
) {
    private val sshPasswordStore = AndroidSshPasswordStore(context)
    private val localInteractions = ConversationHostInteractions(pendingLocalInteractions)

    companion object {
        private const val TAG = "AndroidAgentHost"
    }

    private val engineStartup = EngineStartup(scope, ::initializeEngine)
    private val platformTools = AndroidPlatformTools(providers)

    @Volatile
    private var executionProviderAccess: AppExecutionProviderAccess? = null
    private val nativeExecutionConnector = NativeExecutionConnector(
        scope, engineStartup::await, ::requireExecutionProviderAccess,
    )
    val nativeClient = NativeAppServerClient(::callFromClient)
    val conversationEvents = NativeConversationEvents()
    val conversationActivity = NativeConversationActivity(nativeClient) { error ->
        Log.w(TAG, "native conversation status unavailable type=${error.javaClass.simpleName}")
    }
    private val clientEvents = EngineClientEvents(
        observeNotification = {
            conversationActivity.observe(it)
            observeNativeNotification(it)
        },
        handleNativeEvent = nativeExecutionConnector::accept,
        rejectUnattendedRequest = { rejectUnattendedRequests(listOf(it)) },
    )

    val readyEngine get() = engineStartup.readyEngine
    val startupReadiness: Flow<Unit> = engineStartup.state.filterIsInstance<EngineStartup.Outcome.Ready<CodexEngine>>().map { Unit }
    val startupFailed get() = engineStartup.state.value is EngineStartup.Outcome.Failed
    val startupFailures: Flow<Unit> = engineStartup.state.filterIsInstance<EngineStartup.Outcome.Failed>().map { Unit }

    fun start() = engineStartup.start()
    fun retry(): Boolean = engineStartup.retry()

    fun bindEventClient(deliver: (String, JSONObject?) -> Unit): AutoCloseable = clientEvents.bindClient(deliver)

    fun notifyConversationInteractionChanged(thread: String) {
        val event = JSONObject().put("jsonrpc", "2.0")
            .put("method", ConversationHostInteractions.CHANGED_METHOD)
            .put("params", JSONObject().put("threadId", thread))
        clientEvents.dispatch(event.toString(), conversationEvents::observe)
    }

    fun isHostOnlyMethod(method: String?): Boolean = method == NativeExecutionConnector.RPC_METHOD

    suspend fun call(message: String): String = engineStartup.await().callJsonrpc(message)

    /** 将客户端请求交给引擎，仅补齐应用拥有的待办。 */
    suspend fun callFromClient(message: String): String {
        val engine = engineStartup.await()
        // 无法解析的协议消息仍由 app-server 返回标准解析错误。
        val request = runCatching { JSONObject(message) }.getOrNull()
        val reply = engine.callJsonrpc(message)
        if (request?.has("id") == true && request.optString("method") in EXECUTION_CONTEXT_METHODS) {
            observeClientResponse(request, JSONObject(reply))
        }
        return if (request?.optString("method") == ConversationHostInteractions.RESTORE_METHOD && request.has("id")) {
            localInteractions.append(request, reply)
        } else reply
    }

    fun rejectUnattendedRequests(replies: List<String>) {
        if (replies.isEmpty()) return
        // 页面销毁会取消界面作用域；收尾必须由仍存活的引擎作用域处理。
        scope.launch {
            for (reply in replies) {
                try {
                    check(call(reply).isEmpty()) { "服务端请求回执不应产生新的响应" }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "unattended server request reply failed type=${error.javaClass.simpleName}")
                }
            }
        }
    }

    private suspend fun initializeEngine(): CodexEngine {
        Log.d(TAG, "codex engine initialization started")
        // 错开 WebView 首帧渲染，减少启动时的 I/O 峰值。
        kotlinx.coroutines.delay(230)
        try {
            prepareCodexHome(codexHome)
            val engine = CodexEngine.createWithNativeCodeMode(
                codexHome.absolutePath,
                object : LocalProcessSpawnCallback {
                    override fun acquireWaylandSocket(threadId: String): Int? =
                        executionRuntime.acquireLocalWaylandSocket(AgentViewportThreadId(threadId))
                },
                executionRuntime.localProcessExecution,
            )
            val access = executionRuntime.createExecutionProviderAccess(engine)
            try {
                engine.attachExecutionDiscovery(executionDiscovery())
                engine.attachSshPasswordStore(sshPasswordStore)
                androidShell?.let(engine::attachAndroidShell)
                // 启动只执行必要初始化，不在必经路径运行额外的联网诊断。
                // Full 注册随包 CLI 的运行变量；Play 不注入 CLI，直接使用 Android 系统环境。
                applyRuntimeEnv(engine, executionRuntime.prepareEnvironment())
                connectAvailableExecutionProviders(access)
                // 唯一进程宿主随引擎登记回调；网页或 Activity 更替不会重新登记。
                engine.subscribeJsonrpc(object : JsonRpcEventCallback {
                    override fun onEvent(eventJson: String) = clientEvents.dispatch(eventJson, conversationEvents::observe)
                })
                engine.attachPlatformTools(platformTools.catalogJson(), platformTools)
            } catch (error: Exception) {
                access.close()
                throw error
            }
            executionProviderAccess = access
            Log.d(TAG, "codex engine initialization completed")
            return engine
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // 配置错误可能带配置原文，不把完整错误写入 Android 公共日志。
            Log.e(TAG, "Failed to initialize engine type=${error.javaClass.simpleName}")
            throw error
        }
    }

    private fun executionDiscovery(): NativeExecutionDiscoveryCallback {
        val discovery = executionRuntime.createExecutionDiscovery()
        val shell = androidShell ?: return discovery
        return object : NativeExecutionDiscoveryCallback {
            override fun discover(): NativeExecutionDiscoveryResult = when (val result = discovery.discover()) {
                is NativeExecutionDiscoveryResult.Available ->
                    if (shell.available()) NativeExecutionDiscoveryResult.Available(
                        result.providers + NativeExecutionProviderCandidate("local:android-shell", "local:android-shell", "Android Shell"),
                    ) else result
                is NativeExecutionDiscoveryResult.Failed -> result
            }
        }
    }

    /**
     * 连接已安装且已授权的平台 Provider，但不替任何会话选择执行环境。
     * 会话绑定仍由 Web 端显式完成；这里仅确保 Provider 能出现在选择器和工具链中。
     */
    private suspend fun connectAvailableExecutionProviders(access: AppExecutionProviderAccess) {
        access.discover().forEach { candidate ->
            try {
                access.connect(candidate.id, ProviderConnection.STARTUP)
                Log.i(TAG, "execution provider connected: ${candidate.id}")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Provider 不可用不应阻断本地环境启动；前端仍可显示其它可用环境。
                Log.w(TAG, "execution provider unavailable: ${candidate.id} type=${error.javaClass.simpleName}")
            }
        }
    }

    private fun requireExecutionProviderAccess(): AppExecutionProviderAccess =
        checkNotNull(executionProviderAccess) { "执行环境接线尚未初始化" }

    private fun applyRuntimeEnv(engine: CodexEngine, runtimeEnv: AppRuntimeEnvironment) {
        val operations = JSONArray()
        runtimeEnv.contributions.forEach { contribution ->
            val operation = JSONObject().put("name", contribution.name)
            when (contribution) {
                is AppRuntimeEnvironmentContribution.Set -> {
                    operation
                        .put("kind", "set")
                        .put("value", contribution.value)
                }

                is AppRuntimeEnvironmentContribution.PrependPath -> {
                    operation
                        .put("kind", "prepend_path")
                        .put("entries", JSONArray(contribution.entries))
                }
            }
            operations.put(operation)
        }
        val json = JSONObject().put("operations", operations).toString()
        engine.setRuntimeEnvJson(json)
    }
}
