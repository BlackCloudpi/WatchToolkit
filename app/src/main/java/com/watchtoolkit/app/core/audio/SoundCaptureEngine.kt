package com.watchtoolkit.app.core.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.max

enum class AudioSourceKind(val label: String, val androidSource: Int) {
    UNPROCESSED("Unprocessed", MediaRecorder.AudioSource.UNPROCESSED),
    VOICE_RECOGNITION("Voice Recog", MediaRecorder.AudioSource.VOICE_RECOGNITION),
    MIC("Mic", MediaRecorder.AudioSource.MIC)
}

data class BurstCaptureOutcome(
    val leqDbA: Float,
    val peakDbA: Float,
    val durationSeconds: Long,
    val sourceKind: AudioSourceKind,
    val hitImmediateThreshold: Boolean,
    val thirtySecondLeqDbA: Float?
)

data class SelfTestMicOutcome(
    val success: Boolean,
    val sourceKind: AudioSourceKind? = null,
    val sampleCount: Int = 0,
    val approxDbA: Float? = null,
    val detail: String
)

data class LiveSoundSample(
    val instantDbA: Float,
    val weightedDbA: Float,
    val minDbA: Float,
    val avgDbA: Float,
    val maxDbA: Float,
    val peakHoldDbA: Float,
    val sessionLeqDbA: Float,
    val leq30sDbA: Float?,
    val zone: SoundZone,
    val sourceKind: AudioSourceKind
)

/**
 * Single-owner AudioRecord coordinator guaranteeing at most one AudioRecord exists at a time.
 * Always releases AudioRecord and any short burst wake lock inside finally blocks.
 */
class SoundCaptureCoordinator {
    private val recordMutex = Mutex()
    private val _liveScreenOpen = MutableStateFlow(false)
    val liveScreenOpen: StateFlow<Boolean> = _liveScreenOpen.asStateFlow()

    fun setLiveScreenOpen(open: Boolean) {
        _liveScreenOpen.value = open
    }

    /**
     * Runs a 16 kHz Adaptive Eco burst (default 3 s, escalating continuously up to 30 s when near threshold).
     * Returns null if microphone initialization fails or live screen preempts.
     */
    @SuppressLint("MissingPermission")
    suspend fun runAdaptiveBurst16kHz(
        calibrationOffsetDbProvider: () -> Float,
        thresholdDbProvider: () -> Int,
        wakeLock: PowerManager.WakeLock?,
        initialWindowMs: Long = AdaptiveEcoPolicy.BURST_DURATION_MS,
        hardMaxWindowMs: Long = AdaptiveEcoPolicy.CONTINUOUS_MAX_DURATION_MS
    ): BurstCaptureOutcome? = recordMutex.withLock {
        if (_liveScreenOpen.value) return null

        val sampleRate = 16_000
        var record: AudioRecord? = null
        try {
            wakeLock?.acquire((hardMaxWindowMs + 5_000L).coerceAtMost(45_000L))
            val opened = openBestAudioRecord(sampleRate) ?: return null
            record = opened.record
            val sourceKind = opened.sourceKind
            val chunkSamples = sampleRate / 10 // 100 ms chunks = 1600 shorts
            val pcm = ShortArray(max(chunkSamples, opened.minBufferShorts))
            val filter = AWeightingFilter(sampleRate)
            val rolling30s = RollingLeqRingBuffer(capacity = 30)

            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                return null
            }

            val startMs = SystemClock.elapsedRealtime()
            var targetEndMs = startMs + initialWindowMs
            val hardMaxEndMs = startMs + hardMaxWindowMs

            var totalEnergySum = 0.0
            var totalSamples = 0L
            var peakDbA = 0f
            var secondEnergySum = 0.0
            var secondSamples = 0L
            var escalated = false

            while (currentCoroutineContext().isActive && !_liveScreenOpen.value) {
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs >= targetEndMs || nowMs >= hardMaxEndMs) break

                val read = record.read(pcm, 0, chunkSamples)
                if (read <= 0) {
                    if (read < 0) break
                    continue
                }

                val sumSq = filter.processPcm16SumSquares(pcm, read)
                totalEnergySum += sumSq
                totalSamples += read
                secondEnergySum += sumSq
                secondSamples += read

                val chunkMeanSq = sumSq / read.toDouble()
                val chunkDbA = SoundLevelMath.dbfsToDbA(
                    SoundLevelMath.meanSquareToDbfs(chunkMeanSq),
                    calibrationOffsetDbProvider()
                )
                if (chunkDbA > peakDbA) peakDbA = chunkDbA

                if (secondSamples >= sampleRate) {
                    val secMeanSq = secondEnergySum / secondSamples.toDouble()
                    val secDbA = SoundLevelMath.dbfsToDbA(
                        SoundLevelMath.meanSquareToDbfs(secMeanSq),
                        calibrationOffsetDbProvider()
                    )
                    rolling30s.addDbA(secDbA)
                    secondEnergySum = 0.0
                    secondSamples = 0L

                    val nearFloor = (thresholdDbProvider() - AdaptiveEcoPolicy.NEAR_THRESHOLD_MARGIN_DB)
                        .coerceAtLeast(0f)
                    if (!escalated && secDbA >= nearFloor) {
                        escalated = true
                        targetEndMs = hardMaxEndMs
                    }
                    if (secDbA >= HearingAlertEvaluator.IMMEDIATE_THRESHOLD_DBA) {
                        break
                    }
                }
            }

            if (totalSamples <= 0L) return null
            val leqDbA = SoundLevelMath.dbfsToDbA(
                SoundLevelMath.meanSquareToDbfs(totalEnergySum / totalSamples.toDouble()),
                calibrationOffsetDbProvider()
            )
            val elapsedSec = ((SystemClock.elapsedRealtime() - startMs) / 1000L).coerceAtLeast(1L)
            return BurstCaptureOutcome(
                leqDbA = leqDbA,
                peakDbA = peakDbA,
                durationSeconds = elapsedSec,
                sourceKind = sourceKind,
                hitImmediateThreshold = peakDbA >= HearingAlertEvaluator.IMMEDIATE_THRESHOLD_DBA,
                thirtySecondLeqDbA = if (escalated) rolling30s.currentLeqDbA() else null
            )
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            try {
                record?.let {
                    if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        it.stop()
                    }
                }
            } catch (_: IllegalStateException) {
            } finally {
                try {
                    record?.release()
                } catch (_: Exception) {
                }
            }
            try {
                if (wakeLock?.isHeld == true) {
                    wakeLock.release()
                }
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Runs a short (~500 ms) 16 kHz microphone sanity test under [recordMutex].
     * Always stops and releases AudioRecord and releases [wakeLock] in finally.
     */
    @SuppressLint("MissingPermission")
    suspend fun runSelfTestBurst16kHz(
        calibrationOffsetDb: Float,
        wakeLock: PowerManager.WakeLock?
    ): SelfTestMicOutcome = recordMutex.withLock {
        val sampleRate = 16_000
        var record: AudioRecord? = null
        try {
            wakeLock?.acquire(6_000L)
            val opened = openBestAudioRecord(sampleRate)
                ?: return@withLock SelfTestMicOutcome(
                    success = false,
                    detail = "Could not open any 16 kHz microphone source."
                )
            record = opened.record
            val chunkSamples = 1_600
            val pcm = ShortArray(max(chunkSamples, opened.minBufferShorts))
            val filter = AWeightingFilter(sampleRate)
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                return@withLock SelfTestMicOutcome(
                    success = false,
                    sourceKind = opened.sourceKind,
                    detail = "AudioRecord failed to enter recording state."
                )
            }
            var totalSamples = 0
            var totalSumSq = 0.0
            val endMs = SystemClock.elapsedRealtime() + 550L
            while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < endMs) {
                val read = record.read(pcm, 0, chunkSamples)
                if (read < 0) break
                if (read > 0) {
                    totalSamples += read
                    totalSumSq += filter.processPcm16SumSquares(pcm, read)
                }
            }
            if (totalSamples <= 0) {
                return@withLock SelfTestMicOutcome(
                    success = false,
                    sourceKind = opened.sourceKind,
                    detail = "No PCM samples captured from microphone."
                )
            }
            val approxDb = SoundLevelMath.dbfsToDbA(
                SoundLevelMath.meanSquareToDbfs(totalSumSq / totalSamples.toDouble()),
                calibrationOffsetDb
            )
            SelfTestMicOutcome(
                success = true,
                sourceKind = opened.sourceKind,
                sampleCount = totalSamples,
                approxDbA = approxDb,
                detail = "${opened.sourceKind.label}, $totalSamples samples, ${approxDb.toInt()} dBA (approx)"
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            SelfTestMicOutcome(
                success = false,
                detail = "Microphone capture failed during self-test."
            )
        } finally {
            try {
                record?.let {
                    if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        it.stop()
                    }
                }
            } catch (_: IllegalStateException) {
            } finally {
                try {
                    record?.release()
                } catch (_: Exception) {
                }
            }
            try {
                if (wakeLock?.isHeld == true) {
                    wakeLock.release()
                }
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Streams continuous 48 kHz A-weighted sound measurements while the Sound Meter screen is open.
     * Always releases AudioRecord inside a finally block when stopped or disposed.
     */
    @SuppressLint("MissingPermission")
    suspend fun streamLive48kHz(
        isSlowMode: () -> Boolean,
        calibrationOffsetDbProvider: () -> Float,
        resetSignal: () -> Long,
        onSecondCompleted: suspend (oneSecLeqDbA: Float, peakDbA: Float) -> Unit,
        onSample: (LiveSoundSample) -> Unit
    ): Boolean {
        _liveScreenOpen.value = true
        try {
            return recordMutex.withLock {
                val sampleRate = 48_000
                var record: AudioRecord? = null
                try {
                    val opened = openBestAudioRecord(sampleRate) ?: return@withLock false
                    record = opened.record
                    val sourceKind = opened.sourceKind
                    val chunkSamples = 2_400 // 50 ms frame at 48 kHz
                    val pcm = ShortArray(max(chunkSamples, opened.minBufferShorts))
                    val filter = AWeightingFilter(sampleRate)
                    val fastIntegrator = TimeWeightingIntegrator(0.125)
                    val slowIntegrator = TimeWeightingIntegrator(1.0)
                    val rolling30s = RollingLeqRingBuffer(capacity = 30)

                    var sessionMin = Float.POSITIVE_INFINITY
                    var sessionMax = Float.NEGATIVE_INFINITY
                    var peakHold = 0f
                    var sessionEnergySum = 0.0
                    var sessionFrames = 0L
                    var oneSecEnergySum = 0.0
                    var oneSecSamples = 0L
                    var oneSecPeak = 0f
                    var lastResetToken = resetSignal()

                    record.startRecording()
                    if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        return@withLock false
                    }

                    while (currentCoroutineContext().isActive && _liveScreenOpen.value) {
                        val currentReset = resetSignal()
                        if (currentReset != lastResetToken) {
                            lastResetToken = currentReset
                            sessionMin = Float.POSITIVE_INFINITY
                            sessionMax = Float.NEGATIVE_INFINITY
                            peakHold = 0f
                            sessionEnergySum = 0.0
                            sessionFrames = 0L
                        }

                        val read = record.read(pcm, 0, chunkSamples)
                        if (read <= 0) {
                            if (read < 0) break
                            delay(10L)
                            continue
                        }

                        val sumSq = filter.processPcm16SumSquares(pcm, read)
                        val dtSec = read.toDouble() / sampleRate.toDouble()
                        val meanSq = sumSq / read.toDouble()
                        val instantDbA = SoundLevelMath.dbfsToDbA(
                            SoundLevelMath.meanSquareToDbfs(meanSq),
                            calibrationOffsetDbProvider()
                        )
                        val fastDbA = fastIntegrator.update(instantDbA, dtSec)
                        val slowDbA = slowIntegrator.update(instantDbA, dtSec)
                        val displayedDbA = if (isSlowMode()) slowDbA else fastDbA

                        if (displayedDbA < sessionMin) sessionMin = displayedDbA
                        if (displayedDbA > sessionMax) sessionMax = displayedDbA
                        if (instantDbA > peakHold) peakHold = instantDbA
                        if (instantDbA > oneSecPeak) oneSecPeak = instantDbA

                        sessionEnergySum += Math.pow(10.0, instantDbA / 10.0) * dtSec
                        sessionFrames += read
                        val sessionSec = sessionFrames.toDouble() / sampleRate.toDouble()
                        val sessionLeq = combineLeqDbA(sessionEnergySum, sessionSec) ?: displayedDbA

                        oneSecEnergySum += sumSq
                        oneSecSamples += read
                        if (oneSecSamples >= sampleRate) {
                            val secDbA = SoundLevelMath.dbfsToDbA(
                                SoundLevelMath.meanSquareToDbfs(oneSecEnergySum / oneSecSamples.toDouble()),
                                calibrationOffsetDbProvider()
                            )
                            rolling30s.addDbA(secDbA)
                            onSecondCompleted(secDbA, oneSecPeak)
                            oneSecEnergySum = 0.0
                            oneSecSamples = 0L
                            oneSecPeak = 0f
                        }

                        onSample(
                            LiveSoundSample(
                                instantDbA = instantDbA,
                                weightedDbA = displayedDbA,
                                minDbA = if (sessionMin.isFinite()) sessionMin else displayedDbA,
                                avgDbA = sessionLeq,
                                maxDbA = if (sessionMax.isFinite()) sessionMax else displayedDbA,
                                peakHoldDbA = peakHold,
                                sessionLeqDbA = sessionLeq,
                                leq30sDbA = rolling30s.currentLeqDbA(),
                                zone = SoundLevelMath.classifyZone(displayedDbA),
                                sourceKind = sourceKind
                            )
                        )
                    }
                    true
                } catch (ce: CancellationException) {
                    throw ce
                } finally {
                    try {
                        record?.let {
                            if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                                it.stop()
                            }
                        }
                    } catch (_: IllegalStateException) {
                    } finally {
                        try {
                            record?.release()
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } finally {
            _liveScreenOpen.value = false
        }
    }

    /**
     * Streams continuous 48 kHz PCM chunks for Physics Lab experiments while pausing Noise Guard.
     * Guarantees single AudioRecord ownership and unconditional cleanup in finally.
     */
    @SuppressLint("MissingPermission")
    suspend fun streamRawPcm48kHz(
        chunkSamples: Int = 2_400,
        keepLiveLockAfterStop: () -> Boolean = { false },
        onStarted: (AudioSourceKind, Int) -> Unit = { _, _ -> },
        onChunk: suspend (
            pcm: ShortArray,
            readCount: Int,
            sampleIndexStart: Long,
            sampleRateHz: Int,
            sourceKind: AudioSourceKind
        ) -> Unit
    ): Boolean {
        _liveScreenOpen.value = true
        try {
            return recordMutex.withLock {
                val sampleRate = 48_000
                var record: AudioRecord? = null
                try {
                    val opened = openBestAudioRecord(sampleRate) ?: return@withLock false
                    record = opened.record
                    val sourceKind = opened.sourceKind
                    val pcm = ShortArray(max(chunkSamples, opened.minBufferShorts))
                    var totalSamplesRead = 0L

                    record.startRecording()
                    if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        return@withLock false
                    }
                    onStarted(sourceKind, sampleRate)

                    while (currentCoroutineContext().isActive && _liveScreenOpen.value) {
                        val read = record.read(pcm, 0, chunkSamples)
                        if (read <= 0) {
                            if (read < 0) break
                            delay(8L)
                            continue
                        }
                        val chunkStart = totalSamplesRead
                        totalSamplesRead += read
                        onChunk(pcm, read, chunkStart, sampleRate, sourceKind)
                    }
                    true
                } catch (ce: CancellationException) {
                    throw ce
                } finally {
                    try {
                        record?.let {
                            if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                                it.stop()
                            }
                        }
                    } catch (_: IllegalStateException) {
                    } finally {
                        try {
                            record?.release()
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } finally {
            _liveScreenOpen.value = keepLiveLockAfterStop()
        }
    }

    private data class OpenedAudioRecord(
        val record: AudioRecord,
        val sourceKind: AudioSourceKind,
        val minBufferShorts: Int
    )

    @SuppressLint("MissingPermission")
    private fun openBestAudioRecord(sampleRateHz: Int): OpenedAudioRecord? {
        val minBytes = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) return null
        val bufferBytes = max(minBytes * 2, sampleRateHz) // >= 0.5 s ring buffer in bytes

        for (sourceKind in AudioSourceKind.entries) {
            var candidate: AudioRecord? = null
            try {
                candidate = AudioRecord(
                    sourceKind.androidSource,
                    sampleRateHz,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return OpenedAudioRecord(
                        record = candidate,
                        sourceKind = sourceKind,
                        minBufferShorts = bufferBytes / 2
                    )
                }
                candidate.release()
            } catch (_: Throwable) {
                try {
                    candidate?.release()
                } catch (_: Throwable) {
                }
            }
        }
        return null
    }
}
