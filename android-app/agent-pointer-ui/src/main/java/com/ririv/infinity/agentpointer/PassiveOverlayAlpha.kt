package com.ririv.infinity.agentpointer

// Android 12+ 用窗口 alpha 判定触摸穿透；同一窗口中的回复与指针不再按两层合算。
// https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_NOT_TOUCHABLE
internal fun primaryScreenPassiveAlpha(maximum: Float): Float = minOf(0.55f, (maximum - 0.001f).coerceAtLeast(0f))
