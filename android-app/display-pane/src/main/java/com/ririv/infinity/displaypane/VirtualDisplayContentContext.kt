package com.ririv.infinity.displaypane

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.annotation.RequiresApi

/** 副屏内容使用副屏资源；内容创建的普通应用弹窗显式归属主 Activity。 */
internal class VirtualDisplayContentContext(
    base: Context,
    private val hostWindows: WindowManager,
    private val hostIme: InputMethodManager,
    val windowOwner: Any,
) : ContextWrapper(base) {
    override fun getSystemService(name: String): Any? = when (name) {
        WINDOW_SERVICE -> hostWindows
        INPUT_METHOD_SERVICE -> hostIme
        else -> super.getSystemService(name)
    }

    override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
        VirtualDisplayContentContext(super.createConfigurationContext(overrideConfiguration), hostWindows, hostIme, windowOwner)

    override fun createDisplayContext(display: Display): Context =
        VirtualDisplayContentContext(super.createDisplayContext(display), hostWindows, hostIme, windowOwner)

    @RequiresApi(30)
    override fun createWindowContext(type: Int, options: Bundle?): Context =
        VirtualDisplayContentContext(super.createWindowContext(type, options), hostWindows, hostIme, windowOwner)

    @RequiresApi(31)
    override fun createWindowContext(display: Display, type: Int, options: Bundle?): Context =
        VirtualDisplayContentContext(super.createWindowContext(display, type, options), hostWindows, hostIme, windowOwner)

    companion object {
        fun owns(context: Context, owner: Any): Boolean {
            var current = context
            val visited = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Context, Boolean>())
            while (visited.add(current)) {
                if (current is VirtualDisplayContentContext) return current.windowOwner === owner
                current = (current as? ContextWrapper)?.baseContext ?: return false
            }
            return false
        }
    }
}
