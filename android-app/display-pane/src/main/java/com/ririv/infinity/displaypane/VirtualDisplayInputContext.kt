package com.ririv.infinity.displaypane

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Bundle
import android.view.Display
import android.view.inputmethod.InputMethodManager
import androidx.annotation.RequiresApi

/** 保留虚拟屏资源配置，但让嵌入编辑器使用主窗口的输入法管理器。 */
internal class VirtualDisplayInputContext(
    base: Context,
    private val hostInputMethodManager: InputMethodManager,
) : ContextWrapper(base) {
    override fun getSystemService(name: String): Any? =
        if (name == INPUT_METHOD_SERVICE) hostInputMethodManager else super.getSystemService(name)

    override fun createDisplayContext(display: Display): Context =
        VirtualDisplayInputContext(super.createDisplayContext(display), hostInputMethodManager)

    override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
        VirtualDisplayInputContext(super.createConfigurationContext(overrideConfiguration), hostInputMethodManager)

    // Android 12 起 Presentation 会继续创建 WindowContext，不能在这一步丢失主窗口 IME。
    @RequiresApi(30)
    override fun createWindowContext(type: Int, options: Bundle?): Context =
        VirtualDisplayInputContext(super.createWindowContext(type, options), hostInputMethodManager)

    @RequiresApi(31)
    override fun createWindowContext(display: Display, type: Int, options: Bundle?): Context =
        VirtualDisplayInputContext(super.createWindowContext(display, type, options), hostInputMethodManager)
}
