package com.ririv.infinity.webui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidAppThemeTest {
    private val light = 0xff000033.toInt()
    private val dark = 0xffccccff.toInt()
    private val bundled = AppColorsByScheme.parse(JSONObject().put("light", palette(light)).put("dark", palette(dark)))

    @Test
    fun fixedSchemeWithoutColorsUsesBundledPaletteUnderTheOppositeSystemScheme() {
        val saved = JSONObject().put("scheme", "dark").put("colors", JSONObject.NULL)
        val restored = AppThemePreference.parse(JSONObject(saved.toString()))
        val effective = restored.resolve(ThemeScheme.LIGHT, bundled)
        assertEquals(ThemeSchemePreference.DARK, restored.scheme)
        assertEquals(ThemeScheme.DARK, effective.scheme)
        assertEquals(dark, effective.palette().getInt("accent"))
    }

    @Test
    fun systemSchemeUsesBothBundledModes() {
        val preference = AppThemePreference.DEFAULT
        assertEquals(light, preference.resolve(ThemeScheme.LIGHT, bundled).palette().getInt("accent"))
        assertEquals(dark, preference.resolve(ThemeScheme.DARK, bundled).palette().getInt("accent"))
    }

    @Test
    fun projectedThemeColorsSwitchModesWithoutWebView() {
        val themedLight = 0xffaabbcc.toInt()
        val themedDark = 0xff112233.toInt()
        val saved = JSONObject().put("scheme", "system")
            .put("colors", JSONObject().put("light", palette(themedLight)).put("dark", palette(themedDark)))
        val restored = AppThemePreference.parse(JSONObject(saved.toString()))
        assertEquals(themedLight, restored.resolve(ThemeScheme.LIGHT, bundled).palette().getInt("accent"))
        assertEquals(themedDark, restored.resolve(ThemeScheme.DARK, bundled).palette().getInt("accent"))
        assertEquals(restored, AppThemePreference.parse(saved))
    }

    @Test
    fun projectedColorsFollowFixedDarkScheme() {
        val themedDark = 0xff009944.toInt()
        val saved = JSONObject().put("scheme", "dark")
            .put("colors", JSONObject().put("light", palette(light)).put("dark", palette(themedDark)))
        val restored = AppThemePreference.parse(saved)
        assertEquals(ThemeScheme.DARK, restored.resolve(ThemeScheme.LIGHT, bundled).scheme)
        assertEquals(themedDark, restored.resolve(ThemeScheme.LIGHT, bundled).palette().getInt("accent"))
    }

    private fun palette(accent: Int) = JSONObject().apply {
        for (key in listOf("text", "muted", "secondary", "surface", "glass", "border", "borderPopover", "pending", "accent", "accentText")) {
            put(key, accent)
        }
    }
}
