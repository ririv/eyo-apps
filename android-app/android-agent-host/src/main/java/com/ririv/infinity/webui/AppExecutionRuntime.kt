package com.ririv.infinity.webui

import com.ririv.infinity.agentviewport.AgentViewportThreadId
import uniffi.infinity_app_host.CodexEngine
import uniffi.infinity_app_host.LocalProcessExecution
import uniffi.infinity_app_host.NativeExecutionDiscoveryCallback

/** Describes the execution capabilities physically owned by the current APK. */
interface AppExecutionRuntime {
    val localProcessExecution: LocalProcessExecution

    suspend fun prepareEnvironment(): AppRuntimeEnvironment

    /** 返回交由 Rust 管理并继承给本机子进程的 Wayland client fd。 */
    fun acquireLocalWaylandSocket(threadId: AgentViewportThreadId): Int?

    fun createExecutionProviderAccess(engine: CodexEngine): AppExecutionProviderAccess

    fun createExecutionDiscovery(): NativeExecutionDiscoveryCallback
}

data class AppExecutionProviderCandidate(
    val id: String,
    val displayName: String,
    val environmentId: String,
)

enum class ProviderConnection { STARTUP, ON_DEMAND }

interface AppExecutionProviderAccess : AutoCloseable {
    fun discover(): List<AppExecutionProviderCandidate>

    suspend fun connect(providerId: String, trigger: ProviderConnection): AppExecutionProviderCandidate
}

data class AppRuntimeEnvironment(
    val contributions: List<AppRuntimeEnvironmentContribution>,
)

sealed interface AppRuntimeEnvironmentContribution {
    val name: String

    data class Set(
        override val name: String,
        val value: String,
    ) : AppRuntimeEnvironmentContribution

    data class PrependPath(
        override val name: String,
        val entries: List<String>,
    ) : AppRuntimeEnvironmentContribution
}
