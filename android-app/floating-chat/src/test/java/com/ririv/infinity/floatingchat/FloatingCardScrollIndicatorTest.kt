package com.ririv.infinity.floatingchat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FloatingCardScrollIndicatorTest {
    @Test
    fun fitsWithoutShowingAThumb() {
        assertNull(floatingCardScrollThumb(viewport = 100f, maxScroll = 0, scroll = 0, minLength = 14f))
    }

    @Test
    fun thumbMovesFromTopToBottomWithTheContent() {
        fun thumb(scroll: Int) = floatingCardScrollThumb(100f, 150, scroll, 14f)
        assertEquals(FloatingCardScrollThumb(0f, 40f), thumb(0))
        assertEquals(FloatingCardScrollThumb(30f, 40f), thumb(75))
        assertEquals(FloatingCardScrollThumb(60f, 40f), thumb(150))
    }

    @Test
    fun longContentKeepsAVisibleMinimumThumb() {
        assertEquals(FloatingCardScrollThumb(86f, 14f), floatingCardScrollThumb(100f, 1000, 1000, 14f))
    }
}
