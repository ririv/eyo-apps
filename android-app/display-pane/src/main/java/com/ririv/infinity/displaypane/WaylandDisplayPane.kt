package com.ririv.infinity.displaypane

import android.content.Context
import android.os.ParcelFileDescriptor
import android.view.View
import com.ririv.infinity.guibridge.WaylandSessionId
import com.ririv.infinity.guibridge.WaylandAgentInput
import com.ririv.infinity.guibridge.WaylandClipboardMode
import com.ririv.infinity.guibridge.WaylandCursorMode
import com.ririv.infinity.guibridge.WaylandFrameScheduling
import com.ririv.infinity.guibridge.WaylandKeyboardRequest
import com.ririv.infinity.guibridge.WaylandOutputResolution
import com.ririv.infinity.guibridge.WaylandSurfaceBinding
import com.ririv.infinity.guibridge.WaylandTouchMode
import com.ririv.infinity.guibridge.WaylandWireProxy

/** Shared Wayland display pane used by Infinity and standalone diagnostics. */
class WaylandDisplayPane(
    sessionId: WaylandSessionId,
    frameScheduling: WaylandFrameScheduling = WaylandFrameScheduling.IMMEDIATE,
    resolution: WaylandOutputResolution = WaylandOutputResolution.FollowSurface,
    clipboardMode: WaylandClipboardMode = WaylandClipboardMode.DISABLED,
) : DisplayPane {
    private val binding = WaylandSurfaceBinding(
        sessionId, frameScheduling, resolution, clipboardMode, WaylandCursorMode.CLIENT_OVERLAY,
    )
    private var clipboardSharingActive = false

    var touchMode: WaylandTouchMode
        get() = binding.touchMode
        set(value) { binding.touchMode = value }

    var onSurfaceReady: (() -> Unit)? = null
        set(value) {
            field = value
            binding.onSurfaceReady = value
        }

    internal var onKeyboardRequest: ((WaylandKeyboardRequest) -> Unit)?
        get() = binding.onKeyboardRequest
        set(listener) { binding.onKeyboardRequest = listener }

    val isSurfaceReady: Boolean
        get() = binding.isSurfaceReady

    fun createClientChannel(): ParcelFileDescriptor = binding.createClientChannel()

    fun dispatchAgentInput(input: WaylandAgentInput) = binding.dispatchAgentInput(input)

    fun dispatchOutputInput(input: WaylandAgentInput) = binding.dispatchOutputInput(input)

    fun windowSnapshotJson(): String? = binding.windowSnapshotJson()

    fun focusWindow(surfaceId: Int): Boolean = binding.focusWindow(surfaceId)

    fun setClipboardSharingActive(active: Boolean, previewFocused: Boolean) {
        clipboardSharingActive = active
        onPreviewWindowFocusChanged(previewFocused)
    }

    fun onPreviewWindowFocusChanged(focused: Boolean) {
        binding.setHostClipboardFocus(clipboardSharingActive && focused)
        if (!focused) binding.cancelInput()
    }

    internal fun bindPreviewPointer(preview: View?) {
        binding.onSystemPointerVisibilityChanged = preview?.let { view ->
            { visible ->
                view.pointerIcon = if (visible) null else android.view.PointerIcon.getSystemIcon(
                    view.context, android.view.PointerIcon.TYPE_NULL,
                )
            }
        }
    }

    fun createWireProxy(context: Context, timeoutMillis: Long): WaylandWireProxy =
        binding.openWireProxy(context, timeoutMillis)

    override fun createView(context: Context): View = binding.createView(context)

    fun detachOutput() = binding.detachOutput()

    override fun captureSnapshot(callback: (android.graphics.Bitmap?) -> Unit) {
        val surfaceView = binding.snapshotView()
        if (surfaceView == null) {
            callback(null)
            return
        }
        NativeSurfaceSnapshotter.capture(surfaceView, callback)
    }

    override fun dispose() {
        bindPreviewPointer(null)
        onKeyboardRequest = null
        binding.onSurfaceReady = null
        binding.dispose()
        onSurfaceReady = null
    }
}
