package com.ririv.infinity.webui

import com.ririv.infinity.LocalAdbViewModel
import com.ririv.infinity.phonecontrol.AndroidShellExecutor
import com.ririv.infinity.phonecontrol.PhoneControlHistory
import com.ririv.infinity.virtualdisplay.AndroidControlFailure
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import uniffi.infinity_app_host.AndroidShellCallback
import uniffi.infinity_app_host.AndroidShellControlOutcome
import uniffi.infinity_app_host.PlatformCommandPollOutcome
import uniffi.infinity_app_host.PlatformCommandPollRequest
import uniffi.infinity_app_host.PlatformCommandReleaseOutcome
import uniffi.infinity_app_host.PlatformCommandRequest
import uniffi.infinity_app_host.PlatformCommandStartOutcome

/** Process-owned backend for the embedded engine, independent of Activity and WebView. */
internal class AndroidShellBridge(
    private val control: LocalAdbViewModel,
    private val history: PhoneControlHistory,
) : AndroidShellCallback {
    private data class Running(
        val process: AndroidShellExecutor.Process,
        val record: PhoneControlHistory.ShellRecord,
        val interrupted: AtomicBoolean = AtomicBoolean(),
    )

    private val processes = ConcurrentHashMap<String, Running>()

    override fun available() = control.androidShellAvailable

    override fun start(request: PlatformCommandRequest): PlatformCommandStartOutcome {
        val command = request.argv.getOrNull(2)
        val threadId = request.threadId
        if (request.argv.size != 3 || request.argv[0] != "/system/bin/sh"
            || request.argv[1] !in setOf("-c", "-lc") || command.isNullOrBlank() || threadId.isNullOrBlank())
            return PlatformCommandStartOutcome.Failed("Android Shell 命令或会话信息无效")
        val record = history.beginShell(threadId, command)
        return try {
            val executor = runBlocking { control.androidShellExecutor() }
            val process = executor.start(request.argv, request.cwd)
            if (processes.putIfAbsent(request.processId, Running(process, record)) != null) {
                process.close()
                error("Android Shell 进程标识重复")
            }
            PlatformCommandStartOutcome.Started
        } catch (error: Exception) {
            record.finish(failure(error))
            PlatformCommandStartOutcome.Failed(error.shellMessage())
        }
    }

    override fun poll(request: PlatformCommandPollRequest): PlatformCommandPollOutcome {
        val running = processes[request.processId] ?: return PlatformCommandPollOutcome.Failed("Android Shell 进程已释放")
        return try {
            when (val result = running.process.poll()) {
                is AndroidShellExecutor.Poll.Running ->
                    PlatformCommandPollOutcome.Running(result.stdout, result.stderr)
                is AndroidShellExecutor.Poll.Completed -> {
                    running.record.finish(when {
                        running.interrupted.get() -> PhoneControlHistory.Result.Interrupted
                        result.exitCode == 0 -> PhoneControlHistory.Result.Succeeded
                        else -> PhoneControlHistory.Result.Failed(PhoneControlHistory.Failure.COMMAND_FAILED)
                    })
                    PlatformCommandPollOutcome.Completed(result.stdout, result.stderr, result.exitCode)
                }
            }
        } catch (error: Exception) {
            running.record.finish(failure(error))
            PlatformCommandPollOutcome.Failed(error.shellMessage())
        }
    }

    override fun terminate(processId: String): AndroidShellControlOutcome {
        val running = processes[processId] ?: return AndroidShellControlOutcome.Done
        return try {
            running.interrupted.set(true)
            running.process.terminate()
            AndroidShellControlOutcome.Done
        } catch (error: Exception) {
            AndroidShellControlOutcome.Failed(error.shellMessage())
        }
    }

    override fun release(processId: String): PlatformCommandReleaseOutcome {
        val running = processes.remove(processId) ?: return PlatformCommandReleaseOutcome.Released
        return try {
            running.process.close()
            PlatformCommandReleaseOutcome.Released
        } catch (error: Exception) {
            PlatformCommandReleaseOutcome.Failed(error.shellMessage())
        } finally {
            running.record.finish(PhoneControlHistory.Result.Interrupted)
        }
    }

    private fun failure(error: Exception) = PhoneControlHistory.Result.Failed(when {
        error is AndroidControlFailure && error.reason == AndroidControlFailure.Reason.AUTHORIZATION_REQUIRED ->
            PhoneControlHistory.Failure.AUTHORIZATION_REQUIRED
        error is AndroidControlFailure && error.reason == AndroidControlFailure.Reason.CONNECTION_UNAVAILABLE ->
            PhoneControlHistory.Failure.CONNECTION_UNAVAILABLE
        error is SecurityException -> PhoneControlHistory.Failure.SYSTEM_DENIED
        else -> PhoneControlHistory.Failure.OPERATION_FAILED
    })

    private fun Exception.shellMessage() = message ?: "Android Shell 操作失败"
}
