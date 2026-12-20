package com.ririv.infinity.androidviewinput

import android.graphics.Matrix
import android.view.MotionEvent
import android.view.View

/** 在同一窗口内转换完整多点事件，包含祖先滚动、位置、缩放与旋转。 */
object ViewEventCoordinates {
    fun transform(event: MotionEvent, source: View, target: View): MotionEvent? {
        check(source.rootView === target.rootView) { "触摸坐标转换必须位于同一窗口" }
        val inverse = Matrix()
        if (!localToRoot(target).invert(inverse)) return null
        return MotionEvent.obtain(event).apply {
            transform(localToRoot(source))
            transform(inverse)
        }
    }

    private fun localToRoot(view: View): Matrix {
        val chain = generateSequence(view) { it.parent as? View }.toList().asReversed()
        return Matrix().apply {
            chain.forEach { child ->
                val parent = child.parent as? View
                if (parent != null) preTranslate(-parent.scrollX.toFloat(), -parent.scrollY.toFloat())
                preTranslate(child.left.toFloat(), child.top.toFloat())
                if (!child.matrix.isIdentity) preConcat(child.matrix)
            }
        }
    }
}
