package com.ririv.infinity.displaypane

import android.graphics.SurfaceTexture
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.View
import com.ririv.infinity.virtualdisplay.AndroidVirtualDisplayManager
import com.ririv.infinity.virtualdisplay.DisplayContentLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 输出队列属于显示会话，而非前台 View；退后台不能把虚拟屏切为 OFF。 */
internal class RetainedDisplayOutput(
    private val manager: AndroidVirtualDisplayManager,
    private val presented: MutableStateFlow<Size?> = MutableStateFlow(null),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val attachLock = Mutex()
    private val main = Handler(Looper.getMainLooper())
    private data class Configuration(
        val view: TextureView,
        val preview: Size,
        val content: Size,
        val density: Int,
    )
    private class Attach(val configuration: Configuration)
    private data class AwaitingTexture(val attach: Attach, val timestamp: Long)
    private var latestAttach: Attach? = null
    private var awaitingTexture: AwaitingTexture? = null
    private var renderBarrier: AutoCloseable? = null
    val presentedViewSize = presented.asStateFlow()
    private sealed interface Buffer {
        data object Uncreated : Buffer
        data class Ready(val texture: SurfaceTexture, val surface: Surface) : Buffer
        data object Released : Buffer
    }
    private var buffer: Buffer = Buffer.Uncreated

    fun layout(view: View): DisplayContentLayout {
        val info = manager.currentGeometry().info
        return DisplayContentLayout(info.width, info.height, view.width, view.height)
    }

    fun readyLayout(view: View): DisplayContentLayout? {
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return null
        val info = manager.readyGeometry()?.info ?: return null
        return DisplayContentLayout(info.width, info.height, view.width, view.height)
    }

    suspend fun startWithoutPreview(size: Size, densityDpi: Int, refreshRate: Float, onReady: () -> Unit) {
        attachLock.withLock {
            val ready = when (val current = buffer) {
                Buffer.Uncreated -> {
                    // 浏览器首次启动无需等待 TextureView；展开时接管同一条输出队列。
                    val texture = SurfaceTexture(false)
                    Buffer.Ready(texture, Surface(texture)).also { buffer = it }
                }
                is Buffer.Ready -> current
                Buffer.Released -> error("副屏输出已释放")
            }
            if (manager.readyGeometry() == null) {
                ready.texture.setDefaultBufferSize(size.width, size.height)
                manager.attach(ready.surface, size.width, size.height, densityDpi, refreshRate)
            }
            onReady()
        }
    }

    fun captureContent(callback: (Bitmap?) -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { captureContent(callback) }
            return
        }
        val ready = buffer as? Buffer.Ready
        if (ready == null) { callback(null); return }
        val geometry = manager.readyGeometry() ?: run { callback(null); return }
        NativeSurfaceSnapshotter.captureSurface(
            ready.surface, geometry.info.width, geometry.info.height,
        ) { bitmap ->
            if (manager.matchesGeometry(geometry.id)) callback(bitmap)
            else { bitmap?.recycle(); callback(null) }
        }
    }

    fun bind(
        view: TextureView,
        previewView: View = view,
        awaitContentLayout: ((Size, () -> Unit) -> AutoCloseable)? = null,
        onReady: () -> Unit = {},
    ) {
        fun present(request: Attach) {
            if (latestAttach === request && view.isAttachedToWindow &&
                request.configuration.preview == Size(previewView.width, previewView.height) &&
                request.configuration.content == Size(view.width, view.height)) {
                presented.value = request.configuration.preview
                awaitingTexture = null
            }
        }
        fun attach() {
            val ready = buffer as? Buffer.Ready ?: return
            if (!view.isAttachedToWindow || !view.isAvailable || view.width <= 0 || view.height <= 0) return
            if (previewView.width <= 0 || previewView.height <= 0) return
            val configuration = Configuration(
                view, Size(previewView.width, previewView.height), Size(view.width, view.height),
                view.resources.displayMetrics.densityDpi,
            )
            if (latestAttach?.configuration == configuration) return
            renderBarrier?.close()
            renderBarrier = null
            awaitingTexture = null
            presented.value = null
            val request = Attach(configuration)
            latestAttach = request
            scope.launch {
                try {
                    attachLock.withLock {
                        if (latestAttach !== request) return@withLock
                        if (!view.isAttachedToWindow || !view.isAvailable) return@withLock
                        check(view.surfaceTexture === ready.texture) { "副屏输出队列与 View 不匹配" }
                        val width = configuration.content.width
                        val height = configuration.content.height
                        val previous = manager.readyGeometry()
                        val oldTimestamp = ready.texture.timestamp
                        ready.texture.setDefaultBufferSize(width, height)
                        manager.attach(ready.surface, width, height, configuration.density,
                            checkNotNull(view.display) { "副屏预览尚未附着到宿主显示器" }.refreshRate)
                        if (latestAttach !== request) return@withLock
                        onReady()
                        // 显示器尺寸生效不是首帧就绪：此时 TextureView 可能还在显示旧缓冲区。
                        val geometryChanged = previous?.id != manager.currentGeometry().id
                        when {
                            !geometryChanged && oldTimestamp != 0L -> view.postOnAnimation { present(request) }
                            previous != null && (previous.info.width != width || previous.info.height != height) -> {
                                if (awaitContentLayout != null) {
                                    renderBarrier = awaitContentLayout(configuration.content) {
                                        if (latestAttach === request) {
                                            // 浏览器目标尺寸已排版，必须再等该内容提交到宿主纹理。
                                            awaitingTexture = AwaitingTexture(request, ready.texture.timestamp)
                                        }
                                    }
                                } else awaitingTexture = AwaitingTexture(request, oldTimestamp)
                            }
                            else -> awaitingTexture = AwaitingTexture(request, oldTimestamp)
                        }
                    }
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (latestAttach === request) latestAttach = null
                    android.util.Log.e("InfinityDisplayOutput", "副屏输出挂载失败", error)
                    android.widget.Toast.makeText(view.context, error.message ?: "副屏输出挂载失败", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        fun restore() {
            val ready = buffer as? Buffer.Ready ?: return
            if (view.surfaceTexture !== ready.texture) view.setSurfaceTexture(ready.texture)
            view.post(::attach)
        }
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                when (val current = buffer) {
                    Buffer.Uncreated -> buffer = Buffer.Ready(texture, Surface(texture))
                    is Buffer.Ready -> if (current.texture !== texture) view.setSurfaceTexture(current.texture)
                    Buffer.Released -> return
                }
                attach()
            }
            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = attach()
            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
                val pending = awaitingTexture?.takeIf { it.attach.configuration.view === view } ?: return
                if (texture.timestamp != pending.timestamp) present(pending.attach)
            }
            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean = false
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = restore()
            override fun onViewDetachedFromWindow(view: View) {
                if (latestAttach?.configuration?.view === view) cancelPresentation()
            }
        })
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> attach() }
        if (previewView !== view) {
            previewView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> attach() }
        }
        restore()
    }

    private fun cancelPresentation() {
        latestAttach = null
        awaitingTexture = null
        renderBarrier?.close()
        renderBarrier = null
        presented.value = null
    }

    fun release() {
        cancelPresentation()
        scope.cancel()
        manager.release()
        val ready = buffer as? Buffer.Ready
        buffer = Buffer.Released
        ready?.surface?.release()
        ready?.texture?.release()
    }
}
