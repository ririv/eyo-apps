package com.ririv.infinity.nativecomposer

/** 坐标只来自原生宿主和系统 Insets，不经过 Web 布局或桥接往返。 */
internal object ComposerPlacement {
    fun bottomInset(imeBottom: Int, navigationBottom: Int): Int = maxOf(imeBottom, navigationBottom)
}
