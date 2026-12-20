package com.ririv.infinity.agentviewport

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.FrameMetrics
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntRect

/** Records a bounded optical-geometry trace without logging on the rendering path. */
internal class AgentViewportFrameTrace {
    private val started = System.nanoTime()
    private val entries = ArrayList<String>()
    private var dropped = 0
    var glass: String = "none"
    var layer: String = "none"

    fun record(kind: String, detail: String, nanos: Long = System.nanoTime()) {
        if (entries.size < 2_400) entries += "us=${(nanos - started) / 1_000} $kind $detail"
        else dropped++
    }

    fun flush() {
        val snapshot = entries.toList()
        val omitted = dropped
        // 转场结束后再输出 logcat，避免逐帧 I/O 本身引入抖动。
        Thread({
            Log.d(TAG, "begin startNanos=$started records=${snapshot.size} dropped=$omitted")
            snapshot.forEach { Log.d(TAG, it) }
            Log.d(TAG, "end startNanos=$started")
        }, "viewport-frame-trace").start()
    }

    companion object { const val TAG = "AgentViewportFrames" }
}

internal fun IntRect.traceEdges() = "$left,$top,$right,$bottom"

@Composable
internal fun TraceAgentViewportFrames(
    trace: AgentViewportFrameTrace,
    activity: Activity?,
    preview: View?,
    geometry: () -> String,
) {
    val view = LocalView.current
    val latestGeometry by rememberUpdatedState(geometry)
    val latestPreview by rememberUpdatedState(preview)
    DisposableEffect(trace, view, activity) {
        val position = IntArray(2)
        val listener = ViewTreeObserver.OnPreDrawListener {
            val native = latestPreview?.takeIf { it.isAttachedToWindow }?.let {
                it.getLocationOnScreen(position)
                "${position[0]},${position[1]}:${it.width}x${it.height}"
            }
            val bars = if (Build.VERSION.SDK_INT >= 30) {
                view.rootWindowInsets?.let {
                    "status:${it.isVisible(WindowInsets.Type.statusBars())},nav:${it.isVisible(WindowInsets.Type.navigationBars())}"
                }
            } else null
            trace.record("draw", "${latestGeometry()} preview=$native glass=${trace.glass} layer=${trace.layer} bars=$bars")
            true
        }
        val metrics = Window.OnFrameMetricsAvailableListener { _, frame, skipped ->
            fun us(metric: Int) = frame.getMetric(metric).let { if (it >= 0) it / 1_000 else null }
            val intended = frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            val received = frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP)
            val deadline = if (Build.VERSION.SDK_INT >= 31) us(FrameMetrics.DEADLINE) else null
            val gpu = if (Build.VERSION.SDK_INT >= 31) us(FrameMetrics.GPU_DURATION) else null
            trace.record("metrics", "totalUs=${us(FrameMetrics.TOTAL_DURATION)} deadlineUs=$deadline " +
                "vsyncDelayUs=${(received - intended) / 1_000} queueUs=${us(FrameMetrics.UNKNOWN_DELAY_DURATION)} " +
                "layoutUs=${us(FrameMetrics.LAYOUT_MEASURE_DURATION)} drawUs=${us(FrameMetrics.DRAW_DURATION)} " +
                "syncUs=${us(FrameMetrics.SYNC_DURATION)} commandsUs=${us(FrameMetrics.COMMAND_ISSUE_DURATION)} " +
                "swapUs=${us(FrameMetrics.SWAP_BUFFERS_DURATION)} gpuUs=$gpu skippedReports=$skipped", intended)
        }
        val tree = view.viewTreeObserver
        tree.addOnPreDrawListener(listener)
        activity?.window?.addOnFrameMetricsAvailableListener(metrics, Handler(Looper.getMainLooper()))
        onDispose {
            if (tree.isAlive) tree.removeOnPreDrawListener(listener)
            activity?.window?.removeOnFrameMetricsAvailableListener(metrics)
        }
    }
}
