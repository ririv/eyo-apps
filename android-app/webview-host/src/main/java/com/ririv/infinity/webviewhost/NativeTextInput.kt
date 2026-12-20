package com.ririv.infinity.webviewhost

import android.app.AlertDialog
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import androidx.core.widget.doAfterTextChanged
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import kotlin.math.roundToInt

/** 单个 Web 文档的原生文字编辑器。这里只返回草稿，保存决策仍归共享 UI。 */
internal class NativeTextInput {
    private var shown: AlertDialog? = null

    fun install(webView: WebView, entryUrl: String, origin: String) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        // 只给应用文档暴露能力；同源 iframe 也不能打开系统输入界面。
        WebViewCompat.addWebMessageListener(webView, "infinityTextInput", setOf(origin)) {
                view, message, _, isMainFrame, reply ->
            if (!isMainFrame || !pointsToSameDocument(view.url, entryUrl)) {
                reply.postMessage(result("unavailable"))
                return@addWebMessageListener
            }
            val input = runCatching { Request.decode(requireNotNull(message.data)) }.getOrNull()
            if (input == null || shown != null || !view.isShown || view.windowToken == null) {
                reply.postMessage(result("unavailable"))
                return@addWebMessageListener
            }
            show(view, input) { reply.postMessage(it) }
        }
    }

    fun dismiss() {
        shown?.dismiss()
    }

    private fun show(webView: WebView, request: Request, reply: (String) -> Unit) {
        val context = webView.context
        val editor = EditText(context).apply {
            val multiline = request.kind == FieldKind.MULTILINE
            setSingleLine(!multiline)
            inputType = request.kind.inputType
            if (multiline) {
                minLines = 3
                maxLines = 6
            } else {
                imeOptions = EditorInfo.IME_ACTION_DONE
            }
            hint = request.placeholder
            if (request.kind == FieldKind.PASSWORD) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setText(request.value)
            setSelection(text.length)
        }
        val sidePadding = (24 * context.resources.displayMetrics.density).roundToInt()
        val form = FrameLayout(context).apply {
            setPadding(sidePadding, 0, sidePadding, 0)
            addView(editor, FrameLayout.LayoutParams(-1, -2))
        }
        var response = result("cancelled")
        val dialog = AlertDialog.Builder(context)
            .setTitle(request.title)
            .setPositiveButton(request.confirmText, null)
            .setNegativeButton(request.cancelText, null)
            .setView(form)
            .apply { if (request.message.isNotEmpty()) setMessage(request.message) }
            .create()
        shown = dialog
        dialog.setOnDismissListener {
            if (shown === dialog) shown = null
            reply(response)
        }
        try {
            editor.requestFocus()
            // AlertDialog 的窗口随 IME 调整；无需移动背后的 WebView。
            // https://developer.android.com/develop/ui/views/touch-and-input/keyboard-input/visibility
            dialog.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            )
            dialog.show()
        } catch (_: WindowManager.BadTokenException) {
            shown = null
            dialog.setOnDismissListener(null)
            reply(result("unavailable"))
            return
        }
        val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        fun valid() = request.allowEmpty || editor.text.isNotBlank()
        fun submit() {
            if (!valid()) return
            response = result("confirmed", editor.text.toString())
            dialog.dismiss()
        }
        confirm.isEnabled = valid()
        confirm.setOnClickListener { submit() }
        editor.doAfterTextChanged { confirm.isEnabled = valid() }
        editor.setOnEditorActionListener { _, action, _ ->
            when (action) {
                EditorInfo.IME_ACTION_DONE -> { submit(); true }
                else -> false
            }
        }
    }

    private enum class FieldKind(val wireName: String, val inputType: Int) {
        TEXT("text", InputType.TYPE_CLASS_TEXT),
        PASSWORD("password", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD),
        MULTILINE("multiline", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE),
        URL("url", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI),
    }

    private data class Request(
        val title: String,
        val message: String,
        val value: String,
        val placeholder: String,
        val confirmText: String,
        val cancelText: String,
        val kind: FieldKind,
        val allowEmpty: Boolean,
    ) {
        companion object {
            fun decode(data: String): Request {
                val json = JSONObject(data)
                return Request(
                    title = json.getString("title"),
                    message = json.getString("message"),
                    value = json.getString("value"),
                    placeholder = json.getString("placeholder"),
                    confirmText = json.getString("confirmText"),
                    cancelText = json.getString("cancelText"),
                    kind = FieldKind.entries.single { it.wireName == json.getString("kind") },
                    allowEmpty = when (json.getString("validation")) {
                        "allowEmpty" -> true
                        "nonBlank" -> false
                        else -> error("Invalid input validation")
                    },
                )
            }
        }
    }

    private fun result(type: String, value: String? = null): String =
        JSONObject().put("type", type).put("value", value).toString()
}
