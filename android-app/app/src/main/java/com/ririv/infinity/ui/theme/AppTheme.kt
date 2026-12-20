package com.ririv.infinity.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class AppColors(
    val background: Color,
    val foreground: Color,
    val webBackground: Color,
    val androidViewportNavigation: Color,
)

private val LightColors = AppColors(
    background = Color(0xFFF6F4F1),
    foreground = Color(0xFF1A1A1A),
    webBackground = Color(0xFFFFFFFF),
    androidViewportNavigation = Color(0xFFECEEF1),
)

private val DarkColors = AppColors(
    background = Color(0xFF121212),
    foreground = Color(0xFFF3F4F6),
    webBackground = Color(0xFF121212),
    androidViewportNavigation = Color(0xFF222328),
)

private val LocalAppColors = staticCompositionLocalOf { LightColors }

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) DarkColors else LightColors
    CompositionLocalProvider(LocalAppColors provides colors) {
        content()
    }
}

object AppThemeTokens {
    val colors: AppColors
        @Composable
        get() = LocalAppColors.current
}
