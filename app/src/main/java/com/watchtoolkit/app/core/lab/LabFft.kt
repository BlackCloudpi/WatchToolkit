package com.watchtoolkit.app.core.lab

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

data class FftResult(
    val peakFreqHz: Float,
    val peakMagnitude: Float,
    val binWidthHz: Float,
    val magnitudes: FloatArray,
    val magnitudesDb: FloatArray,
    val sampleRateHz: Float
)

/**
 * In-place radix-2 Cooley-Tukey FFT processor with Hann window and parabolic peak interpolation.
 * Pre-allocates all working buffers so calls inside Dispatchers.Default loops avoid GC churn.
 */
class RealFftProcessor(val fftSize: Int) {
    init {
        require(fftSize >= 16 && (fftSize and (fftSize - 1)) == 0) {
            "fftSize must be a power of 2 >= 16"
        }
    }

    private val halfSize = fftSize / 2
    private val window = DoubleArray(fftSize)
    private val windowSum: Double
    private val bitRev = IntArray(fftSize)
    private val cosTable = DoubleArray(halfSize)
    private val sinTable = DoubleArray(halfSize)
    private val real = DoubleArray(fftSize)
    private val imag = DoubleArray(fftSize)
    private val magnitudes = FloatArray(halfSize)
    private val magnitudesDb = FloatArray(halfSize)

    init {
        var wSum = 0.0
        for (i in 0 until fftSize) {
            val w = 0.5 * (1.0 - cos(2.0 * PI * i / fftSize))
            window[i] = w
            wSum += w
        }
        windowSum = max(wSum, 1e-12)

        val logN = Integer.numberOfTrailingZeros(fftSize)
        for (i in 0 until fftSize) {
            var rev = 0
            var x = i
            for (b in 0 until logN) {
                rev = (rev shl 1) or (x and 1)
                x = x ushr 1
            }
            bitRev[i] = rev
        }

        for (k in 0 until halfSize) {
            val angle = -2.0 * PI * k / fftSize
            cosTable[k] = cos(angle)
            sinTable[k] = sin(angle)
        }
    }

    /**
     * Computes single-sided spectrum from [sampleCount] input samples (zero-padded if < [fftSize]).
     */
    fun computeSpectrum(
        samples: FloatArray,
        sampleCount: Int,
        sampleRateHz: Float,
        removeDc: Boolean = true,
        minFreqHz: Float = 0f,
        maxFreqHz: Float = sampleRateHz / 2f
    ): FftResult {
        val used = sampleCount.coerceIn(0, fftSize)
        var mean = 0.0
        if (removeDc && used > 0) {
            var sum = 0.0
            for (i in 0 until used) {
                sum += samples[i].toDouble()
            }
            mean = sum / used.toDouble()
        }

        real.fill(0.0)
        imag.fill(0.0)

        // When zero-padding shorter signals, normalize coherent gain against the populated window sum.
        var activeWindowSum = 0.0
        for (i in 0 until used) {
            val w = window[i]
            activeWindowSum += w
            val v = (samples[i].toDouble() - mean) * w
            real[bitRev[i]] = v
        }
        val normDenom = if (used == fftSize) windowSum else max(activeWindowSum, 1e-12)

        var size = 2
        while (size <= fftSize) {
            val half = size ushr 1
            val step = fftSize / size
            var start = 0
            while (start < fftSize) {
                var tableIdx = 0
                for (j in 0 until half) {
                    val i1 = start + j
                    val i2 = i1 + half
                    val c = cosTable[tableIdx]
                    val s = sinTable[tableIdx]
                    val tr = real[i2] * c - imag[i2] * s
                    val ti = real[i2] * s + imag[i2] * c
                    real[i2] = real[i1] - tr
                    imag[i2] = imag[i1] - ti
                    real[i1] += tr
                    imag[i1] += ti
                    tableIdx += step
                }
                start += size
            }
            size = size shl 1
        }

        for (k in 0 until halfSize) {
            val scale = if (k == 0) 1.0 / normDenom else 2.0 / normDenom
            val mag = (hypot(real[k], imag[k]) * scale).toFloat()
            magnitudes[k] = mag
            magnitudesDb[k] = (20.0 * log10(max(mag.toDouble(), 1e-9))).toFloat()
        }

        val binWidth = if (sampleRateHz > 0f) sampleRateHz / fftSize.toFloat() else 0f
        if (binWidth <= 0f || used < 4) {
            return FftResult(0f, 0f, binWidth, magnitudes, magnitudesDb, sampleRateHz)
        }

        val kMin = ceil(minFreqHz / binWidth).toInt().coerceIn(1, halfSize - 2)
        val kMax = floor(maxFreqHz / binWidth).toInt().coerceIn(kMin, halfSize - 2)

        var peakBin = kMin
        var peakMag = magnitudes[kMin]
        for (k in (kMin + 1)..kMax) {
            if (magnitudes[k] > peakMag) {
                peakMag = magnitudes[k]
                peakBin = k
            }
        }

        if (peakMag <= 1e-9f) {
            return FftResult(0f, 0f, binWidth, magnitudes, magnitudesDb, sampleRateHz)
        }

        // Parabolic interpolation in log-magnitude domain closely matches Hann main-lobe curvature.
        val yLeft = ln(max(magnitudes[peakBin - 1].toDouble(), 1e-12))
        val yCenter = ln(max(magnitudes[peakBin].toDouble(), 1e-12))
        val yRight = ln(max(magnitudes[peakBin + 1].toDouble(), 1e-12))
        val denom = yLeft - 2.0 * yCenter + yRight
        val delta = if (denom < -1e-12) {
            (0.5 * (yLeft - yRight) / denom).coerceIn(-0.5, 0.5)
        } else {
            0.0
        }

        val peakFreqHz = ((peakBin + delta) * binWidth).toFloat()
        return FftResult(
            peakFreqHz = peakFreqHz,
            peakMagnitude = peakMag,
            binWidthHz = binWidth,
            magnitudes = magnitudes,
            magnitudesDb = magnitudesDb,
            sampleRateHz = sampleRateHz
        )
    }

    fun computePcm16Spectrum(
        pcm: ShortArray,
        sampleCount: Int,
        sampleRateHz: Float,
        workBuffer: FloatArray,
        minFreqHz: Float = 20f,
        maxFreqHz: Float = sampleRateHz / 2f
    ): FftResult {
        val count = sampleCount.coerceAtMost(minOf(pcm.size, workBuffer.size, fftSize))
        for (i in 0 until count) {
            workBuffer[i] = pcm[i] / 32768f
        }
        return computeSpectrum(
            samples = workBuffer,
            sampleCount = count,
            sampleRateHz = sampleRateHz,
            removeDc = true,
            minFreqHz = minFreqHz,
            maxFreqHz = maxFreqHz
        )
    }
}
