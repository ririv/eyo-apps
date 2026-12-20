package com.ririv.infinity.webui

import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

/** Activity 独占的能力；解绑不会取消或销毁 Agent 宿主。 */
internal class AppAgentWindow(
    val requestPermission: suspend (String) -> Boolean,
    val executeBrowser: suspend (JSONObject) -> JSONObject,
    val backgroundMain: () -> Unit,
    val notifyFloatingAssistant: (JSONObject) -> Unit,
)

internal class AppAgentWindowBinding {
    private val window = AtomicReference<AppAgentWindow?>(null)
    val isAttached get() = window.get() != null

    fun bind(client: AppAgentWindow, onDetached: () -> Unit): AutoCloseable {
        check(window.compareAndSet(null, client)) { "已有主界面绑定到 Agent 宿主" }
        return AutoCloseable {
            if (window.compareAndSet(client, null)) onDetached()
        }
    }

    fun require(operation: String): AppAgentWindow =
        checkNotNull(window.get()) { "${operation}需要打开 Eyo 主界面" }
    fun notifyFloatingAssistant(message: JSONObject) {
        window.get()?.notifyFloatingAssistant?.invoke(message)
    }
}
