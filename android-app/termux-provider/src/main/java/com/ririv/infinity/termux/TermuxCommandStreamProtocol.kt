package com.ririv.infinity.termux

import java.util.Base64

/** 定义 Infinity 与 Termux 内部命令包装器之间的增量输出协议。 */
internal object TermuxCommandStreamProtocol {
    const val MAX_CHUNK_BYTES = 24 * 1024

    val startScript =
        """
        set -eu
        run_dir=${'$'}1
        shift
        umask 077
        rm -rf -- "${'$'}run_dir"
        mkdir -p -- "${'$'}run_dir"
        : > "${'$'}run_dir/stdout"
        : > "${'$'}run_dir/stderr"
        (
            trap '' HUP
            set +e
            "${'$'}@"
            exit_code=${'$'}?
            printf '%s\n' "${'$'}exit_code" > "${'$'}run_dir/exit.tmp"
            mv -- "${'$'}run_dir/exit.tmp" "${'$'}run_dir/exit"
        ) > "${'$'}run_dir/stdout" 2> "${'$'}run_dir/stderr" < /dev/null &
        printf '%s\n' "${'$'}!" > "${'$'}run_dir/pid"
        """.trimIndent()

    val pollScript =
        """
        set -eu
        run_dir=${'$'}1
        stdout_offset=${'$'}2
        stderr_offset=${'$'}3
        chunk_limit=${'$'}4
        stdout_file="${'$'}run_dir/stdout"
        stderr_file="${'$'}run_dir/stderr"

        test -d "${'$'}run_dir"
        test -f "${'$'}stdout_file"
        test -f "${'$'}stderr_file"

        stdout_size=${'$'}(wc -c < "${'$'}stdout_file")
        stderr_size=${'$'}(wc -c < "${'$'}stderr_file")
        test "${'$'}stdout_offset" -le "${'$'}stdout_size"
        test "${'$'}stderr_offset" -le "${'$'}stderr_size"

        stdout_count=${'$'}((stdout_size - stdout_offset))
        stderr_count=${'$'}((stderr_size - stderr_offset))
        test "${'$'}stdout_count" -le "${'$'}chunk_limit" || stdout_count=${'$'}chunk_limit
        test "${'$'}stderr_count" -le "${'$'}chunk_limit" || stderr_count=${'$'}chunk_limit
        stdout_next=${'$'}((stdout_offset + stdout_count))
        stderr_next=${'$'}((stderr_offset + stderr_count))

        encode_chunk() {
            file=${'$'}1
            offset=${'$'}2
            count=${'$'}3
            if test "${'$'}count" -gt 0; then
                first=${'$'}((offset + 1))
                tail -c "+${'$'}first" "${'$'}file" | head -c "${'$'}count" | base64 -w 0
            fi
        }

        stdout_chunk=${'$'}(encode_chunk "${'$'}stdout_file" "${'$'}stdout_offset" "${'$'}stdout_count")
        stderr_chunk=${'$'}(encode_chunk "${'$'}stderr_file" "${'$'}stderr_offset" "${'$'}stderr_count")

        state=running
        exit_code=
        if test -f "${'$'}run_dir/exit"; then
            if test "${'$'}stdout_next" -eq "${'$'}stdout_size" && test "${'$'}stderr_next" -eq "${'$'}stderr_size"; then
                state=completed
                exit_code=${'$'}(cat "${'$'}run_dir/exit")
            fi
        else
            pid=${'$'}(cat "${'$'}run_dir/pid")
            if ! kill -0 "${'$'}pid" 2>/dev/null; then
                state=orphaned
            fi
        fi

        printf '%s\n%s\n%s\n%s\n%s\n' \
            'INFINITY_TERMUX_STREAM' \
            "${'$'}state" \
            "${'$'}exit_code" \
            "${'$'}stdout_chunk" \
            "${'$'}stderr_chunk"
        """.trimIndent()

    fun parsePollOutput(output: String): TermuxCommandPollOutcome {
        val lines = output.split('\n')
        require(lines.size >= FIELD_COUNT && lines[0] == MAGIC) {
            "Termux 增量输出协议头无效"
        }
        val stdout = decodeChunk(lines[3], "stdout")
        val stderr = decodeChunk(lines[4], "stderr")
        return when (lines[1]) {
            "running" -> {
                require(lines[2].isEmpty()) { "运行中的 Termux 命令不应包含退出码" }
                TermuxCommandPollOutcome.Running(stdout, stderr)
            }
            "completed" -> {
                val exitCode = requireNotNull(lines[2].toIntOrNull()) {
                    "Termux 命令退出码无效：${lines[2]}"
                }
                TermuxCommandPollOutcome.Completed(stdout, stderr, exitCode)
            }
            "orphaned" -> TermuxCommandPollOutcome.Failed(
                "Termux 命令进程已结束，但没有写入退出状态",
            )
            else -> error("未知的 Termux 增量输出状态：${lines[1]}")
        }
    }

    private fun decodeChunk(value: String, stream: String): ByteArray =
        try {
            Base64.getDecoder().decode(value)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("Termux $stream 增量数据不是合法 Base64", error)
        }

    private const val MAGIC = "INFINITY_TERMUX_STREAM"
    private const val FIELD_COUNT = 5
}
