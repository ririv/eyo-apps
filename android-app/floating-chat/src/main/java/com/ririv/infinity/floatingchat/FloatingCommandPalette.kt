package com.ririv.infinity.floatingchat

import androidx.compose.ui.graphics.Color
import org.json.JSONObject

internal data class FloatingCommandPalette(
    val background: Color,
    val foreground: Color,
    val syntax: Map<ShellToken, Color>,
) {
    companion object {
        fun parse(value: JSONObject) = FloatingCommandPalette(
            Color(value.getInt("background")), Color(value.getInt("foreground")),
            ShellToken.entries.associateWith { Color(value.getInt(it.colorKey)) },
        )
    }
}
