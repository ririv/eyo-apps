package com.ririv.infinity.termux

import android.content.Context
import com.ririv.infinity.agentviewport.AgentViewportViewModel

/** Termux 模块对主 App 暴露的唯一执行入口；不依赖 Infinity 的 UniFFI 类型。 */
class TermuxRuntime(
    context: Context,
    agentViewportViewModel: AgentViewportViewModel,
) : AutoCloseable {
    private val client = TermuxRunCommandClient(context)
    private val waylandSessions = TermuxWaylandSessionManager(agentViewportViewModel, client)
    private val executor = TermuxCommandExecutor(client, waylandSessions)

    val environment: TermuxRuntimeEnvironment = TermuxRuntimeEnvironment(
        shellPath = TermuxEnvironmentPaths.SHELL,
        cwd = TermuxEnvironmentPaths.HOME,
        userHomeDir = TermuxEnvironmentPaths.HOME,
        tempDir = TermuxEnvironmentPaths.TMPDIR,
        requiredEnvironment = termuxEnvironment(),
    )

    fun isAvailable(): Boolean = executor.isAvailable()

    fun packageVersion(): String = executor.packageVersion()

    fun probe(): TermuxProbeResult = executor.probe().let { result ->
        TermuxProbeResult(result.exitCode, result.stderr)
    }

    fun start(request: TermuxCommandRequest): TermuxCommandStartOutcome = executor.start(request)

    fun poll(request: TermuxCommandPollRequest): TermuxCommandPollOutcome = executor.poll(request)

    fun release(processId: String): TermuxCommandReleaseOutcome = executor.release(processId)

    override fun close() {
        waylandSessions.close()
    }

    companion object {
        const val RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"

        /** 只检查服务是否可发现，不访问运行会话或触发权限。 */
        fun canRunCommands(context: Context): Boolean = TermuxRunCommandClient(context).isAvailable()
    }
}

data class TermuxRuntimeEnvironment(
    val shellPath: String,
    val cwd: String,
    val userHomeDir: String,
    val tempDir: String,
    val requiredEnvironment: Map<String, String>,
)

data class TermuxProbeResult(val exitCode: Int, val stderr: String)

data class TermuxCommandRequest(
    val processId: String,
    val threadId: String?,
    val argv: List<String>,
    val cwd: String,
    val environment: Map<String, String>,
)

data class TermuxCommandPollRequest(
    val processId: String,
    val stdoutOffset: ULong,
    val stderrOffset: ULong,
)

sealed interface TermuxCommandStartOutcome {
    data object Started : TermuxCommandStartOutcome
    data class Failed(val message: String) : TermuxCommandStartOutcome
}

sealed interface TermuxCommandPollOutcome {
    data class Running(val stdout: ByteArray, val stderr: ByteArray) : TermuxCommandPollOutcome
    data class Completed(
        val stdout: ByteArray,
        val stderr: ByteArray,
        val exitCode: Int,
    ) : TermuxCommandPollOutcome
    data class Failed(val message: String) : TermuxCommandPollOutcome
}

sealed interface TermuxCommandReleaseOutcome {
    data object Released : TermuxCommandReleaseOutcome
    data class Failed(val message: String) : TermuxCommandReleaseOutcome
}
