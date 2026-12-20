package com.ririv.infinity.androidprivilege

import com.ririv.infinity.virtualdisplay.AndroidDisplayTaskLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayTaskMembershipTest {
    private val origin = 107
    private val key = DisplayTaskKey(21, "example.app/.Main")

    private fun task(id: Int, display: Int, component: String? = key.component) =
        DisplayActivityTasks.Task(id, display, true, emptySet(), component)

    @Test fun keepsExactTaskAcrossScreensWithoutClaimingOtherInstancesOfTheSameApp() {
        val local = displayTaskMembership(origin, emptySet(), listOf(task(key.id, origin), task(22, 0)))
        assertEquals(mapOf(key to AndroidDisplayTaskLocation.ORIGIN), local)
        val moved = displayTaskMembership(origin, local.keys, listOf(task(22, 0), task(key.id, 0)))
        assertEquals(mapOf(key to AndroidDisplayTaskLocation.PRIMARY), moved)
        assertEquals(mapOf(key to AndroidDisplayTaskLocation.OTHER_DISPLAY),
            displayTaskMembership(origin, moved.keys, listOf(task(key.id, 108))))
        assertEquals(local, displayTaskMembership(origin, moved.keys, listOf(task(key.id, origin))))
    }

    @Test fun unresolvedRootIsNotMistakenForAClosedWindow() {
        assertEquals(mapOf(key to AndroidDisplayTaskLocation.UNKNOWN),
            displayTaskMembership(origin, setOf(key), listOf(task(key.id, 0, null))))
        assertEquals(emptyMap<DisplayTaskKey, AndroidDisplayTaskLocation>(),
            displayTaskMembership(origin, setOf(key), listOf(task(22, 0))))
    }

    @Test fun closeSelectsOnlyOneIdentifiedTaskFromItsOriginalDisplayOrMainScreen() {
        val child = task(key.id, origin).copy(singleTaskId = 42)
        val other = task(22, origin).copy(singleTaskId = 22)
        val owned = setOf(key)
        assertEquals(child, closableDisplayTask(origin, owned, listOf(other, child), child.id))
        assertEquals(child.copy(displayId = 0), closableDisplayTask(origin, owned, listOf(child.copy(displayId = 0)), child.id))
        assertNull(closableDisplayTask(origin, owned, listOf(child.copy(displayId = 108)), child.id))
        assertNull(closableDisplayTask(origin, emptySet(), listOf(child), child.id))
        assertNull(closableDisplayTask(origin, owned, listOf(child.copy(component = "other.app/.Main")), child.id))
        assertNull(closableDisplayTask(origin, owned, listOf(child.copy(singleTaskId = null)), child.id))
    }
}
