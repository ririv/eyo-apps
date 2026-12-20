package com.ririv.infinity.phonecontrol

import com.ririv.infinity.androidprivilege.PrimaryScreenGeometry
import com.ririv.infinity.virtualdisplay.AndroidControlFailure
import com.ririv.infinity.virtualdisplay.AndroidControlFailure.Reason.SCREENSHOT_REQUIRED
import java.util.UUID

internal sealed interface GuidanceAnchor {
    data class Window(val windowId: Int, val revision: Long) : GuidanceAnchor
    data class Task(val id: Int, val component: String) : GuidanceAnchor
}

/** 只允许发起观察的会话在原权限版本和连接上复用这个坐标系。 */
internal class PrimaryScreenObservation {
    data class Scope(val threadId: String, val revision: Long, val connection: Any)

    sealed interface Target {
        val geometry: PrimaryScreenGeometry
        data class Screenshot(override val geometry: PrimaryScreenGeometry) : Target
        data class UiTree(override val geometry: PrimaryScreenGeometry, val windowId: Int) : Target
    }

    private data class Captured(val id: String, val scope: Scope, val target: Target, val guidance: GuidanceAnchor?)

    private var captured: Captured? = null

    fun clear() {
        captured = null
    }

    fun record(scope: Scope, target: Target, guidance: GuidanceAnchor? = null): String =
        UUID.randomUUID().toString().also { id -> captured = Captured(id, scope, target, guidance) }

    fun requireTarget(scope: Scope, requestedId: () -> String): Target = requireCapture(scope, requestedId).target

    fun requireGuidance(scope: Scope, id: String): Pair<PrimaryScreenGeometry, GuidanceAnchor> {
        val capture = requireCapture(scope) { id }
        val anchor = capture.guidance ?: throw AndroidControlFailure(SCREENSHOT_REQUIRED,
            "当前画面不能用作标注依据，请在普通应用页面重新截图或读取控件树")
        return capture.target.geometry to anchor
    }

    private fun requireCapture(scope: Scope, requestedId: () -> String): Captured {
        val current = captured ?: throw AndroidControlFailure(SCREENSHOT_REQUIRED, "请先截取手机主屏或读取控件树")
        if (current.id != requestedId() || current.scope != scope)
            throw AndroidControlFailure(SCREENSHOT_REQUIRED, "主屏观察已失效，请重新截图或读取控件树")
        return current
    }
}
