package com.watchtoolkit.app.core.math

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Circular-mean angle smoother over a fixed ring buffer so compass headings
 * interpolate cleanly across the 359 to 0 degree wrap with zero per-sample allocations.
 */
class CircularAngleSmoother(windowSize: Int = 8) {
    init {
        require(windowSize > 0) { "windowSize must be positive" }
    }

    private val sinSamples = DoubleArray(windowSize)
    private val cosSamples = DoubleArray(windowSize)
    private var head = 0
    private var count = 0
    private var sinSum = 0.0
    private var cosSum = 0.0

    fun reset() {
        sinSamples.fill(0.0)
        cosSamples.fill(0.0)
        head = 0
        count = 0
        sinSum = 0.0
        cosSum = 0.0
    }

    fun addSample(angleDegrees: Float): Float {
        val normalized = CompassMath.normalizeDegrees(angleDegrees)
        val radians = normalized * (PI / 180.0)
        val s = sin(radians)
        val c = cos(radians)

        if (count == sinSamples.size) {
            sinSum -= sinSamples[head]
            cosSum -= cosSamples[head]
        } else {
            count++
        }

        sinSamples[head] = s
        cosSamples[head] = c
        sinSum += s
        cosSum += c
        head = (head + 1) % sinSamples.size

        // Guard against antipodal sample cancellation returning a spurious 0 degree angle.
        if (hypot(sinSum, cosSum) < 1e-6) {
            return normalized
        }

        val meanDeg = atan2(sinSum, cosSum) * (180.0 / PI)
        return CompassMath.normalizeDegrees(meanDeg.toFloat())
    }
}

object CompassMath {
    private val CARDINAL_16 = arrayOf(
        "N", "NNE", "NE", "ENE",
        "E", "ESE", "SE", "SSE",
        "S", "SSW", "SW", "WSW",
        "W", "WNW", "NW", "NNW"
    )

    fun normalizeDegrees(degrees: Float): Float {
        if (!degrees.isFinite()) return 0f
        val mod = degrees % 360f
        val positive = if (mod < 0f) mod + 360f else mod
        return if (positive >= 360f) 0f else positive
    }

    /**
     * Shortest unsigned angular distance in [0, 180] degrees.
     */
    fun angularDistanceDegrees(a: Float, b: Float): Float {
        val diff = abs(normalizeDegrees(a) - normalizeDegrees(b))
        return if (diff > 180f) 360f - diff else diff
    }

    /**
     * Returns true when no reading has been displayed yet or the circular change meets the threshold.
     */
    fun shouldUpdateDisplay(
        lastDisplayedDegrees: Float?,
        candidateDegrees: Float,
        minChangeDegrees: Float = 0.5f
    ): Boolean {
        if (lastDisplayedDegrees == null) return true
        return angularDistanceDegrees(lastDisplayedDegrees, candidateDegrees) >= minChangeDegrees
    }

    fun cardinalDirection(degrees: Float): String {
        val normalized = normalizeDegrees(degrees)
        val index = (((normalized + 11.25f) % 360f) / 22.5f).toInt().coerceIn(0, 15)
        return CARDINAL_16[index]
    }
}
