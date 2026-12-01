package com.example

import android.os.PowerManager
import com.example.flyff.ui.BuffMatchTestResult
import com.example.sessiondeck.CoolingConfig
import com.example.sessiondeck.CoolingPreset
import com.example.sessiondeck.SessionDeckConstants
import com.example.sessiondeck.SessionDeckGovernorJs
import com.example.sessiondeck.ThermalGovernorCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionDeckAndBuffScoreUnitTest {

    @Test
    fun thermalGovernor_escalatesAndRespectsHysteresis() {
        val target = 39.0f

        // Cool -> Stage 0
        assertEquals(
            0,
            ThermalGovernorCalculator.computeNextStage(
                currentStage = 0,
                batteryTempC = 36.5f,
                osThermalStatus = PowerManager.THERMAL_STATUS_NONE,
                targetTempC = target,
                autoEnabled = true,
                stage3OptIn = true
            )
        )

        // Hits 39.0C -> Stage 1
        assertEquals(
            1,
            ThermalGovernorCalculator.computeNextStage(
                currentStage = 0,
                batteryTempC = 39.0f,
                osThermalStatus = PowerManager.THERMAL_STATUS_NONE,
                targetTempC = target,
                autoEnabled = true,
                stage3OptIn = true
            )
        )

        // Hysteresis holds Stage 1 at 38.4C (above target - 1.0C)
        assertEquals(
            1,
            ThermalGovernorCalculator.computeNextStage(
                currentStage = 1,
                batteryTempC = 38.4f,
                osThermalStatus = PowerManager.THERMAL_STATUS_NONE,
                targetTempC = target,
                autoEnabled = true,
                stage3OptIn = true
            )
        )

        // Drops back to Stage 0 at <= 38.0C
        assertEquals(
            0,
            ThermalGovernorCalculator.computeNextStage(
                currentStage = 1,
                batteryTempC = 38.0f,
                osThermalStatus = PowerManager.THERMAL_STATUS_NONE,
                targetTempC = target,
                autoEnabled = true,
                stage3OptIn = true
            )
        )

        // Hits 41.0C (target + 2.0C) -> Stage 2
        assertEquals(
            2,
            ThermalGovernorCalculator.computeNextStage(
                currentStage = 1,
                batteryTempC = 41.0f,
                osThermalStatus = PowerManager.THERMAL_STATUS_NONE,
                targetTempC = target,
                autoEnabled = true,
                stage3OptIn = false
            )
        )

        // At 42.6C (target + 3.6C): stays Stage 2 unless Stage 3 opt-in is enabled
        assertEquals(
            2,
            ThermalGovernorCalculator.computeNextStage(
                currentStage = 2,
                batteryTempC = 42.6f,
                osThermalStatus = PowerManager.THERMAL_STATUS_NONE,
                targetTempC = target,
                autoEnabled = true,
                stage3OptIn = false
            )
        )
        assertEquals(
            3,
            ThermalGovernorCalculator.computeNextStage(
                currentStage = 2,
                batteryTempC = 42.6f,
                osThermalStatus = PowerManager.THERMAL_STATUS_NONE,
                targetTempC = target,
                autoEnabled = true,
                stage3OptIn = true
            )
        )
    }

    @Test
    fun thermalOverride_enforcesZeroIpcAndIntervalFloors() {
        val balanced = CoolingConfig.fromPreset(CoolingPreset.BALANCED)
        val stage1 = ThermalGovernorCalculator.applyThermalOverride(balanced, activeStage = 1)
        assertTrue(stage1.skipDraw)
        assertTrue(stage1.fullIpcFreeze)
        assertTrue(stage1.cssFreeze)
        assertTrue(stage1.tickIntervalMs >= 5_000L)
        assertTrue(stage1.resScale <= 0.50f)

        val stage2 = ThermalGovernorCalculator.applyThermalOverride(balanced, activeStage = 2)
        assertTrue(stage2.tickIntervalMs >= 30_000L)
        assertTrue(stage2.clampSpinTimers)
    }

    @Test
    fun governorJs_containsAllCoolingWakeReplayAndKeepAliveHooks() {
        val config = CoolingConfig.fromPreset(CoolingPreset.DEEP_HIBERNATION)
        val script = SessionDeckGovernorJs.buildDocumentStartScript(
            slotId = 3,
            config = config,
            isBackground = true
        )

        assertTrue(script.contains("__sessionDeckInstalled"))
        assertTrue(script.contains("WebGLRenderingContext"))
        assertTrue(script.contains("WebGL2RenderingContext"))
        assertTrue(script.contains("bindFramebuffer"))
        assertTrue(script.contains("useProgram"))
        assertTrue(script.contains("bindVertexArray"))
        assertTrue(script.contains("viewport"))
        assertTrue(script.contains("0.0001"))
        assertTrue(script.contains("navigator.locks"))
        assertTrue(script.contains("__sdBridge.onHeartbeat"))
        assertTrue(script.contains("__sdNativeKeepAlivePump"))
        assertTrue(script.contains("__sd_css_freeze"))

        val wakeScript = SessionDeckGovernorJs.buildUpdateConfigScript(
            slotId = 3,
            config = config,
            isBackground = false,
            isWakeTransition = true
        )
        assertTrue(wakeScript.contains("window.__sdApplyConfig("))
        assertTrue(wakeScript.contains("isBackground:false"))
        assertTrue(wakeScript.contains(", true);"))
    }

    @Test
    fun buffMatchTestResult_reEvaluatesThresholdAndBorderlineRange() {
        val result = BuffMatchTestResult(
            linkId = "link_1",
            scorePct = 78,
            matched = true,
            thresholdPct = 74
        )
        assertTrue(result.matched)
        assertTrue(result.isBorderline) // 78 <= 74 + 5

        // Raising Min Match % to 82 immediately marks a 78% score as MISSING
        val stricter = result.withThreshold(82)
        assertEquals(82, stricter.thresholdPct)
        assertFalse(stricter.matched)
        assertFalse(stricter.isBorderline)

        // Lowering Min Match % to 70 marks 78% comfortably MATCHED (not borderline)
        val looser = result.withThreshold(70)
        assertEquals(70, looser.thresholdPct)
        assertTrue(looser.matched)
        assertFalse(looser.isBorderline)

        // Clamping enforces 60..98%
        assertEquals(60, result.withThreshold(10).thresholdPct)
        assertEquals(98, result.withThreshold(100).thresholdPct)
    }

    @Test
    fun sessionDeckProfiles_areSixUniqueIsolatedNames() {
        val names = (1..SessionDeckConstants.SLOT_COUNT).map {
            SessionDeckConstants.profileNameForSlot(it)
        }
        assertEquals(6, names.toSet().size)
        assertEquals(listOf("slot_1", "slot_2", "slot_3", "slot_4", "slot_5", "slot_6"), names)
    }
}
