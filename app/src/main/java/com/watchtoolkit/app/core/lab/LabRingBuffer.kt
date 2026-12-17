package com.watchtoolkit.app.core.lab

import kotlin.math.max
import kotlin.math.min

/**
 * Fixed-capacity ring buffer for 1 to 3 float series with associated nanosecond timestamps.
 * Allocates zero heap objects after construction.
 */
class FloatSeriesRingBuffer(
    val capacity: Int,
    val axisCount: Int = 1
) {
    init {
        require(capacity > 0) { "capacity must be positive" }
        require(axisCount in 1..3) { "axisCount must be 1..3" }
    }

    private val timestampsNs = LongArray(capacity)
    private val axes = Array(axisCount) { FloatArray(capacity) }
    private var head = 0
    private var count = 0

    @Synchronized
    fun clear() {
        head = 0
        count = 0
    }

    @Synchronized
    fun append(timestampNs: Long, v0: Float, v1: Float = 0f, v2: Float = 0f) {
        timestampsNs[head] = timestampNs
        axes[0][head] = v0
        if (axisCount >= 2) axes[1][head] = v1
        if (axisCount >= 3) axes[2][head] = v2
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    @Synchronized
    fun size(): Int = count

    /**
     * Copies oldest-to-newest points into [outAxes] (and optionally [outTimesNs]).
     * Returns the number of points copied.
     */
    @Synchronized
    fun copyInto(outAxes: Array<FloatArray>, outTimesNs: LongArray? = null): Int {
        val n = min(count, outAxes.firstOrNull()?.size ?: 0)
        if (n <= 0) return 0
        val start = if (count < capacity) 0 else head
        val skip = count - n
        val axesToCopy = min(axisCount, outAxes.size)
        for (i in 0 until n) {
            val idx = (start + skip + i) % capacity
            if (outTimesNs != null && i < outTimesNs.size) {
                outTimesNs[i] = timestampsNs[idx]
            }
            for (a in 0 until axesToCopy) {
                outAxes[a][i] = axes[a][idx]
            }
        }
        return n
    }

    /**
     * Copies the single axis 0 oldest-to-newest into [dest].
     */
    @Synchronized
    fun copyAxis0Into(dest: FloatArray): Int {
        val n = min(count, dest.size)
        if (n <= 0) return 0
        val start = if (count < capacity) 0 else head
        val skip = count - n
        for (i in 0 until n) {
            val idx = (start + skip + i) % capacity
            dest[i] = axes[0][idx]
        }
        return n
    }
}

/**
 * Fixed-capacity XY buffer for scatter plots such as Centripetal Acceleration (a vs omega^2).
 */
class XyScatterBuffer(val capacity: Int) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val xs = FloatArray(capacity)
    private val ys = FloatArray(capacity)
    private var head = 0
    private var count = 0

    @Synchronized
    fun clear() {
        head = 0
        count = 0
    }

    @Synchronized
    fun append(x: Float, y: Float) {
        if (!x.isFinite() || !y.isFinite()) return
        xs[head] = x
        ys[head] = y
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    @Synchronized
    fun copyInto(outX: FloatArray, outY: FloatArray): Int {
        val n = min(count, min(outX.size, outY.size))
        if (n <= 0) return 0
        val start = if (count < capacity) 0 else head
        val skip = count - n
        for (i in 0 until n) {
            val idx = (start + skip + i) % capacity
            outX[i] = xs[idx]
            outY[i] = ys[idx]
        }
        return n
    }
}

/**
 * Measures real sample rate solely from nanosecond timestamps (SensorEvent.timestamp or audio sample counts).
 */
class SampleRateTracker(windowSize: Int = 32) {
    private val deltasNs = LongArray(windowSize)
    private var head = 0
    private var count = 0
    private var deltaSumNs = 0L
    private var lastTimestampNs = Long.MIN_VALUE

    fun reset() {
        head = 0
        count = 0
        deltaSumNs = 0L
        lastTimestampNs = Long.MIN_VALUE
    }

    /**
     * Records a timestamp in nanoseconds and returns the measured sample rate in Hz (0f until 2+ samples).
     */
    fun recordTimestampNs(timestampNs: Long): Float {
        if (lastTimestampNs != Long.MIN_VALUE) {
            val dt = timestampNs - lastTimestampNs
            if (dt > 0L) {
                if (count == deltasNs.size) {
                    deltaSumNs -= deltasNs[head]
                } else {
                    count++
                }
                deltasNs[head] = dt
                deltaSumNs += dt
                head = (head + 1) % deltasNs.size
            }
        }
        lastTimestampNs = timestampNs
        return currentRateHz()
    }

    fun currentRateHz(): Float {
        if (count <= 0 || deltaSumNs <= 0L) return 0f
        val meanDtNs = deltaSumNs.toDouble() / count.toDouble()
        return (1_000_000_000.0 / max(meanDtNs, 1.0)).toFloat()
    }

    fun timingResolutionMs(): Float {
        val hz = currentRateHz()
        return if (hz > 0f) 1_000f / hz else 0f
    }
}

/**
 * Bounded session sample recorder for CSV export without unbounded heap growth.
 */
class LabSessionRecorder(
    val axisCount: Int,
    val maxRows: Int = 20_000
) {
    init {
        require(axisCount in 1..4) { "axisCount must be 1..4" }
        require(maxRows > 0) { "maxRows must be positive" }
    }

    private val timestampsNs = LongArray(maxRows)
    private val columns = Array(axisCount) { FloatArray(maxRows) }
    private var head = 0
    private var count = 0
    private var firstTimestampNs: Long? = null

    @Synchronized
    fun clear() {
        head = 0
        count = 0
        firstTimestampNs = null
    }

    @Synchronized
    fun record(timestampNs: Long, v0: Float, v1: Float = 0f, v2: Float = 0f, v3: Float = 0f) {
        if (firstTimestampNs == null) firstTimestampNs = timestampNs
        timestampsNs[head] = timestampNs
        columns[0][head] = v0
        if (axisCount >= 2) columns[1][head] = v1
        if (axisCount >= 3) columns[2][head] = v2
        if (axisCount >= 4) columns[3][head] = v3
        head = (head + 1) % maxRows
        if (count < maxRows) count++
    }

    @Synchronized
    fun size(): Int = count

    data class Snapshot(
        val rowCount: Int,
        val startTimestampNs: Long,
        val timestampsNs: LongArray,
        val values: Array<FloatArray>
    )

    @Synchronized
    fun snapshot(): Snapshot {
        val n = count
        val outTimes = LongArray(n)
        val outValues = Array(axisCount) { FloatArray(n) }
        val start = if (n < maxRows) 0 else head
        for (i in 0 until n) {
            val idx = (start + i) % maxRows
            outTimes[i] = timestampsNs[idx]
            for (c in 0 until axisCount) {
                outValues[c][i] = columns[c][idx]
            }
        }
        return Snapshot(
            rowCount = n,
            startTimestampNs = firstTimestampNs ?: if (n > 0) outTimes[0] else 0L,
            timestampsNs = outTimes,
            values = outValues
        )
    }
}
