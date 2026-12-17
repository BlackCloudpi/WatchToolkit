package com.watchtoolkit.app.core.lab

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Pure-Kotlin phase-continuous sine wave synthesizer with smooth frequency glide and
 * fade-in / fade-out envelopes to eliminate speaker clicks.
 */
class PhaseContinuousSineSynthesizer(
    val sampleRateHz: Int = 48_000,
    fadeDurationMs: Int = 25
) {
    private val fadeSamples = max(1, (sampleRateHz * fadeDurationMs) / 1000)
    private var phaseRad = 0.0
    private var currentFreqHz = 440.0
    private var envelope = 0.0
    private var fadingOut = false

    fun reset(initialFreqHz: Float = 440f) {
        phaseRad = 0.0
        currentFreqHz = initialFreqHz.toDouble().coerceIn(20.0, 20_000.0)
        envelope = 0.0
        fadingOut = false
    }

    fun beginFadeOut() {
        fadingOut = true
    }

    fun isFadeOutComplete(): Boolean = fadingOut && envelope <= 0.0

    /**
     * Fills [outPcm] with [sampleCount] 16-bit PCM samples. Returns true when fade-out has finished.
     */
    fun fillBlock(
        outPcm: ShortArray,
        sampleCount: Int,
        targetFreqHz: Float,
        targetAmplitude: Float
    ): Boolean {
        val targetF = targetFreqHz.toDouble().coerceIn(20.0, 20_000.0)
        val amp = targetAmplitude.toDouble().coerceIn(0.0, 0.95)
        val step = 1.0 / fadeSamples.toDouble()
        val twoPi = 2.0 * PI
        val freqSmoothAlpha = 0.008 // ~2.5 ms glide at 48 kHz prevents zipper noise.

        val limit = sampleCount.coerceAtMost(outPcm.size)
        for (i in 0 until limit) {
            currentFreqHz += freqSmoothAlpha * (targetF - currentFreqHz)
            envelope = if (fadingOut) {
                val next = envelope - step
                if (next <= 1e-9) 0.0 else next
            } else {
                val next = envelope + step
                if (next >= 1.0 - 1e-9) 1.0 else next
            }
            val sample = sin(phaseRad) * amp * envelope
            outPcm[i] = (sample * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
            phaseRad += twoPi * currentFreqHz / sampleRateHz.toDouble()
            if (phaseRad >= twoPi) {
                phaseRad -= twoPi
            }
        }
        return isFadeOutComplete()
    }
}

object ToneOutputEngine {
    const val SAMPLE_RATE_HZ = 48_000

    /**
     * Streams a phase-continuous sine wave until cancelled or [shouldContinue] returns false.
     * Plays a fade-out ramp before stopping and always releases AudioTrack inside finally.
     */
    suspend fun playSine(
        frequencyHzProvider: () -> Float,
        amplitudeProvider: () -> Float,
        shouldContinue: () -> Boolean,
        onChunkGenerated: (sampleCount: Int, freqHz: Float, amplitude: Float) -> Unit
    ): Boolean {
        val minBytes = AudioTrack.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) return false
        val bufferBytes = max(minBytes * 2, SAMPLE_RATE_HZ / 5) // ~100 ms buffer
        val chunkSamples = 1024
        val pcm = ShortArray(chunkSamples)
        val synth = PhaseContinuousSineSynthesizer(SAMPLE_RATE_HZ).apply {
            reset(frequencyHzProvider())
        }

        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE_HZ)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                return false
            }
            track.play()

            while (currentCoroutineContext().isActive && shouldContinue()) {
                val f = frequencyHzProvider().coerceIn(20f, 20_000f)
                val a = amplitudeProvider().coerceIn(0f, 0.85f)
                synth.fillBlock(pcm, chunkSamples, f, a)
                val written = track.write(pcm, 0, chunkSamples)
                if (written < 0) break
                onChunkGenerated(chunkSamples, f, a)
            }

            // Smooth fade-out so stopping/pausing does not click.
            synth.beginFadeOut()
            var fadeBlocks = 0
            while (fadeBlocks < 4 && !synth.isFadeOutComplete()) {
                val f = frequencyHzProvider().coerceIn(20f, 20_000f)
                val a = amplitudeProvider().coerceIn(0f, 0.85f)
                synth.fillBlock(pcm, chunkSamples, f, a)
                track.write(pcm, 0, chunkSamples)
                fadeBlocks++
            }
            return true
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            try {
                track?.let {
                    if (it.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        it.pause()
                        it.flush()
                        it.stop()
                    }
                }
            } catch (_: IllegalStateException) {
            } finally {
                try {
                    track?.release()
                } catch (_: Exception) {
                }
            }
        }
    }
}
