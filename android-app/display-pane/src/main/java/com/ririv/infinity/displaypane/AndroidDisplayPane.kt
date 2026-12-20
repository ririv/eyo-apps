package com.ririv.infinity.displaypane

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import com.ririv.infinity.virtualdisplay.AndroidDisplayBackend
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import com.ririv.infinity.virtualdisplay.AndroidDisplayTasks
import com.ririv.infinity.virtualdisplay.executeAndroidAgentInput
import com.ririv.infinity.virtualdisplay.AndroidInputSessionFailure
import com.ririv.infinity.virtualdisplay.AndroidDisplayOutputFactory
import com.ririv.infinity.virtualdisplay.AndroidDisplayControl
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoff
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffDirection
import com.ririv.infinity.virtualdisplay.AndroidDisplayHandoffTask
import com.ririv.infinity.virtualdisplay.AndroidDisplayGeometry
import com.ririv.infinity.virtualdisplay.DisplayContentLayout
import com.ririv.infinity.virtualdisplay.AndroidDisplayInput
import com.ririv.infinity.virtualdisplay.AndroidVirtualDisplayManager
import com.ririv.infinity.virtualdisplay.AndroidTouchEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/** Android 画面与 Wayland 渲染互不混用；shell 能力由应用层注入。 */
class AndroidDisplayPane(
    context: Context,
    private val backend: AndroidDisplayBackend,
    fullscreenContentSize: Size,
) : RetainedDisplayPane, AndroidDisplayControl, AndroidDisplayHandoff {
    private val manager = AndroidVirtualDisplayManager(context.applicationContext, AndroidDisplayOutputFactory(backend::createDisplay))
    suspend fun awaitDisplayLoss() = manager.awaitDisplayLoss()
    private var contentSize = fullscreenContentSize
    private val output = RetainedDisplayOutput(manager)
    override val presentedViewSize get() = output.presentedViewSize

    fun updateFullscreenContentSize(size: Size) {
        if (size == contentSize) return
        contentSize = size
        surfaceView?.canvasSize = size
    }
    suspend fun readDisplayTasks(): AndroidDisplayTasks? = withContext(Dispatchers.IO) { manager.tasks() }

    val displayTasks = flow {
        while (true) {
            val tasks = try { readDisplayTasks() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                android.util.Log.w("AndroidDisplayPane", "无法读取当前副屏任务", error)
                emit(null)
                return@flow
            }
            emit(tasks)
            delay(750)
        }
    }.distinctUntilChanged()

    fun focusDisplayTask(id: AndroidDisplayTaskId) = if (manager.focusTask(id)) manager.tasks() else null
    fun closeDisplayTask(id: AndroidDisplayTaskId) = if (manager.closeTask(id)) manager.tasks() else null
    override suspend fun handoffCandidate(taskId: AndroidDisplayTaskId, direction: AndroidDisplayHandoffDirection) =
        manager.requireHandoff().handoffCandidate(taskId, direction)

    override suspend fun handoff(task: AndroidDisplayHandoffTask, direction: AndroidDisplayHandoffDirection) =
        manager.requireHandoff().handoff(task, direction)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var surfaceView: FixedDisplayPreview? = null
    private var pointerLayer: PreviewPointerLayer? = null
    private val touch = RealtimeDisplayTouch(
        scope,
        { backend.openInput(it.info) },
        { manager.matchesGeometry(it.id) },
        { error -> surfaceView?.let { Toast.makeText(it.context, error.message ?: "副屏实时输入失败", Toast.LENGTH_LONG).show() } },
    )
    private sealed interface Gesture {
        data object Idle : Gesture
        data class Started(
            val geometry: AndroidDisplayGeometry, val layout: DisplayContentLayout,
        ) : Gesture
        data object Cancelled : Gesture
    }

    override suspend fun geometry(): AndroidDisplayGeometry = withContext(Dispatchers.Main.immediate) {
        val geometry = manager.awaitReady()
        // 打开／启动先完成输入通道握手，不把进程冷启动积压到用户第一次触摸。
        touch.awaitReady(geometry)
        geometry
    }
    override suspend fun launch(component: String) {
        val geometry = geometry()
        withContext(Dispatchers.IO) { backend.launch(geometry.info, component) }
    }
    override suspend fun input(input: AndroidDisplayInput, geometryId: String) {
        val (session, pointer, presentation) = withContext(Dispatchers.Main.immediate) {
            val geometry = manager.currentGeometry()
            geometry.requireCurrent(geometryId)
            val ready = touch.awaitReady(geometry)
            val layer = pointerLayer
            Triple(ready, layer, layer?.presentationId())
        }
        val id = Any()
        try {
            executeAndroidAgentInput(session, input, onAccepted = {
                val isValid = { manager.matchesGeometry(geometryId) }
                if (pointer == null || presentation == null) return@executeAndroidAgentInput
                when (input) {
                    is AndroidDisplayInput.Tap -> pointer.start(
                        id, input.point.x, input.point.y, presentationId = presentation, isValid = isValid,
                    )
                    is AndroidDisplayInput.Swipe -> pointer.start(
                        id, input.from.x, input.from.y, input.to.x, input.to.y, input.durationMs.toLong(), presentation, isValid,
                    )
                    is AndroidDisplayInput.Key -> Unit
                }
            })
            pointer?.finish(id, pulse = input is AndroidDisplayInput.Tap)
        } catch (failure: AndroidInputSessionFailure) {
            pointer?.cancel(id)
            // 只丢弃明确失效的通道，不重放动作，也不结束被用户接管的正常触摸。
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) { touch.stop() }
            throw failure
        } catch (error: Exception) {
            pointer?.cancel(id)
            throw error
        }
    }

    override fun createView(context: Context): View = object : FixedDisplayPreview(context, contentSize) {
        private var gesture: Gesture = Gesture.Idle
        init {
            isFocusableInTouchMode = true
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked != MotionEvent.ACTION_MOVE) {
                android.util.Log.d("InfinityDisplayTouch", "用户触摸 action=${event.actionMasked}，到达延迟=${android.os.SystemClock.uptimeMillis() - event.eventTime}ms")
            }
            fun cancel() {
                if (gesture is Gesture.Started) touch.send(AndroidTouchEvent.Cancel(event.eventTime))
                gesture = Gesture.Cancelled
            }
            fun forwardSample() {
                val start = gesture as? Gesture.Started ?: return
                if (!manager.matchesGeometry(start.geometry.id) || output.layout(this) != start.layout) {
                    cancel()
                    return
                }
                val sample = event.toAndroidDisplayTouch(start.layout)
                if (sample == null) cancel() else touch.send(sample)
            }
            try {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        clearAgentPointer()
                        requestFocus()
                        val layout = output.layout(this)
                        val down = event.toAndroidDisplayTouch(layout)
                        if (down == null) {
                            gesture = Gesture.Cancelled
                        } else {
                            val geometry = manager.currentGeometry()
                            // 避免宿主与目标应用各等一次触摸批处理帧。
                            requestUnbufferedDispatch(event)
                            touch.prepare(geometry)
                            touch.send(down)
                            gesture = Gesture.Started(geometry, layout)
                        }
                    }
                    MotionEvent.ACTION_MOVE,
                    MotionEvent.ACTION_POINTER_DOWN,
                    MotionEvent.ACTION_POINTER_UP,
                    -> forwardSample()
                    MotionEvent.ACTION_CANCEL -> {
                        cancel()
                        gesture = Gesture.Idle
                    }
                    MotionEvent.ACTION_UP -> {
                        forwardSample()
                        gesture = Gesture.Idle
                        performClick()
                    }
                }
            } catch (error: Exception) {
                gesture = Gesture.Cancelled
                touch.stop()
                Toast.makeText(context, error.message ?: "副屏实时输入失败", Toast.LENGTH_LONG).show()
            }
            return true
        }
        override fun onDetachedFromWindow() {
            if (gesture is Gesture.Started) {
                try {
                    touch.send(AndroidTouchEvent.Cancel(android.os.SystemClock.uptimeMillis()))
                } catch (error: Exception) {
                    android.util.Log.w("InfinityDisplayTouch", "预览退出时取消用户手势失败：${error.javaClass.simpleName}")
                    touch.stop()
                }
            }
            gesture = Gesture.Idle
            super.onDetachedFromWindow()
        }
        override fun performClick(): Boolean { super.performClick(); return true }
    }.let {
        surfaceView = it
        output.bind(it.texture, previewView = it) { touch.prepare(manager.currentGeometry()) }
        PreviewPointerLayer(it, output).also { layer -> pointerLayer = layer }.view
    }

    override fun clearAgentPointer() { pointerLayer?.clear() }

    override fun captureSnapshot(callback: (Bitmap?) -> Unit) {
        output.captureContent(callback)
    }

    override fun dispose() {
        clearAgentPointer()
        pointerLayer = null
        touch.stop()
        scope.cancel()
        output.release()
        surfaceView = null
    }
}
