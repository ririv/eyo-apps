package com.ririv.infinity.browser

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import androidx.compose.ui.geometry.Offset
import com.ririv.infinity.agentviewport.AgentBrowserWindowAction
import com.ririv.infinity.agentviewport.AgentBrowserWindowGesture
import com.ririv.infinity.agentviewport.AgentBrowserWindowProjection
import com.ririv.infinity.agentviewport.AgentBrowserWindowTask
import com.ririv.infinity.agentviewport.AgentBrowserWindowTransition
import com.ririv.infinity.agentviewport.AgentViewportLayout
import com.ririv.infinity.agentviewport.AgentViewportThreadId
import com.ririv.infinity.agentviewport.AgentWindowCorner
import com.ririv.infinity.agentviewport.BrowserViewportZoomDirection

internal fun AgentBrowserWindowProjection.encode(): Bundle = Bundle().apply {
    putParcelable("frame", frame)
    putInt("surfaceColor", surfaceColor)
    putParcelable("safeFrame", safeFrame)
    putParcelable("grip", grip)
    putString("layout", layout.name)
    putBundle("toolbar", toolbar?.toBrowserProjection())
    putBoolean("interactive", interactive)
    putString("thread", threadId.value)
    putString("focused", focused)
    when (val active = gesture) {
        AgentBrowserWindowGesture.MovingPreview -> putString("gesture", "movePreview")
        is AgentBrowserWindowGesture.Resizing -> {
            putString("gesture", "resize")
            putString("resizeCorner", active.corner.name)
        }
        null -> Unit
    }
    putBoolean("previewOnly", previewOnly)
    transition?.let {
        putString("transition", it.direction.name)
        putParcelable("transitionFrom", it.from)
    }
    putParcelableArrayList("tasks", ArrayList(tasks.map { task ->
        Bundle().apply {
            putString("key", task.key)
            putString("kind", task.kind)
            putString("title", task.title)
            putParcelable("icon", task.icon)
        }
    }))
}

@Suppress("DEPRECATION")
internal fun Bundle.decodeBrowserWindowProjection(): AgentBrowserWindowProjection = AgentBrowserWindowProjection(
    checkNotNull(getParcelable<Rect>("frame")), getInt("surfaceColor"),
    checkNotNull(getParcelable<Rect>("safeFrame")),
    checkNotNull(getParcelable<Rect>("grip")), AgentViewportLayout.valueOf(checkNotNull(getString("layout"))),
    getBundle("toolbar")?.toBrowserAppearance(), getBoolean("interactive"),
    AgentViewportThreadId(checkNotNull(getString("thread"))),
    checkNotNull(getParcelableArrayList<Bundle>("tasks")).map { task ->
        AgentBrowserWindowTask(checkNotNull(task.getString("key")), checkNotNull(task.getString("kind")),
            checkNotNull(task.getString("title")), task.getParcelable<Bitmap>("icon"))
    }, getString("focused"), when (val active = getString("gesture")) {
        "movePreview" -> AgentBrowserWindowGesture.MovingPreview
        "resize" -> AgentBrowserWindowGesture.Resizing(AgentWindowCorner.valueOf(checkNotNull(getString("resizeCorner"))))
        null -> null
        else -> error("未知浏览器窗口手势：$active")
    }, getBoolean("previewOnly"),
    getString("transition")?.let {
        AgentBrowserWindowTransition(BrowserViewportZoomDirection.valueOf(it), checkNotNull(getParcelable<Rect>("transitionFrom")))
    },
)

internal fun AgentBrowserWindowAction.encode(): Bundle = Bundle().apply {
    fun point(value: Offset) { putFloat("x", value.x); putFloat("y", value.y) }
    val code = when (val action = this@encode) {
        is AgentBrowserWindowAction.SelectTask -> "select".also { putString("key", action.key) }
        is AgentBrowserWindowAction.Layout -> "layout".also { putString("layout", action.value.name) }
        AgentBrowserWindowAction.Close -> "close"
        is AgentBrowserWindowAction.DragStart -> "dragStart".also { point(action.position) }
        is AgentBrowserWindowAction.DragMove -> "dragMove".also { point(action.position) }
        AgentBrowserWindowAction.DragEnd -> "dragEnd"
        AgentBrowserWindowAction.CancelDrag -> "cancelDrag"
        is AgentBrowserWindowAction.ResizeStart -> "resizeStart".also { point(action.position); putString("corner", action.corner.name) }
        is AgentBrowserWindowAction.ResizeMove -> "resizeMove".also { point(action.position) }
        is AgentBrowserWindowAction.ResizeEnd -> "resizeEnd".also { putBoolean("confirmed", action.confirmed) }
        is AgentBrowserWindowAction.ResizeStep -> "resizeStep".also { putInt("direction", action.direction) }
        AgentBrowserWindowAction.ExpandPreview -> "expandPreview"
        is AgentBrowserWindowAction.Tip -> "tip".also { action.x?.let { putInt("tip", it) } }
    }
    putString("code", code)
}

internal fun Bundle.decodeBrowserWindowAction(): AgentBrowserWindowAction {
    fun point() = Offset(getFloat("x"), getFloat("y"))
    return when (val code = getString("code")) {
        "select" -> AgentBrowserWindowAction.SelectTask(checkNotNull(getString("key")))
        "layout" -> AgentBrowserWindowAction.Layout(AgentViewportLayout.valueOf(checkNotNull(getString("layout"))))
        "close" -> AgentBrowserWindowAction.Close
        "dragStart" -> AgentBrowserWindowAction.DragStart(point())
        "dragMove" -> AgentBrowserWindowAction.DragMove(point())
        "dragEnd" -> AgentBrowserWindowAction.DragEnd
        "cancelDrag" -> AgentBrowserWindowAction.CancelDrag
        "resizeStart" -> AgentBrowserWindowAction.ResizeStart(AgentWindowCorner.valueOf(checkNotNull(getString("corner"))), point())
        "resizeMove" -> AgentBrowserWindowAction.ResizeMove(point())
        "resizeEnd" -> AgentBrowserWindowAction.ResizeEnd(getBoolean("confirmed"))
        "resizeStep" -> AgentBrowserWindowAction.ResizeStep(getInt("direction"))
        "expandPreview" -> AgentBrowserWindowAction.ExpandPreview
        "tip" -> AgentBrowserWindowAction.Tip(getInt("tip").takeIf { containsKey("tip") })
        else -> error("未知浏览器窗口事件：$code")
    }
}
