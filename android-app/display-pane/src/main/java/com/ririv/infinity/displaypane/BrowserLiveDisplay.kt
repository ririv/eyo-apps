package com.ririv.infinity.displaypane

import android.content.Context
import android.os.Build
import android.view.TextureView
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.annotation.MainThread
import com.ririv.infinity.virtualdisplay.AndroidVirtualDisplayManager

/** Renders the retained page continuously; the host window owns the editor proxy. */
@MainThread
class BrowserLiveDisplay internal constructor(context: Context, pageContext: Context, page: RetainedBrowserPage) : AutoCloseable {
    private val manager = AndroidVirtualDisplayManager(context.applicationContext)
    private val window = PresentationPaneWindow()
    private val retainedOutput = RetainedDisplayOutput(manager)
    private val ime = HostedImeInsets(0, page::revealFocusedEditor)
    private var binding: AutoCloseable? = null
    private val preview = VirtualDisplayPreviewView(context, onImeInset = ime::update, onRevealEditor = ime::reveal,
        windows = window, editorFocusTiming = PreviewEditorFocusTiming.AFTER_WEB_RENDERER) { window.editorRoot }
        .apply { isOpaque = false }
    val inputView: android.view.View get() = preview
    val outputView = TextureView(context)
    val presentedCanvasSize get() = retainedOutput.presentedViewSize

    init {
        retainedOutput.bind(outputView, awaitContentLayout = page::awaitVisualLayout) {
            window.ensure(context, manager.requireDisplay()) { displayContext ->
                FrameLayout(displayContext).also { root ->
                    // 网页画在虚拟屏，原生弹窗仍归属手机主屏上的聊天窗口。
                    binding = page.attach(pageContext, root)
                    root.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ -> preview.onEditorFocusChanged() }
                    ime.bind(root) {
                        if (Build.VERSION.SDK_INT >= 30)
                            context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds.height()
                        else context.resources.displayMetrics.heightPixels
                    }
                }
            }
        }
    }

    override fun close() {
        (preview.parent as? ViewGroup)?.removeView(preview)
        (outputView.parent as? ViewGroup)?.removeView(outputView)
        ime.clear()
        try {
            binding?.close()
            binding = null
        } finally {
            window.close()
            retainedOutput.release()
        }
    }
}
