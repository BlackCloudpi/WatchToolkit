package com.watchtoolkit.app.core.data

import android.content.Context
import androidx.core.content.edit
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.watchtoolkit.app.core.lab.ExperimentId
import com.watchtoolkit.app.core.math.CoinSide
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.toolkitDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "watch_toolkit_prefs"
)

enum class ToolId(
    val route: String,
    val title: String,
    val shortTitle: String
) {
    COMPASS("compass", "Compass", "Compass"),
    BUBBLE("bubble", "Bubble Level", "Level"),
    LUX("lux", "Lux Meter", "Lux"),
    SOUND("sound", "Sound Meter", "Sound"),
    HEARING("hearing", "Hearing Report", "Hearing"),
    DICE("dice", "Dice Roll", "Dice"),
    COIN("coin", "Coin Flip", "Coin"),
    COUNTER("counter", "Counter", "Counter"),
    SOS("sos", "SOS", "SOS")
}

enum class SampleRateTier(val label: String, val delayUs: Int) {
    SLOW("Slow", 100_000),      // 10 Hz
    NORMAL("Normal", 20_000),   // 50 Hz
    FAST("Fast", 5_000);        // 200 Hz

    companion object {
        fun fromStored(name: String?): SampleRateTier =
            entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

enum class NoiseGuardMode(val label: String) {
    ECO("Eco"),
    CONTINUOUS("Continuous");

    companion object {
        fun fromStored(name: String?): NoiseGuardMode =
            entries.firstOrNull { it.name == name } ?: ECO
    }
}

data class ToolkitSettings(
    val keepScreenOn: Boolean = false,
    val useMetricUnits: Boolean = true,
    val trueNorthEnabled: Boolean = false,
    val sampleRateTier: SampleRateTier = SampleRateTier.NORMAL
)

data class HearingHealthSettings(
    val soundMonitoringEnabled: Boolean = false,
    val loudAlertsEnabled: Boolean = true,
    val loudThresholdDb: Int = 85,
    val dailyLimitAlertsEnabled: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietStartHour: Int = 22,
    val quietEndHour: Int = 7,
    val snoozeUntilEpochMs: Long = 0L,
    val calibrationOffsetDb: Float = 0f,
    val hasUserCalibrated: Boolean = false,
    val mode: NoiseGuardMode = NoiseGuardMode.ECO,
    val continuousStartedEpochMs: Long = 0L,
    val onboardingCompleted: Boolean = false,
    val lastModeRevertNotice: String = ""
)

data class BubbleCalibration(
    val zeroPitchDeg: Float = 0f,
    val zeroRollDeg: Float = 0f,
    val isCalibrated: Boolean = false
)

data class TileSnapshots(
    val lastCompassDeg: Float? = null,
    val lastCompassCardinal: String? = null,
    val lastBubblePitchDeg: Float? = null,
    val lastBubbleRollDeg: Float? = null,
    val lastLux: Float? = null,
    val lastLuxLabel: String? = null,
    val lastSoundDba: Float? = null,
    val lastSoundZone: String? = null,
    val diceValue: Int? = null,
    val coinSide: CoinSide? = null,
    val counterValue: Int = 0
)

class ToolkitPreferences(private val context: Context) {
    private object Keys {
        val COUNTER = intPreferencesKey("counter_value")
        val DICE_VALUE = intPreferencesKey("dice_value")
        val COIN_SIDE = stringPreferencesKey("coin_side")

        val BUBBLE_ZERO_PITCH = floatPreferencesKey("bubble_zero_pitch")
        val BUBBLE_ZERO_ROLL = floatPreferencesKey("bubble_zero_roll")
        val BUBBLE_IS_CALIBRATED = booleanPreferencesKey("bubble_is_calibrated")

        val LAST_COMPASS_DEG = floatPreferencesKey("last_compass_deg")
        val LAST_COMPASS_CARDINAL = stringPreferencesKey("last_compass_cardinal")
        val LAST_BUBBLE_PITCH = floatPreferencesKey("last_bubble_pitch")
        val LAST_BUBBLE_ROLL = floatPreferencesKey("last_bubble_roll")
        val LAST_LUX = floatPreferencesKey("last_lux")
        val LAST_LUX_LABEL = stringPreferencesKey("last_lux_label")
        val LAST_SOUND_DBA = floatPreferencesKey("last_sound_dba")
        val LAST_SOUND_ZONE = stringPreferencesKey("last_sound_zone")

        val KEEP_SCREEN_ON = booleanPreferencesKey("setting_keep_screen_on")
        val USE_METRIC = booleanPreferencesKey("setting_use_metric")
        val TRUE_NORTH = booleanPreferencesKey("setting_true_north")
        val SAMPLE_RATE = stringPreferencesKey("setting_sample_rate")

        val SOUND_MONITORING = booleanPreferencesKey("hh_sound_monitoring")
        val LOUD_ALERTS = booleanPreferencesKey("hh_loud_alerts")
        val LOUD_THRESHOLD_DB = intPreferencesKey("hh_loud_threshold_db")
        val DAILY_LIMIT_ALERTS = booleanPreferencesKey("hh_daily_limit_alerts")
        val QUIET_HOURS_ENABLED = booleanPreferencesKey("hh_quiet_hours_enabled")
        val QUIET_START_HOUR = intPreferencesKey("hh_quiet_start_hour")
        val QUIET_END_HOUR = intPreferencesKey("hh_quiet_end_hour")
        val SNOOZE_UNTIL_MS = longPreferencesKey("hh_snooze_until_ms")
        val CALIBRATION_OFFSET_DB = floatPreferencesKey("hh_calibration_offset_db")
        val HAS_USER_CALIBRATED = booleanPreferencesKey("hh_has_user_calibrated")
        val NOISE_GUARD_MODE = stringPreferencesKey("hh_noise_guard_mode")
        val CONTINUOUS_STARTED_MS = longPreferencesKey("hh_continuous_started_ms")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("hh_onboarding_completed")
        val LAST_MODE_REVERT_NOTICE = stringPreferencesKey("hh_last_mode_revert_notice")

        val INCLINATION_ZERO_PITCH = floatPreferencesKey("lab_inclination_zero_pitch")
        val INCLINATION_ZERO_ROLL = floatPreferencesKey("lab_inclination_zero_roll")
        val INCLINATION_IS_CALIBRATED = booleanPreferencesKey("lab_inclination_is_calibrated")

        fun launchCountKey(toolId: ToolId) = intPreferencesKey("launch_count_${toolId.name.lowercase()}")
        fun labHintSeenKey(experimentId: ExperimentId) =
            booleanPreferencesKey("lab_hint_seen_${experimentId.name.lowercase()}")
    }

    private val safeData: Flow<Preferences> = context.toolkitDataStore.data
        .catch { err ->
            if (err is IOException) {
                emit(emptyPreferences())
            } else {
                throw err
            }
        }

    val counterFlow: Flow<Int> = safeData.map { it[Keys.COUNTER] ?: 0 }

    val diceFlow: Flow<Int?> = safeData.map { prefs ->
        prefs[Keys.DICE_VALUE]?.takeIf { it in 1..6 }
    }

    val coinFlow: Flow<CoinSide?> = safeData.map { prefs ->
        CoinSide.fromStored(prefs[Keys.COIN_SIDE])
    }

    val bubbleCalibrationFlow: Flow<BubbleCalibration> = safeData.map { prefs ->
        BubbleCalibration(
            zeroPitchDeg = prefs[Keys.BUBBLE_ZERO_PITCH] ?: 0f,
            zeroRollDeg = prefs[Keys.BUBBLE_ZERO_ROLL] ?: 0f,
            isCalibrated = prefs[Keys.BUBBLE_IS_CALIBRATED] ?: false
        )
    }

    val settingsFlow: Flow<ToolkitSettings> = safeData.map { prefs ->
        ToolkitSettings(
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: false,
            useMetricUnits = prefs[Keys.USE_METRIC] ?: true,
            trueNorthEnabled = prefs[Keys.TRUE_NORTH] ?: false,
            sampleRateTier = SampleRateTier.fromStored(prefs[Keys.SAMPLE_RATE])
        )
    }

    val hearingSettingsFlow: Flow<HearingHealthSettings> = safeData.map { prefs ->
        HearingHealthSettings(
            soundMonitoringEnabled = prefs[Keys.SOUND_MONITORING] ?: false,
            loudAlertsEnabled = prefs[Keys.LOUD_ALERTS] ?: true,
            loudThresholdDb = (prefs[Keys.LOUD_THRESHOLD_DB] ?: 85).coerceIn(70, 100),
            dailyLimitAlertsEnabled = prefs[Keys.DAILY_LIMIT_ALERTS] ?: true,
            quietHoursEnabled = prefs[Keys.QUIET_HOURS_ENABLED] ?: false,
            quietStartHour = (prefs[Keys.QUIET_START_HOUR] ?: 22).coerceIn(0, 23),
            quietEndHour = (prefs[Keys.QUIET_END_HOUR] ?: 7).coerceIn(0, 23),
            snoozeUntilEpochMs = prefs[Keys.SNOOZE_UNTIL_MS] ?: 0L,
            calibrationOffsetDb = prefs[Keys.CALIBRATION_OFFSET_DB] ?: 0f,
            hasUserCalibrated = prefs[Keys.HAS_USER_CALIBRATED] ?: false,
            mode = NoiseGuardMode.fromStored(prefs[Keys.NOISE_GUARD_MODE]),
            continuousStartedEpochMs = prefs[Keys.CONTINUOUS_STARTED_MS] ?: 0L,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            lastModeRevertNotice = prefs[Keys.LAST_MODE_REVERT_NOTICE] ?: ""
        )
    }

    val topFavoritesFlow: Flow<List<ToolId>> = safeData.map { prefs ->
        val scored = ToolId.entries.mapIndexed { index, tool ->
            val count = prefs[Keys.launchCountKey(tool)] ?: 0
            Triple(tool, count, index)
        }
        scored.sortedWith(
            compareByDescending<Triple<ToolId, Int, Int>> { it.second }
                .thenBy { it.third }
        ).take(3).map { it.first }
    }

    val tileSnapshotsFlow: Flow<TileSnapshots> = safeData.map { prefs ->
        TileSnapshots(
            lastCompassDeg = prefs[Keys.LAST_COMPASS_DEG],
            lastCompassCardinal = prefs[Keys.LAST_COMPASS_CARDINAL],
            lastBubblePitchDeg = prefs[Keys.LAST_BUBBLE_PITCH],
            lastBubbleRollDeg = prefs[Keys.LAST_BUBBLE_ROLL],
            lastLux = prefs[Keys.LAST_LUX],
            lastLuxLabel = prefs[Keys.LAST_LUX_LABEL],
            lastSoundDba = prefs[Keys.LAST_SOUND_DBA],
            lastSoundZone = prefs[Keys.LAST_SOUND_ZONE],
            diceValue = prefs[Keys.DICE_VALUE]?.takeIf { it in 1..6 },
            coinSide = CoinSide.fromStored(prefs[Keys.COIN_SIDE]),
            counterValue = prefs[Keys.COUNTER] ?: 0
        )
    }

    suspend fun getTileSnapshots(): TileSnapshots = tileSnapshotsFlow.first()

    suspend fun getHearingSettings(): HearingHealthSettings = hearingSettingsFlow.first()

    suspend fun setCounter(value: Int) {
        context.toolkitDataStore.edit { it[Keys.COUNTER] = value }
    }

    suspend fun updateCounter(transform: (Int) -> Int): Int {
        var next = 0
        context.toolkitDataStore.edit { prefs ->
            val current = prefs[Keys.COUNTER] ?: 0
            next = transform(current)
            prefs[Keys.COUNTER] = next
        }
        return next
    }

    suspend fun setDiceValue(value: Int) {
        if (value !in 1..6) return
        context.toolkitDataStore.edit { it[Keys.DICE_VALUE] = value }
    }

    suspend fun setCoinSide(side: CoinSide) {
        context.toolkitDataStore.edit { it[Keys.COIN_SIDE] = side.name }
    }

    suspend fun saveBubbleCalibration(pitchDeg: Float, rollDeg: Float) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.BUBBLE_ZERO_PITCH] = pitchDeg
            prefs[Keys.BUBBLE_ZERO_ROLL] = rollDeg
            prefs[Keys.BUBBLE_IS_CALIBRATED] = true
        }
    }

    suspend fun clearBubbleCalibration() {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.BUBBLE_ZERO_PITCH] = 0f
            prefs[Keys.BUBBLE_ZERO_ROLL] = 0f
            prefs[Keys.BUBBLE_IS_CALIBRATED] = false
        }
    }

    suspend fun saveCompassSnapshot(degrees: Float, cardinal: String) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.LAST_COMPASS_DEG] = degrees
            prefs[Keys.LAST_COMPASS_CARDINAL] = cardinal
        }
    }

    suspend fun saveBubbleSnapshot(pitchDeg: Float, rollDeg: Float) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.LAST_BUBBLE_PITCH] = pitchDeg
            prefs[Keys.LAST_BUBBLE_ROLL] = rollDeg
        }
    }

    suspend fun saveLuxSnapshot(lux: Float, label: String) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.LAST_LUX] = lux
            prefs[Keys.LAST_LUX_LABEL] = label
        }
    }

    suspend fun saveSoundSnapshot(dbA: Float, zoneLabel: String) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.LAST_SOUND_DBA] = dbA
            prefs[Keys.LAST_SOUND_ZONE] = zoneLabel
        }
    }

    suspend fun recordToolLaunch(toolId: ToolId) {
        context.toolkitDataStore.edit { prefs ->
            val key = Keys.launchCountKey(toolId)
            val current = prefs[key] ?: 0
            prefs[key] = current + 1
        }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.toolkitDataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setUseMetricUnits(metric: Boolean) {
        context.toolkitDataStore.edit { it[Keys.USE_METRIC] = metric }
    }

    suspend fun setTrueNorthEnabled(enabled: Boolean) {
        context.toolkitDataStore.edit { it[Keys.TRUE_NORTH] = enabled }
    }

    suspend fun setSampleRateTier(tier: SampleRateTier) {
        context.toolkitDataStore.edit { it[Keys.SAMPLE_RATE] = tier.name }
    }

    suspend fun setSoundMonitoringEnabled(enabled: Boolean) {
        context.toolkitDataStore.edit { it[Keys.SOUND_MONITORING] = enabled }
    }

    suspend fun setLoudAlertsEnabled(enabled: Boolean) {
        context.toolkitDataStore.edit { it[Keys.LOUD_ALERTS] = enabled }
    }

    suspend fun setLoudThresholdDb(db: Int) {
        context.toolkitDataStore.edit { it[Keys.LOUD_THRESHOLD_DB] = db.coerceIn(70, 100) }
    }

    suspend fun setDailyLimitAlertsEnabled(enabled: Boolean) {
        context.toolkitDataStore.edit { it[Keys.DAILY_LIMIT_ALERTS] = enabled }
    }

    suspend fun setQuietHoursEnabled(enabled: Boolean) {
        context.toolkitDataStore.edit { it[Keys.QUIET_HOURS_ENABLED] = enabled }
    }

    suspend fun setQuietHoursWindow(startHour: Int, endHour: Int) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.QUIET_START_HOUR] = startHour.coerceIn(0, 23)
            prefs[Keys.QUIET_END_HOUR] = endHour.coerceIn(0, 23)
        }
    }

    suspend fun setSnoozeUntil(epochMs: Long) {
        context.toolkitDataStore.edit { it[Keys.SNOOZE_UNTIL_MS] = epochMs }
    }

    suspend fun setCalibrationOffset(offsetDb: Float) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.CALIBRATION_OFFSET_DB] = offsetDb.coerceIn(-40f, 40f)
            prefs[Keys.HAS_USER_CALIBRATED] = true
        }
    }

    suspend fun clearCalibrationOffset() {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.CALIBRATION_OFFSET_DB] = 0f
            prefs[Keys.HAS_USER_CALIBRATED] = false
        }
    }

    fun isOnboardingCompletedFast(): Boolean =
        context.getSharedPreferences("watch_toolkit_fast", Context.MODE_PRIVATE)
            .getBoolean("onboarding_done", false)

    suspend fun setOnboardingCompleted(completed: Boolean = true) {
        context.getSharedPreferences("watch_toolkit_fast", Context.MODE_PRIVATE).edit {
            putBoolean("onboarding_done", completed)
        }
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
        }
    }

    suspend fun setNoiseGuardMode(
        mode: NoiseGuardMode,
        startedEpochMs: Long = System.currentTimeMillis(),
        revertNotice: String = ""
    ) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.NOISE_GUARD_MODE] = mode.name
            prefs[Keys.CONTINUOUS_STARTED_MS] = if (mode == NoiseGuardMode.CONTINUOUS) startedEpochMs else 0L
            prefs[Keys.LAST_MODE_REVERT_NOTICE] = revertNotice
        }
    }

    suspend fun clearModeRevertNotice() {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.LAST_MODE_REVERT_NOTICE] = ""
        }
    }

    val inclinationCalibrationFlow: Flow<BubbleCalibration> = safeData.map { prefs ->
        BubbleCalibration(
            zeroPitchDeg = prefs[Keys.INCLINATION_ZERO_PITCH] ?: 0f,
            zeroRollDeg = prefs[Keys.INCLINATION_ZERO_ROLL] ?: 0f,
            isCalibrated = prefs[Keys.INCLINATION_IS_CALIBRATED] ?: false
        )
    }

    suspend fun saveInclinationCalibration(pitchDeg: Float, rollDeg: Float) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.INCLINATION_ZERO_PITCH] = pitchDeg
            prefs[Keys.INCLINATION_ZERO_ROLL] = rollDeg
            prefs[Keys.INCLINATION_IS_CALIBRATED] = true
        }
    }

    suspend fun clearInclinationCalibration() {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.INCLINATION_ZERO_PITCH] = 0f
            prefs[Keys.INCLINATION_ZERO_ROLL] = 0f
            prefs[Keys.INCLINATION_IS_CALIBRATED] = false
        }
    }

    fun labHintSeenFlow(experimentId: ExperimentId): Flow<Boolean> =
        safeData.map { prefs -> prefs[Keys.labHintSeenKey(experimentId)] ?: false }

    suspend fun setLabHintSeen(experimentId: ExperimentId, seen: Boolean = true) {
        context.toolkitDataStore.edit { prefs ->
            prefs[Keys.labHintSeenKey(experimentId)] = seen
        }
    }
}
