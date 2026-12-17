package com.watchtoolkit.app.core

import com.watchtoolkit.app.core.audio.ContinuousModePolicy
import com.watchtoolkit.app.core.audio.NoiseGuardStartGuard
import com.watchtoolkit.app.core.audio.TimeSpan
import com.watchtoolkit.app.core.audio.WatchdogEvaluator
import com.watchtoolkit.app.core.crash.CrashLoopPolicy
import com.watchtoolkit.app.core.crash.CrashRecoveryAction
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.registry.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage4ANoiseGuardTest {

    @Test
    fun toolRegistryHasUniqueRoutesAndSingleLineDisableWorks() {
        val defaults = ToolRegistry.defaultEntries
        assertEquals(defaults.size, defaults.map { it.id }.toSet().size)
        assertEquals(defaults.size, defaults.map { it.route }.toSet().size)
        assertTrue(ToolRegistry.enabledQuickTools().containsAll(ToolId.entries))

        val disabledLux = defaults.map {
            if (it.toolId == ToolId.LUX) it.copy(enabled = false) else it
        }
        assertFalse(ToolId.LUX in ToolRegistry.enabledQuickTools(disabledLux))
        assertFalse(ToolRegistry.isEnabled(ToolId.LUX.route, disabledLux))
        assertTrue(ToolRegistry.isEnabled(ToolId.COMPASS.route, disabledLux))
        assertFalse(ToolId.LUX.route in ToolRegistry.validLaunchRoutes(disabledLux))
    }

    @Test
    fun crashLoopPolicyStopsAutoRestartInside10Seconds() {
        assertEquals(
            CrashRecoveryAction.RESTART_TO_HOME,
            CrashLoopPolicy.decide(nowEpochMs = 50_000L, lastRestartEpochMs = 0L)
        )
        assertEquals(
            CrashRecoveryAction.SHOW_DIAGNOSTICS_NO_RESTART,
            CrashLoopPolicy.decide(nowEpochMs = 55_000L, lastRestartEpochMs = 50_000L)
        )
        assertEquals(
            CrashRecoveryAction.SHOW_DIAGNOSTICS_NO_RESTART,
            CrashLoopPolicy.decide(nowEpochMs = 60_000L, lastRestartEpochMs = 50_000L)
        )
        assertEquals(
            CrashRecoveryAction.RESTART_TO_HOME,
            CrashLoopPolicy.decide(nowEpochMs = 60_001L, lastRestartEpochMs = 50_000L)
        )
    }

    @Test
    fun continuousModeRevertsAfterOneHourOrBelow30PercentBattery() {
        val start = 1_000_000L
        assertNull(
            ContinuousModePolicy.checkAutoRevert(
                startedEpochMs = start,
                nowEpochMs = start + 59 * 60_000L,
                batteryPercent = 30
            )
        )
        assertEquals(
            ContinuousModePolicy.RevertReason.TIMEOUT_1H,
            ContinuousModePolicy.checkAutoRevert(
                startedEpochMs = start,
                nowEpochMs = start + 60 * 60_000L,
                batteryPercent = 85
            )
        )
        assertEquals(
            ContinuousModePolicy.RevertReason.LOW_BATTERY_30,
            ContinuousModePolicy.checkAutoRevert(
                startedEpochMs = start,
                nowEpochMs = start + 5 * 60_000L,
                batteryPercent = 29
            )
        )
    }

    @Test
    fun trampolineGuardRequiresInAppEnableAndMicPermission() {
        assertFalse(NoiseGuardStartGuard.canStartMonitoring(soundMonitoringEnabledInApp = false, hasMicPermission = true))
        assertFalse(NoiseGuardStartGuard.canStartMonitoring(soundMonitoringEnabledInApp = true, hasMicPermission = false))
        assertFalse(NoiseGuardStartGuard.canStartMonitoring(soundMonitoringEnabledInApp = false, hasMicPermission = false))
        assertTrue(NoiseGuardStartGuard.canStartMonitoring(soundMonitoringEnabledInApp = true, hasMicPermission = true))
    }

    @Test
    fun watchdogExcludesIntentionalPauseRequiresTwoBadChecksAndRespects12hCooldown() {
        val hour = 60 * 60_000L
        val now = 24 * hour
        val windowStart = now - WatchdogEvaluator.WATCHDOG_INTERVAL_MS

        // Case 1: 7h40m out of 8h is intentionally paused (Bedtime/charging) -> only 20m active -> NOT bad.
        val pauseEval = WatchdogEvaluator.evaluateCheck(
            nowEpochMs = now,
            monitoringEnabled = true,
            pausedNow = false,
            enabledSpans = listOf(TimeSpan(windowStart, now)),
            pauseSpans = listOf(
                TimeSpan(windowStart, windowStart + 7 * hour),
                TimeSpan(windowStart + 6 * hour, windowStart + 7 * hour + 40 * 60_000L) // overlapping span
            ),
            burstTimestampsMs = emptyList(),
            consecutiveBadChecksPrior = 1,
            lastAlertEpochMs = 0L
        )
        assertFalse(pauseEval.isBadCheck)
        assertEquals(0, pauseEval.nextConsecutiveBadChecks)
        assertFalse(pauseEval.shouldPostAlert)
        assertEquals(20 * 60_000L, pauseEval.activeUnpausedMs)

        // Case 2: First bad check with 8h active and 0 bursts -> streak 1, should NOT post alert yet.
        val bad1 = WatchdogEvaluator.evaluateCheck(
            nowEpochMs = now,
            monitoringEnabled = true,
            pausedNow = false,
            enabledSpans = listOf(TimeSpan(windowStart, now)),
            pauseSpans = emptyList(),
            burstTimestampsMs = emptyList(),
            consecutiveBadChecksPrior = 0,
            lastAlertEpochMs = 0L
        )
        assertTrue(bad1.isBadCheck)
        assertEquals(1, bad1.nextConsecutiveBadChecks)
        assertFalse(bad1.shouldPostAlert)

        // Case 3: Second consecutive bad check with no prior alert -> posts alert!
        val bad2 = WatchdogEvaluator.evaluateCheck(
            nowEpochMs = now,
            monitoringEnabled = true,
            pausedNow = false,
            enabledSpans = listOf(TimeSpan(windowStart, now)),
            pauseSpans = emptyList(),
            burstTimestampsMs = emptyList(),
            consecutiveBadChecksPrior = bad1.nextConsecutiveBadChecks,
            lastAlertEpochMs = 0L
        )
        assertTrue(bad2.isBadCheck)
        assertEquals(2, bad2.nextConsecutiveBadChecks)
        assertTrue(bad2.shouldPostAlert)

        // Case 4: Another bad check 11 hours later (< 12h cooldown) -> suppressed!
        val withinCooldown = WatchdogEvaluator.evaluateCheck(
            nowEpochMs = now,
            monitoringEnabled = true,
            pausedNow = false,
            enabledSpans = listOf(TimeSpan(windowStart, now)),
            pauseSpans = emptyList(),
            burstTimestampsMs = emptyList(),
            consecutiveBadChecksPrior = 1,
            lastAlertEpochMs = now - 11 * hour
        )
        assertTrue(withinCooldown.isBadCheck)
        assertEquals(2, withinCooldown.nextConsecutiveBadChecks)
        assertFalse(withinCooldown.shouldPostAlert)

        // Case 5: >= 12 hours later -> allowed again!
        val afterCooldown = WatchdogEvaluator.evaluateCheck(
            nowEpochMs = now,
            monitoringEnabled = true,
            pausedNow = false,
            enabledSpans = listOf(TimeSpan(windowStart, now)),
            pauseSpans = emptyList(),
            burstTimestampsMs = emptyList(),
            consecutiveBadChecksPrior = 1,
            lastAlertEpochMs = now - 12 * hour
        )
        assertTrue(afterCooldown.shouldPostAlert)
    }

    @Test
    fun monitored24hPercentReflectsActualMeasuredBurstCoverage() {
        val hour = 60 * 60_000L
        val now = 30 * hour
        assertEquals(0, WatchdogEvaluator.computeMonitored24hPercent(now, emptyList()))

        // One 5-min burst every 5 minutes across the last 12 hours -> 50% of 24h
        val bursts12h = (1..144).map { idx -> now - 12 * hour + idx * 5 * 60_000L }
        assertEquals(50, WatchdogEvaluator.computeMonitored24hPercent(now, bursts12h))

        // Full 24h of 5-min bursts -> 100%
        val bursts24h = (1..288).map { idx -> now - 24 * hour + idx * 5 * 60_000L }
        assertEquals(100, WatchdogEvaluator.computeMonitored24hPercent(now, bursts24h))
    }
}
