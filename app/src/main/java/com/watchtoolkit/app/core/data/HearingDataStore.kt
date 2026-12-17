package com.watchtoolkit.app.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

private val Context.hearingDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "watch_toolkit_hearing"
)

enum class NoiseGuardPauseReason(val label: String) {
    NONE("Monitoring"),
    OFF_WRIST("Off-wrist"),
    CHARGING("Charging"),
    LOW_BATTERY("Low battery (<20%)"),
    BEDTIME_THEATER("Bedtime / Theater"),
    QUIET_HOURS("Quiet hours"),
    LIVE_SCREEN("Live meter active")
}

data class DailyHearingSummary(
    val dateIso: String,
    val dosePercent: Double,
    val peakDbA: Float?,
    val averageDbA: Float?,
    val timeAboveThresholdSec: Long,
    val loudestHour: Int?,
    val loudestHourDb: Float?
)

data class TodayHearingReport(
    val dateIso: String,
    val currentDbA: Float? = null,
    val dosePercent: Double = 0.0,
    val measuredSeconds: Long = 0L,
    val timeAboveThresholdSec: Long = 0L,
    val peakDbA: Float? = null,
    val averageDbA: Float? = null,
    val notified80: Boolean = false,
    val notified100: Boolean = false,
    val lastLoudAlertEpochMs: Long = 0L,
    val loudestHour: Int? = null,
    val loudestHourDb: Float? = null
)

data class HearingReportSnapshot(
    val today: TodayHearingReport,
    val weekly: List<DailyHearingSummary>
)

data class ExposureMutationResult(
    val today: TodayHearingReport,
    val triggerDose80: Boolean,
    val triggerDose100: Boolean
)

class HearingDataStore(private val context: Context) {
    private object Keys {
        val DATE_ISO = stringPreferencesKey("today_date_iso")
        val CURRENT_DBA = floatPreferencesKey("today_current_dba")
        val HAS_CURRENT = booleanPreferencesKey("today_has_current")
        val DOSE_PERCENT = doublePreferencesKey("today_dose_percent")
        val TIME_ABOVE_SEC = longPreferencesKey("today_time_above_sec")
        val PEAK_DBA = floatPreferencesKey("today_peak_dba")
        val HAS_PEAK = booleanPreferencesKey("today_has_peak")
        val ENERGY_WEIGHT_SUM = doublePreferencesKey("today_energy_weight_sum")
        val MEASURED_SEC = longPreferencesKey("today_measured_sec")
        val NOTIFIED_80 = booleanPreferencesKey("today_notified_80")
        val NOTIFIED_100 = booleanPreferencesKey("today_notified_100")
        val LAST_LOUD_ALERT_MS = longPreferencesKey("today_last_loud_alert_ms")
        val HOURLY_PEAKS_JSON = stringPreferencesKey("today_hourly_peaks")
        val WEEKLY_JSON = stringPreferencesKey("weekly_history_json")
    }

    private val _liveCurrentDbA = MutableStateFlow<Float?>(null)
    val liveCurrentDbA: StateFlow<Float?> = _liveCurrentDbA.asStateFlow()

    private val _pauseReason = MutableStateFlow<NoiseGuardPauseReason?>(null)
    val pauseReason: StateFlow<NoiseGuardPauseReason?> = _pauseReason.asStateFlow()

    private val safeData: Flow<Preferences> = context.hearingDataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }

    val reportFlow: Flow<HearingReportSnapshot> = safeData.map { prefs ->
        val todayIso = LocalDate.now().toString()
        val storedDate = prefs[Keys.DATE_ISO] ?: todayIso
        val pastDays = parseWeekly(prefs[Keys.WEEKLY_JSON])

        val today = if (storedDate == todayIso) {
            extractToday(prefs, todayIso)
        } else {
            TodayHearingReport(dateIso = todayIso)
        }

        val staleCompleted = if (storedDate != todayIso) {
            val prev = extractToday(prefs, storedDate)
            if (prev.measuredSeconds > 0L || prev.dosePercent > 0.0) {
                DailyHearingSummary(
                    dateIso = prev.dateIso,
                    dosePercent = prev.dosePercent,
                    peakDbA = prev.peakDbA,
                    averageDbA = prev.averageDbA,
                    timeAboveThresholdSec = prev.timeAboveThresholdSec,
                    loudestHour = prev.loudestHour,
                    loudestHourDb = prev.loudestHourDb
                )
            } else {
                null
            }
        } else {
            null
        }

        val combined = buildWeeklyList(
            historical = if (staleCompleted != null) pastDays + staleCompleted else pastDays,
            today = today
        )
        HearingReportSnapshot(today = today, weekly = combined)
    }

    fun updateLiveCurrentDbA(dbA: Float?) {
        _liveCurrentDbA.value = dbA
    }

    fun updatePauseReason(reason: NoiseGuardPauseReason?) {
        _pauseReason.value = reason
    }

    suspend fun getSnapshot(): HearingReportSnapshot = reportFlow.first()

    /**
     * Ensures stored daily data matches [todayIso], archiving any previous day on midnight rollover.
     */
    suspend fun rolloverIfNeeded(todayIso: String = LocalDate.now().toString()) {
        context.hearingDataStore.edit { prefs ->
            rolloverInPrefs(prefs, todayIso)
        }
    }

    /**
     * Records a measured exposure interval strictly when monitoring is not paused.
     */
    suspend fun recordMeasuredInterval(
        leqDbA: Float,
        peakSampleDbA: Float,
        durationSeconds: Long,
        doseDeltaPercent: Double,
        thresholdDb: Int,
        hourOfDay: Int,
        dailyLimitAlertsEnabled: Boolean,
        todayIso: String = LocalDate.now().toString()
    ): ExposureMutationResult {
        require(durationSeconds > 0L) { "durationSeconds must be positive" }
        var result = ExposureMutationResult(
            today = TodayHearingReport(dateIso = todayIso),
            triggerDose80 = false,
            triggerDose100 = false
        )

        _liveCurrentDbA.value = leqDbA

        context.hearingDataStore.edit { prefs ->
            rolloverInPrefs(prefs, todayIso)

            val prevDose = prefs[Keys.DOSE_PERCENT] ?: 0.0
            val newDose = prevDose + max(0.0, doseDeltaPercent)
            val prevAbove = prefs[Keys.TIME_ABOVE_SEC] ?: 0L
            val newAbove = if (leqDbA >= thresholdDb) prevAbove + durationSeconds else prevAbove

            val prevPeak = if (prefs[Keys.HAS_PEAK] == true) prefs[Keys.PEAK_DBA] else null
            val candidatePeak = max(leqDbA, peakSampleDbA)
            val newPeak = if (prevPeak == null) candidatePeak else max(prevPeak, candidatePeak)

            val prevEnergy = prefs[Keys.ENERGY_WEIGHT_SUM] ?: 0.0
            val energyStep = 10.0.pow(leqDbA.toDouble() / 10.0) * durationSeconds.toDouble()
            val newEnergy = prevEnergy + energyStep
            val newMeasuredSec = (prefs[Keys.MEASURED_SEC] ?: 0L) + durationSeconds

            val hourlyPeaks = parseHourlyPeaks(prefs[Keys.HOURLY_PEAKS_JSON]).toMutableMap()
            val prevHourPeak = hourlyPeaks[hourOfDay]
            if (prevHourPeak == null || candidatePeak > prevHourPeak) {
                hourlyPeaks[hourOfDay] = candidatePeak
            }

            val already80 = prefs[Keys.NOTIFIED_80] ?: false
            val already100 = prefs[Keys.NOTIFIED_100] ?: false
            val fire80 = dailyLimitAlertsEnabled && !already80 && newDose >= 80.0 && newDose < 100.0
            val fire100 = dailyLimitAlertsEnabled && !already100 && newDose >= 100.0

            prefs[Keys.DATE_ISO] = todayIso
            prefs[Keys.CURRENT_DBA] = leqDbA
            prefs[Keys.HAS_CURRENT] = true
            prefs[Keys.DOSE_PERCENT] = newDose
            prefs[Keys.TIME_ABOVE_SEC] = newAbove
            prefs[Keys.PEAK_DBA] = newPeak
            prefs[Keys.HAS_PEAK] = true
            prefs[Keys.ENERGY_WEIGHT_SUM] = newEnergy
            prefs[Keys.MEASURED_SEC] = newMeasuredSec
            if (fire80 || fire100) {
                prefs[Keys.NOTIFIED_80] = true
            }
            if (fire100) {
                prefs[Keys.NOTIFIED_100] = true
            }
            prefs[Keys.HOURLY_PEAKS_JSON] = encodeHourlyPeaks(hourlyPeaks)

            result = ExposureMutationResult(
                today = extractToday(prefs, todayIso),
                triggerDose80 = fire80,
                triggerDose100 = fire100
            )
        }
        return result
    }

    suspend fun recordLoudAlertFired(epochMs: Long, todayIso: String = LocalDate.now().toString()) {
        context.hearingDataStore.edit { prefs ->
            rolloverInPrefs(prefs, todayIso)
            prefs[Keys.LAST_LOUD_ALERT_MS] = epochMs
        }
    }

    suspend fun clearAllData() {
        _liveCurrentDbA.value = null
        val todayIso = LocalDate.now().toString()
        context.hearingDataStore.edit { prefs ->
            prefs.clear()
            prefs[Keys.DATE_ISO] = todayIso
        }
    }

    private fun rolloverInPrefs(prefs: MutablePreferences, todayIso: String) {
        val storedDate = prefs[Keys.DATE_ISO]
        if (storedDate == null) {
            prefs[Keys.DATE_ISO] = todayIso
            return
        }
        if (storedDate == todayIso) return

        val prevReport = extractToday(prefs, storedDate)
        val existingHistory = parseWeekly(prefs[Keys.WEEKLY_JSON]).toMutableList()
        if (prevReport.measuredSeconds > 0L || prevReport.dosePercent > 0.0) {
            existingHistory.removeAll { it.dateIso == prevReport.dateIso }
            existingHistory.add(
                DailyHearingSummary(
                    dateIso = prevReport.dateIso,
                    dosePercent = prevReport.dosePercent,
                    peakDbA = prevReport.peakDbA,
                    averageDbA = prevReport.averageDbA,
                    timeAboveThresholdSec = prevReport.timeAboveThresholdSec,
                    loudestHour = prevReport.loudestHour,
                    loudestHourDb = prevReport.loudestHourDb
                )
            )
        }
        val trimmed = existingHistory.sortedBy { it.dateIso }.takeLast(6)

        prefs[Keys.DATE_ISO] = todayIso
        prefs[Keys.HAS_CURRENT] = false
        prefs.remove(Keys.CURRENT_DBA)
        prefs[Keys.DOSE_PERCENT] = 0.0
        prefs[Keys.TIME_ABOVE_SEC] = 0L
        prefs[Keys.HAS_PEAK] = false
        prefs.remove(Keys.PEAK_DBA)
        prefs[Keys.ENERGY_WEIGHT_SUM] = 0.0
        prefs[Keys.MEASURED_SEC] = 0L
        prefs[Keys.NOTIFIED_80] = false
        prefs[Keys.NOTIFIED_100] = false
        prefs[Keys.LAST_LOUD_ALERT_MS] = 0L
        prefs[Keys.HOURLY_PEAKS_JSON] = "{}"
        prefs[Keys.WEEKLY_JSON] = encodeWeekly(trimmed)
    }

    private fun extractToday(prefs: Preferences, dateIso: String): TodayHearingReport {
        val measuredSec = prefs[Keys.MEASURED_SEC] ?: 0L
        val energySum = prefs[Keys.ENERGY_WEIGHT_SUM] ?: 0.0
        val avgDb = if (measuredSec > 0L && energySum > 0.0) {
            (10.0 * log10(energySum / measuredSec.toDouble())).toFloat()
        } else {
            null
        }
        val hourlyPeaks = parseHourlyPeaks(prefs[Keys.HOURLY_PEAKS_JSON])
        val loudestEntry = hourlyPeaks.maxByOrNull { it.value }

        return TodayHearingReport(
            dateIso = dateIso,
            currentDbA = if (prefs[Keys.HAS_CURRENT] == true) prefs[Keys.CURRENT_DBA] else null,
            dosePercent = prefs[Keys.DOSE_PERCENT] ?: 0.0,
            measuredSeconds = measuredSec,
            timeAboveThresholdSec = prefs[Keys.TIME_ABOVE_SEC] ?: 0L,
            peakDbA = if (prefs[Keys.HAS_PEAK] == true) prefs[Keys.PEAK_DBA] else null,
            averageDbA = avgDb,
            notified80 = prefs[Keys.NOTIFIED_80] ?: false,
            notified100 = prefs[Keys.NOTIFIED_100] ?: false,
            lastLoudAlertEpochMs = prefs[Keys.LAST_LOUD_ALERT_MS] ?: 0L,
            loudestHour = loudestEntry?.key,
            loudestHourDb = loudestEntry?.value
        )
    }

    private fun buildWeeklyList(
        historical: List<DailyHearingSummary>,
        today: TodayHearingReport
    ): List<DailyHearingSummary> {
        val byDate = historical.associateBy { it.dateIso }.toMutableMap()
        byDate[today.dateIso] = DailyHearingSummary(
            dateIso = today.dateIso,
            dosePercent = today.dosePercent,
            peakDbA = today.peakDbA,
            averageDbA = today.averageDbA,
            timeAboveThresholdSec = today.timeAboveThresholdSec,
            loudestHour = today.loudestHour,
            loudestHourDb = today.loudestHourDb
        )
        return byDate.values.sortedBy { it.dateIso }.takeLast(7)
    }

    private fun parseHourlyPeaks(raw: String?): Map<Int, Float> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val hour = k.toIntOrNull() ?: continue
                    if (hour in 0..23) {
                        put(hour, obj.getDouble(k).toFloat())
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeHourlyPeaks(map: Map<Int, Float>): String {
        val obj = JSONObject()
        for ((h, db) in map) {
            obj.put(h.toString(), db.toDouble())
        }
        return obj.toString()
    }

    private fun parseWeekly(raw: String?): List<DailyHearingSummary> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        DailyHearingSummary(
                            dateIso = o.getString("d"),
                            dosePercent = o.optDouble("dp", 0.0),
                            peakDbA = if (o.has("pk")) o.getDouble("pk").toFloat() else null,
                            averageDbA = if (o.has("av")) o.getDouble("av").toFloat() else null,
                            timeAboveThresholdSec = o.optLong("ta", 0L),
                            loudestHour = if (o.has("lh")) o.getInt("lh") else null,
                            loudestHourDb = if (o.has("lhd")) o.getDouble("lhd").toFloat() else null
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeWeekly(list: List<DailyHearingSummary>): String {
        val arr = JSONArray()
        for (item in list) {
            val o = JSONObject().apply {
                put("d", item.dateIso)
                put("dp", item.dosePercent)
                item.peakDbA?.let { put("pk", it.toDouble()) }
                item.averageDbA?.let { put("av", it.toDouble()) }
                put("ta", item.timeAboveThresholdSec)
                item.loudestHour?.let { put("lh", it) }
                item.loudestHourDb?.let { put("lhd", it.toDouble()) }
            }
            arr.put(o)
        }
        return arr.toString()
    }
}
