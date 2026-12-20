package com.ririv.infinity.nativecomposer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MenuMeterTest {
    @Test
    fun parsesTheUsedPercentageAndToneFromTheSharedMenu() {
        assertEquals(MenuMeter(0, MenuMeterTone.ACCENT), parse(0, "accent"))
        assertEquals(MenuMeter(72, MenuMeterTone.ACCENT), parse(72, "accent"))
        assertEquals(MenuMeter(80, MenuMeterTone.WARNING), parse(80, "warning"))
        assertEquals(MenuMeter(90, MenuMeterTone.CRITICAL), parse(90, "critical"))
        assertEquals(MenuMeter(100, MenuMeterTone.CRITICAL), parse(100, "critical"))
    }

    @Test
    fun rejectsValuesOutsideTheBridgeContract() {
        assertThrows(IllegalArgumentException::class.java) { parse(101, "accent") }
        assertThrows(IllegalStateException::class.java) { parse(50, "unknown") }
    }

    private fun parse(percent: Int, tone: String) =
        MenuMeter.parse(JSONObject().put("usedPercent", percent).put("tone", tone))
}
