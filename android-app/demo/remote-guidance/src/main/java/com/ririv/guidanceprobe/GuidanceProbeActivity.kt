package com.ririv.guidanceprobe

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.ririv.infinity.agentpointer.PrimaryScreenPassiveOverlay
import com.ririv.infinity.screenguidance.GuidanceDrawing
import com.ririv.infinity.screenguidance.ScreenGuidanceOverlay
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Standalone experiment; no agent session, application settings, or user content is loaded. */
class GuidanceProbeActivity : Activity() {
    private enum class Target(val label: String) { A("目标 A"), B("目标 B") }
    private sealed interface Scene {
        data object Empty : Scene
        data class Guide(val target: Target) : Scene
        data object SharedRenderer : Scene
        data object OtherApp : Scene
    }

    private val main = Handler(Looper.getMainLooper())
    private val endExternalPreview = Runnable { clear("跨应用演示已结束") }
    private lateinit var preview: RemoteGuidancePreview
    private lateinit var shared: ScreenGuidanceOverlay
    private lateinit var moveButton: Button
    private lateinit var status: TextView
    private lateinit var targetA: Button
    private lateinit var targetB: Button
    private var scene: Scene = Scene.Empty
    private var taps = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preview = RemoteGuidancePreview(this)
        shared = ScreenGuidanceOverlay(PrimaryScreenPassiveOverlay(this))
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(12, 21, 33))
            addView(label("AI 画布试验", 28f).apply { setTypeface(typeface, Typeface.BOLD) })
            addView(label("Remote Compose · 原生透传浮层", 15f), params(top = 8))
            addView(label("先显示蓝色标注，再移动它。标注不会替你点击：直接点下面的真实按钮。", 16f), params(top = 22))
            addView(LinearLayout(context).apply {
                addView(action("显示标注") { showTargets() }, half())
                moveButton = action("移动标注") { moveTarget() }.also { addView(it, half(gap = 8)) }
            }, params(top = 18))
            addView(LinearLayout(context).apply {
                addView(action("清除") { clear("已清除") }, half())
                addView(action("跨应用试一下") { showOverSettings() }, half(gap = 8))
            }, params(top = 4))

            addView(LinearLayout(context).apply {
                targetA = action(Target.A.label) { tapped(Target.A) }.also { addView(it, half()) }
                targetB = action(Target.B.label) { tapped(Target.B) }.also { addView(it, half(gap = 8)) }
            }, params(top = 144))
            status = label("未显示标注", 15f).also { addView(it, params(top = 22)) }
            addView(action("验证主应用画布") { showSharedRenderer() }, params(top = 16))
        }
        moveButton.isEnabled = false
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(safe.left + dp(20), safe.top + dp(24), safe.right + dp(20), safe.bottom + dp(16))
            insets
        }
        setContentView(view)
    }

    private fun showTargets() {
        if (!requireOverlayPermission()) return
        shared.clear()
        scene = Scene.Guide(Target.A)
        preview.show(::rejectedDrawing) { player ->
            val origin = IntArray(2).also(player::getLocationOnScreen)
            val rect = screenBounds(targetA).apply { offset(-origin[0].toFloat(), -origin[1].toFloat()) }
            GuidanceDocument.target(player.width, player.height, rect, resources.displayMetrics.density)
        }
        moveButton.isEnabled = true
        status.text = "标注：目标 A · 点击次数：$taps"
    }

    private fun moveTarget() {
        val current = scene as? Scene.Guide ?: return
        val next = if (current.target == Target.A) Target.B else Target.A
        val offset = if (next == Target.B) screenBounds(targetB).centerX() - screenBounds(targetA).centerX() else 0f
        preview.move(offset)
        scene = Scene.Guide(next)
        status.text = "标注：${next.label} · 点击次数：$taps"
    }

    private fun tapped(target: Target) {
        taps++
        val marked = (scene as? Scene.Guide)?.target
        val match = if (marked == target) " · 与标注一致" else ""
        status.text = "真实按钮：${target.label} · 点击 $taps 次$match"
    }

    private fun showOverSettings() {
        if (!requireOverlayPermission()) return
        shared.clear()
        scene = Scene.OtherApp
        moveButton.isEnabled = false
        preview.show(::rejectedDrawing) { player ->
            GuidanceDocument.external(player.width, player.height, resources.displayMetrics.density)
        }
        main.removeCallbacks(endExternalPreview)
        main.postDelayed(endExternalPreview, 20_000)
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }

    @Suppress("DEPRECATION")
    private fun showSharedRenderer() {
        if (!requireOverlayPermission()) return
        clear("主应用画布：点下方已标注的 B 按钮")
        val display = android.util.DisplayMetrics().also(windowManager.defaultDisplay::getRealMetrics)
        val target = screenBounds(targetB)
        fun point(x: Float, y: Float) = JSONArray(listOf((x / (display.widthPixels - 1)).coerceIn(0f, 1f),
            (y / (display.heightPixels - 1)).coerceIn(0f, 1f)))
        fun shape(type: String, color: String) = JSONObject().put("type", type).put("color", color)
        val drawing = GuidanceDrawing.parse(JSONArray()
            .put(shape("box", "blue").put("from", point(target.left - dp(5), target.top - dp(5)))
                .put("to", point(target.right + dp(5), target.bottom + dp(5))))
            .put(shape("arrow", "yellow").put("from", point(target.centerX() - dp(28), target.top - dp(48)))
                .put("to", point(target.centerX(), target.top - dp(8))))
            .put(shape("label", "mint").put("at", point(target.centerX(), target.top - dp(72))).put("text", "请点目标 B")))
        scene = Scene.SharedRenderer
        shared.show("demo", display.widthPixels, display.heightPixels, drawing) { scene == Scene.SharedRenderer }
    }

    private fun requireOverlayPermission(): Boolean {
        if (Settings.canDrawOverlays(this)) return true
        status.text = "需要为「画布试验」开启悬浮窗权限；返回后再点一次。"
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        return false
    }

    private fun clear(message: String) {
        main.removeCallbacks(endExternalPreview)
        preview.clear()
        shared.clear()
        scene = Scene.Empty
        moveButton.isEnabled = false
        status.text = message
    }

    private fun rejectedDrawing(reason: String) = clear("Remote Compose 未显示标注：$reason")

    override fun onRestart() {
        super.onRestart()
        if (scene == Scene.OtherApp) clear("跨应用演示已结束")
    }

    override fun onStop() {
        if (scene is Scene.Guide || scene == Scene.SharedRenderer) clear("离开页面，已清除标注")
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacks(endExternalPreview)
        preview.clear()
        shared.clear()
        super.onDestroy()
    }

    private fun screenBounds(view: View): RectF {
        val screen = IntArray(2).also(view::getLocationOnScreen)
        return RectF(screen[0].toFloat(), screen[1].toFloat(), (screen[0] + view.width).toFloat(),
            (screen[1] + view.height).toFloat())
    }

    private fun label(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.rgb(221, 238, 250))
    }

    private fun action(value: String, block: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        gravity = Gravity.CENTER
        setOnClickListener { block() }
    }

    private fun params(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun half(gap: Int = 0) = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(gap) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
