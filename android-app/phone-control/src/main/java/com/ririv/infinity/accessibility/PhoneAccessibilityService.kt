package com.ririv.infinity.accessibility

import com.ririv.infinity.phonecontrol.GuidanceAnchor

import com.ririv.infinity.virtualdisplay.AndroidControlFailure
import com.ririv.infinity.virtualdisplay.AndroidControlFailure.Reason
import java.util.concurrent.TimeoutException

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityWindowInfo
import com.ririv.infinity.androidprivilege.PrimaryScreenGeometry
import com.ririv.infinity.virtualdisplay.AndroidDisplayInput
import com.ririv.infinity.virtualdisplay.AndroidDisplayPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Android accessibility APIs for primary-screen input and scoped application tree reads. */
class PhoneAccessibilityService : AccessibilityService() {
    private var guidanceRevision = 0L // 仅在无障碍服务主线程读取和更新。

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType !in GUIDANCE_CHANGES || event.packageName?.toString() == packageName) return
        val active = windows.singleOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        if (event.windowId == active?.id) guidanceRevision++
    }

    internal fun guidanceAnchor(): GuidanceAnchor.Window? {
        val active = windows.singleOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?: return null
        val owner = active.root?.packageName?.toString() ?: return null
        if (owner == packageName || owner in systemApprovalPackages) return null
        return GuidanceAnchor.Window(active.id, guidanceRevision)
    }

    internal fun isGuidanceCurrent(anchor: GuidanceAnchor.Window, geometry: PrimaryScreenGeometry): Boolean {
        if (anchor.revision != guidanceRevision || connected !== this || !isEnabled(this) ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return false
        return display.state == Display.STATE_ON && display.rotation == geometry.rotation && windows.any {
            it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.id == anchor.windowId
        }
    }
    override fun onInterrupt() = Unit
    override fun onServiceConnected() { connected = this }

    override fun onUnbind(intent: Intent?): Boolean {
        if (connected === this) connected = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (connected === this) connected = null
        super.onDestroy()
    }

    data class CapturedScreen(val geometry: PrimaryScreenGeometry, val jpeg: ByteArray)
    internal data class CapturedUiTree(
        val geometry: PrimaryScreenGeometry,
        val windowId: Int,
        val targetPackage: String,
        val tree: AccessibilityUiTree,
    )
    internal data class ApplicationUiTree(
        val targetPackage: String,
        val tree: AccessibilityUiTree,
    )
    enum class Availability(val id: String) {
        UNSUPPORTED("unsupported"), PERMISSION_REQUIRED("permissionRequired"), CONNECTING("connecting"), CONNECTED("connected"),
    }

    suspend fun capture(requireAuthorized: () -> Unit): CapturedScreen {
        check(Build.VERSION.SDK_INT >= 30)
        val geometry = requireScreen()
        val jpeg = withContext(Dispatchers.Main.immediate) {
            requireAuthorized()
            geometry.requireCurrent(requireScreen())
            withTimeoutOrNull(5000L) {
                suspendCancellableCoroutine { continuation ->
                    takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            try {
                                val hardware = result.hardwareBuffer.use { buffer ->
                                    checkNotNull(Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)) { "无法读取无障碍截图" }
                                }
                                continuation.resume(hardware, onCancellation = { _, unused, _ -> unused.recycle() })
                            } catch (error: Exception) {
                                continuation.resumeWithException(error)
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            val reason = if (errorCode == ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
                                Reason.AUTHORIZATION_REQUIRED else Reason.SCREENSHOT_UNAVAILABLE
                            continuation.resumeWithException(AndroidControlFailure(reason, when (errorCode) {
                                ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "无障碍截图太频繁，请稍后重试"
                                ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> "当前窗口禁止截图"
                                ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "无障碍服务未授权"
                                else -> "系统未能截取主屏（错误码 $errorCode）"
                            }))
                        }
                    })
                }.let { result ->
                    // withContext 返回值若因取消而丢弃，资源仍在这里释放。
                    try {
                        requireAuthorized()
                        geometry.requireCurrent(requireScreen())
                        check(result.width == geometry.width && result.height == geometry.height) { "截图尺寸与主屏不一致，请重新截图" }
                        withContext(Dispatchers.Default) { encodeJpeg(result) }
                    } finally {
                        result.recycle()
                    }
                }
            } ?: throw TimeoutException("等待无障碍截图超时")
        }
        requireAuthorized()
        geometry.requireCurrent(requireScreen())
        return CapturedScreen(geometry, jpeg)
    }

    private fun encodeJpeg(hardware: Bitmap): ByteArray {
        val software = checkNotNull(hardware.copy(Bitmap.Config.ARGB_8888, false)) { "无法转换无障碍截图" }
        try {
            return ByteArrayOutputStream().use { output ->
                check(software.compress(Bitmap.CompressFormat.JPEG, 80, output)) { "无障碍截图编码失败" }
                check(output.size() in 1..8 * 1024 * 1024) { "无障碍截图大小超出限制" }
                output.toByteArray()
            }
        } finally {
            software.recycle()
        }
    }

    internal suspend fun readUiTree(requireAuthorized: () -> Unit): CapturedUiTree = withContext(Dispatchers.IO) {
        requireAuthorized()
        val geometry = requireScreen()
        val window = requireActiveApplicationWindow()
        val captured = readApplicationTree(window)
        requireAuthorized()
        geometry.requireCurrent(requireScreen())
        requireSameWindow(window.id)
        CapturedUiTree(geometry, window.id, captured.targetPackage, captured.tree)
    }

    internal suspend fun readDisplayUiTree(displayId: Int, requireAuthorized: () -> Unit): ApplicationUiTree =
        withContext(Dispatchers.IO) {
            check(Build.VERSION.SDK_INT >= 30) { "副屏控件树需要 Android 11 或更高版本" }
            require(displayId > Display.DEFAULT_DISPLAY) { "副屏控件树不能以主屏为目标" }
            requireAuthorized()
            requireUnlocked()
            val window = requireFocusedDisplayWindow(displayId)
            val captured = readApplicationTree(window)
            requireAuthorized()
            requireUnlocked()
            check(requireFocusedDisplayWindow(displayId).id == window.id) { "Android 副屏窗口已切换，请重新读取控件树" }
            captured
        }

    private fun readApplicationTree(window: AccessibilityWindowInfo): ApplicationUiTree {
        val root = checkNotNull(window.root) { "当前窗口没有提供无障碍控件树" }
        val target = checkNotNull(root.packageName?.toString()) { "无法识别当前应用" }
        if (target == packageName || target in systemApprovalPackages) {
            throw SecurityException("不能读取 Eyo 或系统授权界面的控件树")
        }
        val tree = AccessibilityUiTree.read(AndroidUiTreeNode(root))
        check(tree.nodes.length() > 0) { "当前窗口没有可读取的无障碍控件" }
        return ApplicationUiTree(target, tree)
    }

    @androidx.annotation.RequiresApi(30)
    private fun requireFocusedDisplayWindow(displayId: Int): AccessibilityWindowInfo {
        // 副屏的输入焦点属于本屏；系统全局活动窗口可能在另一块屏上。
        val focused = windowsOnAllDisplays[displayId]?.singleOrNull { it.displayId == displayId && it.isFocused }
        return checkNotNull(focused?.takeIf { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }) {
            "当前会话的 Android 副屏没有可读取的焦点应用窗口"
        }
    }

    // getWindows() 只返回默认显示屏的交互窗口；不从键盘、系统弹窗或副屏补读。
    private fun requireActiveApplicationWindow(): AccessibilityWindowInfo =
        checkNotNull(windows.singleOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }) {
            "手机主屏没有可读取的活动应用窗口"
        }

    private fun requireSameWindow(windowId: Int) {
        if (requireActiveApplicationWindow().id != windowId)
            throw AndroidControlFailure(Reason.SCREENSHOT_REQUIRED, "主屏窗口已切换，请重新读取控件树")
    }

    internal suspend fun inputFromUiTree(
        input: AndroidDisplayInput,
        geometry: PrimaryScreenGeometry,
        windowId: Int,
        requireAuthorized: () -> Unit,
        onAccepted: () -> Unit,
    ) = input(input, geometry, {
        requireAuthorized()
        requireSameWindow(windowId)
    }, onAccepted, requireAfter = requireAuthorized)

    suspend fun input(
        input: AndroidDisplayInput,
        geometry: PrimaryScreenGeometry,
        requireAuthorized: () -> Unit,
        onAccepted: () -> Unit,
    ) = input(input, geometry, requireAuthorized, onAccepted, requireAfter = requireAuthorized)

    private suspend fun input(
        input: AndroidDisplayInput,
        geometry: PrimaryScreenGeometry,
        requireBefore: () -> Unit,
        onAccepted: () -> Unit,
        requireAfter: () -> Unit,
    ) = withContext(Dispatchers.Main.immediate) {
        requireBefore()
        geometry.requireCurrent(requireScreen())
        when (input) {
            is AndroidDisplayInput.Key -> {
                // 无障碍不能注入任意 keyCode；系统返回和主页有各自的公开操作。
                val action = when (input.keyCode) {
                    android.view.KeyEvent.KEYCODE_BACK -> GLOBAL_ACTION_BACK
                    android.view.KeyEvent.KEYCODE_HOME -> GLOBAL_ACTION_HOME
                    else -> error("无障碍只支持返回键和主页键，其它按键需要本机 ADB 或 Shizuku／Sui")
                }
                check(performGlobalAction(action)) { "系统未执行无障碍导航操作" }
            }
            is AndroidDisplayInput.Tap -> gesture(input.point, input.point, 50L, geometry, onAccepted)
            is AndroidDisplayInput.Swipe -> gesture(input.from, input.to, input.durationMs.toLong(), geometry, onAccepted)
        }
        requireAfter()
    }

    private suspend fun gesture(
        from: AndroidDisplayPoint,
        to: AndroidDisplayPoint,
        duration: Long,
        geometry: PrimaryScreenGeometry,
        onAccepted: () -> Unit,
    ) {
        check(!getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) {
            "系统正在使用触摸探索，无法保证坐标手势准确"
        }
        val root = checkNotNull(rootInActiveWindow) { "当前窗口不可用，不能发送无障碍手势" }
        val target = root.packageName?.toString()
        check(target != null && target != packageName && target !in systemApprovalPackages) {
            "请由用户手动操作系统授权或 Eyo 设置"
        }
        val path = Path().apply {
            moveTo(from.x * (geometry.width - 1), from.y * (geometry.height - 1))
            if (from != to) lineTo(to.x * (geometry.width - 1), to.y * (geometry.height - 1))
        }
        val gesture = GestureDescription.Builder().setDisplayId(Display.DEFAULT_DISPLAY)
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
        withTimeoutOrNull(duration + 3000L) {
            suspendCancellableCoroutine<Unit> { continuation ->
                val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { continuation.resume(Unit) }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        continuation.resumeWithException(IllegalStateException("系统取消了无障碍手势"))
                    }
                }, null)
                if (accepted) onAccepted()
                else continuation.resumeWithException(IllegalStateException("系统拒绝了无障碍手势"))
            }
        } ?: throw TimeoutException("等待无障碍手势完成超时")
    }

    @Suppress("DEPRECATION")
    private fun requireScreen(): PrimaryScreenGeometry {
        check(current(this) === this) { "无障碍服务已断开，请重新开启" }
        check(!getSystemService(KeyguardManager::class.java).isKeyguardLocked) { "手机处于锁屏状态，不能操作主屏" }
        val display = checkNotNull(getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)) {
            "手机主屏不可用"
        }
        check(display.state == Display.STATE_ON) { "手机主屏未点亮" }
        val size = android.util.DisplayMetrics().also(display::getRealMetrics)
        return PrimaryScreenGeometry(size.widthPixels, size.heightPixels, display.rotation)
    }

    private fun requireUnlocked() {
        check(current(this) === this) { "无障碍服务已断开，请重新开启" }
        check(!getSystemService(KeyguardManager::class.java).isKeyguardLocked) { "手机锁屏时不能读取副屏控件树" }
    }

    companion object {
        private val GUIDANCE_CHANGES = setOf(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED, AccessibilityEvent.TYPE_VIEW_CLICKED)
        @Volatile private var connected: PhoneAccessibilityService? = null
        internal val systemApprovalPackages = setOf("android", "com.android.settings", "com.android.systemui",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.packageinstaller", "com.google.android.packageinstaller", "com.oplus.appdetail")

        fun component(context: Context) = ComponentName(context, PhoneAccessibilityService::class.java)

        @Suppress("DEPRECATION")
        fun supported(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 30) return false
            return try { context.packageManager.getServiceInfo(component(context), 0).enabled }
            catch (_: PackageManager.NameNotFoundException) { false }
        }

        fun current(context: Context): PhoneAccessibilityService? =
            connected?.takeIf { isEnabled(context) }

        fun availability(context: Context): Availability = when {
            !supported(context) -> Availability.UNSUPPORTED
            current(context) != null -> Availability.CONNECTED
            isEnabled(context) -> Availability.CONNECTING
            else -> Availability.PERMISSION_REQUIRED
        }

        /** 以系统设置中的已启用列表为准，服务进程是否已绑定不影响授权判断。 */
        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?: return false
            val self = component(context)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == self }
        }

        /**
         * Android 13+ 侧载应用的无障碍开关被系统置灰，需先在应用信息里「允许受限设置」。
         * 该 AppOp 未公开常量，按字符串查询；系统不认识或不允许普通应用查询（如 ColorOS 要求 GET_APP_OPS_STATS）时视为未受限，
         * 由系统设置页自行提示受限。
         */
        fun isRestricted(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
            val appOps = context.getSystemService(AppOpsManager::class.java)
            return try {
                appOps.unsafeCheckOpNoThrow(RESTRICTED_SETTINGS_OP, Process.myUid(), context.packageName) !=
                    AppOpsManager.MODE_ALLOWED
            } catch (_: IllegalArgumentException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }

        private const val RESTRICTED_SETTINGS_OP = "android:access_restricted_settings"
    }
}
