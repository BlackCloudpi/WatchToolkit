package com.watchtoolkit.app.core.lab

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class PitchResult(
    val freqHz: Float,
    val confidence: Float,
    val noteName: String,
    val centsOffset: Int,
    val midiNote: Int
)

/**
 * YIN-style autocorrelation pitch detector using Cumulative Mean Normalized Difference (CMNDF)
 * and parabolic lag interpolation. Pre-allocates working arrays to avoid per-frame allocations.
 */
class YinPitchDetector(
    val bufferSize: Int = 4096,
    private val yinThreshold: Float = 0.15f,
    private val minRmsNormalized: Float = 0.002f
) {
    init {
        require(bufferSize >= 512) { "bufferSize must be >= 512" }
    }

    private val halfWindow = bufferSize / 2
    private val centered = DoubleArray(bufferSize)
    private val difference = DoubleArray(halfWindow)
    private val cmndf = DoubleArray(halfWindow)

    fun detectPcm16(
        pcm: ShortArray,
        sampleCount: Int,
        sampleRateHz: Float,
        minFreqHz: Float = 50f,
        maxFreqHz: Float = 2000f
    ): PitchResult? {
        val n = sampleCount.coerceAtMost(minOf(pcm.size, bufferSize))
        if (n < 512 || sampleRateHz <= 0f) return null

        var mean = 0.0
        for (i in 0 until n) {
            mean += pcm[i].toDouble() / 32768.0
        }
        mean /= n.toDouble()

        var sumSq = 0.0
        for (i in 0 until n) {
            val v = (pcm[i].toDouble() / 32768.0) - mean
            centered[i] = v
            sumSq += v * v
        }
        val rms = sqrt(sumSq / n.toDouble())
        if (rms < minRmsNormalized) return null

        return detectFromCentered(n, sampleRateHz, minFreqHz, maxFreqHz)
    }

    fun detectFloat(
        samples: FloatArray,
        sampleCount: Int,
        sampleRateHz: Float,
        minFreqHz: Float = 50f,
        maxFreqHz: Float = 2000f
    ): PitchResult? {
        val n = sampleCount.coerceAtMost(minOf(samples.size, bufferSize))
        if (n < 512 || sampleRateHz <= 0f) return null

        var mean = 0.0
        for (i in 0 until n) {
            mean += samples[i].toDouble()
        }
        mean /= n.toDouble()

        var sumSq = 0.0
        for (i in 0 until n) {
            val v = samples[i].toDouble() - mean
            centered[i] = v
            sumSq += v * v
        }
        val rms = sqrt(sumSq / n.toDouble())
        if (rms < minRmsNormalized) return null

        return detectFromCentered(n, sampleRateHz, minFreqHz, maxFreqHz)
    }

    private fun detectFromCentered(
        n: Int,
        sampleRateHz: Float,
        minFreqHz: Float,
        maxFreqHz: Float
    ): PitchResult? {
        val w = n / 2
        val minTau = floor(sampleRateHz / max(maxFreqHz, 20f)).toInt().coerceIn(2, w - 3)
        val maxTau = ceil(sampleRateHz / max(minFreqHz, 20f)).toInt().coerceIn(minTau + 1, w - 2)

        difference[0] = 0.0
        cmndf[0] = 1.0

        var runningSum = 0.0
        for (tau in 1..maxTau) {
            var diffSum = 0.0
            for (j in 0 until w) {
                val delta = centered[j] - centered[j + tau]
                diffSum += delta * delta
            }
            difference[tau] = diffSum
            runningSum += diffSum
            cmndf[tau] = if (runningSum > 1e-18) diffSum * tau / runningSum else 1.0
        }

        var tauEstimate = -1
        var tau = minTau
        while (tau <= maxTau) {
            if (cmndf[tau] < yinThreshold) {
                while (tau + 1 <= maxTau && cmndf[tau + 1] < cmndf[tau]) {
                    tau++
                }
                tauEstimate = tau
                break
            }
            tau++
        }

        if (tauEstimate == -1) {
            var bestTau = minTau
            var bestVal = cmndf[minTau]
            for (t in (minTau + 1)..maxTau) {
                if (cmndf[t] < bestVal) {
                    bestVal = cmndf[t]
                    bestTau = t
                }
            }
            if (bestVal > 0.35) return null
            tauEstimate = bestTau
        }

        val confidence = (1.0 - cmndf[tauEstimate]).toFloat().coerceIn(0f, 1f)
        val betterTau = if (tauEstimate in 1 until maxTau) {
            val s0 = cmndf[tauEstimate - 1]
            val s1 = cmndf[tauEstimate]
            val s2 = cmndf[tauEstimate + 1]
            val denom = 2.0 * (2.0 * s1 - s2 - s0)
            if (kotlin.math.abs(denom) > 1e-12) {
                val shift = ((s2 - s0) / denom).coerceIn(-0.5, 0.5)
                tauEstimate + shift
            } else {
                tauEstimate.toDouble()
            }
        } else {
            tauEstimate.toDouble()
        }

        if (betterTau <= 0.0) return null
        val freqHz = (sampleRateHz / betterTau).toFloat()
        if (!freqHz.isFinite() || freqHz < minFreqHz * 0.9f || freqHz > maxFreqHz * 1.1f) {
            return null
        }

        val note = LabMusicNotes.fromFrequency(freqHz)
        return PitchResult(
            freqHz = freqHz,
            confidence = confidence,
            noteName = note.noteName,
            centsOffset = note.centsOffset,
            midiNote = note.midiNote
        )
    }
}

data class MusicalNoteMatch(
    val noteName: String,
    val centsOffset: Int,
    val midiNote: Int
)

object LabMusicNotes {
    private val NOTE_NAMES = arrayOf(
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    )
    private val LN2 = ln(2.0)

    fun fromFrequency(freqHz: Float): MusicalNoteMatch {
        if (!freqHz.isFinite() || freqHz <= 0f) {
            return MusicalNoteMatch("--", 0, 0)
        }
        val midiExact = 69.0 + 12.0 * (ln(freqHz.toDouble() / 440.0) / LN2)
        val midiNearest = midiExact.roundToInt()
        val cents = ((midiExact - midiNearest) * 100.0).roundToInt()
        val pitchClass = ((midiNearest % 12) + 12) % 12
        val octave = (midiNearest / 12) - 1
        return MusicalNoteMatch(
            noteName = "${NOTE_NAMES[pitchClass]}$octave",
            centsOffset = cents,
            midiNote = midiNearest
        )
    }
}
