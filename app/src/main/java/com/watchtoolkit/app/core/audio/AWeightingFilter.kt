package com.watchtoolkit.app.core.audio

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

enum class SoundZone(val label: String) {
    QUIET("Quiet"),
    MODERATE("Moderate"),
    LOUD("Loud"),
    HARMFUL("Harmful")
}

/**
 * Bilinear-transformed 3-biquad IEC 61672 / ANSI S1.42 A-weighting IIR filter.
 * Uses only primitive Double state fields for zero per-sample heap allocations.
 */
class AWeightingFilter(val sampleRateHz: Int) {
    private data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    private val s1: BiquadCoeffs
    private val s2: BiquadCoeffs
    private val s3: BiquadCoeffs

    // Direct Form II Transposed delay states for stages 1, 2, 3.
    private var w1a = 0.0
    private var w1b = 0.0
    private var w2a = 0.0
    private var w2b = 0.0
    private var w3a = 0.0
    private var w3b = 0.0

    init {
        when (sampleRateHz) {
            48_000 -> {
                s1 = BiquadCoeffs(
                    b0 = 0.9973090407517764,
                    b1 = -1.9946180815035528,
                    b2 = 0.9973090407517764,
                    a1 = -1.9946144559930215,
                    a2 = 0.9946217070140843
                )
                s2 = BiquadCoeffs(
                    b0 = 0.9472575659544331,
                    b1 = -1.8945151319088662,
                    b2 = 0.9472575659544331,
                    a1 = -1.8938704947230705,
                    a2 = 0.8951597690946617
                )
                s3 = BiquadCoeffs(
                    b0 = 0.2478891997526692,
                    b1 = 0.4957783995053384,
                    b2 = 0.2478891997526692,
                    a1 = -0.2245584580597791,
                    a2 = 0.0126066252715464
                )
            }
            16_000 -> {
                s1 = BiquadCoeffs(
                    b0 = 0.9919596059209483,
                    b1 = -1.9839192118418967,
                    b2 = 0.9919596059209483,
                    a1 = -1.9838867572679788,
                    a2 = 0.9839516664158141
                )
                s2 = BiquadCoeffs(
                    b0 = 0.8553743022626721,
                    b1 = -1.7107486045253442,
                    b2 = 0.8553743022626721,
                    a1 = -1.7055096337052893,
                    a2 = 0.7159875753453993
                )
                s3 = BiquadCoeffs(
                    b0 = 0.6235648759519008,
                    b1 = 1.2471297519038016,
                    b2 = 0.6235648759519008,
                    a1 = 0.8215638179811064,
                    a2 = 0.1687417767539232
                )
            }
            else -> throw IllegalArgumentException("Unsupported sample rate: $sampleRateHz")
        }
    }

    fun reset() {
        w1a = 0.0
        w1b = 0.0
        w2a = 0.0
        w2b = 0.0
        w3a = 0.0
        w3b = 0.0
    }

    fun processSample(x: Double): Double {
        val y1 = s1.b0 * x + w1a
        w1a = s1.b1 * x - s1.a1 * y1 + w1b
        w1b = s1.b2 * x - s1.a2 * y1

        val y2 = s2.b0 * y1 + w2a
        w2a = s2.b1 * y1 - s2.a1 * y2 + w2b
        w2b = s2.b2 * y1 - s2.a2 * y2

        val y3 = s3.b0 * y2 + w3a
        w3a = s3.b1 * y2 - s3.a1 * y3 + w3b
        w3b = s3.b2 * y2 - s3.a2 * y3

        return y3
    }

    /**
     * Filters [count] 16-bit PCM samples in place into energy sum without heap allocations.
     */
    fun processPcm16SumSquares(pcm: ShortArray, count: Int): Double {
        var sumSq = 0.0
        val limit = count.coerceAtMost(pcm.size)
        for (i in 0 until limit) {
            val y = processSample(pcm[i].toDouble())
            sumSq += y * y
        }
        return sumSq
    }
}

object SoundLevelMath {
    // Baseline full-scale reference estimate for uncalibrated MEMS watch microphones.
    const val DEFAULT_ESTIMATE_FULL_SCALE_DBA = 105f
    private const val FULL_SCALE_16_BIT_SQ = 32768.0 * 32768.0
    private const val MIN_DBFS = -120f

    fun meanSquareToDbfs(meanSquare: Double): Float {
        if (!meanSquare.isFinite() || meanSquare <= 0.0) return MIN_DBFS
        val dbfs = 10.0 * log10(meanSquare / FULL_SCALE_16_BIT_SQ)
        return dbfs.toFloat().coerceAtLeast(MIN_DBFS)
    }

    fun dbfsToDbA(dbfs: Float, userCalibrationOffsetDb: Float): Float {
        if (!dbfs.isFinite()) return 0f
        return (dbfs + DEFAULT_ESTIMATE_FULL_SCALE_DBA + userCalibrationOffsetDb).coerceAtLeast(0f)
    }

    fun classifyZone(dbA: Float): SoundZone = when {
        dbA < 50f -> SoundZone.QUIET
        dbA < 70f -> SoundZone.MODERATE
        dbA < 85f -> SoundZone.LOUD
        else -> SoundZone.HARMFUL
    }
}

/**
 * Exponential energy-domain integrator for Fast (125 ms) and Slow (1 s) sound level weighting.
 */
class TimeWeightingIntegrator(private val tauSeconds: Double) {
    private var energyAvg = 0.0
    private var initialized = false

    fun reset() {
        energyAvg = 0.0
        initialized = false
    }

    fun update(instantDbA: Float, dtSeconds: Double): Float {
        val e = 10.0.pow(instantDbA.toDouble() / 10.0)
        if (!initialized || dtSeconds <= 0.0) {
            energyAvg = e
            initialized = true
        } else {
            val alpha = 1.0 - exp(-dtSeconds / tauSeconds)
            energyAvg += alpha * (e - energyAvg)
        }
        return (10.0 * log10(max(energyAvg, 1e-12))).toFloat()
    }
}

/**
 * Fixed-capacity ring buffer for rolling 30-second Leq energy averages without allocations.
 */
class RollingLeqRingBuffer(capacity: Int = 30) {
    private val energies = DoubleArray(capacity)
    private var head = 0
    private var count = 0
    private var energySum = 0.0

    fun reset() {
        energies.fill(0.0)
        head = 0
        count = 0
        energySum = 0.0
    }

    fun addDbA(dbA: Float) {
        val e = 10.0.pow(dbA.toDouble() / 10.0)
        if (count == energies.size) {
            energySum -= energies[head]
        } else {
            count++
        }
        energies[head] = e
        energySum += e
        head = (head + 1) % energies.size
    }

    fun sampleCount(): Int = count

    fun currentLeqDbA(): Float? {
        if (count == 0) return null
        val avg = energySum / count.toDouble()
        return (10.0 * log10(max(avg, 1e-12))).toFloat()
    }
}

/**
 * Fixed-capacity circular buffer for 60-second Sound Meter history graph.
 */
class SoundHistoryRingBuffer(val capacity: Int = 60) {
    private val values = FloatArray(capacity)
    private var head = 0
    private var count = 0

    fun clear() {
        values.fill(0f)
        head = 0
        count = 0
    }

    fun add(dbA: Float) {
        values[head] = dbA
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    fun size(): Int = count

    /**
     * Copies oldest-to-newest values into [dest] and returns the number of copied points.
     */
    fun copyInto(dest: FloatArray): Int {
        val n = count.coerceAtMost(dest.size)
        val start = if (count < capacity) 0 else head
        for (i in 0 until n) {
            dest[i] = values[(start + i) % capacity]
        }
        return n
    }
}

/**
 * Computes logarithmic mean dBA over an array of sample energy weights.
 */
fun combineLeqDbA(energySum: Double, durationUnits: Double): Float? {
    if (durationUnits <= 0.0 || energySum <= 0.0) return null
    return (10.0 * ln(energySum / durationUnits) / ln(10.0)).toFloat()
}
