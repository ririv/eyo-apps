package com.ririv.infinity.godotplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class GodotHandoffPhaseTest {
    private val origin = 154

    @Test fun outboundGrantIsNotConsumedByAConfigurationEventOnTheOriginalDisplay() {
        assertEquals(GodotDisplayDecision.ALLOW, godotDisplayDecision(origin, origin, GodotHandoffPhase.TO_PRIMARY))
        assertEquals(GodotDisplayDecision.CONFIRM_PRIMARY, godotDisplayDecision(origin, 0, GodotHandoffPhase.TO_PRIMARY))
    }

    @Test fun returningKeepsPrimaryAuthorizedUntilTheActivitySeesItsOrigin() {
        assertEquals(GodotDisplayDecision.ALLOW, godotDisplayDecision(origin, 0, GodotHandoffPhase.TO_ORIGIN))
        assertEquals(GodotDisplayDecision.CONFIRM_ORIGIN, godotDisplayDecision(origin, origin, GodotHandoffPhase.TO_ORIGIN))
        assertEquals(GodotDisplayDecision.REJECT, godotDisplayDecision(origin, 0, null))
    }

    @Test fun aDifferentSecondaryDisplayIsNeverAuthorized() {
        GodotHandoffPhase.entries.forEach { phase ->
            assertEquals(GodotDisplayDecision.REJECT, godotDisplayDecision(origin, origin + 1, phase))
        }
    }
}
