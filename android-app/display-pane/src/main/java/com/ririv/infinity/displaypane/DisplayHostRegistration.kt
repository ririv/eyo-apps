package com.ririv.infinity.displaypane

/** 旧宿主延迟释放时，只能移除自己的注册，不能清掉随后挂载的新宿主。 */
internal class DisplayHostRegistration<T : Any>(private val changed: (T?) -> Unit) {
    private class Entry<T>(val value: T)
    private var current: Entry<T>? = null
    fun attach(value: T): AutoCloseable {
        val entry = Entry(value)
        current = entry
        changed(value)
        return AutoCloseable {
            if (current === entry) {
                current = null
                changed(null)
            }
        }
    }
}
