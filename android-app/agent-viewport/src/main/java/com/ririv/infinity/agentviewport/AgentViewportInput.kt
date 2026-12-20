package com.ririv.infinity.agentviewport

/** Web 内容在全屏视口中的归一化交互区域。 */
data class AgentInputRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    init {
        require(left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite()) {
            "交互区域坐标必须是有限数值"
        }
        require(left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f) {
            "交互区域坐标必须位于 0 到 1"
        }
        require(left < right && top < bottom) { "交互区域必须具有正面积" }
    }

    fun contains(x: Float, y: Float): Boolean {
        return x >= left && x <= right && y >= top && y <= bottom
    }
}

/** Agent WebView 在副屏模式下的触摸接收策略。 */
sealed interface AgentInputPolicy {
    data object CaptureAll : AgentInputPolicy

    data class Regions(
        val values: List<AgentInputRegion>,
    ) : AgentInputPolicy
}

enum class AgentTouchTarget {
    AGENT,
    SECONDARY_SCREEN,
}

fun AgentInputPolicy.resolveTarget(x: Float, y: Float): AgentTouchTarget {
    return when (this) {
        AgentInputPolicy.CaptureAll -> AgentTouchTarget.AGENT
        is AgentInputPolicy.Regions -> if (values.any { it.contains(x, y) }) {
            AgentTouchTarget.AGENT
        } else {
            AgentTouchTarget.SECONDARY_SCREEN
        }
    }
}

/** 仅边缘交互区域需要阻止系统返回手势抢占。 */
fun AgentInputPolicy.edgeGestureExclusionRegions(): List<AgentInputRegion> {
    return when (this) {
        AgentInputPolicy.CaptureAll -> emptyList()
        is AgentInputPolicy.Regions -> values.filter { region ->
            region.left == 0f || region.right == 1f
        }
    }
}

/** 一段手势从按下到结束始终交给同一个目标。 */
class AgentTouchRoutingSession {
    private sealed interface State {
        data object Idle : State
        data class Routing(val target: AgentTouchTarget) : State
        data object Suppressed : State
    }

    private var state: State = State.Idle

    val target: AgentTouchTarget?
        get() = (state as? State.Routing)?.target

    fun begin(
        policy: AgentInputPolicy,
        x: Float,
        y: Float,
        isTargetAvailable: (AgentTouchTarget) -> Boolean = { true },
    ): AgentTouchTarget? {
        check(state is State.Idle) { "已有未结束的触摸路由" }
        val target = policy.resolveTarget(x, y)
        state = if (isTargetAvailable(target)) {
            State.Routing(target)
        } else {
            State.Suppressed
        }
        return this.target
    }

    fun end() {
        state = State.Idle
    }
}
