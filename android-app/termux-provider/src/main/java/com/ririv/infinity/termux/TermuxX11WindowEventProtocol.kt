package com.ririv.infinity.termux

import java.io.BufferedReader
import java.util.Base64

internal data class TermuxX11WindowEvent(
    val windowId: Long,
    val platformPid: Int,
    val ownerThreadId: String,
    val processId: String,
    val title: String,
)

/** Defines the event stream emitted by the display-scoped X11 window monitor. */
internal object TermuxX11WindowEventProtocol {
    const val OWNER_ENVIRONMENT_VARIABLE = "INFINITY_AGENT_WINDOW_OWNER"
    const val PROCESS_ENVIRONMENT_VARIABLE = "INFINITY_AGENT_WINDOW_PROCESS"

    fun encodeIdentity(value: String): String =
        Base64.getEncoder().withoutPadding().encodeToString(value.toByteArray())

    fun readSnapshot(reader: BufferedReader): List<TermuxX11WindowEvent>? {
        val magic = reader.readLine() ?: return null
        require(magic == MAGIC) { "Termux X11 窗口事件协议头无效" }
        val count = requireNotNull(reader.readLine()?.toIntOrNull()) {
            "Termux X11 窗口事件数量无效"
        }
        require(count >= 0) { "Termux X11 窗口事件数量不能为负数" }
        return List(count) {
            parseRecord(requireNotNull(reader.readLine()) { "Termux X11 窗口事件提前结束" })
        }
    }

    private fun parseRecord(line: String): TermuxX11WindowEvent {
        val fields = line.split('\t', limit = FIELD_COUNT)
        require(fields.size == FIELD_COUNT) { "Termux X11 窗口事件字段数量无效" }
        return TermuxX11WindowEvent(
            windowId = requireNotNull(fields[0].removePrefix("0x").toLongOrNull(16)) {
                "Termux X11 窗口 ID 无效：${fields[0]}"
            },
            platformPid = requireNotNull(fields[1].toIntOrNull()) {
                "Termux X11 窗口 PID 无效：${fields[1]}"
            },
            ownerThreadId = decodeIdentity(fields[2], "窗口所有者"),
            processId = decodeIdentity(fields[3], "窗口进程"),
            title = decodeIdentity(fields[4], "窗口标题"),
        )
    }

    private fun decodeIdentity(value: String, field: String): String = try {
        Base64.getDecoder().decode(value).toString(Charsets.UTF_8)
    } catch (error: IllegalArgumentException) {
        throw IllegalArgumentException("Termux X11 $field 不是合法 Base64", error)
    }

    const val MAGIC = "INFINITY_X11_WINDOW_SNAPSHOT"
    private const val FIELD_COUNT = 5
}
