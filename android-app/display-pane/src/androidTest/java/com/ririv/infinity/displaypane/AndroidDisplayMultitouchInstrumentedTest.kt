package com.ririv.infinity.displaypane

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.ririv.infinity.androidprivilege.DisplayInputServer
import com.ririv.infinity.virtualdisplay.AndroidDisplayBackend
import com.ririv.infinity.virtualdisplay.AndroidDisplayInfo
import com.ririv.infinity.virtualdisplay.AndroidDisplayOutput
import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskId
import com.ririv.infinity.virtualdisplay.AndroidDisplayTasks
import com.ririv.infinity.virtualdisplay.AndroidInputProtocol
import com.ririv.infinity.virtualdisplay.AndroidInputReply
import com.ririv.infinity.virtualdisplay.AndroidInputRequest
import com.ririv.infinity.virtualdisplay.AndroidInputSession
import com.ririv.infinity.virtualdisplay.DisplayContentLayout
import com.ririv.infinity.virtualdisplay.MAX_ANDROID_TOUCH_CONTACTS
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises preview, streaming protocol, shell injection and a real virtual-display receiver. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 31)
class AndroidDisplayMultitouchInstrumentedTest {
    @Test fun pinchesLiftsTheFirstFingerAndRecoversAfterCancellation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val context = instrumentation.targetContext
        val target = ComponentName(context, VirtualDisplayTouchTargetActivity::class.java)
        val ready = LinkedBlockingQueue<Int>()
        val frames = LinkedBlockingQueue<Frame>()
        val receiver = Messenger(Handler(Looper.getMainLooper()) { message ->
            when (message.what) {
                PROBE_READY -> ready.offer(message.arg1)
                PROBE_FRAME -> {
                    val data = message.data
                    frames.offer(Frame(
                        message.arg1, checkNotNull(data.getIntArray("ids")).toList(),
                        message.arg2, data.getLong("downTime"), data.getFloat("scale"),
                    ))
                }
                else -> false
            }
        })
        val host = instrumentation.startActivitySync(
            Intent(context, VirtualDisplayTouchHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as VirtualDisplayTouchHostActivity
        val backend = object : AndroidDisplayBackend {
            override suspend fun createDisplay(
                surface: Surface, width: Int, height: Int, density: Int, refreshRate: Float,
            ): AndroidDisplayOutput {
                val manager = context.getSystemService(DisplayManager::class.java)
                // 使用与 Android App 副屏相同的可信标志，权限只在本次测试创建显示器时生效。
                val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or (1 shl 10) or (1 shl 8) or
                    (if (Build.VERSION.SDK_INT >= 34) (1 shl 14) or (1 shl 16) else 0)
                automation.adoptShellPermissionIdentity("android.permission.ADD_TRUSTED_DISPLAY")
                val display = try {
                    requireNotNull(manager.createVirtualDisplay("InfinityMultitouchTest", width, height, density, surface, flags))
                } finally {
                    automation.dropShellPermissionIdentity()
                }
                return object : AndroidDisplayOutput {
                    override val displayId = display.display.displayId
                    override suspend fun attach(surface: Surface, width: Int, height: Int, density: Int) {
                        display.surface = surface
                    }
                    override fun tasks() = AndroidDisplayTasks(emptyList(), null)
                    override fun focusTask(id: AndroidDisplayTaskId) = false
                    override fun closeTask(id: AndroidDisplayTaskId) = false
                    override fun close() = display.release()
                }
            }

            override fun launch(info: AndroidDisplayInfo, component: String) {
                val options = ActivityOptions.makeBasic().setLaunchDisplayId(info.displayId)
                host.startActivity(
                    Intent().setComponent(target).putExtra("probe", receiver)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
                    options.toBundle(),
                )
            }

            override fun openInput(info: AndroidDisplayInfo): AndroidInputSession {
                val apk = context.applicationInfo.sourceDir
                check(apk.none(Char::isWhitespace))
                val command = "/system/bin/env CLASSPATH=$apk /system/bin/app_process / ${DisplayInputServer::class.java.name} " +
                    "${context.applicationInfo.uid} ${info.displayId} ${info.width} ${info.height}"
                val (stdout, stdin) = automation.executeShellCommandRw(command)
                val source = DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(stdout))
                val sink = DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(stdin))
                try {
                    check(source.readUnsignedByte() == 1) { source.readUTF() }
                    check(source.readInt() == AndroidInputProtocol.MAGIC)
                } catch (error: Exception) {
                    try { sink.close() } finally { source.close() }
                    throw error
                }
                return object : AndroidInputSession {
                    override fun exchange(request: AndroidInputRequest): AndroidInputReply {
                        sink.write(AndroidInputProtocol.encode(request))
                        sink.flush()
                        return AndroidInputProtocol.readReply(source)
                    }
                    override fun close() {
                        try { sink.close() } finally { source.close() }
                    }
                }
            }
        }

        try {
            instrumentation.runOnMainSync { host.mount(backend) }
            runBlocking { withTimeout(8000) { host.pane.launch(target.flattenToString()) } }
            val targetDisplay = ready.poll(8, TimeUnit.SECONDS)
            assertNotNull("接收 Activity 没显示在虚拟屏", targetDisplay)
            val previewDisplay = runBlocking { host.pane.geometry().info }
            assertEquals(previewDisplay.displayId, targetDisplay)

            val position = IntArray(2)
            val layout = DisplayContentLayout(previewDisplay.width, previewDisplay.height, host.preview.width, host.preview.height)
            instrumentation.runOnMainSync { host.preview.getLocationOnScreen(position) }
            var downTime = SystemClock.uptimeMillis()
            fun send(action: Int, vararg contacts: Pair<Int, Float>, fromPreview: Boolean = false) {
                val properties = Array(contacts.size) { index ->
                    MotionEvent.PointerProperties().apply {
                        id = contacts[index].first
                        toolType = MotionEvent.TOOL_TYPE_FINGER
                    }
                }
                val coordinates = Array(contacts.size) { index ->
                    val point = layout.previewPoint(contacts[index].second, .5f)
                    MotionEvent.PointerCoords().apply {
                        x = point.x + position[0]
                        y = point.y + position[1]
                        pressure = 1f
                        size = .05f
                    }
                }
                val event = MotionEvent.obtain(
                    downTime, SystemClock.uptimeMillis(), action, contacts.size, properties, coordinates,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
                )
                try {
                    if (fromPreview) {
                        // 直接从预览入口送入，隔离手机系统自己的三指手势。
                        event.offsetLocation(-position[0].toFloat(), -position[1].toFloat())
                        instrumentation.runOnMainSync { assertTrue(host.preview.dispatchTouchEvent(event)) }
                    } else {
                        assertTrue(automation.injectInputEvent(event, true))
                    }
                } finally {
                    event.recycle()
                }
                SystemClock.sleep(35)
            }

            send(MotionEvent.ACTION_DOWN, 2 to .36f)
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2 to .36f, 7 to .64f)
            repeat(8) { step ->
                val distance = .14f + (step + 1) * .038f
                send(MotionEvent.ACTION_MOVE, 2 to .5f - distance, 7 to .5f + distance)
            }
            send(MotionEvent.ACTION_POINTER_UP, 2 to .06f, 7 to .94f)
            send(MotionEvent.ACTION_MOVE, 7 to .8f)
            send(MotionEvent.ACTION_UP, 7 to .8f)
            val pinch = awaitFrames(frames, MotionEvent.ACTION_UP)
            assertEquals(
                listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP),
                pinch.filter { it.action != MotionEvent.ACTION_MOVE }.map { it.action },
            )
            assertEquals(7, pinch.first { it.action == MotionEvent.ACTION_POINTER_DOWN }.changedId)
            assertEquals(2, pinch.first { it.action == MotionEvent.ACTION_POINTER_UP }.changedId)
            assertTrue(pinch.any { it.action == MotionEvent.ACTION_MOVE && it.ids == listOf(7) })
            assertEquals(listOf(7), pinch.last().ids)
            assertEquals(1, pinch.map { it.downTime }.distinct().size)
            assertTrue("目标 Activity 没识别到缩放，接收记录=$pinch", pinch.any { it.scale > 1.05f })

            downTime = SystemClock.uptimeMillis()
            send(MotionEvent.ACTION_DOWN, 2 to .36f)
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2 to .36f, 7 to .64f)
            send(MotionEvent.ACTION_CANCEL, 2 to .36f, 7 to .64f)
            assertEquals(listOf(2, 7), awaitFrames(frames, MotionEvent.ACTION_CANCEL).last().ids)

            downTime = SystemClock.uptimeMillis()
            send(MotionEvent.ACTION_DOWN, 0 to .5f)
            send(MotionEvent.ACTION_UP, 0 to .5f)
            assertEquals(
                listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP),
                awaitFrames(frames, MotionEvent.ACTION_UP).map { it.action },
            )

            // RMX5062 的触屏驱动声明了 10 个触控槽。
            for (count in listOf(2, 5, 10, MAX_ANDROID_TOUCH_CONTACTS)) {
                downTime = SystemClock.uptimeMillis()
                val contacts = List(count) { index -> (index * 2) to ((index + 1f) / (count + 1f)) }
                send(MotionEvent.ACTION_DOWN, contacts.first(), fromPreview = true)
                for (index in 1 until count) {
                    val action = MotionEvent.ACTION_POINTER_DOWN or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    send(action, *contacts.take(index + 1).toTypedArray(), fromPreview = true)
                }
                val moved = contacts.map { (id, x) -> id to (x + .01f) }
                send(MotionEvent.ACTION_MOVE, *moved.toTypedArray(), fromPreview = true)
                for (index in 0 until count - 1) {
                    send(MotionEvent.ACTION_POINTER_UP, *moved.drop(index).toTypedArray(), fromPreview = true)
                }
                send(MotionEvent.ACTION_UP, moved.last(), fromPreview = true)

                val received = awaitFrames(frames, MotionEvent.ACTION_UP)
                val ids = contacts.map { it.first }
                assertEquals((2..count).toList(), received.filter { it.action == MotionEvent.ACTION_POINTER_DOWN }.map { it.ids.size })
                assertEquals(ids.drop(1), received.filter { it.action == MotionEvent.ACTION_POINTER_DOWN }.map { it.changedId })
                assertEquals(ids.dropLast(1), received.filter { it.action == MotionEvent.ACTION_POINTER_UP }.map { it.changedId })
                assertTrue(received.any { it.action == MotionEvent.ACTION_MOVE && it.ids == ids })
                assertEquals(listOf(ids.last()), received.last().ids)
                Log.i("InfinityDisplayMultitouchTest", "虚拟屏收到 $count 个触点的按下、共同移动和依次抬起")
            }
        } finally {
            instrumentation.runOnMainSync {
                host.pane.dispose()
                host.finish()
            }
        }
    }

    private data class Frame(val action: Int, val ids: List<Int>, val changedId: Int, val downTime: Long, val scale: Float)

    private fun awaitFrames(frames: LinkedBlockingQueue<Frame>, terminal: Int): List<Frame> {
        val deadline = SystemClock.uptimeMillis() + 5000
        val result = mutableListOf<Frame>()
        while (true) {
            val remaining = (deadline - SystemClock.uptimeMillis()).coerceAtLeast(0)
            val frame = frames.poll(remaining, TimeUnit.MILLISECONDS)
                ?: error("未收到结束事件 $terminal，接收记录=$result")
            result += frame
            if (frame.action == terminal) return result
        }
    }
}

class VirtualDisplayTouchHostActivity : Activity() {
    lateinit var pane: AndroidDisplayPane
        private set
    lateinit var preview: View
        private set

    fun mount(backend: AndroidDisplayBackend) {
        pane = AndroidDisplayPane(this, backend, Size(1080, 1920))
        preview = pane.createView(this)
        setContentView(preview)
    }
}

private const val PROBE_READY = 1
private const val PROBE_FRAME = 2

class VirtualDisplayTouchTargetActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val receiver = requireNotNull(intent.getParcelableExtra<Messenger>("probe"))
        var scale = 1f
        val detector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                scale *= detector.scaleFactor
                return true
            }
        })
        val view = object : View(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                detector.onTouchEvent(event)
                val message = Message.obtain(null, PROBE_FRAME, event.actionMasked, event.getPointerId(event.actionIndex))
                message.data = Bundle().apply {
                    putIntArray("ids", IntArray(event.pointerCount, event::getPointerId))
                    putLong("downTime", event.downTime)
                    putFloat("scale", scale)
                }
                receiver.send(message)
                return true
            }
        }
        setContentView(view)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view.post { receiver.send(Message.obtain(null, PROBE_READY, requireNotNull(view.display).displayId, 0)) }
    }
}
