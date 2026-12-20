package com.ririv.infinity.webui

import com.ririv.infinity.floatingchat.FloatingConversation
import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayedConversationTest {
    @Test
    fun latestSelectionIsSharedAndPersistsWithoutDependingOnAWindow() {
        val writes = mutableListOf<FloatingConversation>()
        val noThread = FloatingConversation.Unselected
        val a = FloatingConversation.Thread("a")
        val b = FloatingConversation.Thread("b")
        val selection = DisplayedConversation(noThread) { writes.add(it) }

        assertEquals(DisplayedConversation.Snapshot(a, 1), selection.select(a))
        assertEquals(DisplayedConversation.Snapshot(a, 1), selection.select(a))
        assertEquals(DisplayedConversation.Snapshot(b, 2), selection.select(b))
        assertEquals(DisplayedConversation.Snapshot(b, 2), selection.snapshot)
        assertEquals(DisplayedConversation.Snapshot(noThread, 3), selection.select(noThread))
        assertEquals(listOf(a, b, noThread), writes)
    }
}
