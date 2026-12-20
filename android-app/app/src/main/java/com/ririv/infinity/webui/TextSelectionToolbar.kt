package com.ririv.infinity.webui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.annotation.MainThread
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor

/** Uses Android's floating toolbar for a text range owned by the attached Web document. */
@MainThread
internal class TextSelectionToolbar(
    private val copyText: (Context, String) -> Unit = ::copySelectionToClipboard,
    private val onFinish: (String, Result) -> Unit,
) {
    enum class Result(val wireName: String) { DISMISSED("dismissed"), QUOTE("quote"), LOOKUP("lookup") }

    private class Session(
        val id: String,
        val view: View,
        var text: String,
        var bounds: Rect,
        val quoteLabel: String?,
        val lookupLabel: String?,
        var mode: ActionMode? = null,
        var result: Result = Result.DISMISSED,
    )

    private var active: Session? = null

    fun handle(view: View, params: JSONObject): JSONObject {
        val id = params.getString("selectionId")
        require(id.isNotBlank()) { "缺少选区标识" }
        when (params.getString("action")) {
            "show" -> {
                val text = params.getString("text")
                require(text.isNotEmpty()) { "文字选区为空" }
                val bounds = readBounds(view, params.getJSONObject("bounds"), params.getDouble("viewportWidth"))
                val quoteLabel = when (val value = params.get("quoteLabel")) {
                    JSONObject.NULL -> null
                    is String -> value.also { require(it.isNotBlank()) { "引用操作文案为空" } }
                    else -> error("引用操作文案无效")
                }
                val lookupLabel = when (val value = params.opt("lookupLabel")) {
                    null, JSONObject.NULL -> null
                    is String -> value.also { require(it.isNotBlank()) { "查词操作文案为空" } }
                    else -> error("查词操作文案无效")
                }
                show(view, id, text, bounds, quoteLabel, lookupLabel)
            }
            "hide" -> if (active?.id == id) clear()
            else -> error("未知文字选区操作")
        }
        return JSONObject()
    }

    fun clear() {
        val previous = active
        active = null
        previous?.mode?.finish()
    }

    private fun show(view: View, id: String, text: String, bounds: Rect, quoteLabel: String?, lookupLabel: String?) {
        val existing = active
        if (existing?.id == id && existing.view === view && existing.quoteLabel == quoteLabel && existing.lookupLabel == lookupLabel) {
            existing.text = text
            if (existing.bounds != bounds) {
                existing.bounds = bounds
                existing.mode?.invalidateContentRect()
            }
            return
        }
        clear()
        val session = Session(id, view, text, bounds, quoteLabel, lookupLabel)
        active = session
        session.mode = view.startActionMode(callback(session), ActionMode.TYPE_FLOATING)
        if (session.mode == null) {
            active = null
            error("系统文字工具栏未能打开")
        }
    }

    private fun callback(session: Session) = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            menu.add(Menu.NONE, android.R.id.copy, Menu.NONE, android.R.string.copy)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            session.quoteLabel?.let { label ->
                menu.add(Menu.NONE, QUOTE_ACTION, 1, label).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
            session.lookupLabel?.let { label ->
                menu.add(Menu.NONE, LOOKUP_ACTION, 2, label).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            // Callback2 接收 View 本地坐标；WebView 相对 Activity 的位移由系统处理。
            outRect.set(session.bounds)
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (active !== session) return false
            when (item.itemId) {
                android.R.id.copy -> copyText(session.view.context, session.text)
                QUOTE_ACTION -> {
                    if (session.quoteLabel == null) return false
                    session.result = Result.QUOTE
                }
                LOOKUP_ACTION -> {
                    if (session.lookupLabel == null) return false
                    session.result = Result.LOOKUP
                }
                else -> return false
            }
            mode.finish()
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            if (active !== session) return
            active = null
            onFinish(session.id, session.result)
        }
    }

    private fun readBounds(view: View, json: JSONObject, viewportWidth: Double): Rect {
        require(viewportWidth.isFinite() && viewportWidth > 0 && view.width > 0 && view.height > 0) {
            "文字选区没有可用的视口"
        }
        val scale = view.width / viewportWidth
        fun coordinate(key: String, limit: Int): Double {
            val value = json.getDouble(key)
            require(value.isFinite()) { "文字选区坐标无效" }
            return (value * scale).coerceIn(0.0, limit.toDouble())
        }
        val bounds = Rect(
            floor(coordinate("left", view.width)).toInt(),
            floor(coordinate("top", view.height)).toInt(),
            ceil(coordinate("right", view.width)).toInt(),
            ceil(coordinate("bottom", view.height)).toInt(),
        )
        require(!bounds.isEmpty) { "文字选区不在可见范围" }
        return bounds
    }

    companion object {
        internal const val QUOTE_ACTION = Menu.FIRST
        internal const val LOOKUP_ACTION = Menu.FIRST + 1
    }
}

private fun copySelectionToClipboard(context: Context, text: String) {
    val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
    clipboard.setPrimaryClip(ClipData.newPlainText("", text))
}
