package com.ririv.infinity.androidprivilege

import org.junit.Assert.*
import org.junit.Test

class DisplayLaunchVerificationTest {
    private fun task(display: Int, visible: Boolean = true, pkg: String = "app.example") =
        DisplayActivityTasks.Task(42, display, visible, setOf(pkg))

    @Test fun requiresTheRequestedApplicationToStayVisibleOnTheRequestedDisplay() {
        val verification = DisplayLaunchVerification(7, "app.example")
        assertFalse(verification.observe(listOf(task(0)), 0))
        assertFalse(verification.observe(listOf(task(7, false)), 1000))
        assertFalse(verification.observe(listOf(task(7, pkg = "other.example")), 2000))
        assertFalse(verification.observe(listOf(task(7)), 3000))
        assertFalse(verification.observe(listOf(task(7)), 3299))
        assertTrue(verification.observe(listOf(task(7)), 3300))
    }

    @Test fun leavingTheDisplayOrLosingVisibilityRestartsTheObservationWindow() {
        val verification = DisplayLaunchVerification(7, "app.example")
        assertFalse(verification.observe(listOf(task(7)), 0))
        assertFalse(verification.observe(listOf(task(0)), 200))
        assertFalse(verification.observe(listOf(task(7)), 400))
        assertFalse(verification.observe(emptyList(), 600))
        assertFalse(verification.observe(listOf(task(7)), 800))
        assertFalse(verification.observe(listOf(task(7)), 1000))
        assertTrue(verification.observe(listOf(task(7)), 1100))
    }
}
