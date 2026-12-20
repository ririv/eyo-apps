package com.ririv.infinity.displaypane

import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** 把真实窗口的键盘遮挡传给离屏内容，不改变虚拟屏或内容的布局尺寸。 */
class HostedImeInsets(private val bottomOverlayPx: Int,
    private val revealEditor: (isCurrent: () -> Boolean) -> Unit = {}) {
    private data class Target(val root: View, val metricsHeight: () -> Int)
    private var target: Target? = null
    private var imeBottom = 0

    internal fun bind(view: View, metricsHeight: () -> Int = { view.height }) {
        target?.let { ViewCompat.setOnApplyWindowInsetsListener(it.root, null) }
        target = Target(view, metricsHeight)
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets -> rewrite(insets) }
        ViewCompat.requestApplyInsets(view)
    }

    internal fun update(bottom: Int) {
        val next = if (bottom > 0) bottom + bottomOverlayPx else 0
        if (imeBottom == next) return
        val increased = next > imeBottom
        imeBottom = next
        target?.root?.let { view ->
            ViewCompat.dispatchApplyWindowInsets(view, ViewCompat.getRootWindowInsets(view)
                ?: WindowInsetsCompat.Builder().build())
        }
        if (increased) reveal()
    }

    internal fun reveal() {
        val current = target ?: return
        if (imeBottom > 0) revealEditor { target === current && imeBottom > 0 }
    }

    internal fun clear() {
        target?.let { ViewCompat.setOnApplyWindowInsetsListener(it.root, null) }
        target = null
        imeBottom = 0
    }

    private fun rewrite(insets: WindowInsetsCompat): WindowInsetsCompat {
        // Chromium 按 Context 的 WindowManager 高度计算遮挡，必须把局部遮挡换到同一基准。
        val bottom = if (imeBottom > 0) imeBottom + (target?.let { it.metricsHeight() - it.root.height } ?: 0).coerceAtLeast(0) else 0
        // 系统栏已由真实宿主避让；返回零值而不是 CONSUMED，确保 WebView 清除旧遮挡。
        val handled = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        return WindowInsetsCompat.Builder(insets)
            .setInsets(handled, Insets.NONE)
            .setInsetsIgnoringVisibility(handled, Insets.NONE)
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom))
            .setVisible(WindowInsetsCompat.Type.ime(), imeBottom > 0)
            .build()
    }
}
