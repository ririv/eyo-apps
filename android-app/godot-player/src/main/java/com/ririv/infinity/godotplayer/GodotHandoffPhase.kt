package com.ririv.infinity.godotplayer

import android.view.Display

internal enum class GodotHandoffPhase { TO_PRIMARY, ON_PRIMARY, TO_ORIGIN }

internal enum class GodotDisplayDecision { ALLOW, CONFIRM_PRIMARY, CONFIRM_ORIGIN, REJECT }

internal fun godotDisplayDecision(
    origin: Int, actual: Int?, phase: GodotHandoffPhase?,
): GodotDisplayDecision = when (actual) {
    origin -> if (phase == GodotHandoffPhase.TO_ORIGIN) GodotDisplayDecision.CONFIRM_ORIGIN else GodotDisplayDecision.ALLOW
    Display.DEFAULT_DISPLAY -> when (phase) {
        GodotHandoffPhase.TO_PRIMARY -> GodotDisplayDecision.CONFIRM_PRIMARY
        GodotHandoffPhase.ON_PRIMARY, GodotHandoffPhase.TO_ORIGIN -> GodotDisplayDecision.ALLOW
        null -> GodotDisplayDecision.REJECT
    }
    else -> GodotDisplayDecision.REJECT
}
