package com.ririv.infinity.displaypane

import org.junit.Assert.*
import org.junit.Test

class DisplayHostRegistrationTest {
    @Test fun lateReleaseOfPreviousPaneDoesNotRemoveTheNewInputTarget() {
        val events = mutableListOf<Any?>()
        val hosts = DisplayHostRegistration<Any>(events::add)
        val old = Any()
        val next = Any()
        val previous = hosts.attach(old)
        val current = hosts.attach(next)
        previous.close()
        assertEquals(listOf(old, next), events)
        current.close()
        current.close()
        assertEquals(listOf(old, next, null), events)
    }
}
