package com.ririv.infinity.browser

import android.os.Bundle
import androidx.compose.ui.graphics.toArgb
import com.ririv.infinity.agentviewport.AgentBrowserToolbarAppearance
import com.ririv.infinity.agentviewport.AgentBrowserToolbarLabels
import com.ririv.infinity.nativecomposer.ComposerPalette
import org.json.JSONObject

internal fun AgentBrowserToolbarAppearance.toBrowserProjection() = Bundle().apply {
    putString("palette", JSONObject().put("text", colors.text.toArgb()).put("muted", colors.muted.toArgb())
        .put("secondary", colors.secondary.toArgb()).put("surface", colors.surface.toArgb())
        .put("glass", colors.glass.toArgb()).put("border", colors.border.toArgb())
        .put("borderPopover", colors.borderPopover.toArgb()).put("accent", colors.accent.toArgb())
        .put("accentText", colors.accentText.toArgb()).toString())
    putString("back", labels.back)
    putString("forward", labels.forward)
    putString("reload", labels.reload)
    putString("stop", labels.stop)
    putString("address", labels.address)
    putString("failed", labels.commandFailed)
}

internal fun Bundle.toBrowserAppearance(): AgentBrowserToolbarAppearance {
    fun required(name: String): String = checkNotNull(getString(name)) { "浏览器工具栏缺少 $name" }
    return AgentBrowserToolbarAppearance(
        ComposerPalette.parse(JSONObject(required("palette"))),
        AgentBrowserToolbarLabels(required("back"), required("forward"), required("reload"), required("stop"),
            required("address"), required("failed")),
    )
}
