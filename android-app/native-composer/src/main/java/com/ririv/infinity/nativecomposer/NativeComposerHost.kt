package com.ririv.infinity.nativecomposer

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.ceil
import org.json.JSONObject

/** 草稿与提交控制器；原生输入和按钮通过语义动作复用 Web 业务弹层。 */
class NativeComposerHost(
    context: Context,
    draftSurface: NativeDraftSurface = NativeDraftSurface.WORKSPACE,
    private val onPersistenceFailure: (Throwable) -> Unit,
    private val onFocusChanged: (Boolean) -> Unit,
    private val onCompactSubmissionAccepted: () -> Unit,
    private val emit: (JSONObject) -> Unit,
) {
    companion object {
        fun containsInput(host: View?, x: Float, y: Float): Boolean {
            val parent = host as? FrameLayout ?: return false
            for (index in 0 until parent.childCount) {
                val owner = parent.getChildAt(index).tag as? NativeComposerHost ?: continue
                if (owner.mainBounds.contains(x.toInt(), y.toInt())) return true
            }
            return false
        }
    }

    internal class Editor(
        val id: String,
        val key: String,
        placeholder: String,
        label: String,
        presentation: ComposerPresentation,
        content: String,
    ) {
        var value by mutableStateOf(TextFieldValue(content, TextRange(content.length)))
        var placeholder by mutableStateOf(placeholder)
        var label by mutableStateOf(label)
        var presentation by mutableStateOf(presentation)
        var focused by mutableStateOf(false)
        var windowFocused by mutableStateOf(true)
        var focusVersion by mutableIntStateOf(0)
        var height by
            mutableIntStateOf(if (presentation.variant == ComposerVariant.COMPACT) 56 else 104)
    }

    internal sealed interface Attachment {
        data object Hidden : Attachment

        data class Shown(val editor: Editor) : Attachment
    }

    internal var attachment: Attachment by mutableStateOf(Attachment.Hidden)
        private set

    internal var imeBottom by mutableIntStateOf(0)
        private set

    private var parent: FrameLayout? = null
    private var mount: ComposeView? = null
    private val mainBounds = Rect()
    private val main = Handler(Looper.getMainLooper())
    private val file = AtomicFile(File(context.filesDir, draftSurface.fileName))
    private val writer = Executors.newSingleThreadExecutor()
    private val drafts =
        ComposerDrafts(
            if (file.baseFile.exists()) file.openRead().bufferedReader().use { it.readText() }
            else null
        )

    private enum class Lifetime {
        ACTIVE,
        CLOSED,
    }

    private var lifetime = Lifetime.ACTIVE

    private enum class Persistence {
        HEALTHY,
        FAILED,
    }

    private var persistence = Persistence.HEALTHY

    fun bindHost(view: View?) {
        detach()
        mount?.let {
            (it.parent as? FrameLayout)?.removeView(it)
            it.disposeComposition()
        }
        parent = view as? FrameLayout
        mount = parent?.let { root ->
            ComposeView(root.context).also { ui ->
                ui.tag = this
                ui.setContent { NativeMainComposer(this) }
                root.addView(ui, FrameLayout.LayoutParams(-1, -1))
            }
        }
    }

    @Composable
    fun CompactContent(modifier: Modifier = Modifier) {
        val editor = (attachment as? Attachment.Shown)?.editor ?: return
        if (editor.presentation.variant == ComposerVariant.COMPACT)
            ComposerContent(this, editor, modifier)
    }

    fun detach() {
        attachment = Attachment.Hidden
        mainBounds.setEmpty()
        onFocusChanged(false)
        save()
    }

    fun close() {
        if (lifetime == Lifetime.CLOSED) return
        detach()
        mount?.disposeComposition()
        mount?.let { (it.parent as? FrameLayout)?.removeView(it) }
        mount = null
        parent = null
        main.removeCallbacks(persist)
        persist.run()
        lifetime = Lifetime.CLOSED
        writer.shutdown()
    }

    fun handle(params: JSONObject): JSONObject {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (params.getString("action") == "close") {
            if ((attachment as? Attachment.Shown)?.editor?.id == params.getString("editorId"))
                detach()
            return JSONObject()
        }
        if (params.getString("action") == "open") {
            detach()
            val key = params.getString("document")
            val editor =
                Editor(
                    params.getString("editorId"),
                    key,
                    params.getString("placeholder"),
                    params.getString("label"),
                    ComposerPresentation.parse(params.getJSONObject("presentation")),
                    drafts.read(key).content.text,
                )
            attachment = Attachment.Shown(editor)
            return snapshot(editor)
        }
        if (params.getString("action") == "finish") {
            val completion =
                drafts.finish(params.getLong("submissionId"), params.getBoolean("accepted"))
            (attachment as? Attachment.Shown)
                ?.editor
                ?.takeIf { it.key == completion.submission.key }
                ?.let { editor ->
                    // 草稿可清理同一文档的重挂载视图，键盘只交还给发出提交的原编辑器。
                    val dismissIme = completion is ComposerDrafts.Completion.Cleared &&
                        editor.id == completion.submission.editorId &&
                        editor.presentation.variant == ComposerVariant.COMPACT &&
                        editor.focused && editor.windowFocused && editor.value.composition == null
                    val draft = completion.draft
                    if (editor.value.text != draft.content.text)
                        editor.value =
                            TextFieldValue(draft.content.text, TextRange(draft.content.text.length))
                    if (dismissIme) onCompactSubmissionAccepted()
                    changed(editor)
                }
            save()
            return JSONObject()
        }
        val editor = (attachment as? Attachment.Shown)?.editor ?: error("原生输入栏尚未挂载")
        require(editor.id == params.getString("editorId")) { "原生输入实例已失效" }
        return when (params.getString("action")) {
            "configure" -> {
                editor.placeholder = params.getString("placeholder")
                editor.label = params.getString("label")
                editor.presentation =
                    ComposerPresentation.parse(params.getJSONObject("presentation"))
                if (!editor.presentation.visible) mainBounds.setEmpty()
                JSONObject()
            }
            "read" -> snapshot(editor)
            "focus" -> {
                editor.focusVersion++
                JSONObject()
            }
            "replace" -> {
                replace(editor, ComposerDrafts.Content.parse(params.getJSONObject("content")))
                if (params.getBoolean("focus")) editor.focusVersion++
                snapshot(editor)
            }
            "appendTextBlock" -> {
                val block = params.getString("text")
                require(block.isNotBlank()) { "输入栏追加内容为空" }
                val previous = editor.value.text
                val separator = when {
                    previous.isEmpty() || previous.endsWith("\n\n") -> ""
                    previous.endsWith('\n') -> "\n"
                    else -> "\n\n"
                }
                val text = previous + separator + block + "\n\n"
                edited(editor, TextFieldValue(text, TextRange(text.length)))
                editor.focusVersion++
                snapshot(editor)
            }
            "insert" -> {
                val start = params.getInt("start")
                val draft =
                    drafts.insert(
                        editor.key,
                        start,
                        params.getInt("end"),
                        params.getJSONObject("data"),
                    )
                editor.value =
                    TextFieldValue(
                        draft.content.text,
                        TextRange(
                            start + params.getJSONObject("data").getString("displayName").length + 1
                        ),
                    )
                editor.focusVersion++
                changed(editor)
                snapshot(editor)
            }
            "triggerFile" -> {
                val value = editor.value
                val start = value.selection.min
                val end = value.selection.max
                val prefix = if (start > 0 && !value.text[start - 1].isWhitespace()) " " else ""
                edited(
                    editor,
                    value.copy(
                        text = value.text.replaceRange(start, end, "$prefix@"),
                        selection = TextRange(start + prefix.length + 1),
                    ),
                )
                editor.focusVersion++
                snapshot(editor)
            }
            "begin" -> snapshot(editor).put("submissionId", drafts.begin(editor.key, editor.id).id)
            else -> error("未知原生输入动作")
        }
    }

    internal fun edited(editor: Editor, next: TextFieldValue) {
        if ((attachment as? Attachment.Shown)?.editor !== editor) return
        val previous = editor.value.text
        if (previous != next.text) {
            var prefix = 0
            while (
                prefix < previous.length &&
                    prefix < next.text.length &&
                    previous[prefix] == next.text[prefix]
            ) prefix++
            var suffix = 0
            while (
                suffix < previous.length - prefix &&
                    suffix < next.text.length - prefix &&
                    previous[previous.length - 1 - suffix] ==
                        next.text[next.text.length - 1 - suffix]
            ) suffix++
            drafts.edit(
                editor.key,
                next.text,
                prefix,
                previous.length - prefix - suffix,
                next.text.length - prefix - suffix,
            )
        }
        editor.value = next
        changed(editor)
    }

    private fun replace(editor: Editor, content: ComposerDrafts.Content) {
        val draft = drafts.replace(editor.key, content)
        editor.value = TextFieldValue(draft.content.text, TextRange(draft.content.text.length))
        changed(editor)
    }

    internal fun mentions(editor: Editor) = drafts.read(editor.key).content.mentions

    internal fun focused(editor: Editor, value: Boolean) {
        if (editor.focused == value) return
        editor.focused = value
        onFocusChanged(value)
        changed(editor)
    }

    internal fun measured(editor: Editor, pixels: Int, density: Float) {
        val next = ceil(pixels / density.toDouble()).toInt()
        if (editor.height != next) {
            editor.height = next
            changed(editor)
        }
    }

    internal fun mainBounds(bounds: androidx.compose.ui.geometry.Rect) {
        mainBounds.set(
            bounds.left.toInt(),
            bounds.top.toInt(),
            bounds.right.toInt(),
            bounds.bottom.toInt(),
        )
    }

    internal fun clearMainBounds() = mainBounds.setEmpty()

    internal fun action(editor: Editor, id: String) {
        if ((attachment as? Attachment.Shown)?.editor === editor)
            emit(JSONObject().put("editorId", editor.id).put("type", "action").put("actionId", id))
    }

    fun onImeAnimation(bottomPx: Int, safeBottomPx: Int) {
        imeBottom = ComposerPlacement.bottomInset(bottomPx, safeBottomPx)
    }

    private fun snapshot(editor: Editor): JSONObject {
        val draft = drafts.read(editor.key)
        return JSONObject()
            .put("type", "snapshot")
            .put("editorId", editor.id)
            .put("revision", draft.revision)
            .put("content", draft.content.json())
            .put("selectionStart", editor.value.selection.min)
            .put("selectionEnd", editor.value.selection.max)
            .put("focused", editor.focused && editor.windowFocused)
            .put("height", editor.height)
    }

    private fun changed(editor: Editor) {
        if ((attachment as? Attachment.Shown)?.editor !== editor) return
        emit(snapshot(editor))
        save()
    }

    private val persist = Runnable {
        val json = drafts.checkpoint()
        writer.execute {
            var output: java.io.FileOutputStream? = null
            try {
                output = file.startWrite()
                output.write(json.toByteArray(Charsets.UTF_8))
                file.finishWrite(output)
                main.post { persistence = Persistence.HEALTHY }
            } catch (error: Exception) {
                output?.let(file::failWrite)
                main.post {
                    if (persistence == Persistence.HEALTHY) onPersistenceFailure(error)
                    persistence = Persistence.FAILED
                }
            }
        }
    }

    private fun save() {
        if (lifetime == Lifetime.CLOSED) return
        main.removeCallbacks(persist)
        main.postDelayed(persist, 250)
    }
}

enum class NativeDraftSurface(internal val fileName: String) {
    WORKSPACE("composer-drafts.json"),
    FLOATING_ASSISTANT("floating-composer-drafts.json"),
}
