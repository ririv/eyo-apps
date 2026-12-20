package com.ririv.infinity.agentviewport

import androidx.compose.ui.unit.dp

internal val DockButtonSize = 48.dp
internal val DockIconSize = 38.dp
internal val DockGlyphSize = 20.dp
internal val DockItemGap = 4.dp
internal val DockSideInset = 13.dp

internal fun dockButtonCapacity(width: Int, button: Int, gap: Int, inset: Int): Int =
    ((width + gap - 2 * inset) / (button + gap)).coerceIn(1, 4)

internal fun dockIconCenterX(left: Int, inset: Int, button: Int, gap: Int, index: Int): Int =
    left + inset + button / 2 + (button + gap) * index
