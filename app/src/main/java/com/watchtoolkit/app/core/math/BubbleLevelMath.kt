package com.watchtoolkit.app.core.math

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Reusable 3-axis low-pass filter for accelerometer fallback when TYPE_GRAVITY is unavailable.
 */
class LowPassFilter3Axis(private val alpha: Float = 0.15f) {
    private val filtered = FloatArray(3)
    private var initialized = false

    fun reset() {
        filtered.fill(0f)
        initialized = false
    }

    fun filter(x: Float, y: Float, z: Float, out: FloatArray) {
        if (!initialized) {
            filtered[0] = x
            filtered[1] = y
            filtered[2] = z
            initialized = true
        } else {
            filtered[0] += alpha * (x - filtered[0])
            filtered[1] += alpha * (y - filtered[1])
            filtered[2] += alpha * (z - filtered[2])
        }
        out[0] = filtered[0]
        out[1] = filtered[1]
        out[2] = filtered[2]
    }
}

data class BubbleReading(
    val rawPitchDeg: Float,
    val rawRollDeg: Float,
    val calibratedPitchDeg: Float,
    val calibratedRollDeg: Float,
    val bubbleNormX: Float,
    val bubbleNormY: Float,
    val isLevel: Boolean
)

object BubbleLevelMath {
    private const val RAD_TO_DEG = 180.0 / PI
    const val LEVEL_TOLERANCE_DEG = 0.5f

    /**
     * Computes pitch (tilt along device Y axis) and roll (tilt along device X axis) in degrees
     * from gravity components, writing raw values into [outRawPitchRoll] without allocations.
     */
    fun computeRawPitchRoll(
        gx: Float,
        gy: Float,
        gz: Float,
        outRawPitchRoll: FloatArray
    ) {
        val gxd = gx.toDouble()
        val gyd = gy.toDouble()
        val gzd = gz.toDouble()

        val pitch = atan2(gyd, hypot(gxd, gzd)) * RAD_TO_DEG
        val roll = atan2(gxd, hypot(gyd, gzd)) * RAD_TO_DEG

        outRawPitchRoll[0] = pitch.toFloat()
        outRawPitchRoll[1] = roll.toFloat()
    }

    fun applyCalibration(
        rawPitchDeg: Float,
        rawRollDeg: Float,
        zeroPitchDeg: Float,
        zeroRollDeg: Float
    ): BubbleReading {
        val calPitch = (rawPitchDeg - zeroPitchDeg).coerceIn(-90f, 90f)
        val calRoll = (rawRollDeg - zeroRollDeg).coerceIn(-90f, 90f)

        // Map +-45 degrees to full reticle travel [-1, 1], clamped inside the unit circle.
        var nx = (calRoll / 45f).coerceIn(-1f, 1f)
        // Positive pitch lifts 12 o'clock (+Y in Android coords), so bubble floats up (-Y in Canvas).
        var ny = (-calPitch / 45f).coerceIn(-1f, 1f)
        val mag = sqrt(nx * nx + ny * ny)
        if (mag > 1f) {
            nx /= mag
            ny /= mag
        }

        val isLevel = abs(calPitch) <= LEVEL_TOLERANCE_DEG && abs(calRoll) <= LEVEL_TOLERANCE_DEG
        return BubbleReading(
            rawPitchDeg = rawPitchDeg,
            rawRollDeg = rawRollDeg,
            calibratedPitchDeg = calPitch,
            calibratedRollDeg = calRoll,
            bubbleNormX = nx,
            bubbleNormY = ny,
            isLevel = isLevel
        )
    }
}
