package com.ririv.infinity

import android.content.pm.ActivityInfo

internal enum class MainWindowMode { PRIMARY_FULLSCREEN, SYSTEM_MANAGED }

internal fun mainWindowRequestedOrientation(mode: MainWindowMode, smallestWidthDp: Int): Int {
    // 用旋转前后不变的最小屏宽；600dp 是 Android 区分大屏的边界。
    // https://developer.android.com/develop/adaptive-apps/guides/app-orientation-aspect-ratio-resizability
    return if (mode == MainWindowMode.PRIMARY_FULLSCREEN && smallestWidthDp in 1..<600) {
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    } else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}
