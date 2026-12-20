package com.ririv.infinity.viewportchrome

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@JvmInline
value class ViewportChromeScope(val value: String)

enum class ViewportEditor { ADDRESS, MESSAGE, CONTENT }

sealed interface ViewportInteraction {
    data object Browsing : ViewportInteraction
    data class Editing(val editor: ViewportEditor, val keyboard: Keyboard) : ViewportInteraction
    enum class Keyboard { REQUESTED, VISIBLE }
}

sealed interface ViewportChromeState {
    data object Inactive : ViewportChromeState
    data class Browser(val scope: ViewportChromeScope, val interaction: ViewportInteraction) : ViewportChromeState

    fun editing(editor: ViewportEditor) =
        this is Browser && (interaction as? ViewportInteraction.Editing)?.editor == editor

    val browserBarVisible get() = this is Browser && !editing(ViewportEditor.MESSAGE)

}

/** 只协调原生控件占位和编辑权；不保存聊天面板、拖动位置或业务会话状态。 */
class ViewportChromeCoordinator {
    private val mutable = MutableStateFlow<ViewportChromeState>(ViewportChromeState.Inactive)
    val state = mutable.asStateFlow()

    fun activate(scope: ViewportChromeScope) {
        mutable.update { current ->
            if (current is ViewportChromeState.Browser && current.scope == scope) current
            else ViewportChromeState.Browser(scope, ViewportInteraction.Browsing)
        }
    }

    fun deactivate(scope: ViewportChromeScope) {
        mutable.update { current ->
            if (current is ViewportChromeState.Browser && current.scope == scope) ViewportChromeState.Inactive else current
        }
    }

    fun focus(scope: ViewportChromeScope, editor: ViewportEditor, focused: Boolean) {
        mutable.update { current ->
            if (current !is ViewportChromeState.Browser || current.scope != scope) return@update current
            val editing = current.interaction as? ViewportInteraction.Editing
            when {
                focused && editing?.editor != editor -> current.copy(
                    interaction = ViewportInteraction.Editing(editor, ViewportInteraction.Keyboard.REQUESTED))
                !focused && editing?.editor == editor -> current.copy(interaction = ViewportInteraction.Browsing)
                else -> current
            }
        }
    }

    fun onIme(bottom: Int) {
        mutable.update { current ->
            if (current !is ViewportChromeState.Browser) return@update current
            val editing = current.interaction as? ViewportInteraction.Editing ?: return@update current
            current.copy(interaction = when {
                bottom > 0 -> editing.copy(keyboard = ViewportInteraction.Keyboard.VISIBLE)
                editing.keyboard == ViewportInteraction.Keyboard.VISIBLE -> ViewportInteraction.Browsing
                else -> editing
            })
        }
    }

    companion object { const val BROWSER_BAR_HEIGHT_DP = 52 }
}
