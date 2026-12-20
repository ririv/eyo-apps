package com.ririv.infinity.agentviewport

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentBrowserAddressStateTest {
    @Test
    fun followingUsesTheLatestBrowserUrl() {
        val state = AgentBrowserAddressState.Following
        assertEquals("https://example.com/first", state.value("https://example.com/first").text)
        assertEquals("https://example.com/second", state.value("https://example.com/second").text)
    }

    @Test
    fun navigationUpdatesDoNotReplaceTheEditingValueOrSelection() {
        val draft = TextFieldValue("https://draft.example", TextRange(8, 13))
        val state = AgentBrowserAddressState.Editing(draft)
        assertEquals(draft, state.value("https://example.com/redirect"))
    }

    @Test
    fun leavingEditingResumesFollowingWithoutAnOldUrlSnapshot() {
        var state: AgentBrowserAddressState = AgentBrowserAddressState.Editing(TextFieldValue("draft"))
        state = AgentBrowserAddressState.Following
        assertEquals("https://example.com/latest", state.value("https://example.com/latest").text)
    }
}
