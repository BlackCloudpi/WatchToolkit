package com.watchtoolkit.app.service

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.audio.AdaptiveEcoPolicy
import com.watchtoolkit.app.core.audio.AutoPauseEvaluator
import com.watchtoolkit.app.core.audio.ContinuousModePolicy
import com.watchtoolkit.app.core.audio.HearingAlertEvaluator
import com.watchtoolkit.app.core.audio.HearingDoseMath
import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.core.data.NoiseGuardMode
import com.watchtoolkit.app.core.data.NoiseGuardPauseReason
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

/**
 * Microphone ForegroundService supporting:
 * 1) Live Sound Meter 48 kHz session while the screen is open.
 * 2) Adaptive Eco / bounded Continuous 16 kHz Noise Guard with full AudioRecord release between bursts.
 */
class NoiseGuardService : Service() {

    companion object {
        const val ACTION_START_NOISE_GUARD = "com.watchtoolkit.app.action.START_NOISE_GUARD"
        const val ACTION_STOP_NOISE_GUARD = "com.watchtoolkit.app.action.STOP_NOISE_GUARD"
        const val ACTION_START_LIVE_METER = "com.watchtoolkit.app.action.START_LIVE_METER"
        const val ACTION_STOP_LIVE_METER = "com.watchtoolkit.app.action.STOP_LIVE_METER"
        const val ACTION_RUN_BURST = "com.watchtoolkit.app.action.RUN_BURST"
        const val ACTION_EVALUATE = "com.watchtoolkit.app.action.EVALUATE_NOISE_GUARD"
        const val ACTION_SELF_TEST_PING = "com.watchtoolkit.app.action.SELF_TEST_PING"
        const val EXTRA_LIVE_TITLE = "extra_live_title"
        const val EXTRA_LIVE_DETAIL = "extra_live_detail"

        private const val ALARM_REQUEST_CODE = 4401
        private const val CONTINUOUS_BURST_MS = 10_000L
        private const val CONTINUOUS_SLEEP_MS = 3_000L

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        private var isLiveScreenActive: Boolean = false

        fun startMonitoring(context: Context) {
            val intent = Intent(context, NoiseGuardService::class.java).apply {
                action = ACTION_START_NOISE_GUARD
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopMonitoring(context: Context) {
            val intent = Intent(context, NoiseGuardService::class.java).apply {
                action = ACTION_STOP_NOISE_GUARD
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                if (!isLiveScreenActive) {
                    runCatching { context.stopService(Intent(context, NoiseGuardService::class.java)) }
                }
            }
        }

        fun startLiveMeterForeground(
            context: Context,
            title: String = "Sound Meter active",
            detail: String = "48 kHz live measurement"
        ) {
            val intent = Intent(context, NoiseGuardService::class.java).apply {
                action = ACTION_START_LIVE_METER
                putExtra(EXTRA_LIVE_TITLE, title)
                putExtra(EXTRA_LIVE_DETAIL, detail)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopLiveMeterForeground(context: Context) {
            val intent = Intent(context, NoiseGuardService::class.java).apply {
                action = ACTION_STOP_LIVE_METER
            }
            runCatching { context.startService(intent) }
        }

        fun evaluateNow(context: Context) {
            val intent = Intent(context, NoiseGuardService::class.java).apply {
                action = ACTION_EVALUATE
            }
            runCatching { context.startService(intent) }
        }

        fun runSelfTestPing(context: Context) {
            val intent = Intent(context, NoiseGuardService::class.java).apply {
                action = ACTION_SELF_TEST_PING
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun getLastSelfTestAckElapsedMs(context: Context): Long =
            context.getSharedPreferences("watch_toolkit_fast", Context.MODE_PRIVATE)
                .getLong("self_test_fgs_ack_ms", 0L)
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var app: WatchToolkitApp
    private var burstWakeLock: PowerManager.WakeLock? = null
    private var activeBurstJob: Job? = null

    private var monitoringRequested = false
    private var liveScreenForeground = false
    private var receiversRegistered = false

    private var isOffWrist = false
    private var isCharging = false
    private var batteryPercent: Int? = null
    private var pausedForLowBattery = false
    private var consecutiveQuietBursts = 0
    private var lastBurstEndElapsedSec: Long? = null

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val prevPct = batteryPercent
                    updateBatteryFromIntent(intent)
                    if (monitoringRequested && prevPct != batteryPercent) {
                        triggerEvaluate()
                    }
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    isCharging = true
                    triggerEvaluate()
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    isCharging = false
                    triggerEvaluate()
                }
                Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED -> {
                    serviceScope.launch {
                        app.hearingStore.rolloverIfNeeded(LocalDate.now().toString())
                    }
                    triggerEvaluate()
                }
            }
        }
    }

    private val offBodyListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT && event.values.isNotEmpty()) {
                val offBody = event.values[0] == 0f
                if (offBody != isOffWrist) {
                    isOffWrist = offBody
                    triggerEvaluate()
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    private val settingsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            triggerEvaluate()
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        app = application as WatchToolkitApp
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        burstWakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchToolkit:NoiseBurst")?.apply {
            setReferenceCounted(false)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_EVALUATE

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            app.hearingStore.updatePauseReason(null)
            app.watchdogStore.setMonitoringEnabled(false)
            NoiseGuardWatchdogReceiver.cancel(this)
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_SELF_TEST_PING -> {
                promoteToForeground(
                    title = "Noise Guard Self-Test",
                    detail = "Foreground service start/stop verification",
                    chipStatusText = "Self-Test",
                    showNoiseGuardActions = false
                )
                getSharedPreferences("watch_toolkit_fast", Context.MODE_PRIVATE).edit {
                    putLong("self_test_fgs_ack_ms", SystemClock.elapsedRealtime())
                }
                serviceScope.launch {
                    val enabled = app.preferences.getHearingSettings().soundMonitoringEnabled
                    if (enabled) {
                        monitoringRequested = true
                        registerEnvironmentListeners()
                        evaluateAndSchedule(runImmediateBurst = false)
                    } else if (!liveScreenForeground) {
                        stopSelfCleanly()
                    }
                }
            }

            ACTION_START_LIVE_METER -> {
                liveScreenForeground = true
                isLiveScreenActive = true
                app.captureCoordinator.setLiveScreenOpen(true)
                cancelBurstAlarm()
                activeBurstJob?.cancel()
                val liveTitle = intent?.getStringExtra(EXTRA_LIVE_TITLE) ?: "Sound Meter active"
                val liveDetail = intent?.getStringExtra(EXTRA_LIVE_DETAIL) ?: "48 kHz live measurement"
                promoteToForeground(
                    title = liveTitle,
                    detail = liveDetail,
                    chipStatusText = "Sound Meter",
                    showNoiseGuardActions = false
                )
                serviceScope.launch {
                    monitoringRequested = app.preferences.getHearingSettings().soundMonitoringEnabled
                    if (monitoringRequested) {
                        app.hearingStore.updatePauseReason(NoiseGuardPauseReason.LIVE_SCREEN)
                        app.watchdogStore.setPaused(true)
                    }
                }
            }

            ACTION_STOP_LIVE_METER -> {
                liveScreenForeground = false
                isLiveScreenActive = false
                app.captureCoordinator.setLiveScreenOpen(false)
                serviceScope.launch {
                    val settings = app.preferences.getHearingSettings()
                    monitoringRequested = settings.soundMonitoringEnabled
                    if (monitoringRequested) {
                        registerEnvironmentListeners()
                        evaluateAndSchedule(runImmediateBurst = true)
                    } else {
                        app.hearingStore.updatePauseReason(null)
                        app.watchdogStore.setPaused(false)
                        stopSelfCleanly()
                    }
                }
            }

            ACTION_START_NOISE_GUARD -> {
                monitoringRequested = true
                app.watchdogStore.setMonitoringEnabled(true)
                NoiseGuardWatchdogReceiver.schedule(this)
                promoteToForeground(
                    title = "Noise Guard",
                    detail = "Starting monitoring",
                    chipStatusText = "Starting",
                    showNoiseGuardActions = true,
                    isMonitoringPaused = false
                )
                registerEnvironmentListeners()
                evaluateAndSchedule(runImmediateBurst = true)
            }

            ACTION_STOP_NOISE_GUARD -> {
                monitoringRequested = false
                activeBurstJob?.cancel()
                cancelBurstAlarm()
                lastBurstEndElapsedSec = null
                consecutiveQuietBursts = 0
                app.hearingStore.updatePauseReason(null)
                app.watchdogStore.setMonitoringEnabled(false)
                NoiseGuardWatchdogReceiver.cancel(this)
                if (liveScreenForeground) {
                    promoteToForeground(
                        title = "Sound Meter active",
                        detail = "48 kHz live measurement",
                        chipStatusText = "Sound Meter",
                        showNoiseGuardActions = false
                    )
                } else {
                    stopSelfCleanly()
                }
            }

            ACTION_RUN_BURST -> {
                promoteToForeground(
                    title = "Noise Guard",
                    detail = "Sampling sound environment",
                    chipStatusText = "Listening",
                    showNoiseGuardActions = true,
                    isMonitoringPaused = false
                )
                serviceScope.launch {
                    monitoringRequested = app.preferences.getHearingSettings().soundMonitoringEnabled
                    if (!monitoringRequested) {
                        stopSelfCleanly()
                    } else {
                        registerEnvironmentListeners()
                        evaluateAndSchedule(runImmediateBurst = true)
                    }
                }
            }

            ACTION_EVALUATE -> {
                serviceScope.launch {
                    val settings = app.preferences.getHearingSettings()
                    monitoringRequested = settings.soundMonitoringEnabled
                    if (!monitoringRequested && !liveScreenForeground) {
                        app.watchdogStore.setMonitoringEnabled(false)
                        NoiseGuardWatchdogReceiver.cancel(this@NoiseGuardService)
                        stopSelfCleanly()
                    } else if (monitoringRequested) {
                        app.watchdogStore.setMonitoringEnabled(true)
                        NoiseGuardWatchdogReceiver.schedule(this@NoiseGuardService)
                        promoteToForeground(
                            title = "Noise Guard",
                            detail = "Checking status",
                            chipStatusText = "Noise Guard",
                            showNoiseGuardActions = true,
                            isMonitoringPaused = false,
                            thresholdDb = settings.loudThresholdDb,
                            mode = settings.mode
                        )
                        registerEnvironmentListeners()
                        evaluateAndSchedule(runImmediateBurst = false)
                    }
                }
            }
        }

        // Restart automatically if killed by OS while Noise Guard monitoring is active.
        return START_STICKY
    }

    override fun onDestroy() {
        isServiceRunning = false
        isLiveScreenActive = false
        activeBurstJob?.cancel()
        cancelBurstAlarm()
        unregisterEnvironmentListeners()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        try {
            if (burstWakeLock?.isHeld == true) {
                burstWakeLock?.release()
            }
        } catch (_: Exception) {
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground(
        title: String,
        detail: String,
        chipStatusText: String,
        showNoiseGuardActions: Boolean,
        isMonitoringPaused: Boolean = false,
        thresholdDb: Int = 85,
        mode: NoiseGuardMode = NoiseGuardMode.ECO
    ) {
        val notification = NoiseGuardNotifier.buildForegroundNotification(
            context = this,
            statusTitle = title,
            statusDetail = detail,
            chipStatusText = chipStatusText,
            showNoiseGuardActions = showNoiseGuardActions,
            isMonitoringPaused = isMonitoringPaused,
            thresholdDb = thresholdDb,
            mode = mode
        )
        startForeground(
            NoiseGuardNotifier.NOTIF_ID_FOREGROUND,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
    }

    private fun updateForegroundText(
        title: String,
        detail: String,
        chipStatusText: String,
        showNoiseGuardActions: Boolean,
        isMonitoringPaused: Boolean,
        thresholdDb: Int,
        mode: NoiseGuardMode
    ) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notif = NoiseGuardNotifier.buildForegroundNotification(
            context = this,
            statusTitle = title,
            statusDetail = detail,
            chipStatusText = chipStatusText,
            showNoiseGuardActions = showNoiseGuardActions,
            isMonitoringPaused = isMonitoringPaused,
            thresholdDb = thresholdDb,
            mode = mode
        )
        nm.notify(NoiseGuardNotifier.NOTIF_ID_FOREGROUND, notif)
    }

    private fun stopSelfCleanly() {
        unregisterEnvironmentListeners()
        cancelBurstAlarm()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun triggerEvaluate() {
        if (!monitoringRequested) return
        evaluateAndSchedule(runImmediateBurst = false)
    }

    private suspend fun enforceContinuousGuard(settings: HearingHealthSettings): HearingHealthSettings {
        if (settings.mode != NoiseGuardMode.CONTINUOUS) return settings
        val reason = ContinuousModePolicy.checkAutoRevert(
            startedEpochMs = settings.continuousStartedEpochMs,
            nowEpochMs = System.currentTimeMillis(),
            batteryPercent = batteryPercent
        ) ?: return settings

        app.preferences.setNoiseGuardMode(
            mode = NoiseGuardMode.ECO,
            startedEpochMs = 0L,
            revertNotice = reason.label
        )
        return settings.copy(
            mode = NoiseGuardMode.ECO,
            continuousStartedEpochMs = 0L,
            lastModeRevertNotice = reason.label
        )
    }

    private fun evaluateAndSchedule(runImmediateBurst: Boolean) {
        serviceScope.launch {
            var settings = app.preferences.getHearingSettings()
            monitoringRequested = settings.soundMonitoringEnabled
            if (!monitoringRequested) {
                app.watchdogStore.setMonitoringEnabled(false)
                if (!liveScreenForeground) stopSelfCleanly()
                return@launch
            }

            settings = enforceContinuousGuard(settings)

            val nowHour = LocalTime.now().hour
            val pauseReason = AutoPauseEvaluator.evaluate(
                liveScreenActive = liveScreenForeground || app.captureCoordinator.liveScreenOpen.value,
                isCharging = isCharging,
                batteryPercent = batteryPercent,
                previouslyPausedLowBattery = pausedForLowBattery,
                isOffWrist = isOffWrist,
                isBedtimeOrTheater = isBedtimeOrTheaterActive(),
                quietHoursEnabled = settings.quietHoursEnabled,
                quietStartHour = settings.quietStartHour,
                quietEndHour = settings.quietEndHour,
                currentHourOfDay = nowHour
            )
            pausedForLowBattery = pauseReason == NoiseGuardPauseReason.LOW_BATTERY
            app.hearingStore.updatePauseReason(pauseReason)
            app.watchdogStore.setPaused(pauseReason != null)

            if (pauseReason != null) {
                activeBurstJob?.cancel()
                cancelBurstAlarm()
                lastBurstEndElapsedSec = null
                consecutiveQuietBursts = 0
                if (pauseReason != NoiseGuardPauseReason.LIVE_SCREEN) {
                    updateForegroundText(
                        title = "Noise Guard paused",
                        detail = "${pauseReason.label} | Thresh ${settings.loudThresholdDb} dBA",
                        chipStatusText = "Paused",
                        showNoiseGuardActions = true,
                        isMonitoringPaused = true,
                        thresholdDb = settings.loudThresholdDb,
                        mode = settings.mode
                    )
                }
                TileService.getUpdater(this@NoiseGuardService)
                    .requestUpdate(NoiseGuardTileService::class.java)
                return@launch
            }

            if (runImmediateBurst) {
                launchBurstInternal()
            } else {
                val modeTag = if (settings.mode == NoiseGuardMode.CONTINUOUS) "Cont" else "Eco"
                val revertSuffix = if (settings.lastModeRevertNotice.isNotBlank()) {
                    " | Reverted to Eco: ${settings.lastModeRevertNotice}"
                } else {
                    ""
                }
                updateForegroundText(
                    title = "Noise Guard ($modeTag)",
                    detail = "Active | Thresh ${settings.loudThresholdDb} dBA$revertSuffix",
                    chipStatusText = modeTag,
                    showNoiseGuardActions = true,
                    isMonitoringPaused = false,
                    thresholdDb = settings.loudThresholdDb,
                    mode = settings.mode
                )
                if (activeBurstJob?.isActive != true) {
                    scheduleNextBurstAlarm(
                        if (settings.mode == NoiseGuardMode.CONTINUOUS) CONTINUOUS_SLEEP_MS else AdaptiveEcoPolicy.BURST_DURATION_MS
                    )
                }
            }
        }
    }

    private fun launchBurstInternal() {
        if (activeBurstJob?.isActive == true) return
        activeBurstJob = serviceScope.launch {
            var settings = app.preferences.getHearingSettings()
            if (!settings.soundMonitoringEnabled || app.captureCoordinator.liveScreenOpen.value) {
                return@launch
            }
            settings = enforceContinuousGuard(settings)
            val isContinuous = settings.mode == NoiseGuardMode.CONTINUOUS
            val activeModeTag = if (isContinuous) "Cont" else "Eco"
            updateForegroundText(
                title = "Noise Guard ($activeModeTag)",
                detail = "Sampling sound | Thresh ${settings.loudThresholdDb} dBA",
                chipStatusText = "Listening",
                showNoiseGuardActions = true,
                isMonitoringPaused = false,
                thresholdDb = settings.loudThresholdDb,
                mode = settings.mode
            )

            val outcome = app.captureCoordinator.runAdaptiveBurst16kHz(
                calibrationOffsetDbProvider = { settings.calibrationOffsetDb },
                thresholdDbProvider = { settings.loudThresholdDb },
                wakeLock = burstWakeLock,
                initialWindowMs = if (isContinuous) CONTINUOUS_BURST_MS else AdaptiveEcoPolicy.BURST_DURATION_MS,
                hardMaxWindowMs = AdaptiveEcoPolicy.CONTINUOUS_MAX_DURATION_MS
            ) ?: run {
                scheduleNextBurstAlarm(
                    if (isContinuous) CONTINUOUS_SLEEP_MS else AdaptiveEcoPolicy.SLEEP_MODERATE_MS
                )
                return@launch
            }

            val nowElapsedSec = SystemClock.elapsedRealtime() / 1000L
            val elapsedSincePrior = lastBurstEndElapsedSec?.let { (nowElapsedSec - it).coerceAtLeast(1L) }
            val representedSec = HearingDoseMath.representedBurstSeconds(
                burstDurationSeconds = outcome.durationSeconds,
                elapsedSincePriorBurstSeconds = elapsedSincePrior
            )
            lastBurstEndElapsedSec = nowElapsedSec

            val nowEpochMs = System.currentTimeMillis()
            app.watchdogStore.recordBurst(nowEpochMs, outcome.leqDbA)

            val nowHour = LocalTime.now().hour
            val doseDelta = HearingDoseMath.doseDeltaPercent(
                dbA = outcome.leqDbA.toDouble(),
                durationSeconds = representedSec.toDouble()
            )
            val mutation = app.hearingStore.recordMeasuredInterval(
                leqDbA = outcome.leqDbA,
                peakSampleDbA = outcome.peakDbA,
                durationSeconds = representedSec,
                doseDeltaPercent = doseDelta,
                thresholdDb = settings.loudThresholdDb,
                hourOfDay = nowHour,
                dailyLimitAlertsEnabled = settings.dailyLimitAlertsEnabled
            )

            val loudDecision = HearingAlertEvaluator.evaluateLoudAlert(
                settings = settings,
                currentOrPeakDbA = outcome.peakDbA,
                leq30sDbA = outcome.thirtySecondLeqDbA,
                lastAlertEpochMs = mutation.today.lastLoudAlertEpochMs,
                nowEpochMs = nowEpochMs,
                hourOfDay = nowHour
            )
            if (loudDecision.shouldFire) {
                app.hearingStore.recordLoudAlertFired(nowEpochMs)
                NoiseGuardNotifier.postLoudEnvironmentAlert(this@NoiseGuardService, loudDecision.message)
            }

            val inQuiet = settings.quietHoursEnabled &&
                HearingAlertEvaluator.isWithinQuietHours(nowHour, settings.quietStartHour, settings.quietEndHour)
            val isSnoozed = HearingAlertEvaluator.isSnoozed(settings.snoozeUntilEpochMs, nowEpochMs)
            if (!inQuiet && !isSnoozed) {
                if (mutation.triggerDose100) {
                    NoiseGuardNotifier.postDoseLimitAlert(this@NoiseGuardService, 100, mutation.today.dosePercent)
                } else if (mutation.triggerDose80) {
                    NoiseGuardNotifier.postDoseLimitAlert(this@NoiseGuardService, 80, mutation.today.dosePercent)
                }
            }

            settings = enforceContinuousGuard(app.preferences.getHearingSettings())
            val finalContinuous = settings.mode == NoiseGuardMode.CONTINUOUS

            consecutiveQuietBursts = if (outcome.leqDbA < 60f) consecutiveQuietBursts + 1 else 0
            val schedule = AdaptiveEcoPolicy.nextSchedule(
                burstLeqDbA = outcome.leqDbA,
                thresholdDb = settings.loudThresholdDb,
                consecutiveQuietBursts = consecutiveQuietBursts
            )

            val nextSleepMs = when {
                finalContinuous -> CONTINUOUS_SLEEP_MS
                schedule.escalateToContinuous -> 5_000L
                else -> schedule.sleepMs
            }

            val approxTag = if (settings.hasUserCalibrated) "" else " (approx)"
            val dbInt = outcome.leqDbA.roundToInt()
            val doseInt = mutation.today.dosePercent.roundToInt()
            val modeTag = if (finalContinuous) "Cont" else "Eco"
            val revertSuffix = if (settings.lastModeRevertNotice.isNotBlank()) {
                " | Reverted to Eco: ${settings.lastModeRevertNotice}"
            } else {
                ""
            }
            updateForegroundText(
                title = "Noise Guard ($modeTag): $dbInt dBA$approxTag",
                detail = "Est. dose $doseInt% | Thresh ${settings.loudThresholdDb} dBA | Next ${nextSleepMs / 1000L}s$revertSuffix",
                chipStatusText = "$dbInt dBA",
                showNoiseGuardActions = true,
                isMonitoringPaused = false,
                thresholdDb = settings.loudThresholdDb,
                mode = settings.mode
            )
            TileService.getUpdater(this@NoiseGuardService)
                .requestUpdate(NoiseGuardTileService::class.java)

            scheduleNextBurstAlarm(nextSleepMs)
        }
    }

    private fun scheduleNextBurstAlarm(delayMs: Long) {
        val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = burstPendingIntent()
        val triggerAt = SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(2_000L)
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
    }

    private fun cancelBurstAlarm() {
        val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(burstPendingIntent())
    }

    private fun burstPendingIntent(): PendingIntent {
        val intent = Intent(this, NoiseGuardService::class.java).apply {
            action = ACTION_RUN_BURST
        }
        return PendingIntent.getService(
            this,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun registerEnvironmentListeners() {
        if (receiversRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        val stickyBattery = ContextCompat.registerReceiver(
            this,
            systemStateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        updateBatteryFromIntent(stickyBattery)

        val sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val offBody = sm?.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)
        if (offBody != null) {
            sm.registerListener(offBodyListener, offBody, SensorManager.SENSOR_DELAY_NORMAL)
        }

        for (key in listOf("bedtime_mode", "theater_mode_on")) {
            runCatching {
                contentResolver.registerContentObserver(
                    Settings.Global.getUriFor(key),
                    false,
                    settingsObserver
                )
            }
        }
        receiversRegistered = true
    }

    private fun unregisterEnvironmentListeners() {
        if (!receiversRegistered) return
        runCatching { unregisterReceiver(systemStateReceiver) }
        val sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        runCatching { sm?.unregisterListener(offBodyListener) }
        runCatching { contentResolver.unregisterContentObserver(settingsObserver) }
        receiversRegistered = false
    }

    private fun updateBatteryFromIntent(intent: Intent?) {
        if (intent == null) return
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        isCharging = plugged != 0
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level >= 0 && scale > 0) {
            batteryPercent = (level * 100) / scale
        }
    }

    private fun isBedtimeOrTheaterActive(): Boolean {
        val bedtime = runCatching { Settings.Global.getInt(contentResolver, "bedtime_mode", 0) }.getOrDefault(0)
        val theater = runCatching { Settings.Global.getInt(contentResolver, "theater_mode_on", 0) }.getOrDefault(0)
        return bedtime != 0 || theater != 0
    }
}
