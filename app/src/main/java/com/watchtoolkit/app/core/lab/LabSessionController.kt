package com.watchtoolkit.app.core.lab

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.Location
import android.os.SystemClock
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.audio.AudioSourceKind
import com.watchtoolkit.app.core.audio.SoundLevelMath
import com.watchtoolkit.app.core.data.SampleRateTier
import com.watchtoolkit.app.core.data.ToolkitSettings
import com.watchtoolkit.app.core.sensor.GpsLabEvent
import com.watchtoolkit.app.core.sensor.LabDualSensorEvent
import com.watchtoolkit.app.core.sensor.LabSensorStreamEvent
import com.watchtoolkit.app.core.sensor.SensorHardwareInfo
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import com.watchtoolkit.app.ui.lab.LabCatalog
import com.watchtoolkit.app.ui.lab.LabGraphRenderData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

enum class LabParamKind {
    PENDULUM_LENGTH_M,
    ROLL_RADIUS_CM,
    MAGNET_SPACING_CM,
    ACOUSTIC_THRESHOLD_DBFS,
    MOTION_THRESHOLD_MPS2,
    OPTICAL_THRESHOLD_LUX,
    OPTICAL_EDGE_MODE,
    COLLISION_THRESHOLD_NORM,
    TONE_FREQ_HZ,
    TONE_VOLUME_PCT,
    SET_PRESSURE_REF,
    CALIBRATE_INCLINATION
}

data class LabRuntimeSnapshot(
    val primaryText: String = "--",
    val secondaryText: String = "",
    val tertiaryText: String = "",
    val statusBadge: String = "Ready",
    val measuredRateHz: Float = 0f,
    val accuracyDetail: String = "",
    val sensorHardwareText: String = "",
    val isMissingSensor: Boolean = false,
    val permissionNeeded: LabPermissionKind? = null,
    val recordedRowCount: Int = 0,
    val timerCompleted: Boolean = false,
    val graphData: LabGraphRenderData
)

enum class LabPermissionKind {
    MICROPHONE,
    FINE_LOCATION
}

/**
 * Shared runtime state & engine hosting all 27 Physics Lab experiments on top of one
 * reusable sensor/audio/ring-buffer/FFT/YIN/recorder framework.
 */
class LabExperimentSession(
    val experimentId: ExperimentId,
    private val app: WatchToolkitApp,
    private val sensorRepository: ToolkitSensorRepository
) {
    private val meta = LabCatalog.metadata(experimentId)
    private val ringCapacity = when (experimentId.graphMode) {
        LabGraphMode.WAVEFORM -> 256
        else -> 120
    }
    private val axisCount = if (experimentId.graphMode == LabGraphMode.TIME_SERIES_3D) 3 else 1
    private val graphBuffer = FloatSeriesRingBuffer(capacity = ringCapacity, axisCount = axisCount)
    private val scatterBuffer = XyScatterBuffer(capacity = 200)

    private val snapAxis0 = FloatArray(ringCapacity)
    private val snapAxis1 = FloatArray(ringCapacity)
    private val snapAxis2 = FloatArray(ringCapacity)
    private val snapScatterX = FloatArray(200)
    private val snapScatterY = FloatArray(200)

    private val rateTracker = SampleRateTracker(windowSize = 32)
    private val recorder = LabSessionRecorder(axisCount = meta.csvColumns.size.coerceIn(1, 4))

    // Audio / sensor processing buffers allocated once per session.
    private val audioFftSize = 4096
    private val audioRing = FloatArray(audioFftSize)
    private var audioRingPos = 0
    private var audioSamplesCollected = 0
    private val audioFftWork = FloatArray(audioFftSize)
    private val audioFft = RealFftProcessor(audioFftSize)
    private val yinDetector = YinPitchDetector(bufferSize = audioFftSize)

    private val sensorFftSize = 256
    private val sensorFftRing = FloatArray(sensorFftSize)
    private var sensorFftPos = 0
    private var sensorFftCount = 0
    private val sensorFftWork = FloatArray(sensorFftSize)
    private val sensorFft = RealFftProcessor(sensorFftSize)

    // Stateful physics processors
    private val elevatorProcessor = BarometerElevatorProcessor()
    private val applauseAnalyzer = ApplauseAnalyzer()
    private val pendulumTracker = ZeroCrossingPeriodTracker(armingThreshold = 0.08f, minPeriodSec = 0.25)
    private val springTracker = ZeroCrossingPeriodTracker(armingThreshold = 0.15f, minPeriodSec = 0.08)
    private val rollIntegrators = RollIntegrators()
    private val collisionDetector = CollisionBounceDetector()
    private val magneticRuler = MagneticRulerProcessor()
    private val stopwatch = ThresholdStopwatch(lockoutNs = 200_000_000L)

    // Tunable user parameters
    @Volatile var pendulumLengthM: Float = 1.00f
    @Volatile var rollRadiusCm: Float = 5.0f
    @Volatile var magnetSpacingCm: Float = 5.0f
    @Volatile var acousticThresholdDbfs: Float = -22f
    @Volatile var motionThresholdMps2: Float = 4.0f
    @Volatile var opticalThresholdLux: Float = 100f
    @Volatile var opticalTriggerRising: Boolean = true
    @Volatile var collisionThresholdNorm: Float = 0.14f
    @Volatile var toneFreqHz: Float = 440f
    @Volatile var toneVolumePct: Int = 35

    // Runtime transient state
    @Volatile private var pressureRefHpa: Double? = null
    @Volatile private var latestPressureHpa: Float? = null
    @Volatile private var lastSensorInfo: SensorHardwareInfo? = null
    @Volatile private var lastAudioSourceInfo: String = "48 kHz PCM"
    @Volatile private var lastInclinationRawPitch: Float = 0f
    @Volatile private var lastInclinationRawRoll: Float = 0f
    @Volatile var keepMicScreenLockWhileOpen: Boolean = false

    private var lastGpsLat: Double? = null
    private var lastGpsLon: Double? = null
    private var gpsDistanceMeters: Double = 0.0

    private var lastUiEmitMs = 0L

    fun initialSnapshot(): LabRuntimeSnapshot = LabRuntimeSnapshot(
        primaryText = if (experimentId == ExperimentId.TONE_GENERATOR) {
            String.format(Locale.US, "%.0f Hz", toneFreqHz)
        } else if (experimentId.category == LabCategory.TIMERS) {
            "0.000 s"
        } else {
            "--"
        },
        secondaryText = if (meta.autoStartOnOpen) "Waiting for signal" else "Tap Start when ready",
        statusBadge = if (meta.autoStartOnOpen) "Ready" else "Paused",
        accuracyDetail = meta.staticAccuracyNote.orEmpty(),
        graphData = LabGraphRenderData(mode = experimentId.graphMode)
    )

    fun clearAll() {
        graphBuffer.clear()
        scatterBuffer.clear()
        recorder.clear()
        rateTracker.reset()
        audioRing.fill(0f)
        audioRingPos = 0
        audioSamplesCollected = 0
        sensorFftRing.fill(0f)
        sensorFftPos = 0
        sensorFftCount = 0
        elevatorProcessor.resetAll()
        applauseAnalyzer.reset()
        pendulumTracker.reset()
        springTracker.reset()
        rollIntegrators.reset()
        collisionDetector.reset()
        magneticRuler.reset()
        stopwatch.reset()
        pressureRefHpa = null
        lastGpsLat = null
        lastGpsLon = null
        gpsDistanceMeters = 0.0
    }

    fun setPressureReference() {
        if (experimentId == ExperimentId.ELEVATOR) {
            elevatorProcessor.resetReference()
        } else {
            val latest = latestPressureHpa
            if (latest != null && latest.isFinite() && latest > 0f) {
                pressureRefHpa = latest.toDouble()
            }
        }
    }

    fun latestRawInclination(): Pair<Float, Float> = lastInclinationRawPitch to lastInclinationRawRoll

    fun armTimerIfNeeded() {
        if (experimentId.category == LabCategory.TIMERS && stopwatch.phase != StopwatchPhase.RUNNING) {
            stopwatch.arm()
        }
    }

    fun saveCsv(context: Context): SavedCsvResult {
        val snapshot = recorder.snapshot()
        val sensorDesc = lastSensorInfo?.summaryString() ?: when {
            experimentId.requiresMic -> lastAudioSourceInfo
            experimentId == ExperimentId.LOCATION_GPS -> "Android GPS_PROVIDER (<=20 m filter)"
            experimentId == ExperimentId.TONE_GENERATOR -> "AudioTrack 48 kHz mono sine"
            else -> "Watch sensor"
        }
        val exportMeta = CsvExportMetadata(
            experimentTitle = "${meta.id.title} (${meta.id.category.title})",
            deviceInfo = LabCsvExporter.defaultDeviceInfo(),
            sensorInfo = sensorDesc,
            measuredSampleRateHz = rateTracker.currentRateHz(),
            exportedAtIso = LabCsvExporter.currentIsoTimestamp(),
            columns = meta.csvColumns
        )
        return LabCsvExporter.saveCsvToWatch(context, experimentId, exportMeta, snapshot)
    }

    suspend fun runActiveLoop(
        settingsProvider: () -> ToolkitSettings,
        calibrationDbProvider: () -> Float,
        inclinationZeroProvider: () -> Pair<Float, Float>,
        isAmbient: () -> Boolean,
        isStillActive: () -> Boolean,
        onSnapshot: (LabRuntimeSnapshot) -> Unit
    ) {
        armTimerIfNeeded()
        when {
            experimentId.usesToneOutput -> runToneLoop(isStillActive, isAmbient, onSnapshot)
            experimentId.requiresMic -> runMicLoop(calibrationDbProvider, isAmbient, isStillActive, onSnapshot)
            experimentId == ExperimentId.LOCATION_GPS -> runGpsLoop(settingsProvider, isAmbient, onSnapshot)
            experimentId == ExperimentId.CENTRIPETAL -> runCentripetalLoop(settingsProvider, isAmbient, onSnapshot)
            else -> runSensorLoop(settingsProvider, inclinationZeroProvider, isAmbient, onSnapshot)
        }
    }

    private suspend fun runToneLoop(
        isStillActive: () -> Boolean,
        isAmbient: () -> Boolean,
        onSnapshot: (LabRuntimeSnapshot) -> Unit
    ) = withContext(Dispatchers.Default) {
        var totalSamples = 0L
        val ok = ToneOutputEngine.playSine(
            frequencyHzProvider = { toneFreqHz },
            amplitudeProvider = { (toneVolumePct / 100f).coerceIn(0f, 0.85f) },
            shouldContinue = { isStillActive() },
            onChunkGenerated = { sampleCount, freqHz, amp ->
                val tsNs = (totalSamples * 1_000_000_000L) / ToneOutputEngine.SAMPLE_RATE_HZ
                totalSamples += sampleCount
                val hz = rateTracker.recordTimestampNs(tsNs)
                recorder.record(tsNs, freqHz, amp)
                // Synthesize one short preview cycle into the waveform buffer.
                val previewPoints = 128
                val step = (freqHz / 220f).coerceIn(0.25f, 8f)
                graphBuffer.clear()
                for (i in 0 until previewPoints) {
                    val v = kotlin.math.sin(2.0 * kotlin.math.PI * step * i / previewPoints).toFloat() * amp
                    graphBuffer.append(tsNs, v)
                }
                maybeEmit(isAmbient, onSnapshot) {
                    LabRuntimeSnapshot(
                        primaryText = String.format(Locale.US, "%.0f Hz", freqHz),
                        secondaryText = "Level $toneVolumePct% | Phase-continuous",
                        tertiaryText = if (toneVolumePct > 60) "High volume: protect hearing" else "Fade in/out active",
                        statusBadge = "Playing",
                        measuredRateHz = if (hz > 0f) hz else ToneOutputEngine.SAMPLE_RATE_HZ.toFloat(),
                        accuracyDetail = meta.staticAccuracyNote.orEmpty(),
                        recordedRowCount = recorder.size(),
                        graphData = buildGraphData()
                    )
                }
            }
        )
        if (!ok) {
            onSnapshot(
                initialSnapshot().copy(
                    statusBadge = "Unavailable",
                    isMissingSensor = true,
                    accuracyDetail = "Audio output unavailable"
                )
            )
        }
    }

    private suspend fun runMicLoop(
        calibrationDbProvider: () -> Float,
        isAmbient: () -> Boolean,
        isStillActive: () -> Boolean,
        onSnapshot: (LabRuntimeSnapshot) -> Unit
    ) = withContext(Dispatchers.Default) {
        val chunkSize = when (experimentId) {
            ExperimentId.AUDIO_SCOPE -> 512
            ExperimentId.COLLISION -> 192 // 4 ms resolution for crisp impact peaks
            else -> 1_200 // 25 ms blocks at 48 kHz
        }
        var lastHeavyMathSample = -48_000L
        var latestPeakHz = 0f
        var latestPeakDb = -120f
        var latestPitch: PitchResult? = null

        val ok = app.captureCoordinator.streamRawPcm48kHz(
            chunkSamples = chunkSize,
            keepLiveLockAfterStop = { keepMicScreenLockWhileOpen },
            onStarted = { sourceKind, sampleRateHz ->
                lastAudioSourceInfo = "${sourceKind.label} @ $sampleRateHz Hz PCM16"
            },
            onChunk = { pcm, readCount, sampleIndexStart, sampleRateHz, sourceKind ->
                if (!isStillActive()) return@streamRawPcm48kHz
                val tsNs = (sampleIndexStart * 1_000_000_000L) / sampleRateHz
                rateTracker.recordTimestampNs(tsNs)

                var sumSq = 0.0
                var maxAbs = 0
                for (i in 0 until readCount) {
                    val s = pcm[i].toInt()
                    val f = s / 32768f
                    sumSq += f.toDouble() * f.toDouble()
                    val a = abs(s)
                    if (a > maxAbs) maxAbs = a
                    audioRing[audioRingPos] = f
                    audioRingPos = (audioRingPos + 1) % audioFftSize
                    if (audioSamplesCollected < audioFftSize) audioSamplesCollected++
                }
                val rmsNorm = sqrt(sumSq / readCount.coerceAtLeast(1)).toFloat()
                val peakNorm = maxAbs / 32768f
                val dbfs = SoundLevelMath.meanSquareToDbfs(sumSq / readCount.coerceAtLeast(1) * 32768.0 * 32768.0)
                val approxDba = SoundLevelMath.dbfsToDbA(dbfs, calibrationDbProvider())

                when (experimentId) {
                    ExperimentId.AUDIO_AMPLITUDE -> {
                        graphBuffer.append(tsNs, approxDba)
                        recorder.record(tsNs, dbfs, approxDba)
                        maybeEmit(isAmbient, onSnapshot) {
                            LabRuntimeSnapshot(
                                primaryText = String.format(Locale.US, "%.1f dBA", approxDba),
                                secondaryText = String.format(Locale.US, "%.1f dBFS | Peak %.2f", dbfs, peakNorm),
                                statusBadge = "Recording",
                                measuredRateHz = sampleRateHz.toFloat(),
                                accuracyDetail = "${sourceKind.label} | ${meta.staticAccuracyNote.orEmpty()}",
                                recordedRowCount = recorder.size(),
                                graphData = buildGraphData()
                            )
                        }
                    }

                    ExperimentId.AUDIO_SCOPE -> {
                        recorder.record(tsNs, peakNorm, rmsNorm)
                        // Find rising zero-crossing for trigger stabilization across latest chunk.
                        var trig = 0
                        val searchLimit = (readCount - ringCapacity).coerceAtLeast(0)
                        for (i in 1 until searchLimit) {
                            if (pcm[i - 1] < 0 && pcm[i] >= 0) {
                                trig = i
                                break
                            }
                        }
                        graphBuffer.clear()
                        val drawCount = ringCapacity.coerceAtMost(readCount - trig)
                        for (i in 0 until drawCount) {
                            graphBuffer.append(tsNs, pcm[trig + i] / 32768f)
                        }
                        maybeEmit(isAmbient, onSnapshot) {
                            LabRuntimeSnapshot(
                                primaryText = String.format(Locale.US, "%.2f FS", peakNorm),
                                secondaryText = String.format(Locale.US, "RMS %.3f | %.1f dBFS", rmsNorm, dbfs),
                                statusBadge = "Live",
                                measuredRateHz = sampleRateHz.toFloat(),
                                accuracyDetail = "${sourceKind.label} | 48 kHz waveform",
                                recordedRowCount = recorder.size(),
                                graphData = buildGraphData()
                            )
                        }
                    }

                    ExperimentId.AUDIO_SPECTRUM,
                    ExperimentId.FREQUENCY_HISTORY -> {
                        // Compute FFT off main thread strictly while spectrum/frequency view is active & non-ambient.
                        val samplesSinceMath = sampleIndexStart - lastHeavyMathSample
                        if (audioSamplesCollected >= audioFftSize && samplesSinceMath >= 2_400L && !isAmbient()) {
                            lastHeavyMathSample = sampleIndexStart
                            copyLinearAudioRingInto(audioFftWork)
                            val res = audioFft.computeSpectrum(
                                samples = audioFftWork,
                                sampleCount = audioFftSize,
                                sampleRateHz = sampleRateHz.toFloat(),
                                removeDc = true,
                                minFreqHz = 20f,
                                maxFreqHz = 12_000f
                            )
                            latestPeakHz = res.peakFreqHz
                            latestPeakDb = SoundLevelMath.meanSquareToDbfs(
                                res.peakMagnitude.toDouble() * res.peakMagnitude.toDouble() * 32768.0 * 32768.0
                            )
                            recorder.record(tsNs, latestPeakHz, latestPeakDb)

                            if (experimentId == ExperimentId.AUDIO_SPECTRUM) {
                                val displayBins = 120
                                val maxBin = ((12_000f / res.binWidthHz).toInt()).coerceIn(20, res.magnitudes.size)
                                val binsPerPx = max(1, maxBin / displayBins)
                                graphBuffer.clear()
                                for (b in 0 until displayBins) {
                                    val startBin = b * binsPerPx
                                    val endBin = minOf(startBin + binsPerPx, maxBin)
                                    var binMax = 0f
                                    for (k in startBin until endBin) {
                                        if (res.magnitudes[k] > binMax) binMax = res.magnitudes[k]
                                    }
                                    graphBuffer.append(tsNs, binMax)
                                }
                                maybeEmit(isAmbient, onSnapshot) {
                                    LabRuntimeSnapshot(
                                        primaryText = if (latestPeakHz > 0f && rmsNorm > 0.001f) {
                                            String.format(Locale.US, "%.1f Hz", latestPeakHz)
                                        } else {
                                            "--"
                                        },
                                        secondaryText = if (latestPeakHz > 0f) {
                                            val note = LabMusicNotes.fromFrequency(latestPeakHz)
                                            "${note.noteName} (${if (note.centsOffset >= 0) "+" else ""}${note.centsOffset} ct)"
                                        } else {
                                            "Play tone"
                                        },
                                        statusBadge = "FFT 4096",
                                        measuredRateHz = sampleRateHz.toFloat(),
                                        accuracyDetail = "${sourceKind.label} | ${meta.staticAccuracyNote.orEmpty()}",
                                        recordedRowCount = recorder.size(),
                                        graphData = buildGraphData(
                                            spectrumBinHz = res.binWidthHz,
                                            spectrumMaxHz = 12_000f,
                                            peakFreqHz = latestPeakHz
                                        )
                                    )
                                }
                            } else {
                                if (rmsNorm > 0.001f && latestPeakHz > 0f) {
                                    graphBuffer.append(tsNs, latestPeakHz)
                                }
                                maybeEmit(isAmbient, onSnapshot) {
                                    LabRuntimeSnapshot(
                                        primaryText = if (latestPeakHz > 0f && rmsNorm > 0.001f) {
                                            String.format(Locale.US, "%.1f Hz", latestPeakHz)
                                        } else {
                                            "--"
                                        },
                                        secondaryText = String.format(Locale.US, "Peak %.1f dBFS", latestPeakDb),
                                        statusBadge = "Tracking",
                                        measuredRateHz = sampleRateHz.toFloat(),
                                        accuracyDetail = "${sourceKind.label} | ${meta.staticAccuracyNote.orEmpty()}",
                                        recordedRowCount = recorder.size(),
                                        graphData = buildGraphData()
                                    )
                                }
                            }
                        }
                    }

                    ExperimentId.AUDIO_AUTOCORRELATION -> {
                        val samplesSinceMath = sampleIndexStart - lastHeavyMathSample
                        if (audioSamplesCollected >= audioFftSize && samplesSinceMath >= 3_600L && !isAmbient()) {
                            lastHeavyMathSample = sampleIndexStart
                            copyLinearAudioRingInto(audioFftWork)
                            latestPitch = yinDetector.detectFloat(
                                samples = audioFftWork,
                                sampleCount = audioFftSize,
                                sampleRateHz = sampleRateHz.toFloat(),
                                minFreqHz = 50f,
                                maxFreqHz = 2000f
                            )
                            val p = latestPitch
                            if (p != null) {
                                graphBuffer.append(tsNs, p.freqHz)
                                recorder.record(tsNs, p.freqHz, p.centsOffset.toFloat(), p.confidence)
                            }
                            maybeEmit(isAmbient, onSnapshot) {
                                val pitch = latestPitch
                                LabRuntimeSnapshot(
                                    primaryText = pitch?.let { String.format(Locale.US, "%.1f Hz", it.freqHz) } ?: "--",
                                    secondaryText = pitch?.let {
                                        val sign = if (it.centsOffset >= 0) "+" else ""
                                        "Note ${it.noteName}  $sign${it.centsOffset} cents"
                                    } ?: "Waiting for single tone",
                                    tertiaryText = pitch?.let {
                                        String.format(Locale.US, "Confidence %.0f%%", it.confidence * 100f)
                                    } ?: "",
                                    statusBadge = "YIN",
                                    measuredRateHz = sampleRateHz.toFloat(),
                                    accuracyDetail = "${sourceKind.label} | ${meta.staticAccuracyNote.orEmpty()}",
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData()
                                )
                            }
                        }
                    }

                    ExperimentId.APPLAUSE_METER -> {
                        val out = applauseAnalyzer.update(tsNs, dbfs)
                        graphBuffer.append(tsNs, approxDba)
                        recorder.record(tsNs, dbfs, out.clapCount.toFloat(), out.score.toFloat())
                        maybeEmit(isAmbient, onSnapshot) {
                            LabRuntimeSnapshot(
                                primaryText = "${out.score} pts",
                                secondaryText = String.format(
                                    Locale.US,
                                    "%d claps | %.1f s | %.0f dBA",
                                    out.clapCount,
                                    out.activeDurationSec,
                                    approxDba
                                ),
                                tertiaryText = String.format(Locale.US, "Peak %.1f dBFS", out.peakDbfs),
                                statusBadge = "Listening",
                                measuredRateHz = sampleRateHz.toFloat(),
                                accuracyDetail = "${sourceKind.label} | ${meta.staticAccuracyNote.orEmpty()}",
                                recordedRowCount = recorder.size(),
                                graphData = buildGraphData()
                            )
                        }
                    }

                    ExperimentId.COLLISION -> {
                        val out = collisionDetector.processBlock(
                            pcm = pcm,
                            count = readCount,
                            blockStartSample = sampleIndexStart,
                            userThresholdNorm = collisionThresholdNorm
                        )
                        graphBuffer.append(tsNs, peakNorm)
                        recorder.record(tsNs, peakNorm, out.latestRestitution ?: Float.NaN)
                        maybeEmit(isAmbient, onSnapshot) {
                            val eText = out.averageRestitution?.let { String.format(Locale.US, "e = %.3f", it) }
                                ?: "${out.bounceCount} bounces"
                            val dtText = out.lastIntervalSec?.let { String.format(Locale.US, "dt %.3f s", it) }
                                ?: "Need >= 3 bounces"
                            val hText = out.estimatedBounceHeightM?.let { String.format(Locale.US, "h ~ %.2f m", it) }
                                ?: ""
                            LabRuntimeSnapshot(
                                primaryText = eText,
                                secondaryText = "$dtText | Bounces: ${out.bounceCount}",
                                tertiaryText = hText,
                                statusBadge = "Listening",
                                measuredRateHz = sampleRateHz.toFloat(),
                                accuracyDetail = String.format(
                                    Locale.US,
                                    "Thresh %.2f FS | Sample-count timing",
                                    collisionThresholdNorm
                                ),
                                recordedRowCount = recorder.size(),
                                graphData = buildGraphData()
                            )
                        }
                    }

                    ExperimentId.STOPWATCH_ACOUSTIC -> {
                        val prevPhase = stopwatch.phase
                        val phase = stopwatch.update(
                            timestampNs = tsNs,
                            value = dbfs,
                            threshold = acousticThresholdDbfs,
                            direction = TriggerDirection.RISING
                        )
                        val elapsed = stopwatch.elapsedSeconds()
                        graphBuffer.append(tsNs, dbfs)
                        recorder.record(tsNs, dbfs, elapsed.toFloat())
                        maybeEmit(isAmbient, onSnapshot, force = prevPhase != phase) {
                            LabRuntimeSnapshot(
                                primaryText = String.format(Locale.US, "%.4f s", elapsed),
                                secondaryText = String.format(
                                    Locale.US,
                                    "Level %.1f dBFS (trigger %.0f)",
                                    dbfs,
                                    acousticThresholdDbfs
                                ),
                                statusBadge = phase.name.lowercase().replaceFirstChar { it.uppercase() },
                                measuredRateHz = sampleRateHz.toFloat(),
                                accuracyDetail = "${sourceKind.label} | ${meta.staticAccuracyNote.orEmpty()}",
                                recordedRowCount = recorder.size(),
                                timerCompleted = phase == StopwatchPhase.STOPPED,
                                graphData = buildGraphData()
                            )
                        }
                    }

                    else -> Unit
                }
            }
        )
        if (!ok) {
            onSnapshot(
                initialSnapshot().copy(
                    statusBadge = "Mic unavailable",
                    isMissingSensor = true,
                    accuracyDetail = "Could not initialize AudioRecord"
                )
            )
        }
    }

    private suspend fun runSensorLoop(
        settingsProvider: () -> ToolkitSettings,
        inclinationZeroProvider: () -> Pair<Float, Float>,
        isAmbient: () -> Boolean,
        onSnapshot: (LabRuntimeSnapshot) -> Unit
    ) {
        val tier = settingsProvider().sampleRateTier
        val useMetric = settingsProvider().useMetricUnits

        val sensorType = when (experimentId) {
            ExperimentId.ACCEL_LINEAR,
            ExperimentId.SPRING,
            ExperimentId.STOPWATCH_MOTION,
            ExperimentId.ACCEL_SPECTRUM -> Sensor.TYPE_LINEAR_ACCELERATION
            ExperimentId.ACCEL_WITH_G -> Sensor.TYPE_ACCELEROMETER
            ExperimentId.GYROSCOPE,
            ExperimentId.PENDULUM,
            ExperimentId.ROLL -> Sensor.TYPE_GYROSCOPE
            ExperimentId.LIGHT,
            ExperimentId.STOPWATCH_OPTICAL -> Sensor.TYPE_LIGHT
            ExperimentId.MAGNETOMETER,
            ExperimentId.MAG_SPECTRUM,
            ExperimentId.MAGNETIC_RULER -> Sensor.TYPE_MAGNETIC_FIELD
            ExperimentId.PRESSURE,
            ExperimentId.ELEVATOR -> Sensor.TYPE_PRESSURE
            ExperimentId.INCLINATION -> Sensor.TYPE_GRAVITY
            else -> Sensor.TYPE_ACCELEROMETER
        }

        val samplingUs = when (experimentId) {
            ExperimentId.PENDULUM,
            ExperimentId.SPRING,
            ExperimentId.STOPWATCH_MOTION,
            ExperimentId.ACCEL_SPECTRUM,
            ExperimentId.MAG_SPECTRUM,
            ExperimentId.MAGNETIC_RULER -> SensorManager.SENSOR_DELAY_FASTEST
            ExperimentId.LIGHT,
            ExperimentId.STOPWATCH_OPTICAL,
            ExperimentId.PRESSURE,
            ExperimentId.ELEVATOR -> tier.delayUs.coerceAtLeast(SensorManager.SENSOR_DELAY_UI)
            else -> when (tier) {
                SampleRateTier.SLOW -> 100_000
                SampleRateTier.NORMAL -> 20_000
                SampleRateTier.FAST -> 5_000
            }
        }

        var latestAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
        var latestPeakHz = 0f

        sensorRepository.observeSensorStream(
            sensorType = sensorType,
            samplingUs = samplingUs,
            isAmbient = isAmbient,
            fallbackLinearAccel = sensorType == Sensor.TYPE_LINEAR_ACCELERATION,
            fallbackGravityFromAccel = sensorType == Sensor.TYPE_GRAVITY
        ).collect { event ->
            when (event) {
                LabSensorStreamEvent.NoSensor -> {
                    onSnapshot(
                        initialSnapshot().copy(
                            statusBadge = "No sensor",
                            isMissingSensor = true,
                            accuracyDetail = "Required sensor not found on watch"
                        )
                    )
                }

                is LabSensorStreamEvent.AccuracyChanged -> {
                    latestAccuracy = event.accuracy
                }

                is LabSensorStreamEvent.Sample -> {
                    lastSensorInfo = event.info
                    val s = event.sample
                    latestAccuracy = s.accuracy
                    val measuredHz = rateTracker.recordTimestampNs(s.timestampNs)
                    val resMs = rateTracker.timingResolutionMs()

                    when (experimentId) {
                        ExperimentId.ACCEL_LINEAR,
                        ExperimentId.ACCEL_WITH_G -> {
                            val mag = sqrt(s.x * s.x + s.y * s.y + s.z * s.z)
                            graphBuffer.append(s.timestampNs, s.x, s.y, s.z)
                            recorder.record(s.timestampNs, s.x, s.y, s.z, mag)
                            maybeEmit(isAmbient, onSnapshot) {
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.2f m/s^2", mag),
                                    secondaryText = String.format(
                                        Locale.US,
                                        "X %.2f  Y %.2f  Z %.2f",
                                        s.x,
                                        s.y,
                                        s.z
                                    ),
                                    statusBadge = "Live",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData(axisLabels = Triple("X", "Y", "Z"))
                                )
                            }
                        }

                        ExperimentId.GYROSCOPE -> {
                            val magRad = sqrt(s.x * s.x + s.y * s.y + s.z * s.z)
                            val magDeg = Math.toDegrees(magRad.toDouble()).toFloat()
                            graphBuffer.append(s.timestampNs, s.x, s.y, s.z)
                            recorder.record(s.timestampNs, s.x, s.y, s.z, magRad)
                            maybeEmit(isAmbient, onSnapshot) {
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.2f rad/s", magRad),
                                    secondaryText = String.format(Locale.US, "%.1f deg/s", magDeg),
                                    tertiaryText = String.format(Locale.US, "X %.2f  Y %.2f  Z %.2f", s.x, s.y, s.z),
                                    statusBadge = "Live",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData(axisLabels = Triple("X", "Y", "Z"))
                                )
                            }
                        }

                        ExperimentId.LIGHT -> {
                            val lux = s.x.coerceAtLeast(0f)
                            graphBuffer.append(s.timestampNs, lux)
                            recorder.record(s.timestampNs, lux)
                            maybeEmit(isAmbient, onSnapshot) {
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.1f lx", lux),
                                    secondaryText = com.watchtoolkit.app.core.math.LuxClassifier.referenceLabel(lux),
                                    statusBadge = "Live",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildLightAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        ExperimentId.MAGNETOMETER -> {
                            val magUt = sqrt(s.x * s.x + s.y * s.y + s.z * s.z)
                            val lowCal = latestAccuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
                                latestAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
                            graphBuffer.append(s.timestampNs, s.x, s.y, s.z)
                            recorder.record(s.timestampNs, s.x, s.y, s.z, magUt)
                            maybeEmit(isAmbient, onSnapshot) {
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.1f uT", magUt),
                                    secondaryText = String.format(
                                        Locale.US,
                                        "Bx %.1f  By %.1f  Bz %.1f",
                                        s.x,
                                        s.y,
                                        s.z
                                    ),
                                    tertiaryText = if (lowCal) "Low cal: move in figure-8" else "Calibrated",
                                    statusBadge = if (lowCal) "Low cal" else "Live",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData(axisLabels = Triple("Bx", "By", "Bz"))
                                )
                            }
                        }

                        ExperimentId.PRESSURE -> {
                            val p = s.x
                            latestPressureHpa = p
                            val ref = pressureRefHpa ?: p.toDouble().also { pressureRefHpa = it }
                            val relAlt = BarometerElevatorProcessor.altitudeDifferenceMeters(p.toDouble(), ref).toFloat()
                            val absEst = BarometerElevatorProcessor.altitudeDifferenceMeters(
                                p.toDouble(),
                                BarometerElevatorProcessor.STANDARD_SEA_LEVEL_HPA
                            ).toFloat()
                            graphBuffer.append(s.timestampNs, p)
                            recorder.record(s.timestampNs, p, relAlt, absEst)
                            maybeEmit(isAmbient, onSnapshot) {
                                val unitFactor = if (useMetric) 1f else 3.28084f
                                val unitLabel = if (useMetric) "m" else "ft"
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.2f hPa", p),
                                    secondaryText = String.format(
                                        Locale.US,
                                        "Rel %+.2f %s | Est. %.0f %s",
                                        relAlt * unitFactor,
                                        unitLabel,
                                        absEst * unitFactor,
                                        unitLabel
                                    ),
                                    statusBadge = "Live",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        ExperimentId.ELEVATOR -> {
                            val out = elevatorProcessor.update(s.timestampNs, s.x)
                            graphBuffer.append(s.timestampNs, out.verticalSpeedMps)
                            recorder.record(s.timestampNs, out.pressureHpa, out.heightChangeM, out.verticalSpeedMps)
                            maybeEmit(isAmbient, onSnapshot) {
                                val factor = if (useMetric) 1f else 3.28084f
                                val spdUnit = if (useMetric) "m/s" else "ft/s"
                                val dstUnit = if (useMetric) "m" else "ft"
                                LabRuntimeSnapshot(
                                    primaryText = String.format(
                                        Locale.US,
                                        "%+.2f %s",
                                        out.verticalSpeedMps * factor,
                                        spdUnit
                                    ),
                                    secondaryText = String.format(
                                        Locale.US,
                                        "dH %+.2f %s | Max %.2f %s",
                                        out.heightChangeM * factor,
                                        dstUnit,
                                        out.maxSpeedMps * factor,
                                        spdUnit
                                    ),
                                    tertiaryText = String.format(Locale.US, "%.2f hPa", out.pressureHpa),
                                    statusBadge = "Live",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        ExperimentId.PENDULUM -> {
                            val u = pendulumTracker.update(s.timestampNs, s.x, s.y, s.z)
                            val g = u.averagePeriodSec?.let {
                                PendulumMath.computeGravityMps2(pendulumLengthM.toDouble(), it)
                            }
                            graphBuffer.append(s.timestampNs, u.projectedValue)
                            recorder.record(
                                s.timestampNs,
                                u.projectedValue,
                                (u.averagePeriodSec ?: 0.0).toFloat(),
                                (g ?: 0.0).toFloat()
                            )
                            maybeEmit(isAmbient, onSnapshot) {
                                LabRuntimeSnapshot(
                                    primaryText = g?.let { String.format(Locale.US, "g = %.2f m/s^2", it) }
                                        ?: String.format(Locale.US, "%.2f rad/s", u.projectedValue),
                                    secondaryText = u.averagePeriodSec?.let {
                                        String.format(Locale.US, "T = %.3f s (%d swings)", it, u.cycleCount)
                                    } ?: "Swing watch smoothly (${u.cycleCount} cycles)",
                                    tertiaryText = String.format(Locale.US, "L = %.2f m", pendulumLengthM),
                                    statusBadge = if (u.cycleCount > 0) "Averaging" else "Waiting",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        ExperimentId.SPRING -> {
                            val u = springTracker.update(s.timestampNs, s.x, s.y, s.z)
                            graphBuffer.append(s.timestampNs, u.projectedValue)
                            recorder.record(
                                s.timestampNs,
                                u.projectedValue,
                                (u.frequencyHz ?: 0.0).toFloat(),
                                (u.averagePeriodSec ?: 0.0).toFloat()
                            )
                            maybeEmit(isAmbient, onSnapshot) {
                                LabRuntimeSnapshot(
                                    primaryText = u.frequencyHz?.let { String.format(Locale.US, "%.2f Hz", it) }
                                        ?: String.format(Locale.US, "%.2f m/s^2", u.projectedValue),
                                    secondaryText = u.averagePeriodSec?.let {
                                        String.format(Locale.US, "T = %.3f s (%d cycles)", it, u.cycleCount)
                                    } ?: "Oscillate smoothly",
                                    statusBadge = if (u.cycleCount > 0) "Tracking" else "Waiting",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        ExperimentId.ROLL -> {
                            val radiusM = rollRadiusCm / 100f
                            val out = rollIntegrators.update(s.timestampNs, s.x, s.y, s.z, radiusM)
                            graphBuffer.append(s.timestampNs, out.speedMps)
                            recorder.record(s.timestampNs, out.omegaRadPerSec, out.speedMps, out.distanceMeters)
                            maybeEmit(isAmbient, onSnapshot) {
                                val distFactor = if (useMetric) 1f else 3.28084f
                                val spdUnit = if (useMetric) "m/s" else "ft/s"
                                val distUnit = if (useMetric) "m" else "ft"
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.2f %s", out.speedMps * distFactor, spdUnit),
                                    secondaryText = String.format(
                                        Locale.US,
                                        "Dist %.2f %s | w %.2f rad/s",
                                        out.distanceMeters * distFactor,
                                        distUnit,
                                        out.omegaRadPerSec
                                    ),
                                    tertiaryText = String.format(Locale.US, "r = %.1f cm", rollRadiusCm),
                                    statusBadge = "Live",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        ExperimentId.STOPWATCH_MOTION -> {
                            val mag = sqrt(s.x * s.x + s.y * s.y + s.z * s.z)
                            val prevPhase = stopwatch.phase
                            val phase = stopwatch.update(
                                timestampNs = s.timestampNs,
                                value = mag,
                                threshold = motionThresholdMps2,
                                direction = TriggerDirection.RISING
                            )
                            val elapsed = stopwatch.elapsedSeconds()
                            graphBuffer.append(s.timestampNs, mag)
                            recorder.record(s.timestampNs, mag, elapsed.toFloat())
                            maybeEmit(isAmbient, onSnapshot, force = prevPhase != phase) {
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.3f s", elapsed),
                                    secondaryText = String.format(
                                        Locale.US,
                                        "|a| %.2f m/s^2 (trig %.1f)",
                                        mag,
                                        motionThresholdMps2
                                    ),
                                    statusBadge = phase.name.lowercase().replaceFirstChar { it.uppercase() },
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    timerCompleted = phase == StopwatchPhase.STOPPED,
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        ExperimentId.STOPWATCH_OPTICAL -> {
                            val lux = s.x.coerceAtLeast(0f)
                            val dir = if (opticalTriggerRising) TriggerDirection.RISING else TriggerDirection.FALLING
                            val prevPhase = stopwatch.phase
                            val phase = stopwatch.update(
                                timestampNs = s.timestampNs,
                                value = lux,
                                threshold = opticalThresholdLux,
                                direction = dir
                            )
                            val elapsed = stopwatch.elapsedSeconds()
                            graphBuffer.append(s.timestampNs, lux)
                            recorder.record(s.timestampNs, lux, elapsed.toFloat())
                            maybeEmit(isAmbient, onSnapshot, force = prevPhase != phase) {
                                val edgeText = if (opticalTriggerRising) "Rising" else "Falling"
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.2f s", elapsed),
                                    secondaryText = String.format(
                                        Locale.US,
                                        "%.1f lx ($edgeText %.0f lx)",
                                        lux,
                                        opticalThresholdLux
                                    ),
                                    statusBadge = phase.name.lowercase().replaceFirstChar { it.uppercase() },
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildLightAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    timerCompleted = phase == StopwatchPhase.STOPPED,
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        ExperimentId.ACCEL_SPECTRUM,
                        ExperimentId.MAG_SPECTRUM -> {
                            val mag = sqrt(s.x * s.x + s.y * s.y + s.z * s.z)
                            sensorFftRing[sensorFftPos] = mag
                            sensorFftPos = (sensorFftPos + 1) % sensorFftSize
                            if (sensorFftCount < sensorFftSize) sensorFftCount++

                            var fftRes: FftResult? = null
                            if (sensorFftCount >= 64 && measuredHz > 2f && !isAmbient()) {
                                val len = sensorFftCount
                                val start = if (len < sensorFftSize) 0 else sensorFftPos
                                for (i in 0 until len) {
                                    sensorFftWork[i] = sensorFftRing[(start + i) % sensorFftSize]
                                }
                                fftRes = withContext(Dispatchers.Default) {
                                    sensorFft.computeSpectrum(
                                        samples = sensorFftWork,
                                        sampleCount = len,
                                        sampleRateHz = measuredHz,
                                        removeDc = true,
                                        minFreqHz = 0.25f,
                                        maxFreqHz = measuredHz / 2f
                                    )
                                }
                                latestPeakHz = fftRes.peakFreqHz
                                graphBuffer.clear()
                                val bins = minOf(100, fftRes.magnitudes.size)
                                for (k in 0 until bins) {
                                    graphBuffer.append(s.timestampNs, fftRes.magnitudes[k])
                                }
                            }
                            recorder.record(s.timestampNs, mag, latestPeakHz)
                            maybeEmit(isAmbient, onSnapshot) {
                                val nyquist = measuredHz / 2f
                                val resNow = fftRes
                                LabRuntimeSnapshot(
                                    primaryText = if (latestPeakHz > 0f) {
                                        String.format(Locale.US, "%.2f Hz", latestPeakHz)
                                    } else {
                                        "Collecting (${sensorFftCount}/64)"
                                    },
                                    secondaryText = String.format(
                                        Locale.US,
                                        "Nyquist <= %.1f Hz | |val| %.2f",
                                        nyquist,
                                        mag
                                    ),
                                    statusBadge = "FFT",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData(
                                        spectrumBinHz = resNow?.binWidthHz ?: 0f,
                                        spectrumMaxHz = nyquist,
                                        peakFreqHz = latestPeakHz
                                    )
                                )
                            }
                        }

                        ExperimentId.INCLINATION -> {
                            val raw = FloatArray(2)
                            com.watchtoolkit.app.core.math.BubbleLevelMath.computeRawPitchRoll(s.x, s.y, s.z, raw)
                            lastInclinationRawPitch = raw[0]
                            lastInclinationRawRoll = raw[1]
                            val (zp, zr) = inclinationZeroProvider()
                            val inc = InclinationMath.compute(s.x, s.y, s.z, zp, zr)
                            graphBuffer.append(s.timestampNs, inc.totalAngleDeg)
                            recorder.record(s.timestampNs, inc.totalAngleDeg, inc.pitchDeg, inc.rollDeg)
                            maybeEmit(isAmbient, onSnapshot) {
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.1f deg", inc.totalAngleDeg),
                                    secondaryText = String.format(
                                        Locale.US,
                                        "Pitch %+.1f  Roll %+.1f",
                                        inc.pitchDeg,
                                        inc.rollDeg
                                    ),
                                    tertiaryText = if (zp != 0f || zr != 0f) "Calibrated offset active" else "Factory zero",
                                    statusBadge = "Live",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        ExperimentId.MAGNETIC_RULER -> {
                            val spacingM = magnetSpacingCm / 100f
                            val out = magneticRuler.update(s.timestampNs, s.x, s.y, s.z, spacingM)
                            graphBuffer.append(s.timestampNs, out.currentFieldUt)
                            recorder.record(s.timestampNs, out.currentFieldUt, out.distanceMeters, out.speedMps)
                            maybeEmit(isAmbient, onSnapshot) {
                                val distCm = out.distanceMeters * 100f
                                val spdUnit = if (useMetric) "m/s" else "ft/s"
                                val spdVal = if (useMetric) out.speedMps else out.speedMps * 3.28084f
                                LabRuntimeSnapshot(
                                    primaryText = String.format(Locale.US, "%.1f cm", distCm),
                                    secondaryText = String.format(
                                        Locale.US,
                                        "Peaks: %d | %.2f %s",
                                        out.peakCount,
                                        spdVal,
                                        spdUnit
                                    ),
                                    tertiaryText = String.format(
                                        Locale.US,
                                        "|B| %.0f uT | Spacing %.1f cm",
                                        out.currentFieldUt,
                                        magnetSpacingCm
                                    ),
                                    statusBadge = "Counting",
                                    measuredRateHz = measuredHz,
                                    accuracyDetail = buildHardwareAccuracyNote(event.info, measuredHz, resMs),
                                    sensorHardwareText = event.info.summaryString(),
                                    recordedRowCount = recorder.size(),
                                    graphData = buildGraphData()
                                )
                            }
                        }

                        else -> Unit
                    }
                }
            }
        }
    }

    private suspend fun runCentripetalLoop(
        settingsProvider: () -> ToolkitSettings,
        isAmbient: () -> Boolean,
        onSnapshot: (LabRuntimeSnapshot) -> Unit
    ) {
        val samplingUs = when (settingsProvider().sampleRateTier) {
            SampleRateTier.SLOW -> 50_000
            SampleRateTier.NORMAL -> 20_000
            SampleRateTier.FAST -> 10_000
        }
        sensorRepository.observeGyroAndLinearAccel(
            samplingUs = samplingUs,
            isAmbient = isAmbient
        ).collect { event ->
            when (event) {
                LabDualSensorEvent.NoSensor -> {
                    onSnapshot(
                        initialSnapshot().copy(
                            statusBadge = "No sensor",
                            isMissingSensor = true,
                            accuracyDetail = "Requires gyroscope and accelerometer"
                        )
                    )
                }

                is LabDualSensorEvent.Sample -> {
                    val hz = rateTracker.recordTimestampNs(event.timestampNs)
                    val omegaSq = event.primaryX * event.primaryX +
                        event.primaryY * event.primaryY +
                        event.primaryZ * event.primaryZ
                    val aMag = sqrt(
                        event.secondaryX * event.secondaryX +
                            event.secondaryY * event.secondaryY +
                            event.secondaryZ * event.secondaryZ
                    )
                    if (omegaSq > 0.05f) {
                        scatterBuffer.append(omegaSq, aMag)
                    }
                    recorder.record(event.timestampNs, omegaSq, aMag)

                    maybeEmit(isAmbient, onSnapshot) {
                        val scCount = scatterBuffer.copyInto(snapScatterX, snapScatterY)
                        val fit = CentripetalMath.fitRadius(snapScatterX, snapScatterY, scCount)
                        LabRuntimeSnapshot(
                            primaryText = fit?.let {
                                String.format(Locale.US, "r = %.3f m", it.radiusMeters)
                            } ?: String.format(Locale.US, "a = %.2f m/s^2", aMag),
                            secondaryText = fit?.let {
                                String.format(Locale.US, "R^2 = %.2f | %d pts", it.rSquared, it.sampleCount)
                            } ?: String.format(Locale.US, "w^2 = %.2f rad^2/s^2", omegaSq),
                            statusBadge = if (fit != null) "Fitted" else "Spin watch",
                            measuredRateHz = hz,
                            accuracyDetail = String.format(
                                Locale.US,
                                "Rate %.1f Hz | Vary spin speed for wider fit",
                                hz
                            ),
                            recordedRowCount = recorder.size(),
                            graphData = LabGraphRenderData(
                                mode = LabGraphMode.XY_SCATTER_FIT,
                                scatterX = snapScatterX,
                                scatterY = snapScatterY,
                                scatterCount = scCount,
                                centripetalFit = fit
                            )
                        )
                    }
                }
            }
        }
    }

    private suspend fun runGpsLoop(
        settingsProvider: () -> ToolkitSettings,
        isAmbient: () -> Boolean,
        onSnapshot: (LabRuntimeSnapshot) -> Unit
    ) {
        sensorRepository.observeGpsLocation(minTimeMs = 1_000L, maxAccuracyMeters = 20f).collect { event ->
            val useMetric = settingsProvider().useMetricUnits
            when (event) {
                GpsLabEvent.NoHardware -> onSnapshot(
                    initialSnapshot().copy(
                        statusBadge = "No GPS",
                        isMissingSensor = true,
                        accuracyDetail = "GPS hardware unavailable"
                    )
                )

                GpsLabEvent.PermissionDenied -> onSnapshot(
                    initialSnapshot().copy(
                        statusBadge = "Permission",
                        permissionNeeded = LabPermissionKind.FINE_LOCATION,
                        accuracyDetail = "Fine GPS permission needed"
                    )
                )

                GpsLabEvent.ProviderDisabled -> onSnapshot(
                    initialSnapshot().copy(
                        statusBadge = "GPS off",
                        secondaryText = "Enable Location in watch settings",
                        accuracyDetail = "GPS provider is turned off"
                    )
                )

                is GpsLabEvent.IgnoredWeakFix -> {
                    val accStr = if (event.accuracyMeters.isFinite()) {
                        String.format(Locale.US, "%.0f m", event.accuracyMeters)
                    } else {
                        "unknown"
                    }
                    onSnapshot(
                        initialSnapshot().copy(
                            statusBadge = "Fix ignored",
                            secondaryText = "Weak fix ($accStr > 20 m limit)",
                            accuracyDetail = "Waiting for fix <= 20 m accuracy",
                            recordedRowCount = recorder.size(),
                            graphData = buildGraphData()
                        )
                    )
                }

                is GpsLabEvent.ValidFix -> {
                    val hz = rateTracker.recordTimestampNs(event.timestampNs)
                    val prevLat = lastGpsLat
                    val prevLon = lastGpsLon
                    if (prevLat != null && prevLon != null) {
                        val out = FloatArray(1)
                        Location.distanceBetween(prevLat, prevLon, event.latitude, event.longitude, out)
                        val deltaM = out[0].toDouble()
                        if (deltaM >= max(1.0, event.accuracyMeters * 0.25)) {
                            gpsDistanceMeters += deltaM
                            lastGpsLat = event.latitude
                            lastGpsLon = event.longitude
                        }
                    } else {
                        lastGpsLat = event.latitude
                        lastGpsLon = event.longitude
                    }
                    val speedMps = event.speedMps ?: 0f
                    val altM = event.altitudeMeters?.toFloat() ?: Float.NaN
                    graphBuffer.append(event.timestampNs, speedMps)
                    recorder.record(event.timestampNs, speedMps, altM, gpsDistanceMeters.toFloat(), event.accuracyMeters)

                    maybeEmit(isAmbient, onSnapshot) {
                        val spdDisplay = if (useMetric) speedMps * 3.6f else speedMps * 2.23694f
                        val spdUnit = if (useMetric) "km/h" else "mph"
                        val distDisplay = if (useMetric) gpsDistanceMeters.toFloat() else (gpsDistanceMeters * 3.28084).toFloat()
                        val distUnit = if (useMetric) "m" else "ft"
                        val altStr = if (altM.isFinite()) {
                            val altVal = if (useMetric) altM else altM * 3.28084f
                            String.format(Locale.US, "Alt %.0f %s", altVal, distUnit)
                        } else {
                            "Alt --"
                        }
                        LabRuntimeSnapshot(
                            primaryText = String.format(Locale.US, "%.1f %s", spdDisplay, spdUnit),
                            secondaryText = String.format(
                                Locale.US,
                                "%s | Dist %.0f %s",
                                altStr,
                                distDisplay,
                                distUnit
                            ),
                            tertiaryText = String.format(Locale.US, "Accuracy %.1f m (<=20 m)", event.accuracyMeters),
                            statusBadge = "GPS fix",
                            measuredRateHz = hz,
                            accuracyDetail = meta.staticAccuracyNote.orEmpty(),
                            recordedRowCount = recorder.size(),
                            graphData = buildGraphData()
                        )
                    }
                }
            }
        }
    }

    private fun copyLinearAudioRingInto(dest: FloatArray) {
        val len = dest.size.coerceAtMost(audioFftSize)
        val start = if (audioSamplesCollected < audioFftSize) 0 else audioRingPos
        for (i in 0 until len) {
            dest[i] = audioRing[(start + i) % audioFftSize]
        }
    }

    private fun buildGraphData(
        axisLabels: Triple<String, String, String>? = null,
        spectrumBinHz: Float = 0f,
        spectrumMaxHz: Float = 0f,
        peakFreqHz: Float = 0f
    ): LabGraphRenderData {
        val count = when (axisCount) {
            3 -> graphBuffer.copyInto(arrayOf(snapAxis0, snapAxis1, snapAxis2))
            else -> graphBuffer.copyAxis0Into(snapAxis0)
        }
        return LabGraphRenderData(
            mode = experimentId.graphMode,
            pointCount = count,
            series0 = snapAxis0,
            series1 = snapAxis1,
            series2 = snapAxis2,
            spectrumBinHz = spectrumBinHz,
            spectrumMaxFreqHz = spectrumMaxHz,
            peakFreqHz = peakFreqHz,
            axisLabels = axisLabels
        )
    }

    private inline fun maybeEmit(
        isAmbient: () -> Boolean,
        onSnapshot: (LabRuntimeSnapshot) -> Unit,
        force: Boolean = false,
        builder: () -> LabRuntimeSnapshot
    ) {
        val nowMs = SystemClock.elapsedRealtime()
        val intervalMs = if (isAmbient()) 1_000L else 33L
        if (force || nowMs - lastUiEmitMs >= intervalMs) {
            lastUiEmitMs = nowMs
            onSnapshot(builder())
        }
    }

    private fun buildHardwareAccuracyNote(
        info: SensorHardwareInfo,
        measuredHz: Float,
        resMs: Float
    ): String = if (measuredHz > 0f) {
        String.format(
            Locale.US,
            "%s: ~%.1f Hz (timing ~%.1f ms)",
            info.name.take(22),
            measuredHz,
            resMs
        )
    } else {
        info.summaryString()
    }

    private fun buildLightAccuracyNote(
        info: SensorHardwareInfo,
        measuredHz: Float,
        resMs: Float
    ): String {
        val maxHz = if (info.maxRateHz > 0f) info.maxRateHz else measuredHz
        val limitMs = if (info.minIntervalMs > 0f) info.minIntervalMs else resMs
        return String.format(
            Locale.US,
            "Light sensor rate: ~%.1f Hz (limit ~%.0f ms, on-change)",
            if (measuredHz > 0f) measuredHz else maxHz,
            max(limitMs, 1f)
        )
    }
}
