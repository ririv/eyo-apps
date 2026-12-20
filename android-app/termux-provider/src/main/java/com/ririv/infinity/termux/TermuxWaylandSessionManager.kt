package com.ririv.infinity.termux

import android.util.Base64
import android.util.Log
import com.ririv.infinity.agentviewport.AgentDisplayId
import com.ririv.infinity.agentviewport.AgentDisplayWindowOwner
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentViewportViewModel
import com.ririv.infinity.agentviewport.WaylandWireProxyResult
import com.ririv.infinity.guibridge.WaylandSurfaceSize
import com.ririv.infinity.guibridge.WaylandWireProxy
import java.security.MessageDigest

/** Composes Termux RUN_COMMAND, waypipe and Xwayland into display-scoped GUI sessions. */
internal class TermuxWaylandSessionManager(
    private val agentViewportViewModel: AgentViewportViewModel,
    private val commandClient: TermuxRunCommandClient,
    private val renderingResolver: TermuxGraphicsRenderingResolver =
        InstalledTermuxGraphicsRenderingResolver(commandClient),
) : TermuxGraphicsEnvironmentResolver, AutoCloseable {
    private val lock = Any()
    private val sessions = mutableMapOf<AgentDisplayId, Session>()
    private var sessionRootLifecycle: SessionRootLifecycle = SessionRootLifecycle.PendingCleanup

    override fun resolve(threadId: String?): TermuxGraphicsEnvironment {
        if (threadId == null) return TermuxGraphicsEnvironment.Headless
        val typedThreadId = try {
            AgentViewportThreadId(threadId)
        } catch (error: IllegalArgumentException) {
            return TermuxGraphicsEnvironment.Failed(
                error.message ?: "Termux Wayland 会话 ID 无效",
            )
        }
        // 登记中的副屏尚未启用图形注入，普通命令不等待界面挂载或占用图形会话锁。
        val displayId = agentViewportViewModel.boundWaylandDisplayForThread(typedThreadId)
            ?: return TermuxGraphicsEnvironment.Headless
        closeInactiveDisplays()

        return try {
            val session = synchronized(lock) {
                sessions[displayId] ?: createSession(typedThreadId, displayId).also {
                    sessions[displayId] = it
                }
            }
            try {
                session.requireHealthy()
            } catch (error: Exception) {
                synchronized(lock) {
                    if (sessions[displayId] === session) sessions.remove(displayId)
                }
                session.close()
                throw error
            }
            TermuxGraphicsEnvironment.Ready(
                displayId = displayId,
                owner = AgentDisplayWindowOwner.Thread(typedThreadId),
                variables = session.environment,
            )
        } catch (error: Exception) {
            TermuxGraphicsEnvironment.Failed(
                error.message ?: "Termux Wayland 会话建立失败",
            )
        }
    }

    override fun close() {
        val active = synchronized(lock) {
            sessions.values.toList().also { sessions.clear() }
        }
        active.forEach(Session::close)
    }

    private fun createSession(
        threadId: AgentViewportThreadId,
        displayId: AgentDisplayId,
    ): Session {
        prepareSessionRoot()
        requirePrerequisites()
        val rendering = renderingResolver.resolve()
        val proxy = when (
            val result = agentViewportViewModel.openBoundWaylandWireProxy(
                displayId,
                threadId,
                SESSION_READY_TIMEOUT_MILLIS,
            )
        ) {
            WaylandWireProxyResult.NoSession -> error(
                "Wayland 副屏在准备 Termux 图形环境前断开",
            )
            is WaylandWireProxyResult.Connected -> result.proxy
        }
        val relay = try {
            TermuxWaylandRelay.start(proxy.socketPath)
        } catch (error: Exception) {
            proxy.close()
            throw error
        }
        val windowEvents = try {
            TermuxX11WindowEventServer.start(displayId, agentViewportViewModel)
        } catch (error: Exception) {
            relay.close()
            proxy.close()
            throw error
        }
        val directory = "$SESSION_ROOT/${sessionKey(displayId)}"
        return try {
            val started = startTermuxSide(
                directory = directory,
                relay = relay,
                windowEvents = windowEvents,
                surfaceSize = proxy.surfaceSize,
            )
            check(started.displayNumber.toIntOrNull() != null) {
                "Xwayland 没有返回合法 display 编号：${started.displayNumber}"
            }
            windowEvents.awaitConnected(WINDOW_EVENTS_READY_TIMEOUT_MILLIS)
            Session(
                directory = directory,
                environment = mapOf(
                    "XDG_RUNTIME_DIR" to directory,
                    "WAYLAND_DISPLAY" to WAYLAND_DISPLAY_NAME,
                    "DISPLAY" to ":${started.displayNumber}",
                ) + started.dbusSessionBusAddress?.let { address ->
                    mapOf("DBUS_SESSION_BUS_ADDRESS" to address)
                }.orEmpty() + rendering.variables,
                proxy = proxy,
                relay = relay,
                windowEvents = windowEvents,
                windowActivator = TermuxX11WindowActivator(
                    commandClient = commandClient,
                    display = ":${started.displayNumber}",
                ),
            ).also { session ->
                session.activationBinding = agentViewportViewModel.bindDisplayWindowActivator(
                    displayId = displayId,
                    activate = session.windowActivator::request,
                    activateAndWait = session.windowActivator::activateAndWait,
                )
            }
        } catch (error: Exception) {
            windowEvents.close()
            stopTermuxSide(directory)
            relay.close()
            proxy.close()
            throw error
        }
    }

    private fun requirePrerequisites() {
        val result = commandClient.execute(
            executable = TermuxEnvironmentPaths.SHELL,
            arguments = listOf(
                "-c",
                PREREQUISITE_SCRIPT,
                "infinity-termux-wayland-prerequisites",
                *REQUIRED_PROGRAMS.toTypedArray(),
            ),
            workingDirectory = TermuxEnvironmentPaths.HOME,
            timeoutSeconds = CONTROL_TIMEOUT_SECONDS,
        )
        checkComplete(result, "检查图形依赖")
        val missing = result.stdout.lineSequence().filter(String::isNotBlank).toList()
        check(missing.isEmpty()) {
                "Termux 缺少 Wayland 图形依赖：${missing.joinToString()}。" +
                    "请先执行 pkg install x11-repo && " +
                    "pkg install waypipe socat xwayland openbox xorg-xprop wmctrl"
        }
    }

    private fun prepareSessionRoot() {
        when (sessionRootLifecycle) {
            SessionRootLifecycle.Ready -> return
            SessionRootLifecycle.PendingCleanup -> Unit
        }
        val result = commandClient.execute(
            executable = TermuxEnvironmentPaths.SHELL,
            arguments = listOf(
                "-c",
                CLEANUP_SESSION_ROOT_SCRIPT,
                "infinity-termux-wayland-cleanup",
                SESSION_ROOT,
            ),
            workingDirectory = TermuxEnvironmentPaths.HOME,
            timeoutSeconds = CONTROL_TIMEOUT_SECONDS,
        )
        checkComplete(result, "清理孤儿图形会话")
        sessionRootLifecycle = SessionRootLifecycle.Ready
    }

    private fun startTermuxSide(
        directory: String,
        relay: TermuxWaylandRelay,
        windowEvents: TermuxX11WindowEventServer,
        surfaceSize: WaylandSurfaceSize,
    ): StartedTermuxSession {
        val helper = """#!/data/data/com.termux/files/usr/bin/bash
set -eu
# 先在真实 TCP 连接上完成认证，再把这个已认证连接交给 socat。
# 若在 socat 启动前直接写 stdout，token 会被写回 waypipe 协议流并破坏握手。
exec 3<>/dev/tcp/127.0.0.1/${relay.port}
printf '%s\n' '${relay.token}' >&3
exec ${TermuxEnvironmentPaths.PREFIX}/bin/socat STDIO FD:3
"""
        val helperBase64 = Base64.encodeToString(helper.toByteArray(), Base64.NO_WRAP)
        val openboxConfigBase64 = Base64.encodeToString(
            OPENBOX_CONFIG.toByteArray(),
            Base64.NO_WRAP,
        )
        val windowMonitorBase64 = Base64.encodeToString(
            TermuxX11WindowMonitorScript.source.toByteArray(),
            Base64.NO_WRAP,
        )
        val result = commandClient.execute(
            executable = TermuxEnvironmentPaths.SHELL,
            arguments = listOf(
                "-c",
                START_SESSION_SCRIPT,
                "infinity-termux-wayland-start",
                directory,
                helperBase64,
                openboxConfigBase64,
                windowMonitorBase64,
                WAYLAND_DISPLAY_NAME,
                "${surfaceSize.width}x${surfaceSize.height}",
                windowEvents.port.toString(),
                windowEvents.token,
            ),
            workingDirectory = TermuxEnvironmentPaths.HOME,
            timeoutSeconds = SESSION_START_TIMEOUT_SECONDS,
        )
        checkComplete(result, "启动 Wayland 图形会话")
        val fields = result.stdout.trim().split('|', limit = 2)
        return StartedTermuxSession(
            displayNumber = fields.firstOrNull().orEmpty(),
            dbusSessionBusAddress = fields.getOrNull(1)?.takeIf(String::isNotBlank),
        )
    }

    private fun stopTermuxSide(directory: String) {
        try {
            val result = commandClient.execute(
                executable = TermuxEnvironmentPaths.SHELL,
                arguments = listOf(
                    "-c",
                    STOP_SESSION_SCRIPT,
                    "infinity-termux-wayland-stop",
                    directory,
                ),
                workingDirectory = TermuxEnvironmentPaths.HOME,
                timeoutSeconds = CONTROL_TIMEOUT_SECONDS,
            )
            checkComplete(result, "停止 Wayland 图形会话")
        } catch (error: Exception) {
            Log.w(TAG, "Termux Wayland 图形会话清理失败 type=${error.javaClass.simpleName}")
        }
    }

    private fun checkComplete(result: TermuxCommandResult, operation: String) {
        check(!result.stdoutTruncated && !result.stderrTruncated) {
            "Termux $operation 输出被截断"
        }
        check(result.exitCode == 0) {
            val detail = result.stderr.trim().ifEmpty { "退出码 ${result.exitCode}" }
            "Termux $operation 失败：$detail"
        }
    }

    private fun closeInactiveDisplays() {
        val activeDisplayIds = agentViewportViewModel.state.value.waylandDisplays.keys
        val removed = synchronized(lock) {
            val inactiveIds = sessions.keys - activeDisplayIds
            inactiveIds.mapNotNull(sessions::remove)
        }
        removed.forEach(Session::close)
    }

    private fun sessionKey(displayId: AgentDisplayId): String =
        MessageDigest.getInstance("SHA-256")
            .digest(displayId.stableValue.toByteArray())
            .take(12)
            .joinToString(separator = "") { byte -> "%02x".format(byte) }

    private inner class Session(
        val directory: String,
        val environment: Map<String, String>,
        val proxy: WaylandWireProxy,
        val relay: TermuxWaylandRelay,
        val windowEvents: TermuxX11WindowEventServer,
        val windowActivator: TermuxX11WindowActivator,
    ) : AutoCloseable {
        var activationBinding: AutoCloseable? = null

        fun requireHealthy() {
            windowEvents.requireHealthy()
            val result = commandClient.execute(
                executable = TermuxEnvironmentPaths.SHELL,
                arguments = listOf(
                    "-c",
                    SESSION_HEALTH_CHECK_SCRIPT,
                    "infinity-termux-wayland-health",
                    directory,
                ),
                workingDirectory = TermuxEnvironmentPaths.HOME,
                timeoutSeconds = SESSION_HEALTH_TIMEOUT_SECONDS,
            )
            checkComplete(result, "检查 Wayland 图形会话")
        }

        override fun close() {
            activationBinding?.close()
            activationBinding = null
            windowActivator.close()
            windowEvents.close()
            stopTermuxSide(directory)
            relay.close()
            proxy.close()
        }
    }

    private data class StartedTermuxSession(
        val displayNumber: String,
        val dbusSessionBusAddress: String?,
    )

    private sealed interface SessionRootLifecycle {
        data object PendingCleanup : SessionRootLifecycle

        data object Ready : SessionRootLifecycle
    }

    private companion object {
        const val TAG = "TermuxWaylandSession"
        const val CONTROL_TIMEOUT_SECONDS = 20L
        const val SESSION_START_TIMEOUT_SECONDS = 30L
        const val SESSION_HEALTH_TIMEOUT_SECONDS = 5L
        const val SESSION_READY_TIMEOUT_MILLIS = 5_000L
        const val WINDOW_EVENTS_READY_TIMEOUT_MILLIS = 5_000L
        const val SESSION_ROOT = "${TermuxEnvironmentPaths.TMPDIR}/infinity-wayland"
        const val WAYLAND_DISPLAY_NAME = "wayland-infinity"
        val REQUIRED_PROGRAMS = listOf(
            "waypipe",
            "socat",
            "setsid",
            "Xwayland",
            "openbox",
            "xprop",
            "wmctrl",
            "timeout",
        )
        val OPENBOX_CONFIG = """
            <?xml version="1.0" encoding="UTF-8"?>
            <openbox_config xmlns="http://openbox.org/3.4/rc">
              <applications>
                <!-- 副屏是一块单应用画布；普通 X11 窗口应占满画布，不显示桌面窗口装饰。 -->
                <application type="normal">
                  <decor>no</decor>
                  <focus>yes</focus>
                  <fullscreen>yes</fullscreen>
                </application>
              </applications>
            </openbox_config>
        """.trimIndent()
        val PREREQUISITE_SCRIPT = """
            for program in "${'$'}@"; do
                command -v "${'$'}program" >/dev/null 2>&1 || printf '%s\n' "${'$'}program"
            done
        """.trimIndent()
        /**
         * Xwayland 退出后，窗口监控脚本可能仍然存活，不能只用事件通道判断会话健康。
         * 同时验证会话进程、窗口管理器和 X11 根窗口，避免把僵尸图形会话继续交给命令。
         */
        val SESSION_HEALTH_CHECK_SCRIPT = """
            set -eu
            directory=${'$'}1
            if test -s "${'$'}directory/session.exit"; then
                printf '%s\n' '图形会话退出原因：' >&2
                cat "${'$'}directory/session.exit" >&2
                exit 1
            fi
            for pid_file in session.pid openbox.pid; do
                test -s "${'$'}directory/${'$'}pid_file" || {
                    printf '%s\n' "缺少 ${'$'}pid_file" >&2
                    exit 1
                }
                pid=${'$'}(cat "${'$'}directory/${'$'}pid_file")
                case "${'$'}pid" in
                    ''|*[!0-9]*)
                        printf '%s\n' "${'$'}pid_file 不是合法进程 ID" >&2
                        exit 1
                        ;;
                esac
                test -r "/proc/${'$'}pid/cmdline" || {
                    printf '%s\n' "${'$'}pid_file 对应进程已退出" >&2
                    exit 1
                }
                process_command=${'$'}(tr '\000' ' ' < "/proc/${'$'}pid/cmdline")
                case "${'$'}process_command" in
                    *"${'$'}directory"*) ;;
                    *)
                        printf '%s\n' "${'$'}pid_file 对应进程不属于当前会话" >&2
                        exit 1
                        ;;
                esac
            done
            display_number=${'$'}(cat "${'$'}directory/x-display")
            test -n "${'$'}display_number" || {
                printf '%s\n' "Xwayland display 编号为空" >&2
                exit 1
            }
            timeout 3s env DISPLAY=":${'$'}display_number" \
                xprop -root _NET_SUPPORTING_WM_CHECK >/dev/null
        """.trimIndent()
        val STOP_DIRECTORY_FUNCTION = """
            terminate_if_owned() {
                pid_file=${'$'}1
                mode=${'$'}2
                test -s "${'$'}pid_file" || return 0
                pid=${'$'}(cat "${'$'}pid_file")
                case "${'$'}pid" in
                    ''|*[!0-9]*) return 0 ;;
                esac
                test -r "/proc/${'$'}pid/cmdline" || return 0
                process_command=${'$'}(tr '\000' ' ' < "/proc/${'$'}pid/cmdline")
                if test "${'$'}mode" = dbus; then
                    case "${'$'}process_command" in
                        *dbus-daemon*) ;;
                        *) return 0 ;;
                    esac
                else
                    case "${'$'}process_command" in
                        *"${'$'}directory"*) ;;
                        *) return 0 ;;
                    esac
                fi
                target=${'$'}pid
                test "${'$'}mode" = group && target="-${'$'}pid"
                kill -TERM -- "${'$'}target" 2>/dev/null || true
                count=0
                while kill -0 "${'$'}pid" 2>/dev/null; do
                    count=${'$'}((count + 1))
                    test "${'$'}count" -lt 20 || break
                    sleep 0.05
                done
                kill -KILL -- "${'$'}target" 2>/dev/null || true
            }

            stop_directory() {
                directory=${'$'}1
                terminate_if_owned "${'$'}directory/window-monitor.pid" group
                terminate_if_owned "${'$'}directory/openbox.pid" process
                terminate_if_owned "${'$'}directory/session.pid" group
                terminate_if_owned "${'$'}directory/dbus.pid" dbus
                terminate_if_owned "${'$'}directory/socat.pid" process
                rm -rf -- "${'$'}directory"
            }
        """.trimIndent()
        val CLEANUP_SESSION_ROOT_SCRIPT = """
            set -eu
            root=${'$'}1
            mkdir -p -- "${'$'}root"
            $STOP_DIRECTORY_FUNCTION
            for directory in "${'$'}root"/*; do
                test -d "${'$'}directory" || continue
                stop_directory "${'$'}directory"
            done
        """.trimIndent()
        val START_SESSION_SCRIPT = """
            set -eu
            directory=${'$'}1
            helper_base64=${'$'}2
            openbox_config_base64=${'$'}3
            window_monitor_base64=${'$'}4
            wayland_display=${'$'}5
            geometry=${'$'}6
            window_event_port=${'$'}7
            window_event_token=${'$'}8
            rm -rf -- "${'$'}directory"
            mkdir -p -- "${'$'}directory"
            chmod 700 "${'$'}directory"
            dbus_address=''
            if command -v dbus-launch >/dev/null 2>&1 && \
                test -x "${'$'}PREFIX/libexec/at-spi-bus-launcher"; then
                eval "${'$'}(dbus-launch --sh-syntax)"
                dbus_address="${'$'}DBUS_SESSION_BUS_ADDRESS"
                printf '%s\n' "${'$'}DBUS_SESSION_BUS_PID" > "${'$'}directory/dbus.pid"
            fi
            printf '%s' "${'$'}helper_base64" | base64 -d > "${'$'}directory/relay.sh"
            chmod 700 "${'$'}directory/relay.sh"
            printf '%s' "${'$'}openbox_config_base64" | base64 -d > "${'$'}directory/openbox.xml"
            printf '%s' "${'$'}window_monitor_base64" | base64 -d \
                > "${'$'}directory/window-monitor.sh"
            chmod 700 "${'$'}directory/window-monitor.sh"
            socat UNIX-LISTEN:"${'$'}directory/wire.sock",reuseaddr,fork EXEC:"${'$'}directory/relay.sh" \
                >"${'$'}directory/socat.log" 2>&1 &
            printf '%s\n' "${'$'}!" > "${'$'}directory/socat.pid"
            count=0
            while [ ! -S "${'$'}directory/wire.sock" ]; do
                count=${'$'}((count + 1))
                [ "${'$'}count" -lt 200 ] || { cat "${'$'}directory/socat.log" >&2; exit 1; }
                sleep 0.02
            done
            # rootless Xwayland 要求宿主合成器同时实现 XWM。副屏当前承载一套远端
            # X11 桌面，因此使用 rootful fullscreen，把整个 display 作为单个
            # Wayland surface 转发；具体运行什么图形应用不属于此会话层的职责。
            XDG_RUNTIME_DIR="${'$'}directory" setsid sh -c '
                pid_file=${'$'}1
                status_file=${'$'}2
                shift 2
                printf "%s\n" "${'$'}${'$'}" > "${'$'}pid_file"
                record_signal() {
                    signal=${'$'}1
                    printf "signal:%s\n" "${'$'}signal" > "${'$'}status_file"
                    exit 128
                }
                trap "record_signal TERM" TERM
                trap "record_signal INT" INT
                trap "record_signal HUP" HUP
                "${'$'}@"
                status=${'$'}?
                printf "exit:%s\n" "${'$'}status" > "${'$'}status_file"
                exit "${'$'}status"
            ' infinity-termux-wayland-session "${'$'}directory/session.pid" \
                "${'$'}directory/session.exit" \
                waypipe --oneshot --no-gpu --compress none \
                --socket "${'$'}directory/wire.sock" --display "${'$'}wayland_display" \
                server -- Xwayland -displayfd 3 -geometry "${'$'}geometry" \
                -fullscreen -nolisten tcp -noreset -ac \
                3>"${'$'}directory/x-display" >"${'$'}directory/waypipe.log" 2>&1 &
            count=0
            while [ ! -s "${'$'}directory/x-display" ]; do
                count=${'$'}((count + 1))
                [ "${'$'}count" -lt 300 ] || { cat "${'$'}directory/waypipe.log" >&2; exit 1; }
                sleep 0.02
            done
            display_number=${'$'}(cat "${'$'}directory/x-display")
            DISPLAY=":${'$'}display_number" openbox --sm-disable \
                --config-file "${'$'}directory/openbox.xml" \
                >"${'$'}directory/openbox.log" 2>&1 &
            printf '%s\n' "${'$'}!" > "${'$'}directory/openbox.pid"
            # 只在 EWMH 根窗口属性出现后才把 DISPLAY 交给调用方，避免首个窗口
            # 抢在窗口管理器前映射，从而停留在 Xwayland 默认尺寸。
            count=0
            until DISPLAY=":${'$'}display_number" xprop -root _NET_SUPPORTING_WM_CHECK \
                2>/dev/null | grep -q '_NET_SUPPORTING_WM_CHECK(WINDOW)'; do
                openbox_pid=${'$'}(cat "${'$'}directory/openbox.pid")
                kill -0 "${'$'}openbox_pid" 2>/dev/null || {
                    cat "${'$'}directory/openbox.log" >&2
                    exit 1
                }
                count=${'$'}((count + 1))
                [ "${'$'}count" -lt 300 ] || {
                    cat "${'$'}directory/openbox.log" >&2
                    exit 1
                }
                sleep 0.02
            done
            setsid "${'$'}directory/window-monitor.sh" \
                "${'$'}window_event_port" "${'$'}window_event_token" \
                ":${'$'}display_number" "${'$'}directory/window-snapshot" \
                >"${'$'}directory/window-monitor.log" 2>&1 &
            printf '%s\n' "${'$'}!" > "${'$'}directory/window-monitor.pid"
            printf '%s|%s\n' "${'$'}display_number" "${'$'}dbus_address"
        """.trimIndent()
        val STOP_SESSION_SCRIPT = """
            set -eu
            directory=${'$'}1
            $STOP_DIRECTORY_FUNCTION
            stop_directory "${'$'}directory"
        """.trimIndent()
    }
}
