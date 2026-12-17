package com.watchtoolkit.app.core.math

/**
 * Light exponential smoother for ambient lux readings with zero per-event allocations.
 */
class LuxSmoother(private val alpha: Float = 0.25f) {
    private var initialized = false
    private var smoothed = 0f

    fun reset() {
        initialized = false
        smoothed = 0f
    }

    fun addSample(rawLux: Float): Float {
        val safeLux = if (rawLux.isFinite()) rawLux.coerceAtLeast(0f) else 0f
        smoothed = if (!initialized) {
            initialized = true
            safeLux
        } else {
            smoothed + alpha * (safeLux - smoothed)
        }
        return smoothed
    }
}

object LuxClassifier {
    fun referenceLabel(lux: Float): String {
        val safe = if (lux.isFinite()) lux.coerceAtLeast(0f) else 0f
        return when {
            safe < 10f -> "Dark"
            safe < 50f -> "Dim room"
            safe < 250f -> "Indoor"
            safe < 1000f -> "Office"
            safe < 10000f -> "Overcast"
            else -> "Daylight"
        }
    }

    fun formatLux(lux: Float): String {
        val safe = if (lux.isFinite()) lux.coerceAtLeast(0f) else 0f
        return when {
            safe < 10f -> "%.1f".format(safe)
            safe < 1000f -> "%.0f".format(safe)
            safe < 10000f -> "%.1fk".format(safe / 1000f)
            else -> "%.0fk".format(safe / 1000f)
        }
    }
}
