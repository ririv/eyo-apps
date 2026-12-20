package com.ririv.infinity.displaypane

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.ui.Modifier
import android.view.View
import androidx.compose.ui.viewinterop.AndroidView

@Composable
fun DisplayPaneHost(
    pane: DisplayPane,
    modifier: Modifier = Modifier,
    disposePaneOnDetach: Boolean = true,
    onHostViewChanged: (View?) -> Unit = {},
    interaction: DisplayPaneInteraction = DisplayPaneInteraction.INTERACTIVE,
) {
    val currentOnHostViewChanged = rememberUpdatedState(onHostViewChanged)
    val hosts = remember { DisplayHostRegistration<View> { currentOnHostViewChanged.value(it) } }
    val registration = remember(pane) { AtomicReference<AutoCloseable?>(null) }
    DisposableEffect(pane, disposePaneOnDetach) {
        onDispose {
            registration.getAndSet(null)?.close()
            if (disposePaneOnDetach) {
                pane.dispose()
            }
        }
    }

    // 切换 pane 时必须重建底层 Android View。
    // 这里承载的是 SurfaceView/WebView 一类真实原生视图，不能让 AndroidView 沿用旧实例。
    key(pane) {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                val view = pane.createView(context)
                DisplayPaneInputGate(context, view).also {
                    it.interaction = interaction
                    registration.set(hosts.attach(view))
                }
            },
            update = { it.interaction = interaction },
        )
    }
}
