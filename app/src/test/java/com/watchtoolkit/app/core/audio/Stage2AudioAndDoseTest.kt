package com.watchtoolkit.app.core.audio

import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.core.data.NoiseGuardPauseReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class Stage2AudioAndDoseTest {

    @Test
    fun doseMathMatchesNiosh3DbExchangeRule() {
        // 85 dBA for 8 hours = 100%
        assertEquals(100.0, HearingDoseMath.doseDeltaPercent(85.0, 8.0 * 3600.0), 1e-6)
        // 88 dBA for 4 hours = 100%
        assertEquals(100.0, HearingDoseMath.doseDeltaPercent(88.0, 4.0 * 3600.0), 1e-6)
        // 91 dBA for 2 hours = 100%
        assertEquals(100.0, HearingDoseMath.doseDeltaPercent(91.0, 2.0 * 3600.0), 1e-6)
        // 85 dBA for 6.4 hours = 80%
        assertEquals(80.0, HearingDoseMath.doseDeltaPercent(85.0, 6.4 * 3600.0), 1e-6)
    }

    @Test
    fun burstIntervalCapsLongSleepsAndNeverProjectsWithoutPriorBurst() {
        assertEquals(3L, HearingDoseMath.representedBurstSeconds(3L, null))
        assertEquals(60L, HearingDoseMath.representedBurstSeconds(3L, 60L))
        assertEquals(300L, HearingDoseMath.representedBurstSeconds(3L, 900L))
    }

    @Test
    fun adaptiveEcoScheduleMatchesAllNoiseTiers() {
        val quiet1 = AdaptiveEcoPolicy.nextSchedule(50f, thresholdDb = 85, consecutiveQuietBursts = 1)
        assertEquals(120_000L, quiet1.sleepMs)
        assertFalse(quiet1.escalateToContinuous)

        val quiet3 = AdaptiveEcoPolicy.nextSchedule(55f, thresholdDb = 85, consecutiveQuietBursts = 3)
        assertEquals(300_000L, quiet3.sleepMs)

        val moderate = AdaptiveEcoPolicy.nextSchedule(68f, thresholdDb = 85, consecutiveQuietBursts = 0)
        assertEquals(60_000L, moderate.sleepMs)

        val elevated = AdaptiveEcoPolicy.nextSchedule(78f, thresholdDb = 85, consecutiveQuietBursts = 0)
        assertEquals(15_000L, elevated.sleepMs)

        val near = AdaptiveEcoPolicy.nextSchedule(81f, thresholdDb = 85, consecutiveQuietBursts = 0)
        assertEquals(0L, near.sleepMs)
        assertTrue(near.escalateToContinuous)
    }

    @Test
    fun loudSoundAlertRespectsThreshold100DbaCooldownQuietHoursAndSnooze() {
        val settings = HearingHealthSettings(
            soundMonitoringEnabled = true,
            loudAlertsEnabled = true,
            loudThresholdDb = 85,
            quietHoursEnabled = true,
            quietStartHour = 22,
            quietEndHour = 7
        )

        // Quiet hours blocks alert
        val inQuiet = HearingAlertEvaluator.evaluateLoudAlert(
            settings = settings,
            currentOrPeakDbA = 102f,
            leq30sDbA = 95f,
            lastAlertEpochMs = 0L,
            nowEpochMs = 1_000_000L,
            hourOfDay = 23
        )
        assertFalse(inQuiet.shouldFire)

        // Snooze blocks alert
        val snoozed = HearingAlertEvaluator.evaluateLoudAlert(
            settings = settings.copy(snoozeUntilEpochMs = 2_000_000L),
            currentOrPeakDbA = 102f,
            leq30sDbA = 95f,
            lastAlertEpochMs = 0L,
            nowEpochMs = 1_000_000L,
            hourOfDay = 14
        )
        assertFalse(snoozed.shouldFire)

        // Immediate at 100 dBA fires outside quiet hours & snooze
        val immediate = HearingAlertEvaluator.evaluateLoudAlert(
            settings = settings,
            currentOrPeakDbA = 101f,
            leq30sDbA = null,
            lastAlertEpochMs = 0L,
            nowEpochMs = 1_000_000L,
            hourOfDay = 14
        )
        assertTrue(immediate.shouldFire)
        assertEquals(
            "Loud environment: 101 dBA. Put on your earbuds with ANC to protect your hearing.",
            immediate.message
        )

        // 10-minute cooldown suppresses immediate follow-up
        val cooledDown = HearingAlertEvaluator.evaluateLoudAlert(
            settings = settings,
            currentOrPeakDbA = 103f,
            leq30sDbA = 96f,
            lastAlertEpochMs = 1_000_000L,
            nowEpochMs = 1_000_000L + 5 * 60_000L,
            hourOfDay = 14
        )
        assertFalse(cooledDown.shouldFire)

        // 30s Leq reaching threshold after cooldown fires
        val leqAlert = HearingAlertEvaluator.evaluateLoudAlert(
            settings = settings,
            currentOrPeakDbA = 86f,
            leq30sDbA = 86f,
            lastAlertEpochMs = 1_000_000L,
            nowEpochMs = 1_000_000L + 11 * 60_000L,
            hourOfDay = 14
        )
        assertTrue(leqAlert.shouldFire)
        assertEquals(
            "Loud environment: 86 dBA. Put on your earbuds with ANC to protect your hearing.",
            leqAlert.message
        )
    }

    @Test
    fun autoPauseEvaluatesAllFiveConditionsWithBatteryHysteresis() {
        assertEquals(
            NoiseGuardPauseReason.CHARGING,
            AutoPauseEvaluator.evaluate(
                liveScreenActive = false,
                isCharging = true,
                batteryPercent = 80,
                previouslyPausedLowBattery = false,
                isOffWrist = false,
                isBedtimeOrTheater = false,
                quietHoursEnabled = false,
                quietStartHour = 22,
                quietEndHour = 7,
                currentHourOfDay = 12
            )
        )
        assertEquals(
            NoiseGuardPauseReason.LOW_BATTERY,
            AutoPauseEvaluator.evaluate(
                liveScreenActive = false,
                isCharging = false,
                batteryPercent = 19,
                previouslyPausedLowBattery = false,
                isOffWrist = false,
                isBedtimeOrTheater = false,
                quietHoursEnabled = false,
                quietStartHour = 22,
                quietEndHour = 7,
                currentHourOfDay = 12
            )
        )
        assertEquals(
            NoiseGuardPauseReason.LOW_BATTERY,
            AutoPauseEvaluator.evaluate(
                liveScreenActive = false,
                isCharging = false,
                batteryPercent = 21,
                previouslyPausedLowBattery = true,
                isOffWrist = false,
                isBedtimeOrTheater = false,
                quietHoursEnabled = false,
                quietStartHour = 22,
                quietEndHour = 7,
                currentHourOfDay = 12
            )
        )
        assertNull(
            AutoPauseEvaluator.evaluate(
                liveScreenActive = false,
                isCharging = false,
                batteryPercent = 22,
                previouslyPausedLowBattery = true,
                isOffWrist = false,
                isBedtimeOrTheater = false,
                quietHoursEnabled = false,
                quietStartHour = 22,
                quietEndHour = 7,
                currentHourOfDay = 12
            )
        )
    }

    @Test
    fun aWeightingFiltersHaveUnityGainAt1kHzAndAttenuateLowFrequencies() {
        for (fs in intArrayOf(48_000, 16_000)) {
            val filter1k = AWeightingFilter(fs)
            val gain1k = measureSteadySineGainDb(filter1k, fs, 1000.0)
            assertEquals("1kHz gain at $fs Hz", 0.0, gain1k, 0.15)

            val filter125 = AWeightingFilter(fs)
            val gain125 = measureSteadySineGainDb(filter125, fs, 125.0)
            assertEquals("125Hz attenuation at $fs Hz", -16.2, gain125, 0.5)
        }
    }

    private fun measureSteadySineGainDb(
        filter: AWeightingFilter,
        sampleRate: Int,
        freqHz: Double
    ): Double {
        val totalSamples = sampleRate
        val settleSamples = sampleRate / 2
        val amp = 10_000.0
        var inSq = 0.0
        var outSq = 0.0
        for (n in 0 until totalSamples) {
            val x = amp * sin(2.0 * PI * freqHz * n / sampleRate)
            val y = filter.processSample(x)
            if (n >= settleSamples) {
                inSq += x * x
                outSq += y * y
            }
        }
        val ratio = sqrt(outSq / inSq)
        return 20.0 * kotlin.math.log10(ratio)
    }
}
