package com.ririv.infinity.agentviewport

import android.graphics.Bitmap

enum class AgentVncAuthentication { AUTO, MAC_ACCOUNT, VNC_PASSWORD }

sealed interface AgentVncRoute {
    data object Direct : AgentVncRoute
    data class Ssh(val environmentId: String) : AgentVncRoute {
        init { require(environmentId.isNotBlank()) }
    }
}

data class AgentVncTarget(
    val host: String,
    val port: Int,
    val authentication: AgentVncAuthentication,
    val route: AgentVncRoute = AgentVncRoute.Direct,
) {
    init {
        require(host.isNotEmpty() && host.length <= 253 && host.all { it.isLetterOrDigit() || it in ".-_:%" }) {
            "VNC 主机必须是地址或主机名"
        }
        require(port in 1..65535) { "VNC 端口必须在 1 到 65535 之间" }
    }
}

sealed interface AgentVncStatus {
    data object NotRequested : AgentVncStatus
    data object AwaitingApproval : AgentVncStatus
    data object Connecting : AgentVncStatus
    data class Connected(val geometry: AgentVncGeometry) : AgentVncStatus
    data class Failed(val message: String) : AgentVncStatus
}

data class AgentVncGeometry(val id: String, val width: Int, val height: Int)

/** The caller owns the snapshot bitmap and must recycle it after encoding. */
data class AgentVncSnapshot(val geometry: AgentVncGeometry, val bitmap: Bitmap)

data class AgentVncPoint(val x: Float, val y: Float) {
    init {
        require(x in 0f..1f && y in 0f..1f) { "VNC 坐标必须在 0 到 1 之间" }
    }
}

enum class AgentVncButton(internal val mask: Int) { LEFT(1), MIDDLE(2), RIGHT(4) }

sealed interface AgentVncInput {
    sealed interface Pointer : AgentVncInput { val geometryId: String }

    data class Tap(
        override val geometryId: String,
        val point: AgentVncPoint,
        val button: AgentVncButton,
    ) : Pointer

    data class Drag(
        override val geometryId: String,
        val from: AgentVncPoint,
        val to: AgentVncPoint,
        val durationMs: Int,
    ) : Pointer {
        init { require(durationMs in 1..5000) { "拖动时间必须在 1 到 5000 毫秒之间" } }
    }

    data class Scroll(
        override val geometryId: String,
        val point: AgentVncPoint,
        val steps: Int,
    ) : Pointer {
        init { require(steps in -12..12 && steps != 0) { "滚动步数须为非零且最多 12 步" } }
    }

    data class Key(val keysym: Int) : AgentVncInput {
        init { require(keysym > 0) { "VNC 键值必须是正整数" } }
    }

    data class Text(val text: String) : AgentVncInput {
        init { require(text.isNotEmpty() && text.length <= 4096) { "VNC 文本长度须在 1 到 4096 之间" } }
    }
}
