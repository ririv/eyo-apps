package com.ririv.infinity.nativecomposer

import androidx.compose.ui.graphics.Color
import org.json.JSONObject

data class ComposerPalette(
    val text: Color,
    val muted: Color,
    val secondary: Color,
    val surface: Color,
    val glass: Color,
    val border: Color,
    val borderPopover: Color,
    val accent: Color,
    val accentText: Color,
) {
    companion object {
        fun parse(value: JSONObject) =
            ComposerPalette(
                Color(value.getInt("text")),
                Color(value.getInt("muted")),
                Color(value.getInt("secondary")),
                Color(value.getInt("surface")),
                Color(value.getInt("glass")),
                Color(value.getInt("border")),
                Color(value.getInt("borderPopover")),
                Color(value.getInt("accent")),
                Color(value.getInt("accentText")),
            )
    }
}

internal enum class ComposerVariant {
    MAIN,
    COMPACT,
}

internal enum class ComposerSection {
    TOOLBAR,
    TOP,
    SUGGESTION,
    MENU,
}

internal data class ControlLabel(
    val id: String,
    val label: String,
    val icon: String?,
    val showLabel: Boolean,
    val enabled: Boolean,
    val selected: Boolean,
    val section: ComposerSection,
)

internal enum class MenuMeterTone {
    ACCENT,
    WARNING,
    CRITICAL,
}

internal data class MenuMeter(val usedPercent: Int, val tone: MenuMeterTone) {
    init {
        require(usedPercent in 0..100) { "菜单已用比例越界" }
    }

    companion object {
        fun parse(value: JSONObject) =
            MenuMeter(
                value.getInt("usedPercent"),
                when (value.getString("tone")) {
                    "accent" -> MenuMeterTone.ACCENT
                    "warning" -> MenuMeterTone.WARNING
                    "critical" -> MenuMeterTone.CRITICAL
                    else -> error("未知菜单进度颜色")
                },
            )
    }
}

internal sealed interface ComposerControl {
    val label: ControlLabel

    data class Action(override val label: ControlLabel, val keepMenu: Boolean) : ComposerControl

    data class Menu(override val label: ControlLabel, val items: List<ComposerControl>) :
        ComposerControl

    data class Info(override val label: ControlLabel, val meter: MenuMeter?) : ComposerControl
}

internal data class ComposerPresentation(
    val variant: ComposerVariant,
    val embedded: Boolean,
    val visible: Boolean,
    val busy: Boolean,
    val controls: List<ComposerControl>,
    val empty: ComposerControl.Action?,
    val filled: ComposerControl.Action,
    val secondary: ComposerControl.Action?,
    val colors: ComposerPalette,
) {
    companion object {
        fun parse(value: JSONObject): ComposerPresentation {
            fun control(value: JSONObject): ComposerControl {
                val label =
                    ControlLabel(
                        value.getString("id"),
                        value.getString("label"),
                        if (value.has("icon")) value.getString("icon") else null,
                        value.optBoolean("showLabel", false),
                        value.optBoolean("enabled", true),
                        value.optBoolean("selected", false),
                        when (value.optString("section")) {
                            "toolbar" -> ComposerSection.TOOLBAR
                            "top" -> ComposerSection.TOP
                            "suggestion" -> ComposerSection.SUGGESTION
                            "" -> ComposerSection.MENU
                            else -> error("未知控件区域")
                        },
                    )
                return when (value.getString("type")) {
                    "action" -> ComposerControl.Action(label, value.optBoolean("keepMenu", false))
                    "info" -> ComposerControl.Info(
                        label,
                        if (value.has("meter")) MenuMeter.parse(value.getJSONObject("meter")) else null,
                    )
                    "menu" -> {
                        val items = value.getJSONArray("items")
                        ComposerControl.Menu(
                            label,
                            (0 until items.length()).map { control(items.getJSONObject(it)) },
                        )
                    }
                    else -> error("未知原生控件类型")
                }
            }
            fun action(value: JSONObject?) = value?.let { control(it) as ComposerControl.Action }
            val items = value.getJSONArray("controls")
            val primary = value.getJSONObject("primary")
            return ComposerPresentation(
                when (value.getString("variant")) {
                    "main" -> ComposerVariant.MAIN
                    "compact" -> ComposerVariant.COMPACT
                    else -> error("未知输入栏形态")
                },
                when (value.getString("shape")) {
                    "embedded" -> true
                    "card" -> false
                    else -> error("未知输入栏外壳")
                },
                when (value.getString("visibility")) {
                    "visible" -> true
                    "covered" -> false
                    else -> error("未知输入栏可见状态")
                },
                value.getBoolean("busy"),
                (0 until items.length()).map { control(items.getJSONObject(it)) },
                action(primary.optJSONObject("empty")),
                checkNotNull(action(primary.getJSONObject("filled"))),
                action(primary.optJSONObject("secondary")),
                ComposerPalette.parse(value.getJSONObject("colors")),
            )
        }
    }
}
