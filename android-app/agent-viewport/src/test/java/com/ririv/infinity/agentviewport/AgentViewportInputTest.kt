package com.ririv.infinity.agentviewport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentViewportInputTest {
    private val region = AgentInputRegion(
        left = 0.2f,
        top = 0.6f,
        right = 0.8f,
        bottom = 0.9f,
    )

    @Test
    fun regionsRouteInteractivePointsToAgentAndTransparentPointsToSecondaryScreen() {
        val policy = AgentInputPolicy.Regions(listOf(region))

        assertEquals(AgentTouchTarget.AGENT, policy.resolveTarget(0.5f, 0.7f))
        assertEquals(AgentTouchTarget.SECONDARY_SCREEN, policy.resolveTarget(0.1f, 0.7f))
    }

    @Test
    fun captureAllRoutesEveryPointToAgent() {
        assertEquals(
            AgentTouchTarget.AGENT,
            AgentInputPolicy.CaptureAll.resolveTarget(0.1f, 0.1f),
        )
    }

    @Test
    fun routingSessionKeepsInitialTargetUntilGestureEnds() {
        val session = AgentTouchRoutingSession()
        val policy = AgentInputPolicy.Regions(listOf(region))

        assertEquals(AgentTouchTarget.AGENT, session.begin(policy, 0.5f, 0.7f))
        assertEquals(AgentTouchTarget.AGENT, session.target)

        session.end()

        assertNull(session.target)
        assertEquals(AgentTouchTarget.SECONDARY_SCREEN, session.begin(policy, 0.1f, 0.1f))
    }

    @Test
    fun unavailableInitialTargetSuppressesTheWholeGesture() {
        val session = AgentTouchRoutingSession()
        val policy = AgentInputPolicy.Regions(listOf(region))

        assertNull(
            session.begin(
                policy = policy,
                x = 0.5f,
                y = 0.7f,
                isTargetAvailable = { false },
            ),
        )
        assertNull(session.target)

        session.end()

        assertEquals(AgentTouchTarget.AGENT, session.begin(policy, 0.5f, 0.7f))
    }

    @Test
    fun onlyEdgeRegionsExcludeTheSystemBackGesture() {
        val leftEdge = AgentInputRegion(0f, 0.2f, 0.1f, 0.3f)
        val middle = AgentInputRegion(0.4f, 0.2f, 0.6f, 0.3f)
        val rightEdge = AgentInputRegion(0.9f, 0.4f, 1f, 0.5f)

        assertEquals(
            listOf(leftEdge, rightEdge),
            AgentInputPolicy.Regions(listOf(leftEdge, middle, rightEdge))
                .edgeGestureExclusionRegions(),
        )
        assertEquals(
            emptyList<AgentInputRegion>(),
            AgentInputPolicy.CaptureAll.edgeGestureExclusionRegions(),
        )
    }
}
