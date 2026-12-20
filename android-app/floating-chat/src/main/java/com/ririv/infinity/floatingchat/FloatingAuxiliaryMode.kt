package com.ririv.infinity.floatingchat

internal enum class FloatingAuxiliaryMode {
    IDLE, KEYBOARD_CATCHER, DRAG_TARGET, DRAG_FADE;

    val showsCloseTarget: Boolean get() = this == DRAG_TARGET || this == DRAG_FADE

    fun after(event: FloatingAuxiliaryEvent): FloatingAuxiliaryMode = when (event) {
        FloatingAuxiliaryEvent.EDIT_STARTED -> KEYBOARD_CATCHER
        FloatingAuxiliaryEvent.EDIT_ENDED -> if (this == KEYBOARD_CATCHER) IDLE else this
        FloatingAuxiliaryEvent.DRAG_STARTED -> if (this == KEYBOARD_CATCHER) this else DRAG_TARGET
        FloatingAuxiliaryEvent.DRAG_ENDED -> if (this == DRAG_TARGET) DRAG_FADE else this
        FloatingAuxiliaryEvent.FADE_ENDED -> if (this == DRAG_FADE) IDLE else this
        FloatingAuxiliaryEvent.BUBBLE_LEFT -> if (showsCloseTarget) IDLE else this
        FloatingAuxiliaryEvent.RESET -> IDLE
    }
}

internal enum class FloatingAuxiliaryEvent {
    EDIT_STARTED, EDIT_ENDED, DRAG_STARTED, DRAG_ENDED, FADE_ENDED, BUBBLE_LEFT, RESET,
}
