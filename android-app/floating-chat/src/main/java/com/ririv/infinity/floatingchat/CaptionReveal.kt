package com.ririv.infinity.floatingchat

import java.text.BreakIterator
import java.util.Locale
import kotlin.math.ceil

/** Advances only within received text, keeping a bounded catch-up time for bursty deltas. */
internal class CaptionReveal {
    private val boundaries = BreakIterator.getCharacterInstance(Locale.ROOT)
    private var target = ""
    private var end = 0
    private var nextAt = 0L
    private var step = 1

    fun advance(text: String, nowMs: Long): Int {
        if (target != text) {
            val caughtUp = end == target.length
            target = text
            boundaries.setText(text)
            end = minOf(end, text.length)
            if (!boundaries.isBoundary(end)) end = boundaries.following(end)
            // 大块到达时加快，后续帧沿用步长，避免尾部越来越慢。
            step = maxOf(1, ceil((text.length - end) / 105.0).toInt())
            if (caughtUp) nextAt = nowMs
        }
        if (end < text.length && nowMs >= nextAt) {
            val ticks = 1 + ((nowMs - nextAt) / 38L).coerceAtMost(105).toInt()
            val limit = minOf(text.length, end + step * ticks)
            end = if (boundaries.isBoundary(limit)) limit else boundaries.following(limit)
            nextAt += ticks * 38L
        }
        return end
    }
}
