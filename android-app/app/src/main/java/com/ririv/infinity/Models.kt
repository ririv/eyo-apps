package com.ririv.infinity

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class MessageRole { USER, AGENT, SYSTEM }

enum class MessageKind { NORMAL, TOOL, REASONING }

data class ChatMessage(
    val id: String,
    val role: MessageRole,
    val content: String,
    val isStreaming: Boolean = false,
    val reasoningContent: String? = null,
    val kind: MessageKind = MessageKind.NORMAL
)

data class LogMessage(val text: String, val timestamp: String = getCurrentTime())

data class PendingApproval(
    val id: String,
    val command: String
)

fun getCurrentTime(): String {
    return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
}
