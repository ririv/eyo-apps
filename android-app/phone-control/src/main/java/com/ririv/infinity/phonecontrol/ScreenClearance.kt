package com.ririv.infinity.phonecontrol

import com.ririv.infinity.androidprivilege.PrimaryScreenGeometry
import com.ririv.infinity.virtualdisplay.AndroidDisplayInput
import com.ririv.infinity.virtualdisplay.AndroidDisplayPoint

internal sealed interface ScreenClearance {
    data object None : ScreenClearance
    data object FullDisplay : ScreenClearance
    data class Gesture(val path: ScreenGesturePath) : ScreenClearance
}

internal fun AndroidDisplayInput.screenClearance(geometry: PrimaryScreenGeometry): ScreenClearance = when (this) {
    is AndroidDisplayInput.Key -> ScreenClearance.FullDisplay
    is AndroidDisplayInput.Tap -> ScreenClearance.Gesture(ScreenGesturePath.inDisplay(point, point, geometry))
    is AndroidDisplayInput.Swipe -> ScreenClearance.Gesture(ScreenGesturePath.inDisplay(from, to, geometry))
}

/** Segment in the same physical pixels used by Android input injection. */
internal class ScreenGesturePath private constructor(
    private val startX: Float,
    private val startY: Float,
    private val endX: Float,
    private val endY: Float,
) {
    fun intersects(left: Int, top: Int, right: Int, bottom: Int): Boolean {
        if (left >= right || top >= bottom) return false
        var enter = 0.0
        var exit = 1.0
        fun clip(start: Float, end: Float, min: Int, maxExclusive: Int): Boolean {
            val limit = Math.nextDown(maxExclusive.toDouble())
            val origin = start.toDouble()
            val delta = end.toDouble() - origin
            if (delta == 0.0) return origin >= min && origin <= limit
            val a = (min - origin) / delta
            val b = (limit - origin) / delta
            enter = maxOf(enter, minOf(a, b))
            exit = minOf(exit, maxOf(a, b))
            return enter <= exit
        }
        return clip(startX, endX, left, right) && clip(startY, endY, top, bottom)
    }

    companion object {
        fun inDisplay(from: AndroidDisplayPoint, to: AndroidDisplayPoint, geometry: PrimaryScreenGeometry) =
            ScreenGesturePath(
                from.x * (geometry.width - 1), from.y * (geometry.height - 1),
                to.x * (geometry.width - 1), to.y * (geometry.height - 1),
            )
    }
}
