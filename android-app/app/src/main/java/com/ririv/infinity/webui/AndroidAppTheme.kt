package com.ririv.infinity.webui

import android.content.Context
import android.content.res.Configuration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal enum class ThemeScheme(val wireName: String) {
    LIGHT("light"), DARK("dark");

    companion object {
        fun parse(value: String) = entries.single { it.wireName == value }
    }
}

internal enum class ThemeSchemePreference(val wireName: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark");

    fun resolve(system: ThemeScheme) = when (this) {
        SYSTEM -> system
        LIGHT -> ThemeScheme.LIGHT
        DARK -> ThemeScheme.DARK
    }

    companion object {
        fun parse(value: String) = entries.single { it.wireName == value }
    }
}

internal data class ResolvedThemeMode(val scheme: ThemeScheme, val colors: Map<String, Int>) {
    fun palette() = JSONObject(colors)
}

internal data class AppColorsByScheme(private val light: Map<String, Int>, private val dark: Map<String, Int>) {
    fun resolve(scheme: ThemeScheme) = ResolvedThemeMode(scheme, when (scheme) {
        ThemeScheme.LIGHT -> light
        ThemeScheme.DARK -> dark
    })

    companion object {
        fun parse(value: JSONObject) = AppColorsByScheme(
            parseNativeColors(value.getJSONObject("light")),
            parseNativeColors(value.getJSONObject("dark")),
        )
    }
}

/**
 * 明暗偏好与 Web 主题列表解析出的原生颜色作为同一条记录持久化。
 * colors 为 null 表示主题列表没有改动原生用到的颜色，直接使用随包配色。
 */
internal data class AppThemePreference(val scheme: ThemeSchemePreference, val colors: AppColorsByScheme?) {
    fun resolve(system: ThemeScheme, bundled: AppColorsByScheme) =
        (colors ?: bundled).resolve(scheme.resolve(system))

    companion object {
        val DEFAULT = AppThemePreference(ThemeSchemePreference.SYSTEM, null)

        fun parse(value: JSONObject) = AppThemePreference(
            ThemeSchemePreference.parse(value.getString("scheme")),
            if (value.isNull("colors")) null else AppColorsByScheme.parse(value.getJSONObject("colors")),
        )
    }
}

private val nativeThemeColorKeys = setOf(
    "text", "muted", "secondary", "surface", "glass", "border", "borderPopover", "pending", "accent", "accentText",
)

private fun parseNativeColors(value: JSONObject): Map<String, Int> {
    require(value.keys().asSequence().toSet() == nativeThemeColorKeys) { "原生主题颜色字段不符" }
    return nativeThemeColorKeys.associateWith { key ->
        val color = value.get(key)
        require(color is Int) { "原生主题颜色必须是 32 位 ARGB 整数：$key" }
        color
    }
}

/** Android 主页面和跨应用悬浮窗共用，不持有 WebView。 */
internal class AndroidAppTheme(private val context: Context) {
    private val prefs = context.getSharedPreferences("app-theme", Context.MODE_PRIVATE)
    private val bundled by lazy {
        val raw = context.assets.open("infinity-native-palette.json").bufferedReader().use { it.readText() }
        AppColorsByScheme.parse(JSONObject(raw))
    }
    private val commandColors by lazy {
        val raw = context.assets.open("infinity-approval-code-palette.json").bufferedReader().use { it.readText() }
        JSONObject(raw)
    }
    private val selection = MutableStateFlow(
        prefs.getString(PREFERENCE_KEY, null)?.let { AppThemePreference.parse(JSONObject(it)) }
            ?: AppThemePreference.DEFAULT,
    )
    val preference = selection.asStateFlow()

    fun update(value: JSONObject): Boolean {
        val preference = AppThemePreference.parse(value)
        if (selection.value == preference) return false
        check(prefs.edit().putString(PREFERENCE_KEY, value.toString()).commit()) { "无法保存 Android 主题选择" }
        selection.value = preference
        return true
    }

    fun palette(): JSONObject = palette(selection.value)

    fun palette(preference: AppThemePreference): JSONObject = preference.resolve(systemScheme(), bundled).palette()

    fun commandPalette(): JSONObject =
        commandColors.getJSONObject(selection.value.resolve(systemScheme(), bundled).scheme.wireName)

    fun bootstrapScript(): String {
        val preference = selection.value
        val system = systemScheme()
        val data = JSONObject()
            .put("schemePreference", preference.scheme.wireName)
            .put("scheme", preference.resolve(system, bundled).scheme.wireName)
            .put("systemScheme", system.wireName)
        return "window.InfinityThemeHost = $data;"
    }

    private companion object {
        const val PREFERENCE_KEY = "appearance"
    }

    private fun systemScheme(): ThemeScheme =
        if (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
            ThemeScheme.DARK else ThemeScheme.LIGHT
}
