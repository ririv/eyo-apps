package com.ririv.infinity.agentviewport

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class AgentWindowTaskMenuTest {
    private val safeFrame = IntRect(0, 30, 370, 780)
    private val dock = IntSize(126, 48)
    private val belowGripLift = 12

    @Test
    fun windowActionsStayAtTheRightEdgeWhileTheDockFollowsTheGrip() {
        val grip = IntRect(201, 85, 249, 133)
        val anchor = AgentWindowActionAnchor.Windowed(IntRect(100, 85, 350, 485))
        val result = agentWindowMenuPositions(safeFrame, grip, anchor, dock, 10, belowGripLift)
        assertEquals(IntOffset(302, 89), agentWindowActionOrigin(safeFrame, anchor, 44, 4))
        assertEquals(IntOffset(162, grip.bottom - belowGripLift), result.dock)
    }

    @Test
    fun smallWindowShowsTheWholeDockAboveItWhenSpaceAllows() {
        val grip = IntRect(226, 200, 274, 248)
        val result = agentWindowMenuPositions(
            safeFrame, grip, AgentWindowActionAnchor.Windowed(IntRect(130, 200, 370, 600)), dock, 10, belowGripLift,
        )
        assertEquals(IntOffset(187, 142), result.dock)
        assertEquals(AgentDockPlacement.ABOVE_WINDOW, result.placement)
        assertEquals(276, agentWindowTipCenter(result, focusedIndex = 1, buttonSize = 48, buttonGap = 4, sideInset = 13))
    }

    @Test
    fun windowTipOnlyPointsToAVisibleTaskAboveTheWindow() {
        val above = AgentWindowMenuPositions(IntOffset(187, 142), AgentDockPlacement.ABOVE_WINDOW)
        assertNull(agentWindowTipCenter(above, focusedIndex = null, buttonSize = 48, buttonGap = 4, sideInset = 13))
        val inside = above.copy(placement = AgentDockPlacement.NEAR_GRIP)
        assertNull(agentWindowTipCenter(inside, focusedIndex = 0, buttonSize = 48, buttonGap = 4, sideInset = 13))
    }

    @Test
    fun smallWindowKeepsIconsAboveWhenThereIsOnlyRoomForTheButtonRow() {
        val grip = IntRect(226, 93, 274, 141)
        val result = agentWindowMenuPositions(
            safeFrame, grip, AgentWindowActionAnchor.Windowed(IntRect(130, 93, 370, 493)), dock, 10, belowGripLift,
        )
        assertEquals(IntOffset(187, 35), result.dock)
        assertEquals(AgentDockPlacement.ABOVE_WINDOW, result.placement)
    }

    @Test
    fun fullscreenDockStaysUnderTheGrip() {
        val grip = IntRect(161, 30, 209, 78)
        val result = agentWindowMenuPositions(
            safeFrame, grip, AgentWindowActionAnchor.Fullscreen, dock, 10, belowGripLift,
        )
        assertEquals(IntOffset(322, 34),
            agentWindowActionOrigin(safeFrame, AgentWindowActionAnchor.Fullscreen, 44, 4))
        assertEquals(IntOffset(122, grip.bottom - belowGripLift), result.dock)
    }

    @Test
    fun windowActionButtonsExpandLeftwardInPlaceOfTheTrigger() {
        val shell = IntRect(100, 85, 350, 485)
        val density = Density(1f)
        val placement = requireNotNull(density.containedViewportWindowActions(shell, safeFrame, IntRect(201, 85, 249, 133)))
        val geometry = density.windowActionGeometry(placement, WindowActionRow.STANDARD)
        assertEquals(214, geometry.hitFrame.left + shell.left)
        for (i in 0..24) {
            val face = density.windowActionGlassFrame(geometry, i / 24f).translate(shell.topLeft)
            assertEquals(343, face.right)
            assertTrue(face.left >= shell.left)
        }
    }

    @Test
    fun screenHandoffUsesTheRightmostSlotWithoutChangingTheCollapsedSize() {
        val trigger = IntRect(302, 89, 346, 133)
        val placement = AgentWindowActionPlacement(trigger.topLeft, faceShiftY = 0, leftLimit = 0)
        val density = Density(1f)
        val handoff = density.windowActionGeometry(placement, WindowActionRow.WITH_PRIMARY_HANDOFF)
        val standard = density.windowActionGeometry(placement, WindowActionRow.STANDARD)
        assertEquals(density.windowActionGlassFrame(standard, 0f), density.windowActionGlassFrame(handoff, 0f))
        val normal = density.windowActionGlassFrame(standard, 1f)
        val expanded = density.windowActionGlassFrame(handoff, 1f)
        assertEquals(normal.width + 44, expanded.width)
        assertEquals(normal.right, expanded.right)
        assertEquals(normal.center.y, expanded.center.y)
        assertEquals(IntOffset(170, 89), handoff.hitFrame.topLeft)
        val glyphCentres = (0 until handoff.row.buttonCount).map { expanded.left + handoff.faceCenterX(it, 1f, 1f) }
        assertEquals(listOf(192f, 236f, 280f, 324f), glyphCentres)
    }

    @Test
    fun handoffMenuKeepsItsRightEdgeEvenWhenTheSmallWindowIsAtTheLeftEdge() {
        val safe = IntRect(12, 30, 370, 740)
        val grip = IntRect(52, 140, 100, 188)
        val anchor = AgentWindowActionAnchor.Windowed(IntRect(12, 140, 140, 540))
        val placement = requireNotNull(agentWindowActionPlacement(safe, grip, anchor, 44, 4, 5))
        val density = Density(1f)
        val geometry = density.windowActionGeometry(placement, WindowActionRow.WITH_PRIMARY_HANDOFF)
        assertEquals(safe.left, geometry.hitFrame.left)
        var left = geometry.hitFrame.right
        for (i in 0..20) {
            val frame = density.windowActionGlassFrame(geometry, i / 20f)
            assertEquals(anchor.frame.right - 7, frame.right)
            assertEquals(grip.center.y - 5, frame.center.y)
            assertTrue(frame.left in safe.left..left)
            left = frame.left
        }
    }

    @Test
    fun androidWindowMenuAndHitTargetsStayInsideANarrowWindowFarFromTheScreenEdge() {
        val shell = IntRect(219, 104, 347, 404)
        val grip = IntRect(259, 104, 307, 152)
        val density = Density(1f)
        val place = requireNotNull(density.containedViewportWindowActions(shell, safeFrame, grip))
        val geometry = density.windowActionGeometry(place, WindowActionRow.WITH_PRIMARY_HANDOFF)
        val hit = geometry.hitFrame.translate(shell.topLeft)
        assertEquals(shell.left, hit.left)
        assertTrue(hit.right <= shell.right)
        assertEquals(4, geometry.row.buttonCount)
        for (i in 0..20) {
            val face = density.windowActionGlassFrame(geometry, i / 20f).translate(shell.topLeft)
            assertTrue(face.left >= shell.left && face.right <= shell.right)
            assertTrue(face.top >= shell.top && face.bottom <= shell.bottom)
        }
    }

    @Test
    fun browserActionMenuAlignsWithTheGripAndFitsTheSmallestWindow() {
        val bounds = IntRect(0, 0, 128, 211)
        val grip = IntRect(40, 0, 88, 48)
        val placement = requireNotNull(agentWindowActionPlacement(
            bounds, grip, AgentWindowActionAnchor.Windowed(bounds), 44, 4, 5,
        ))
        val geometry = Density(1f).windowActionGeometry(placement, WindowActionRow.STANDARD)
        val (closed, open) = with(Density(1f)) {
            windowActionGlassFrame(geometry, 0f) to windowActionGlassFrame(geometry, 1f)
        }
        assertEquals(grip.center.y - 5, closed.center.y)
        assertEquals(closed.center.y, open.center.y)
        assertEquals(3, open.left)
        assertEquals(121, open.right)
        assertEquals(closed.right, open.right)
        assertEquals(0, geometry.hitFrame.left)
    }

    @Test
    fun windowActionFaceAlignsWithTheGripWithoutMovingItsTouchTarget() {
        val grip = IntRect(161, 30, 209, 78)
        val action = requireNotNull(agentWindowActionPlacement(safeFrame, grip, AgentWindowActionAnchor.Fullscreen, 44, 4, 5))
        assertEquals(IntOffset(322, 34), action.origin)
        assertEquals(grip.center.y - 5, action.origin.y + 22 + action.faceShiftY)
    }

    @Test
    fun animationKeepsTheDotsInsideTheCapsuleAndAlignedWithTheHitTargets() {
        val geometry = Density(1f).windowActionGeometry(
            AgentWindowActionPlacement(IntOffset(200, 50), faceShiftY = 0, leftLimit = 0), WindowActionRow.STANDARD,
        )
        assertEquals(listOf(7f, 17f, 27f), WindowActionTint.entries.map { geometry.faceCenterX(it.ordinal, 0f, 1f) })
        assertEquals(listOf(19f, 63f, 107f), WindowActionTint.entries.map { geometry.faceCenterX(it.ordinal, 1f, 1f) })
    }

    @Test
    fun dockUsesTheGripCenterNearTheRightEdgeWhenTheButtonsFit() {
        val grip = IntRect(279, 180, 327, 228)
        val result = agentWindowMenuPositions(
            safeFrame, grip, AgentWindowActionAnchor.Windowed(IntRect(230, 180, 370, 580)),
            dock, 10, belowGripLift,
        )
        assertEquals(grip.center.x, result.dock.x + dock.width / 2)
    }

    @Test
    fun headerTaskDockKeepsTheSameVisualCenterAndDoesNotOverflow() {
        val anchor = IntRect(266, 36, 306, 76)
        assertEquals(IntOffset(184, 32), headerTaskRowOrigin(safeFrame, anchor, rowWidth = 126, button = 48))
        assertEquals(IntOffset(0, 32), headerTaskRowOrigin(safeFrame, anchor, rowWidth = 320, button = 48))
        val single = headerTaskRowOrigin(safeFrame, anchor, rowWidth = 48, button = 48)
        assertEquals(anchor.center, single + IntOffset(24, 24))
    }

    @Test
    fun headerPlacementResizesWithoutClosingItsMenuAndDoesNotLeakToAnotherThread() {
        val header = AgentViewportHeaderUi()
        val first = AgentViewportThreadId("first")
        val other = AgentViewportThreadId("other")
        val anchor = AgentViewportHeaderPlacement(IntRect(258, 36, 306, 76), glyphSizePx = 18)
        val shifted = AgentViewportHeaderPlacement(IntRect(244, 40, 292, 72), glyphSizePx = 18)
        header.place(first, anchor)
        header.open(other)
        assertFalse(header.isOpen(first))
        header.open(first)
        header.place(first, shifted)
        assertTrue(header.isOpen(first))
        assertEquals(shifted, header.placementFor(first))
        assertNull(header.placementFor(other))
        header.clear(other)
        assertTrue(header.isOpen(first))
        header.dismiss(first)
        assertFalse(header.isOpen(first))
        assertEquals(shifted, header.placementFor(first))
    }

    @Test
    fun compactTitleCentersBetweenSymmetricMarginsBeforeTheActionHitArea() {
        val frame = IntRect(60, 200, 300, 650)
        val grip = IntRect(156, 200, 204, 248)
        val actionLeft = requireNotNull(agentWindowActionOrigin(safeFrame, AgentWindowActionAnchor.Windowed(frame), 44, 4)).x
        val available = agentCompactGripWidth(frame, grip, actionLeft, gap = 4, maxWidth = 220)
        assertEquals(136, available)
        assertEquals(actionLeft - 4, grip.center.x + available / 2)
    }

    @Test
    fun expandedTitleLeavesTheDockReachableWhenWrapping() {
        val grip = IntRect(161, 30, 209, 78)
        val dockFrame = IntRect(122, 78, 248, 126)
        assertEquals(40, agentExpandedGripTop(grip, dockFrame, safeFrame, 28, 28))
        assertEquals(dockFrame.bottom, agentExpandedGripTop(grip, dockFrame, safeFrame, 74, 28))
    }
}
