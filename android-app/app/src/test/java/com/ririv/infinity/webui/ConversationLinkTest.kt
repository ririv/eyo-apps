package com.ririv.infinity.webui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversationLinkTest {
    private val scheme = "renamed-app"

    @Test
    fun conversationIdentifierKeepsItsRouteEncoding() {
        assertEquals("#/chat/thread-1", conversationLinkHash("$scheme://threads/thread-1", scheme))
        assertEquals("#/chat/a%2Fb%23c", conversationLinkHash("$scheme://threads/a%2Fb%23c", scheme))
    }

    @Test
    fun externalLinkCannotInjectANonConversationRouteOrOptions() {
        for (link in listOf(
            "https://threads/thread-1",
            "$scheme://settings/thread-1",
            "$scheme://someone@threads/thread-1",
            "$scheme://threads/",
            "$scheme://threads/a/b",
            "$scheme://threads/a%zz",
            "$scheme://threads/a%FF",
            "$scheme://threads/thread-1?run=1",
            "$scheme://threads/thread-1#/settings",
        )) assertNull(link, conversationLinkHash(link, scheme))
    }
}
