package com.ririv.infinity

import android.os.Binder
import android.os.ParcelFileDescriptor
import com.ririv.infinity.accessibility.PhoneAccessibilityService
import com.ririv.infinity.androidprivilege.IDisplayPrivilegeService
import com.ririv.infinity.androidprivilege.PrimaryScreenGeometry
import com.ririv.infinity.phonecontrol.GuidanceAnchor
import com.ririv.infinity.virtualdisplay.AndroidDisplayInput
import com.ririv.infinity.virtualdisplay.AndroidInputProtocol
import com.ririv.infinity.virtualdisplay.AndroidInputReply
import com.ririv.infinity.virtualdisplay.AndroidInputRequest
import com.ririv.infinity.virtualdisplay.AndroidInputSession
import com.ririv.infinity.virtualdisplay.executeAndroidAgentInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Native primary-display operations; callers bind observations to the connection identity. */
sealed interface PrimaryScreenConnection {
    val identity: Any
    data class Capture(val geometry: PrimaryScreenGeometry, val jpeg: ByteArray)
    suspend fun capture(): Capture
    suspend fun input(input: AndroidDisplayInput, geometry: PrimaryScreenGeometry, onAccepted: () -> Unit)

    class Accessibility internal constructor(
        private val service: PhoneAccessibilityService,
        private val requireCurrent: () -> Unit,
    ) : PrimaryScreenConnection {
        override val identity: PhoneAccessibilityService get() = service
        override suspend fun capture(): Capture =
            service.capture(requireCurrent).let { Capture(it.geometry, it.jpeg) }

        internal suspend fun readUiTree(): PhoneAccessibilityService.CapturedUiTree = service.readUiTree(requireCurrent)

        internal suspend fun inputFromUiTree(
            input: AndroidDisplayInput,
            geometry: PrimaryScreenGeometry,
            windowId: Int,
            onAccepted: () -> Unit,
        ) = service.inputFromUiTree(input, geometry, windowId, requireCurrent, onAccepted)

        override suspend fun input(input: AndroidDisplayInput, geometry: PrimaryScreenGeometry, onAccepted: () -> Unit) =
            service.input(input, geometry, requireCurrent, onAccepted)
    }

    class Privileged internal constructor(
        private val service: IDisplayPrivilegeService,
        private val requireCurrent: () -> Unit,
    ) : PrimaryScreenConnection {
        override val identity: Any get() = service.asBinder()

        internal suspend fun guidanceTask(): GuidanceAnchor.Task? = runInterruptible(Dispatchers.IO) {
            try {
                requireCurrent()
                val target = service.primaryGuidanceTarget() ?: return@runInterruptible null
                val component = target.getString("component") ?: return@runInterruptible null
                val id = target.getInt("taskId", -1)
                requireCurrent()
                if (id < 0) null else GuidanceAnchor.Task(id, component)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // 设备无法提供前台任务时不允许标注，截图能力与任务查询独立。
                android.util.Log.w("PrimaryScreen", "guidance unavailable: ${error.javaClass.simpleName}")
                null
            }
        }

        override suspend fun capture(): Capture = runInterruptible(Dispatchers.IO) {
            requireCurrent()
            val bundle = service.capturePrimaryScreen()
            @Suppress("DEPRECATION")
            val descriptor = checkNotNull(bundle.getParcelable<ParcelFileDescriptor>("image")) { "主屏截图没有图像数据" }
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                val expected = bundle.getInt("imageBytes")
                check(expected in 1..8 * 1024 * 1024) { "主屏截图长度无效" }
                val output = ByteArrayOutputStream(expected)
                val chunk = ByteArray(8192)
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    check(output.size() + count <= expected) { "主屏截图数据超限" }
                    output.write(chunk, 0, count)
                }
                check(output.size() == expected) { "主屏截图传输不完整" }
                output.toByteArray()
            }
            requireCurrent()
            Capture(PrimaryScreenGeometry(bundle.getInt("width"), bundle.getInt("height"), bundle.getInt("rotation")), bytes)
        }

        override suspend fun input(input: AndroidDisplayInput, geometry: PrimaryScreenGeometry, onAccepted: () -> Unit) {
            val owner = Binder()
            val remote = runInterruptible(Dispatchers.IO) {
                requireCurrent()
                service.openPrimaryInput(geometry.width, geometry.height, geometry.rotation, owner)
            }
            val session = object : AndroidInputSession {
                override fun exchange(request: AndroidInputRequest): AndroidInputReply {
                    // 授权失效后仍须允许取消已接收的输入。
                    if (request !is AndroidInputRequest.CancelAgent) requireCurrent()
                    return AndroidInputProtocol.decodeReply(remote.exchange(AndroidInputProtocol.encode(request)))
                }
                override fun close() { remote.close() }
            }
            try { executeAndroidAgentInput(session, input, onAccepted = onAccepted) }
            finally { withContext(NonCancellable + Dispatchers.IO) { session.close() } }
        }
    }
}
