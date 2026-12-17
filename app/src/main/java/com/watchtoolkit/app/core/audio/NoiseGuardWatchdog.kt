package com.watchtoolkit.app.core.audio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure guard for Continuous mode: enforces 1-hour duration cap and < 30% battery auto-revert to Eco.
 */
object ContinuousModePolicy {
    const val MAX_DURATION_MS = 60 * 60_000L
    const val MIN_BATTERY_PERCENT = 30

    enum class RevertReason(val label: String) {
        TIMEOUT_1H("1 hour limit reached"),
        LOW_BATTERY_30("Battery below 30%")
    }

    fun checkAutoRevert(
        startedEpochMs: Long,
        nowEpochMs: Long,
        batteryPercent: Int?
    ): RevertReason? {
        if (startedEpochMs > 0L && nowEpochMs >= startedEpochMs) {
            if ((nowEpochMs - startedEpochMs) >= MAX_DURATION_MS) {
                return RevertReason.TIMEOUT_1H
            }
        }
        if (batteryPercent != null && batteryPercent < MIN_BATTERY_PERCENT) {
            return RevertReason.LOW_BATTERY_30
        }
        return null
    }
}

/**
 * Pure guard enforcing Condition 1 for trampoline activity starts.
 */
object NoiseGuardStartGuard {
    fun canStartMonitoring(
        soundMonitoringEnabledInApp: Boolean,
        hasMicPermission: Boolean
    ): Boolean = soundMonitoringEnabledInApp && hasMicPermission
}

data class TimeSpan(val startMs: Long, val endMs: Long)

data class WatchdogEvaluation(
    val activeUnpausedMs: Long,
    val intentionalPauseMs: Long,
    val actualBursts: Int,
    val expectedMinBursts: Int,
    val isBadCheck: Boolean,
    val nextConsecutiveBadChecks: Int,
    val shouldPostAlert: Boolean,
    val monitored24hPercent: Int
)

/**
 * Passive watchdog evaluator:
 * - Excludes merged intentional pause intervals from expected bursts
 * - Requires two consecutive bad checks before firing
 * - Enforces a 12-hour minimum cooldown between 'Noise Guard stopped' notifications
 */
object WatchdogEvaluator {
    const val WATCHDOG_INTERVAL_MS = 8 * 60 * 60_000L
    const val ALERT_COOLDOWN_MS = 12 * 60 * 60_000L
    const val WINDOW_24H_MS = 24 * 60 * 60_000L
    const val MIN_ACTIVE_WINDOW_FOR_CHECK_MS = 30 * 60_000L
    const val EXPECTED_MAX_BURST_PERIOD_MS = 300_000L
    const val COVERAGE_CREDIT_PER_BURST_MS = 300_000L

    fun evaluateCheck(
        nowEpochMs: Long,
        checkWindowMs: Long = WATCHDOG_INTERVAL_MS,
        monitoringEnabled: Boolean,
        pausedNow: Boolean,
        enabledSpans: List<TimeSpan>,
        pauseSpans: List<TimeSpan>,
        burstTimestampsMs: List<Long>,
        consecutiveBadChecksPrior: Int,
        lastAlertEpochMs: Long
    ): WatchdogEvaluation {
        val monitoredPct = computeMonitored24hPercent(nowEpochMs, burstTimestampsMs)
        if (!monitoringEnabled) {
            return WatchdogEvaluation(
                activeUnpausedMs = 0L,
                intentionalPauseMs = 0L,
                actualBursts = 0,
                expectedMinBursts = 0,
                isBadCheck = false,
                nextConsecutiveBadChecks = 0,
                shouldPostAlert = false,
                monitored24hPercent = monitoredPct
            )
        }

        val windowStart = nowEpochMs - checkWindowMs
        val clampedEnabled = mergeSpans(enabledSpans, windowStart, nowEpochMs)
        val clampedPaused = mergeSpans(pauseSpans, windowStart, nowEpochMs)

        val enabledMs = clampedEnabled.sumOf { it.endMs - it.startMs }
        val intentionalPauseMs = intersectionDuration(clampedEnabled, clampedPaused)
        val activeUnpausedMs = (enabledMs - intentionalPauseMs).coerceAtLeast(0L)
        val expectedMinBursts = (activeUnpausedMs / EXPECTED_MAX_BURST_PERIOD_MS).toInt()
        val actualBursts = burstTimestampsMs.count { it in windowStart..nowEpochMs }

        if (pausedNow || activeUnpausedMs < MIN_ACTIVE_WINDOW_FOR_CHECK_MS || expectedMinBursts < 4) {
            return WatchdogEvaluation(
                activeUnpausedMs = activeUnpausedMs,
                intentionalPauseMs = intentionalPauseMs,
                actualBursts = actualBursts,
                expectedMinBursts = expectedMinBursts,
                isBadCheck = false,
                nextConsecutiveBadChecks = 0,
                shouldPostAlert = false,
                monitored24hPercent = monitoredPct
            )
        }

        val minRequiredBursts = max(1, (expectedMinBursts * 0.25).roundToInt())
        val isBad = actualBursts < minRequiredBursts
        val nextBadCount = if (isBad) consecutiveBadChecksPrior + 1 else 0
        val cooldownElapsed = lastAlertEpochMs <= 0L || (nowEpochMs - lastAlertEpochMs) >= ALERT_COOLDOWN_MS
        val shouldPost = isBad && nextBadCount >= 2 && cooldownElapsed

        return WatchdogEvaluation(
            activeUnpausedMs = activeUnpausedMs,
            intentionalPauseMs = intentionalPauseMs,
            actualBursts = actualBursts,
            expectedMinBursts = expectedMinBursts,
            isBadCheck = isBad,
            nextConsecutiveBadChecks = nextBadCount,
            shouldPostAlert = shouldPost,
            monitored24hPercent = monitoredPct
        )
    }

    fun computeMonitored24hPercent(
        nowEpochMs: Long,
        burstTimestampsMs: List<Long>
    ): Int {
        val windowStart = nowEpochMs - WINDOW_24H_MS
        val creditSpans = burstTimestampsMs.map { ts ->
            TimeSpan(ts - COVERAGE_CREDIT_PER_BURST_MS, ts)
        }
        val merged = mergeSpans(creditSpans, windowStart, nowEpochMs)
        val coveredMs = merged.sumOf { it.endMs - it.startMs }
        return ((coveredMs.toDouble() / WINDOW_24H_MS.toDouble()) * 100.0)
            .roundToInt()
            .coerceIn(0, 100)
    }

    fun mergeSpans(spans: List<TimeSpan>, clampStart: Long, clampEnd: Long): List<TimeSpan> {
        if (clampEnd <= clampStart) return emptyList()
        val sorted = spans.mapNotNull { span ->
            val s = max(span.startMs, clampStart)
            val e = min(span.endMs, clampEnd)
            if (e > s) TimeSpan(s, e) else null
        }.sortedBy { it.startMs }

        if (sorted.isEmpty()) return emptyList()
        val out = mutableListOf(sorted.first())
        for (i in 1 until sorted.size) {
            val prev = out.last()
            val cur = sorted[i]
            if (cur.startMs <= prev.endMs) {
                out[out.lastIndex] = TimeSpan(prev.startMs, max(prev.endMs, cur.endMs))
            } else {
                out.add(cur)
            }
        }
        return out
    }

    private fun intersectionDuration(a: List<TimeSpan>, b: List<TimeSpan>): Long {
        if (a.isEmpty() || b.isEmpty()) return 0L
        var total = 0L
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            val overlapStart = max(a[i].startMs, b[j].startMs)
            val overlapEnd = min(a[i].endMs, b[j].endMs)
            if (overlapEnd > overlapStart) {
                total += (overlapEnd - overlapStart)
            }
            if (a[i].endMs < b[j].endMs) i++ else j++
        }
        return total
    }
}

data class WatchdogDiagnosticsSnapshot(
    val monitored24hPercent: Int,
    val lastBurstEpochMs: Long,
    val lastBurstDbA: Float?,
    val consecutiveBadChecks: Int,
    val lastCheckEpochMs: Long,
    val lastAlertEpochMs: Long
)

/**
 * Lightweight on-watch JSON ledger tracking burst events and active/paused spans over ~24 hours.
 */
class WatchdogLedgerStore(private val context: Context) {
    private val lock = Any()

    fun recordBurst(nowEpochMs: Long, leqDbA: Float) {
        synchronized(lock) {
            val root = readUnlocked(nowEpochMs)
            val bursts = root.optJSONArray("bursts") ?: JSONArray()
            bursts.put(nowEpochMs)
            root.put("bursts", pruneTimestamps(bursts, nowEpochMs - KEEP_HISTORY_MS))
            root.put("last_burst_ms", nowEpochMs)
            root.put("last_burst_dba", leqDbA.toDouble())
            root.put("bad_streak", 0)
            writeUnlocked(root)
        }
    }

    fun setMonitoringEnabled(enabled: Boolean, nowEpochMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val root = readUnlocked(nowEpochMs)
            val openStart = root.optLong("open_enabled_ms", 0L)
            if (enabled) {
                if (openStart <= 0L) {
                    root.put("open_enabled_ms", nowEpochMs)
                }
            } else {
                if (openStart > 0L && nowEpochMs > openStart) {
                    appendSpan(root, "enabled_spans", openStart, nowEpochMs)
                }
                root.put("open_enabled_ms", 0L)
                closePauseUnlocked(root, nowEpochMs)
                root.put("bad_streak", 0)
            }
            writeUnlocked(root)
        }
    }

    fun setPaused(paused: Boolean, nowEpochMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val root = readUnlocked(nowEpochMs)
            val openPause = root.optLong("open_pause_ms", 0L)
            if (paused) {
                if (openPause <= 0L) {
                    root.put("open_pause_ms", nowEpochMs)
                    writeUnlocked(root)
                }
            } else if (openPause > 0L) {
                closePauseUnlocked(root, nowEpochMs)
                writeUnlocked(root)
            }
        }
    }

    fun runPassiveCheck(
        monitoringEnabled: Boolean,
        pausedNow: Boolean,
        nowEpochMs: Long = System.currentTimeMillis()
    ): WatchdogEvaluation {
        synchronized(lock) {
            val root = readUnlocked(nowEpochMs)
            val enabledSpans = extractSpans(root, "enabled_spans", "open_enabled_ms", nowEpochMs)
            val pauseSpans = extractSpans(root, "pause_spans", "open_pause_ms", nowEpochMs)
            val bursts = extractLongList(root.optJSONArray("bursts"))
            val priorBad = root.optInt("bad_streak", 0)
            val lastAlert = root.optLong("last_alert_ms", 0L)

            val eval = WatchdogEvaluator.evaluateCheck(
                nowEpochMs = nowEpochMs,
                monitoringEnabled = monitoringEnabled,
                pausedNow = pausedNow,
                enabledSpans = enabledSpans,
                pauseSpans = pauseSpans,
                burstTimestampsMs = bursts,
                consecutiveBadChecksPrior = priorBad,
                lastAlertEpochMs = lastAlert
            )

            root.put("bad_streak", eval.nextConsecutiveBadChecks)
            root.put("last_check_ms", nowEpochMs)
            if (eval.shouldPostAlert) {
                root.put("last_alert_ms", nowEpochMs)
            }
            writeUnlocked(root)
            return eval
        }
    }

    fun getDiagnosticsSnapshot(nowEpochMs: Long = System.currentTimeMillis()): WatchdogDiagnosticsSnapshot {
        synchronized(lock) {
            val root = readUnlocked(nowEpochMs)
            val bursts = extractLongList(root.optJSONArray("bursts"))
            return WatchdogDiagnosticsSnapshot(
                monitored24hPercent = WatchdogEvaluator.computeMonitored24hPercent(nowEpochMs, bursts),
                lastBurstEpochMs = root.optLong("last_burst_ms", 0L),
                lastBurstDbA = if (root.has("last_burst_dba")) root.getDouble("last_burst_dba").toFloat() else null,
                consecutiveBadChecks = root.optInt("bad_streak", 0),
                lastCheckEpochMs = root.optLong("last_check_ms", 0L),
                lastAlertEpochMs = root.optLong("last_alert_ms", 0L)
            )
        }
    }

    private fun closePauseUnlocked(root: JSONObject, nowEpochMs: Long) {
        val openPause = root.optLong("open_pause_ms", 0L)
        if (openPause > 0L && nowEpochMs > openPause) {
            appendSpan(root, "pause_spans", openPause, nowEpochMs)
        }
        root.put("open_pause_ms", 0L)
    }

    private fun appendSpan(root: JSONObject, key: String, startMs: Long, endMs: Long) {
        val arr = root.optJSONArray(key) ?: JSONArray()
        arr.put(JSONObject().apply {
            put("s", startMs)
            put("e", endMs)
        })
        root.put(key, pruneSpans(arr, endMs - KEEP_HISTORY_MS))
    }

    private fun extractSpans(
        root: JSONObject,
        arrayKey: String,
        openKey: String,
        nowEpochMs: Long
    ): List<TimeSpan> {
        val out = mutableListOf<TimeSpan>()
        val arr = root.optJSONArray(arrayKey)
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val s = obj.optLong("s", 0L)
                val e = obj.optLong("e", 0L)
                if (e > s) out.add(TimeSpan(s, e))
            }
        }
        val open = root.optLong(openKey, 0L)
        if (open > 0L && nowEpochMs > open) {
            out.add(TimeSpan(open, nowEpochMs))
        }
        return out
    }

    private fun extractLongList(arr: JSONArray?): List<Long> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                add(arr.optLong(i, 0L))
            }
        }
    }

    private fun pruneTimestamps(arr: JSONArray, cutoffMs: Long): JSONArray {
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val v = arr.optLong(i, 0L)
            if (v >= cutoffMs) out.put(v)
        }
        return out
    }

    private fun pruneSpans(arr: JSONArray, cutoffMs: Long): JSONArray {
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optLong("e", 0L) >= cutoffMs) out.put(obj)
        }
        return out
    }

    private fun ledgerFile(): File = File(context.filesDir, "watchdog_ledger.json")

    private fun readUnlocked(nowEpochMs: Long): JSONObject {
        val f = ledgerFile()
        if (!f.exists()) return JSONObject()
        val obj = runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
        obj.optJSONArray("bursts")?.let { obj.put("bursts", pruneTimestamps(it, nowEpochMs - KEEP_HISTORY_MS)) }
        obj.optJSONArray("enabled_spans")?.let { obj.put("enabled_spans", pruneSpans(it, nowEpochMs - KEEP_HISTORY_MS)) }
        obj.optJSONArray("pause_spans")?.let { obj.put("pause_spans", pruneSpans(it, nowEpochMs - KEEP_HISTORY_MS)) }
        return obj
    }

    private fun writeUnlocked(root: JSONObject) {
        val file = ledgerFile()
        val tmp = File(file.parentFile, "watchdog_ledger.json.tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(root.toString())
            tmp.delete()
        }
    }

    companion object {
        private const val KEEP_HISTORY_MS = 25 * 60 * 60_000L
    }
}
