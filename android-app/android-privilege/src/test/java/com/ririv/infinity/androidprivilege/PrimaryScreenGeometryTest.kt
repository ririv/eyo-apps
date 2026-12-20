package com.ririv.infinity.androidprivilege

import org.junit.Assert.*
import org.junit.Test

class PrimaryScreenGeometryTest {
    @Test fun `相同主屏几何保持有效，缩放尺寸或旋转变化要求重新观察`() {
        val captured = PrimaryScreenGeometry(1280, 2800, 0)
        captured.requireCurrent(PrimaryScreenGeometry(1280, 2800, 0))
        assertTrue(runCatching { captured.requireCurrent(PrimaryScreenGeometry(2800, 1280, 1)) }.isFailure)
        assertTrue(runCatching { captured.requireCurrent(PrimaryScreenGeometry(1280, 2800, 2)) }.isFailure)
        assertTrue(runCatching { captured.requireCurrent(PrimaryScreenGeometry(1080, 2400, 0)) }.isFailure)
    }
}
