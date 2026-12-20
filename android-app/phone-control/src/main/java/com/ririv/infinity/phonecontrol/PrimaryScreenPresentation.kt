package com.ririv.infinity.phonecontrol

import android.graphics.Rect

/** 应用提供的主屏呈现协调，不参与手机权限判定。 */
interface PrimaryScreenPresentation {
    suspend fun prepareAssistant(threadId: String)

    /** 串行准备、按需避让，并执行已经准备好的主屏操作。 */
    suspend fun <T> withScreenOperation(
        beforeFrames: () -> Unit,
        afterRestore: () -> Unit,
        prepare: suspend () -> PreparedScreenOperation<T>,
    ): T
}

class PreparedScreenOperation<T> internal constructor(
    private val clearance: ScreenClearance,
    val perform: suspend () -> T,
) {
    fun requiresClearance(mayBlock: ((Rect) -> Boolean) -> Boolean): Boolean = when (val target = clearance) {
        ScreenClearance.None -> false
        ScreenClearance.FullDisplay -> true
        is ScreenClearance.Gesture -> mayBlock { target.path.intersects(it.left, it.top, it.right, it.bottom) }
    }
}
