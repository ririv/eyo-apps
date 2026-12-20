package com.ririv.infinity.agentpointer

data class PointerPoint(val x: Float, val y: Float) {
    internal fun toward(to: PointerPoint, fraction: Float) =
        PointerPoint(x + (to.x - x) * fraction, y + (to.y - y) * fraction)
}

/** Animation state only; it does not generate input. */
internal class PointerMotion {
    private sealed interface State {
        data object Hidden : State
        data class Contact(val from: PointerPoint, val to: PointerPoint, val start: Long, val duration: Long) : State {
            fun point(now: Long) = if (duration == 0L) from
            else from.toward(to, ((now - start).toFloat() / duration).coerceIn(0f, 1f))
        }
        data class Resting(val point: PointerPoint, val start: Long, val pulse: Boolean) : State
    }

    data class Frame(val point: PointerPoint, val alpha: Float, val scale: Float)
    private var state: State = State.Hidden

    fun contact(from: PointerPoint, to: PointerPoint, now: Long, duration: Long) {
        state = State.Contact(from, to, now, duration)
    }

    fun release(now: Long, pulse: Boolean) {
        val contact = state as? State.Contact ?: return
        state = State.Resting(contact.to, now, pulse)
    }

    fun clear() { state = State.Hidden }

    fun frame(now: Long): Frame? = when (val current = state) {
        State.Hidden -> null
        is State.Contact -> Frame(current.point(now), 1f, 1f)
        is State.Resting -> {
            val elapsed = (now - current.start).coerceAtLeast(0)
            if (elapsed >= HOLD_MS + FADE_MS) {
                clear()
                null
            } else {
                val fade = ((elapsed - HOLD_MS).toFloat() / FADE_MS).coerceIn(0f, 1f)
                val scale = if (current.pulse) 0.75f + 0.25f * (elapsed.toFloat() / PULSE_MS).coerceAtMost(1f) else 1f
                Frame(current.point, 1f - fade, scale)
            }
        }
    }

    /** Zero requests the next animation frame; a positive value sleeps until a visual change. */
    fun nextFrameDelayMillis(now: Long): Long? = when (val current = state) {
        State.Hidden -> null
        is State.Contact -> if (now - current.start < current.duration) 0L else null
        is State.Resting -> {
            val elapsed = (now - current.start).coerceAtLeast(0)
            when {
                elapsed >= HOLD_MS + FADE_MS -> null
                current.pulse && elapsed < PULSE_MS -> 0L
                else -> (HOLD_MS - elapsed).coerceAtLeast(0L)
            }
        }
    }

    private companion object {
        const val PULSE_MS = 110L
        const val HOLD_MS = 3_000L
        const val FADE_MS = 180L
    }
}
