package com.ririv.infinity.graphicslaunchconfig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RemoteWaylandForwardingPlannerTest {
    @Test
    fun buildsExplicitRemoteWaypipeServerCommand() {
        val plan = RemoteWaylandForwardingPlanner.plan(
            RemoteWaylandForwardingRequest(
                host = "desktop.example",
                user = "alice",
                port = 2200,
                remoteCommand = listOf("ghostty", "--title", "Remote"),
            ),
            localWaypipe = "/data/user/0/com.ririv.infinity/files/bin/waypipe",
        )

        assertEquals(
            listOf(
                "ssh", "-p", "2200", "alice@desktop.example",
                "waypipe", "server", "--", "ghostty", "--title", "Remote",
            ),
            plan.remoteCommand,
        )
        assertEquals(
            listOf("command", "-v", "waypipe"),
            plan.probeCommand,
        )
    }

    @Test
    fun rejectsEmptyRemoteCommand() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteWaylandForwardingPlanner.plan(
                RemoteWaylandForwardingRequest(
                    host = "desktop.example",
                    user = "alice",
                    remoteCommand = emptyList(),
                ),
            )
        }
    }
}
