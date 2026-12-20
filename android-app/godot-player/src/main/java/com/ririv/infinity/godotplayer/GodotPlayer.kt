package com.ririv.infinity.godotplayer

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.ResultReceiver
import android.view.Display
import android.view.ViewTreeObserver
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.godotengine.godot.Godot
import org.godotengine.godot.GodotActivity
import org.godotengine.godot.GodotLib

private const val EXTRA_DISPLAY_ID = "com.ririv.infinity.godotplayer.DISPLAY_ID"
private const val EXTRA_PREVIEW_PACK = "com.ririv.infinity.godotplayer.PREVIEW_PACK"
private const val RESTARTED_GODOT_INSTANCE_ID = 664

internal data class GodotPreviewLaunch(
    val displayId: Int, val log: File, val receiver: ResultReceiver, val taskIcons: ResultReceiver,
) {
    init { require(displayId > Display.DEFAULT_DISPLAY) { "Godot 预览必须使用 Android 副屏" } }
}

object GodotPlayer {
    /** Opens the system document picker for a Godot project pack. */
    fun pickPack(host: Activity) {
        host.startActivity(Intent(host, GodotPackPickerActivity::class.java))
    }

    /** Resolves the workspace display after staging the pack and waits for native startup. */
    suspend fun preview(
        context: Context,
        source: GodotPreviewSource,
        onTaskIcon: (GodotPreviewTaskIcon) -> Unit,
        prepareDisplay: suspend () -> Int,
    ): GodotPreviewResult = GodotPreview.run(context, source, onTaskIcon, prepareDisplay)

    internal fun play(host: Activity, pack: File) {
        start(host, pack)
    }

    internal fun start(host: Context, pack: File, preview: GodotPreviewLaunch? = null) {
        val arguments = mutableListOf("--main-pack", pack.absolutePath)
        // Android 以任务根组件决定最近任务策略；副屏不能复用独立播放器的任务。
        val activity = if (preview == null) GodotPlayerActivity::class.java else GodotPreviewActivity::class.java
        val intent = Intent(host, activity)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (preview != null) {
            arguments.addAll(listOf("--log-file", preview.log.absolutePath))
            intent.putExtra(EXTRA_DISPLAY_ID, preview.displayId)
            intent.putExtra(EXTRA_PREVIEW_PACK, pack.absolutePath)
            intent.putExtra(GodotPreview.EXTRA_RESULT, preview.receiver)
            intent.putExtra(GodotPreview.EXTRA_TASK_ICON_REPORT, preview.taskIcons)
        }
        intent.putExtra(GodotActivity.EXTRA_COMMAND_LINE_PARAMS, arguments.toTypedArray())
        host.startActivity(intent, host.displayLaunchOptions(intent))
    }
}

private fun Intent.previewDisplayId(): Int? =
    if (hasExtra(EXTRA_DISPLAY_ID)) getIntExtra(EXTRA_DISPLAY_ID, Display.INVALID_DISPLAY) else null

private fun Context.displayLaunchOptions(intent: Intent): Bundle? {
    val displayId = intent.previewDisplayId() ?: return null
    check(displayId > Display.DEFAULT_DISPLAY) { "Godot 预览必须使用 Android 副屏" }
    check(packageManager.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS)) {
        "此设备不支持在 Android 副屏启动应用"
    }
    check(getSystemService(DisplayManager::class.java).getDisplay(displayId)?.isValid == true) {
        "Godot 预览的 Android 副屏已经关闭"
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        check(getSystemService(ActivityManager::class.java).isActivityStartAllowedOnDisplay(this, displayId, intent)) {
            "Android 不允许在当前副屏启动 Godot"
        }
    }
    return ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
}

internal class GodotPreviewActivity : GodotPlayerActivity()

internal open class GodotPlayerActivity : GodotWindowActivity() {
    private var startupReceiver: ResultReceiver? = null
    private var observedDisplayId: Int? = null
    private val displayFrameObserver = ViewTreeObserver.OnPreDrawListener {
        val actual = actualDisplayId()
        if (actual != null && actual != observedDisplayId && !isFinishing && !isOnTargetDisplay(actual)) {
            finish()
            false
        } else true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        startupReceiver = IntentCompat.getParcelableExtra(intent, GodotPreview.EXTRA_RESULT, ResultReceiver::class.java)
        if (!isOnTargetDisplay()) {
            reportStartup(GodotPreview.FAILED, "Godot 未进入指定的 Android 副屏")
            intent.removeExtra(EXTRA_COMMAND_LINE_PARAMS)
            super.onCreate(savedInstanceState)
            finish()
            return
        }
        startupReceiver?.send(GodotPreview.ATTACHED, Bundle().apply {
            putInt(GodotPreview.EXTRA_TASK_ID, taskId)
            putInt(GodotPreview.EXTRA_DISPLAY, requireNotNull(intent.previewDisplayId()))
        })
        super.onCreate(savedInstanceState)
        // 只换显示器但没有公开配置变化时，Android 不一定调用 onConfigurationChanged。
        // 从画面进入绘制时核对显示器变化；同屏后续帧不再读取许可。
        if (intent.previewDisplayId() != null) window.decorView.viewTreeObserver.addOnPreDrawListener(displayFrameObserver)
        if (getGodot()?.renderView == null) reportStartup(GodotPreview.FAILED)
    }

    override fun onGodotMainLoopStarted() {
        super.onGodotMainLoopStarted()
        // 在引擎线程读取已生效的项目设置，图像解码在 IO 线程，不阻塞进入主循环的回执。
        val configuredIcon = if (intent.hasExtra(EXTRA_PREVIEW_PACK)) GodotLib.getGlobal("application/config/icon") else null
        runOnUiThread {
            if (isOnTargetDisplay()) {
                reportStartup(GodotPreview.STARTED)
                if (configuredIcon != null) reportTaskIcon(configuredIcon)
            } else {
                reportStartup(GodotPreview.FAILED, "Godot 启动期间 Android 副屏已切换")
                finish()
            }
        }
    }

    private fun reportTaskIcon(resource: String) {
        val target = intent.previewDisplayId() ?: return
        val pack = intent.getStringExtra(EXTRA_PREVIEW_PACK) ?: return
        val receiver = IntentCompat.getParcelableExtra(intent, GodotPreview.EXTRA_TASK_ICON_REPORT, ResultReceiver::class.java) ?: return
        val rootTask = taskId
        lifecycleScope.launch {
            val icon = withContext(Dispatchers.IO) { GodotProjectIcon.read(File(pack), resource) }
            if (actualDisplayId() != target || isFinishing) return@launch
            receiver.send(target, Bundle().apply {
                putInt(GodotPreview.EXTRA_TASK_ID, rootTask)
                putParcelable(GodotPreview.EXTRA_TASK_ICON, icon)
            })
        }
    }

    override fun onGodotForceQuit(instance: Godot) {
        runOnUiThread { if (instance === getGodot()) reportStartup(GodotPreview.FAILED) }
        super.onGodotForceQuit(instance)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 平台可以原地修改显示器配置，不一定再次调用 onCreate。
        if (!isOnTargetDisplay()) finish()
    }

    override fun onDestroy() {
        if (intent.previewDisplayId() != null) window.decorView.viewTreeObserver.removeOnPreDrawListener(displayFrameObserver)
        reportStartup(GodotPreview.FAILED)
        super.onDestroy()
    }

    private fun reportStartup(status: Int, reason: String? = null) {
        val receiver = startupReceiver
        startupReceiver = null
        receiver?.send(status, reason?.let { Bundle().apply { putString(GodotPreview.EXTRA_REASON, it) } })
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        val requested = retrieveCommandLineParamsFromLaunchIntent(newIntent)
        if (requested.toList() != getCommandLine()) {
            restart(newIntent)
        }
    }

    override fun onGodotRestartRequested(instance: Godot) {
        runOnUiThread {
            if (instance === getGodot()) restart(restartIntent())
        }
    }

    override fun onNewGodotInstanceRequested(args: Array<String>): Int {
        if (intent.previewDisplayId() == null) return super.onNewGodotInstanceRequested(args)
        val nextIntent = restartIntent()
            .putExtra(EXTRA_COMMAND_LINE_PARAMS, retrieveCommandLineParamsFromLaunchIntent() + args)
        runOnUiThread { restart(nextIntent) }
        // GodotActivity 用此 ID 表示由宿主重建的实例。
        return RESTARTED_GODOT_INSTANCE_ID
    }

    private fun restartIntent(): Intent = Intent(intent).apply { removeExtra(GodotPreview.EXTRA_RESULT) }

    private fun restart(intent: Intent) {
        val options = try {
            if (intent.previewDisplayId() != null && actualDisplayId() == Display.DEFAULT_DISPLAY &&
                checkTargetDisplay(intent, Display.DEFAULT_DISPLAY))
                ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
            else displayLaunchOptions(intent)
        } catch (error: IllegalStateException) {
            val receiver = IntentCompat.getParcelableExtra(intent, GodotPreview.EXTRA_RESULT, ResultReceiver::class.java)
            receiver?.send(GodotPreview.FAILED, Bundle().apply { putString(GodotPreview.EXTRA_REASON, error.message) })
            android.util.Log.e("GodotPlayer", "无法在目标副屏重启 Godot", error)
            finish()
            return
        }
        triggerRebirth(options, intent)
    }

    // 不依赖最近任务是否可见：只有原副屏或用户明确授权的主屏可以继续运行预览。
    private fun isOnTargetDisplay(actual: Int? = actualDisplayId()): Boolean =
        checkTargetDisplay(intent, actual).also { if (it) observedDisplayId = actual }

    private fun checkTargetDisplay(intent: Intent, actual: Int?): Boolean {
        val origin = intent.previewDisplayId() ?: return true
        val pack = intent.getStringExtra(EXTRA_PREVIEW_PACK) ?: return false
        return try {
            GodotDisplayHandoff.observeDisplay(File(pack), origin, taskId, actual)
        } catch (error: IOException) {
            android.util.Log.e("GodotPlayer", "无法确认预览的跨屏授权", error)
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun actualDisplayId(): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.displayId
        else windowManager.defaultDisplay.displayId
}
