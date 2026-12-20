package com.ririv.infinity.virtualdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AndroidDisplayCommandsTest {
    private val info = AndroidDisplayInfo(7, 1080, 1920)

    @Test fun treatsAmErrorsAsFailuresEvenWithZeroExitCode() {
        assertThrows(IllegalStateException::class.java) {
            AndroidDisplayCommands.requireSuccess(0, "Error type 3\nActivity class does not exist", "", 0)
        }
        assertThrows(IllegalStateException::class.java) {
            AndroidDisplayCommands.requireSuccess(1, "", "permission denied", 0)
        }
        AndroidDisplayCommands.requireSuccess(0, "Status: ok", "Warning: task brought to front", 0)
    }

    @Test fun launchesExplicitComponentOnVirtualDisplayAndExcludesNewTaskFromRecents() {
        assertEquals(listOf("start", "-W", "--display", "7", "--activity-exclude-from-recents", "-n", "com.example/.MainActivity"),
            AndroidDisplayCommands.launchArguments(info, "com.example/.MainActivity"))
    }

    @Test fun rejectsShellSyntaxInExternalComponent() {
        assertThrows(IllegalArgumentException::class.java) {
            AndroidDisplayCommands.launchArguments(info, "com.example/.Main'; reboot #")
        }
    }

    @Test fun rejectsMainDisplayAndInvalidCoordinates() {
        assertThrows(IllegalArgumentException::class.java) { AndroidDisplayInfo(0, 1080, 1920) }
        assertThrows(IllegalArgumentException::class.java) { AndroidDisplayPoint(Float.NaN, 0f) }
        assertThrows(IllegalArgumentException::class.java) { AndroidDisplayPoint(1.01f, 0f) }
    }
}
