package com.ririv.infinity.termux

import com.ririv.infinity.agentviewport.AgentDisplayWindowOwner
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Implements Termux's public RUN_COMMAND Intent protocol. */
internal class TermuxCommandExecutor(
    private val client: TermuxRunCommandClient,
    private val graphicsResolver: TermuxGraphicsEnvironmentResolver,
) {
    private val sessions = ConcurrentHashMap<String, ProcessSession>()

    fun isAvailable(): Boolean = client.isAvailable()

    fun packageVersion(): String = client.packageVersion()

    fun probe(): TermuxCommandResult = client.execute(
        executable = "${TermuxEnvironmentPaths.PREFIX}/bin/true",
        arguments = emptyList(),
        workingDirectory = TermuxEnvironmentPaths.HOME,
        timeoutSeconds = PROBE_TIMEOUT_SECONDS,
    )

    fun start(request: TermuxCommandRequest): TermuxCommandStartOutcome {
        if (request.argv.isEmpty()) {
            return TermuxCommandStartOutcome.Failed("Termux 命令参数不能为空")
        }
        val runDirectory = "$STREAM_ROOT/${UUID.randomUUID()}"
        var registeredSession: ProcessSession? = null
        return try {
            val graphicsEnvironment = when (
                val resolved = graphicsResolver.resolve(request.threadId)
            ) {
                TermuxGraphicsEnvironment.Headless -> GraphicsLaunch.Headless
                is TermuxGraphicsEnvironment.Ready -> GraphicsLaunch.Display(
                    owner = resolved.owner,
                    variables = resolved.variables,
                )
                is TermuxGraphicsEnvironment.Failed -> error(resolved.message)
            }
            val processSession = ProcessSession(
                runDirectory = runDirectory,
                graphics = graphicsEnvironment,
            )
            if (sessions.putIfAbsent(request.processId, processSession) != null) {
                return TermuxCommandStartOutcome.Failed(
                    "Termux 命令进程 ID 已存在：${request.processId}",
                )
            }
            registeredSession = processSession
            val result = client.execute(
                executable = "${TermuxEnvironmentPaths.PREFIX}/bin/env",
                arguments = environmentArguments(
                    environment = request.environment +
                        graphicsEnvironment.commandVariables(request.processId),
                    command = buildList {
                        add(TermuxEnvironmentPaths.SHELL)
                        add("-c")
                        add(TermuxCommandStreamProtocol.startScript)
                        add("infinity-termux-start")
                        add(runDirectory)
                        addAll(request.argv)
                    },
                ),
                workingDirectory = request.cwd,
                timeoutSeconds = CONTROL_COMMAND_TIMEOUT_SECONDS,
            )
            checkCompleteControlResult(result, "启动")
            TermuxCommandStartOutcome.Started
        } catch (error: Exception) {
            registeredSession?.let { session ->
                sessions.remove(request.processId, session)
            }
            TermuxCommandStartOutcome.Failed(
                error.message ?: "Termux 命令执行失败",
            )
        }
    }

    fun poll(request: TermuxCommandPollRequest): TermuxCommandPollOutcome {
        val processSession = sessions[request.processId]
            ?: return TermuxCommandPollOutcome.Failed(
                "Termux 命令进程不存在：${request.processId}",
            )
        return try {
            val result = client.execute(
                executable = "${TermuxEnvironmentPaths.PREFIX}/bin/env",
                arguments = environmentArguments(
                    environment = termuxEnvironment() + processSession.graphics.variables,
                    command = listOf(
                        TermuxEnvironmentPaths.SHELL,
                        "-c",
                        TermuxCommandStreamProtocol.pollScript,
                        "infinity-termux-poll",
                        processSession.runDirectory,
                        request.stdoutOffset.toString(),
                        request.stderrOffset.toString(),
                        TermuxCommandStreamProtocol.MAX_CHUNK_BYTES.toString(),
                    ),
                ),
                workingDirectory = TermuxEnvironmentPaths.HOME,
                timeoutSeconds = CONTROL_COMMAND_TIMEOUT_SECONDS,
            )
            checkCompleteControlResult(result, "读取输出")
            TermuxCommandStreamProtocol.parsePollOutput(result.stdout)
        } catch (error: Exception) {
            TermuxCommandPollOutcome.Failed(
                error.message ?: "Termux 命令输出读取失败",
            )
        }
    }

    fun release(processId: String): TermuxCommandReleaseOutcome {
        val runDirectory = sessions.remove(processId)?.runDirectory
        if (runDirectory == null) {
            return TermuxCommandReleaseOutcome.Released
        }
        return try {
            val result = client.execute(
                executable = "${TermuxEnvironmentPaths.PREFIX}/bin/env",
                arguments = environmentArguments(
                    environment = termuxEnvironment(),
                    command = listOf(
                        TermuxEnvironmentPaths.SHELL,
                        "-c",
                        "rm -rf -- \"${'$'}1\"",
                        "infinity-termux-release",
                        runDirectory,
                    ),
                ),
                workingDirectory = TermuxEnvironmentPaths.HOME,
                timeoutSeconds = CONTROL_COMMAND_TIMEOUT_SECONDS,
            )
            checkCompleteControlResult(result, "清理")
            TermuxCommandReleaseOutcome.Released
        } catch (error: Exception) {
            TermuxCommandReleaseOutcome.Failed(
                error.message ?: "Termux 命令临时目录清理失败",
            )
        }
    }

    private fun environmentArguments(
        environment: Map<String, String>,
        command: List<String>,
    ): List<String> = buildList {
        add("-i")
        environment.toSortedMap().forEach { (name, value) ->
            add("$name=$value")
        }
        addAll(command)
    }

    private fun checkCompleteControlResult(result: TermuxCommandResult, operation: String) {
        check(!result.stdoutTruncated && !result.stderrTruncated) {
            "Termux 命令${operation}结果被截断"
        }
        check(result.exitCode == 0) {
            val detail = result.stderr.trim().ifEmpty { "退出码 ${result.exitCode}" }
            "Termux 命令${operation}失败：$detail"
        }
    }

    private data class ProcessSession(
        val runDirectory: String,
        val graphics: GraphicsLaunch,
    )

    private sealed interface GraphicsLaunch {
        val variables: Map<String, String>

        fun commandVariables(processId: String): Map<String, String>

        data object Headless : GraphicsLaunch {
            override val variables: Map<String, String> = emptyMap()

            override fun commandVariables(processId: String): Map<String, String> = variables
        }

        data class Display(
            val owner: AgentDisplayWindowOwner.Thread,
            override val variables: Map<String, String>,
        ) : GraphicsLaunch {
            override fun commandVariables(processId: String): Map<String, String> =
                variables + mapOf(
                    TermuxX11WindowEventProtocol.OWNER_ENVIRONMENT_VARIABLE to
                        TermuxX11WindowEventProtocol.encodeIdentity(owner.threadId.value),
                    TermuxX11WindowEventProtocol.PROCESS_ENVIRONMENT_VARIABLE to
                        TermuxX11WindowEventProtocol.encodeIdentity(processId),
                )
        }
    }

    private companion object {
        const val PROBE_TIMEOUT_SECONDS = 20L
        const val CONTROL_COMMAND_TIMEOUT_SECONDS = 20L
        const val STREAM_ROOT = "${TermuxEnvironmentPaths.TMPDIR}/infinity-command-stream"
    }
}
