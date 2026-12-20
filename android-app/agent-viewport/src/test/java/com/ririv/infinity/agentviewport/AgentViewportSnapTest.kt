package com.ririv.infinity.agentviewport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentViewportSnapTest {
    private val snap = AgentViewportSnap(IntRect(10, 25, 370, 780), 34)

    @Test
    fun notchIsAtTheTopCenterInsideEitherPreviewFrame() {
        assertEquals(IntOffset(190, 49), viewportNotchCenter(snap.safeFrame, 48))
        assertEquals(IntOffset(220, 154), viewportNotchCenter(IntRect(88, 130, 352, 540), 48))
    }

    @Test
    fun headerTakesPriorityOverFullscreenAndPreviewsTheExactDropTarget() {
        val header = IntRect(250, 27, 290, 68)
        val top = snap.target(Offset(180f, 48f), header)
        val minimized = snap.target(Offset(270f, 48f), header)
        assertEquals(AgentViewportDrop.Fullscreen, top)
        assertEquals(AgentViewportDrop.Header(header), minimized)
        val fullscreen = IntRect(0, 0, 400, 780)
        assertEquals(fullscreen, snap.preview(top, fullscreen))
        assertEquals(header, snap.preview(minimized, fullscreen))
    }

    @Test
    fun movingAwayFromAnEdgeClearsPreview() {
        assertEquals(AgentViewportDrop.Fullscreen, snap.target(Offset(180f, 58f), null))
        val ordinary = snap.target(Offset(180f, 110f), null)
        val lowerMiddle = snap.target(Offset(36f, 750f), null)
        assertEquals(AgentViewportDrop.Free, ordinary)
        assertEquals(AgentViewportDrop.Free, lowerMiddle)
        assertNull(snap.preview(ordinary, snap.safeFrame))
    }

    @Test
    fun dragGhostFollowsOutsideTheGripFaceEvenWhileThePointerIsInTheWindow() {
        val face = IntOffset(220, 149)
        val dots = IntSize(22, 22)
        val capsule = IntSize(32, 20)
        assertNull(snap.dragGhostCenter(Offset(220f, 149f), face, dots, capsule))
        assertNull(snap.dragGhostCenter(Offset(230f, 159f), face, dots, capsule))
        assertEquals(IntOffset(231, 149), snap.dragGhostCenter(Offset(231f, 149f), face, dots, capsule))
        assertEquals(IntOffset(220, 161), snap.dragGhostCenter(Offset(220f, 161f), face, dots, capsule))
        assertEquals(IntOffset(190, 35), snap.dragGhostCenter(Offset(190f, 3f), face, dots, capsule))
        assertEquals(IntOffset(354, 770), snap.dragGhostCenter(Offset(400f, 820f), face, dots, capsule))
    }
}
