package com.ririv.infinity.termux

/** Event-driven X11 inventory producer executed inside the Termux process. */
internal object TermuxX11WindowMonitorScript {
    val source = """
        #!${TermuxEnvironmentPaths.PREFIX}/bin/bash
        set -eu
        port=${'$'}1
        token=${'$'}2
        display=${'$'}3
        snapshot_file=${'$'}4
        export DISPLAY="${'$'}display"

        exec 3<>/dev/tcp/127.0.0.1/"${'$'}port"
        printf '%s\n' "${'$'}token" >&3

        environment_value() {
            pid=${'$'}1
            name=${'$'}2
            # GUI 启动器经常会 fork/exec 一个真正创建窗口的子进程，
            # 子进程可能清理自己的环境。沿父进程链查找 Infinity 注入的身份，
            # 避免窗口已经存在但无法归属到当前会话。
            attempts=0
            while test "${'$'}pid" -gt 1 && test "${'$'}attempts" -lt 16; do
                value=${'$'}(tr '\000' '\n' < "/proc/${'$'}pid/environ" 2>/dev/null \
                    | sed -n "s/^${'$'}{name}=//p" \
                    | head -n 1)
                if test -n "${'$'}value"; then
                    printf '%s' "${'$'}value"
                    return 0
                fi
                parent=${'$'}(awk '{ print ${'$'}4 }' "/proc/${'$'}pid/stat" 2>/dev/null || true)
                test -n "${'$'}parent" || break
                test "${'$'}parent" != "${'$'}pid" || break
                pid=${'$'}parent
                attempts=${'$'}((attempts + 1))
            done
        }

        emit_snapshot() {
            temporary="${'$'}snapshot_file.tmp"
            : > "${'$'}temporary"
            # Xwayland/openbox 某些窗口不会稳定维护 _NET_CLIENT_LIST。
            # wmctrl 通过同一套 EWMH 查询直接返回窗口 ID 和 _NET_WM_PID，
            # 避免窗口已经存在但窗口快照为空。
            {
                wmctrl -l -p 2>/dev/null \
                    | awk 'NF >= 3 { print $1 "\t" $3 }'
                # wmctrl 可能过滤掉没有标题的客户端；补充根窗口的 EWMH 列表，
                # 后续仍通过 xprop 读取 PID 和标题。
                xprop -root _NET_CLIENT_LIST_STACKING 2>/dev/null \
                    | grep -o '0x[0-9A-Fa-f]\+' \
                    | while IFS= read -r window_id; do
                        printf '%s\t%s\n' "${'$'}window_id" ''
                    done
            } | awk -F '\t' '
                    # 两个来源可能同时包含同一窗口；按窗口 ID 合并，优先保留
                    # wmctrl 已提供的非空 PID，不能按整行去重后重复上报。
                    {
                        window_id = tolower($1)
                        sub(/^0x0+/, "0x", window_id)
                        if (!(window_id in seen) || $2 != "") pid[window_id] = $2
                        seen[window_id] = 1
                    }
                    END {
                        for (window_id in seen) {
                            printf "%s\t%s\n", window_id, pid[window_id]
                        }
                    }
                ' \
                | while IFS='	' read -r window_id window_pid; do
                    properties=${'$'}(xprop -id "${'$'}window_id" \
                        _NET_WM_PID _NET_WM_NAME WM_NAME 2>/dev/null || true)
                    if test -z "${'$'}window_pid"; then
                        window_pid=${'$'}(printf '%s\n' "${'$'}properties" \
                            | sed -n 's/^_NET_WM_PID(CARDINAL) = \([0-9][0-9]*\)${'$'}/\1/p' \
                            | head -n 1)
                    fi
                    test -n "${'$'}window_pid" || continue
                    owner=${'$'}(environment_value "${'$'}window_pid" \
                        '${TermuxX11WindowEventProtocol.OWNER_ENVIRONMENT_VARIABLE}')
                    process=${'$'}(environment_value "${'$'}window_pid" \
                        '${TermuxX11WindowEventProtocol.PROCESS_ENVIRONMENT_VARIABLE}')
                    test -n "${'$'}owner" || continue
                    test -n "${'$'}process" || continue
                    title=${'$'}(printf '%s\n' "${'$'}properties" \
                        | sed -n 's/^_NET_WM_NAME([^)]*) = "\(.*\)"${'$'}/\1/p' \
                        | head -n 1)
                    if test -z "${'$'}title"; then
                        title=${'$'}(printf '%s\n' "${'$'}properties" \
                            | sed -n 's/^WM_NAME([^)]*) = "\(.*\)"${'$'}/\1/p' \
                            | head -n 1)
                    fi
                    title_base64=${'$'}(printf '%s' "${'$'}title" | base64 -w 0)
                    printf '%s\t%s\t%s\t%s\t%s\n' \
                        "${'$'}window_id" "${'$'}window_pid" "${'$'}owner" \
                        "${'$'}process" "${'$'}title_base64" >> "${'$'}temporary"
                done
            printf '%s\n' '${TermuxX11WindowEventProtocol.MAGIC}' >&3
            wc -l < "${'$'}temporary" | tr -d ' ' >&3
            cat "${'$'}temporary" >&3
            rm -f -- "${'$'}temporary"
        }

        # Xwayland/openbox 不保证每个窗口都触发 _NET_CLIENT_LIST 事件（无标题
        # 的 X11 客户端尤其常见），因此不能只依赖 xprop -spy。低频刷新只负责
        # 发现窗口和清理已关闭窗口，事件通道仍保持同一份完整快照协议。
        while :; do
            emit_snapshot
            sleep 1
        done
    """.trimIndent()
}
