package com.ririv.infinity.virtualdisplay

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Build
import android.os.DeadObjectException
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.Display
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * 管理应用共享的 Android 虚拟屏，画面直接交给宿主 Surface，不经过截图流。
 */
class AndroidVirtualDisplayManager(context: Context, private val outputFactory: AndroidDisplayOutputFactory? = null) {
    private val manager = context.getSystemService(DisplayManager::class.java)
    private sealed interface Output {
        data object Uncreated : Output
        data class Local(val display: VirtualDisplay) : Output
        data class Privileged(val connection: AndroidDisplayOutput) : Output
    }
    @Volatile private var output: Output = Output.Uncreated
    private sealed interface State {
        data object Waiting : State
        data class Ready(val geometry: AndroidDisplayGeometry, val density: Int, val surface: Surface) : State
        data class Detached(val geometry: AndroidDisplayGeometry, val density: Int) : State
        data class Failed(val error: Exception) : State
        // Detached 还可以挂回原显示器；Lost 是终态，重连也不能复用这个实例。
        data object Lost : State
        data object Released : State
    }
    private val state = MutableStateFlow<State>(State.Waiting)
    private val displayListener = outputFactory?.let {
        object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) {
                val current = output as? Output.Privileged ?: return
                if (current.connection.displayId == displayId) loseOutput(current)
            }
        }.also { manager.registerDisplayListener(it, Handler(Looper.getMainLooper())) }
    }

    suspend fun awaitDisplayLoss() {
        state.first { it == State.Lost }
    }

    private fun loseOutput(current: Output.Privileged) {
        // 系统移除显示器后，原 Surface 和输入通道不能再绑定到这个租约。
        if (output !== current || state.value == State.Released) return
        output = Output.Uncreated
        state.value = State.Lost
        current.connection.close()
    }

    private fun lostFailure() = AndroidControlFailure(
        AndroidControlFailure.Reason.CONNECTION_UNAVAILABLE,
        "Android 副屏已断开，请在连接恢复后重新打开副屏",
    )

    private fun requireActive() {
        when (state.value) {
            State.Lost -> throw lostFailure()
            State.Released -> error("Android 虚拟屏已释放")
            else -> Unit
        }
    }

    fun requireDisplay(): Display = when (val current = output) {
        Output.Uncreated -> error("Android 虚拟屏尚未创建")
        is Output.Local -> current.display.display
        is Output.Privileged -> checkNotNull(manager.getDisplay(current.connection.displayId)) { "特权显示器已经断开" }
    }

    fun currentGeometry(): AndroidDisplayGeometry {
        requireActive()
        return readyGeometry() ?: error("Android 副屏输出尚未就绪或显示器已断开")
    }

    fun readyGeometry(): AndroidDisplayGeometry? = (state.value as? State.Ready)?.geometry
        ?.takeIf { manager.getDisplay(it.info.displayId)?.isValid == true }

    fun matchesGeometry(id: String): Boolean = readyGeometry()?.id == id

    fun requireHandoff(): AndroidDisplayHandoff {
        requireActive()
        return checkNotNull((output as? Output.Privileged)?.connection as? AndroidDisplayHandoff) {
            "当前显示器不支持移动 Android 窗口"
        }
    }

    fun tasks(): AndroidDisplayTasks? = when (val current = output) {
        is Output.Privileged -> current.connection.tasks()
        Output.Uncreated -> null
        is Output.Local -> error("托管内容没有 Android 应用任务")
    }

    fun focusTask(id: AndroidDisplayTaskId): Boolean {
        val connection = (output as? Output.Privileged)?.connection ?: return false
        return connection.displayId == id.displayId && connection.focusTask(id)
    }

    fun closeTask(id: AndroidDisplayTaskId): Boolean {
        requireActive()
        val connection = (output as? Output.Privileged)?.connection ?: return false
        return connection.displayId == id.displayId && connection.closeTask(id)
    }

    suspend fun attach(surface: Surface, width: Int, height: Int, density: Int, refreshRate: Float) {
        requireActive()
        require(width > 0 && height > 0 && density > 0) { "Android 副屏内容尺寸无效" }
        require(refreshRate.isFinite() && refreshRate > 0) { "宿主屏幕刷新率无效" }
        try {
            val previous = when (val current = state.value) {
                is State.Ready -> current.geometry to current.density
                is State.Detached -> current.geometry to current.density
                else -> null
            }
            val unchanged = previous?.let { (geometry, oldDensity) ->
                geometry.info.width == width && geometry.info.height == height && oldDensity == density
            } == true
            val current = (output as? Output.Local)?.display
            if (outputFactory != null) {
                val connection = (output as? Output.Privileged)?.connection ?: withContext(NonCancellable) {
                    outputFactory.create(surface, width, height, density, refreshRate)
                }.also {
                    if (state.value == State.Released) { it.close(); error("Android 虚拟屏已释放") }
                    output = Output.Privileged(it)
                }
                connection.attach(surface, width, height, density)
                // 等 Binder 返回期间系统可能已经移除了显示器，不能再写回 Ready。
                requireActive()
            } else if (current == null) {
                val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                output = Output.Local(checkNotNull(if (Build.VERSION.SDK_INT >= 34) {
                    // 显式声明宿主当前频率；旧接口在部分系统仍向客户端报告固定 60Hz。
                    manager.createVirtualDisplay(VirtualDisplayConfig.Builder(
                        "InfinityAndroidDisplay", width, height, density,
                    ).setFlags(flags).setSurface(surface).setRequestedRefreshRate(refreshRate).build())
                } else {
                    // Android 13 及以下没有公开的虚拟屏刷新率配置接口。
                    manager.createVirtualDisplay("InfinityAndroidDisplay", width, height, density, surface, flags)
                }) { "系统未能创建 Android 虚拟屏" })
            } else {
                if (!unchanged) current.resize(width, height, density)
                if (current.surface !== surface) current.surface = surface
            }
            val geometry = if (unchanged) requireNotNull(previous).first else AndroidDisplayGeometry(
                UUID.randomUUID().toString(),
                AndroidDisplayInfo(requireDisplay().displayId, width, height),
            )
            state.value = State.Ready(geometry, density, surface)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            val privileged = output as? Output.Privileged
            if (privileged != null && (error is DeadObjectException ||
                    manager.getDisplay(privileged.connection.displayId) == null)) {
                loseOutput(privileged)
            }
            requireActive()
            state.value = State.Failed(error)
            throw error
        }
    }

    fun detach(surface: Surface) {
        val ready = state.value as? State.Ready ?: return
        if (ready.surface !== surface) return
        (output as? Output.Local)?.display?.surface = null
        state.value = State.Detached(ready.geometry, ready.density)
    }

    suspend fun awaitReady(): AndroidDisplayGeometry = withTimeout(10000) {
        when (val value = state.first { it != State.Waiting && it !is State.Detached }) {
            is State.Ready -> currentGeometry()
            is State.Failed -> throw value.error
            State.Lost -> throw lostFailure()
            State.Released -> error("Android 虚拟屏已释放")
            State.Waiting -> error("Android 虚拟屏尚未就绪")
            is State.Detached -> error("Android 虚拟屏输出尚未挂载")
        }
    }

    fun release() {
        displayListener?.let(manager::unregisterDisplayListener)
        state.value = State.Released
        when (val current = output) {
            Output.Uncreated -> Unit
            is Output.Local -> current.display.release()
            is Output.Privileged -> current.connection.close()
        }
        output = Output.Uncreated
    }
}
