package com.watchtoolkit.app.core.audio

import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.core.data.NoiseGuardPauseReason
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class BurstScheduleDecision(
    val sleepMs: Long,
    val escalateToContinuous: Boolean
)

data class LoudAlertDecision(
    val shouldFire: Boolean,
    val triggerDbA: Int = 0,
    val message: String = ""
)

object HearingDoseMath {
    const val REFERENCE_HOURS = 8.0
    const val REFERENCE_DBA = 85.0
    const val EXCHANGE_RATE_DB = 3.0
    const val MAX_REPRESENTED_INTERVAL_SEC = 300L

    /**
     * Allowed continuous exposure duration in hours:
     * Allowed time at level L (dBA) = 8 hours / 2^((L - 85) / 3)
     */
    fun allowedHoursAtLevel(dbA: Double): Double {
        if (!dbA.isFinite()) return Double.POSITIVE_INFINITY
        return REFERENCE_HOURS / 2.0.pow((dbA - REFERENCE_DBA) / EXCHANGE_RATE_DB)
    }

    /**
     * Returns fractional daily noise dose percentage for [durationSeconds] at [dbA].
     */
    fun doseDeltaPercent(dbA: Double, durationSeconds: Double): Double {
        if (!dbA.isFinite() || !durationSeconds.isFinite() || durationSeconds <= 0.0) return 0.0
        val allowedSeconds = allowedHoursAtLevel(dbA) * 3600.0
        if (allowedSeconds <= 0.0 || !allowedSeconds.isFinite()) return 0.0
        return (durationSeconds / allowedSeconds) * 100.0
    }

    /**
     * Caps represented interval for a background burst so a single burst covers at most 5 minutes
     * and never projects across prior paused gaps.
     */
    fun representedBurstSeconds(
        burstDurationSeconds: Long,
        elapsedSincePriorBurstSeconds: Long?
    ): Long {
        val safeBurst = burstDurationSeconds.coerceAtLeast(1L)
        if (elapsedSincePriorBurstSeconds == null || elapsedSincePriorBurstSeconds <= safeBurst) {
            return safeBurst.coerceAtMost(MAX_REPRESENTED_INTERVAL_SEC)
        }
        return min(elapsedSincePriorBurstSeconds, MAX_REPRESENTED_INTERVAL_SEC)
    }
}

object AdaptiveEcoPolicy {
    const val BURST_DURATION_MS = 3_000L
    const val CONTINUOUS_MAX_DURATION_MS = 30_000L
    const val NEAR_THRESHOLD_MARGIN_DB = 5f

    const val SLEEP_QUIET_MIN_MS = 120_000L   // 2 min
    const val SLEEP_QUIET_MID_MS = 180_000L   // 3 min
    const val SLEEP_QUIET_MAX_MS = 300_000L   // 5 min
    const val SLEEP_MODERATE_MS = 60_000L     // 60 s
    const val SLEEP_ELEVATED_MS = 15_000L     // 15 s

    fun nextSchedule(
        burstLeqDbA: Float,
        thresholdDb: Int,
        consecutiveQuietBursts: Int
    ): BurstScheduleDecision {
        val nearThresholdFloor = (thresholdDb - NEAR_THRESHOLD_MARGIN_DB).coerceAtLeast(0f)
        return when {
            burstLeqDbA >= nearThresholdFloor -> BurstScheduleDecision(
                sleepMs = 0L,
                escalateToContinuous = true
            )
            burstLeqDbA > 75f -> BurstScheduleDecision(
                sleepMs = SLEEP_ELEVATED_MS,
                escalateToContinuous = false
            )
            burstLeqDbA >= 60f -> BurstScheduleDecision(
                sleepMs = SLEEP_MODERATE_MS,
                escalateToContinuous = false
            )
            else -> {
                val quietSleep = when {
                    consecutiveQuietBursts <= 1 -> SLEEP_QUIET_MIN_MS
                    consecutiveQuietBursts == 2 -> SLEEP_QUIET_MID_MS
                    else -> SLEEP_QUIET_MAX_MS
                }
                BurstScheduleDecision(
                    sleepMs = quietSleep,
                    escalateToContinuous = false
                )
            }
        }
    }
}

object HearingAlertEvaluator {
    const val LOUD_ALERT_COOLDOWN_MS = 10 * 60_000L
    const val IMMEDIATE_THRESHOLD_DBA = 100f

    fun isWithinQuietHours(hourOfDay: Int, startHour: Int, endHour: Int): Boolean {
        val h = hourOfDay.coerceIn(0, 23)
        val start = startHour.coerceIn(0, 23)
        val end = endHour.coerceIn(0, 23)
        if (start == end) return false
        return if (start < end) {
            h in start until end
        } else {
            h >= start || h < end
        }
    }

    fun isSnoozed(snoozeUntilEpochMs: Long, nowEpochMs: Long): Boolean =
        snoozeUntilEpochMs > nowEpochMs

    fun evaluateLoudAlert(
        settings: HearingHealthSettings,
        currentOrPeakDbA: Float,
        leq30sDbA: Float?,
        lastAlertEpochMs: Long,
        nowEpochMs: Long,
        hourOfDay: Int
    ): LoudAlertDecision {
        if (!settings.loudAlertsEnabled) return LoudAlertDecision(false)
        if (settings.quietHoursEnabled &&
            isWithinQuietHours(hourOfDay, settings.quietStartHour, settings.quietEndHour)
        ) {
            return LoudAlertDecision(false)
        }
        if (isSnoozed(settings.snoozeUntilEpochMs, nowEpochMs)) {
            return LoudAlertDecision(false)
        }
        if (lastAlertEpochMs > 0L && (nowEpochMs - lastAlertEpochMs) < LOUD_ALERT_COOLDOWN_MS) {
            return LoudAlertDecision(false)
        }

        val immediateTrigger = currentOrPeakDbA >= IMMEDIATE_THRESHOLD_DBA
        val leqTrigger = leq30sDbA != null && leq30sDbA >= settings.loudThresholdDb.toFloat()
        if (!immediateTrigger && !leqTrigger) {
            return LoudAlertDecision(false)
        }

        val reportedDb = if (immediateTrigger) {
            currentOrPeakDbA.roundToInt()
        } else {
            (leq30sDbA ?: currentOrPeakDbA).roundToInt()
        }
        return LoudAlertDecision(
            shouldFire = true,
            triggerDbA = reportedDb,
            message = "Loud environment: $reportedDb dBA. Put on your earbuds with ANC to protect your hearing."
        )
    }
}

object AutoPauseEvaluator {
    fun evaluate(
        liveScreenActive: Boolean,
        isCharging: Boolean,
        batteryPercent: Int?,
        previouslyPausedLowBattery: Boolean,
        isOffWrist: Boolean,
        isBedtimeOrTheater: Boolean,
        quietHoursEnabled: Boolean,
        quietStartHour: Int,
        quietEndHour: Int,
        currentHourOfDay: Int
    ): NoiseGuardPauseReason? {
        if (liveScreenActive) return NoiseGuardPauseReason.LIVE_SCREEN
        if (isCharging) return NoiseGuardPauseReason.CHARGING
        if (batteryPercent != null) {
            val lowBattery = if (previouslyPausedLowBattery) {
                batteryPercent < 22
            } else {
                batteryPercent < 20
            }
            if (lowBattery) return NoiseGuardPauseReason.LOW_BATTERY
        }
        if (isOffWrist) return NoiseGuardPauseReason.OFF_WRIST
        if (isBedtimeOrTheater) return NoiseGuardPauseReason.BEDTIME_THEATER
        if (quietHoursEnabled &&
            HearingAlertEvaluator.isWithinQuietHours(currentHourOfDay, quietStartHour, quietEndHour)
        ) {
            return NoiseGuardPauseReason.QUIET_HOURS
        }
        return null
    }
}
