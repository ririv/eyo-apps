package com.ririv.infinity.displaypane

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.TextView
import com.ririv.infinity.browserdriver.BrowserNativeWindows
import com.ririv.infinity.browserdriver.NativeWindowInfo
import com.ririv.infinity.browserdriver.NativeWindowObservation
import java.util.IdentityHashMap
import java.util.UUID

/** 通过内容 Context 身份限定归属，绝不把主聊天或其它会话窗口混入浏览器观察。 */
internal class BrowserOwnedWindows(private val ownsContext: (Context) -> Boolean,
    private val onTap: (x: Float, y: Float) -> Unit = { _, _ -> },
    private val roots: () -> List<View> = { WindowInspector.getGlobalWindowViews() }) : BrowserNativeWindows {
    constructor(owner: Any, onTap: (x: Float, y: Float) -> Unit = { _, _ -> },
        roots: () -> List<View> = { WindowInspector.getGlobalWindowViews() }) :
        this({ context -> VirtualDisplayContentContext.owns(context, owner) }, onTap, roots)

    private val identities = IdentityHashMap<View, String>()
    private var closed = false

    private fun current(): List<View> {
        check(!closed) { "浏览器窗口宿主已释放" }
        check(Build.VERSION.SDK_INT >= 29) { "原生窗口观察需要 Android 10 或以上" }
        val visible = roots().filter { root ->
            val params = root.layoutParams as? WindowManager.LayoutParams
            root.isAttachedToWindow && root.visibility == View.VISIBLE &&
                params?.type == WindowManager.LayoutParams.TYPE_APPLICATION &&
                ownsContext(root.context)
        }
        identities.keys.retainAll(visible.toSet())
        visible.forEach { identities.getOrPut(it) { UUID.randomUUID().toString() } }
        return visible
    }

    override fun observe(): NativeWindowObservation {
        if (Build.VERSION.SDK_INT < 29) return NativeWindowObservation.Unsupported("原生窗口观察需要 Android 10 或以上")
        return NativeWindowObservation.Available(current().map { root ->
            val position = IntArray(2).also(root::getLocationOnScreen)
            NativeWindowInfo(requireNotNull(identities[root]), requireNotNull(root.display).displayId,
                position[0], position[1], root.width, root.height, text(root))
        })
    }

    private fun text(root: View): List<String> {
        val result = mutableListOf<String>()
        fun visit(view: View) {
            if (view.visibility != View.VISIBLE || result.size >= 128) return
            if (view is TextView && view.text.isNotEmpty()) result += view.text.toString().take(1024)
            if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
        }
        visit(root)
        return result
    }

    private fun target(windowId: String): View {
        val windows = current()
        val root = windows.singleOrNull { identities[it] == windowId }
            ?: error("原生窗口已关闭或不属于当前浏览器，请重新观察")
        check(root.hasWindowFocus()) { "目标原生窗口不在前台，请重新观察" }
        check(root.width > 0 && root.height > 0) { "原生窗口尚未完成布局" }
        return root
    }

    override fun capture(windowId: String): Bitmap {
        val root = target(windowId)
        check((root.layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_SECURE == 0) {
            "受保护的原生窗口不可截图"
        }
        return Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
    }

    override fun tap(windowId: String, x: Double, y: Double) {
        require(x.isFinite() && y.isFinite() && x in 0.0..1.0 && y in 0.0..1.0) { "原生窗口坐标必须在 0 到 1 之间" }
        val root = target(windowId)
        val time = SystemClock.uptimeMillis()
        val localX = (x * (root.width - 1)).toFloat()
        val localY = (y * (root.height - 1)).toFloat()
        val origin = IntArray(2).also(root::getLocationOnScreen)
        fun dispatch(action: Int): Boolean {
            val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action,
                localX, localY, 0)
            return try { root.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        check(dispatch(MotionEvent.ACTION_DOWN)) { "原生窗口拒绝触摸" }
        if (root.isAttachedToWindow) check(dispatch(MotionEvent.ACTION_UP)) { "原生窗口未完成触摸" }
        onTap(origin[0] + localX, origin[1] + localY)
    }

    override fun back(windowId: String) {
        val root = target(windowId)
        check(dispatchBack(root)) { "原生窗口拒绝返回" }
    }

    private fun dispatchBack(root: View): Boolean {
        val time = SystemClock.uptimeMillis()
        val down = root.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0))
        val up = root.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0))
        return down || up
    }

    fun dismiss() {
        if (Build.VERSION.SDK_INT >= 29) current().asReversed().forEach { root ->
            // 通过 Dialog 自己的取消路径清理，不能移除 Decor 后留下仍认为自己显示中的 Dialog。
            check(dispatchBack(root)) { "浏览器所属原生窗口拒绝关闭" }
        }
        identities.clear()
    }

    fun close() {
        if (closed) return
        dismiss()
        closed = true
    }
}
