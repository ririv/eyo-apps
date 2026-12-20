package com.ririv.infinity.termux

import android.util.Log
import com.ririv.infinity.agentviewport.AgentDisplayWindowFocus
import com.ririv.infinity.agentviewport.AgentDisplayWindowId
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Activates one X11 child window inside a rootful Xwayland display. */
internal class TermuxX11WindowActivator(
    private val commandClient: TermuxRunCommandClient,
    private val display: String,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "termux-x11-window-activation").apply { isDaemon = true }
    }

    fun request(focus: AgentDisplayWindowFocus): Boolean {
        val target = focus.toActivationTarget() ?: return false
        if (closed.get()) return false
        executor.execute {
            if (!closed.get()) activate(target)
        }
        return true
    }

    /** Executes one explicit Agent focus request and reports the real wmctrl result. */
    fun activateAndWait(focus: AgentDisplayWindowFocus): Boolean {
        val target = focus.toActivationTarget() ?: return false
        if (closed.get()) return false
        return activate(target)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        executor.shutdownNow()
    }

    private fun activate(target: ActivationTarget): Boolean {
        val targetArgument = when (target) {
            ActivationTarget.Desktop -> "desktop"
            is ActivationTarget.Window -> "0x${target.id.value.toString(16)}"
        }
        try {
            val result = commandClient.execute(
                executable = "${TermuxEnvironmentPaths.PREFIX}/bin/env",
                arguments = buildList {
                    add("-i")
                    (termuxEnvironment() + ("DISPLAY" to display))
                        .toSortedMap()
                        .forEach { (name, value) -> add("$name=$value") }
                    add(TermuxEnvironmentPaths.SHELL)
                    add("-c")
                    add(ACTIVATE_SCRIPT)
                    add("infinity-x11-window-activate")
                    add(targetArgument)
                },
                workingDirectory = TermuxEnvironmentPaths.HOME,
                timeoutSeconds = CONTROL_TIMEOUT_SECONDS,
            )
            check(!result.stdoutTruncated && !result.stderrTruncated) {
                "Termux 激活 X11 目标 $targetArgument 的输出被截断"
            }
            if (result.exitCode != 0) {
                Log.w(TAG, "激活 X11 目标 $targetArgument 退出码=${result.exitCode} stderrBytes=${result.stderr.length}")
            }
            check(result.exitCode == 0) {
                result.stderr.trim().ifEmpty { "退出码 ${result.exitCode}" }
            }
            return true
        } catch (error: Exception) {
            // 外部窗口管理命令的 stderr 可能被包装在异常里，不写入系统日志。
            if (!closed.get()) Log.e(TAG, "激活 X11 目标 $targetArgument 失败 type=${error.javaClass.simpleName}")
            return false
        }
    }

    private fun AgentDisplayWindowFocus.toActivationTarget(): ActivationTarget? = when (this) {
        AgentDisplayWindowFocus.Empty -> ActivationTarget.Desktop
        is AgentDisplayWindowFocus.Focused -> {
            val x11Id = windowId as? AgentDisplayWindowId.X11 ?: return null
            ActivationTarget.Window(x11Id)
        }
    }

    private sealed interface ActivationTarget {
        data object Desktop : ActivationTarget

        data class Window(val id: AgentDisplayWindowId.X11) : ActivationTarget
    }

    private companion object {
        const val TAG = "TermuxX11Activator"
        const val CONTROL_TIMEOUT_SECONDS = 20L
        val ACTIVATE_SCRIPT = """
            set -eu
            target=${'$'}1
            if test "${'$'}target" = desktop; then
                wmctrl -k on
                exit 0
            fi
            window_id=${'$'}target
            wmctrl -k off
            wmctrl -i -r "${'$'}window_id" -b add,fullscreen
            wmctrl -i -a "${'$'}window_id"
        """.trimIndent()
    }
}
