package com.watchtoolkit.app.core.lab

import com.watchtoolkit.app.core.math.BubbleLevelMath
import com.watchtoolkit.app.core.math.LowPassFilter3Axis
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Tracks a dominant oscillation axis and measures full oscillation period via rising zero-crossings
 * with sub-sample linear interpolation on nanosecond timestamps.
 */
class ZeroCrossingPeriodTracker(
    private val armingThreshold: Float,
    private val minPeriodSec: Double,
    private val maxPeriodSec: Double = 20.0
) {
    private var axisInitialized = false
    private var ux = 0f
    private var uy = 0f
    private var uz = 0f

    private var prevTimeNs = Long.MIN_VALUE
    private var prevValue = 0f
    private var armedNegative = false
    private var lastCrossingNs: Double? = null

    private var periodSumSec = 0.0
    private var cycleCount = 0
    private var latestPeriodSec: Double? = null
    private var latestSignalValue = 0f

    fun reset() {
        axisInitialized = false
        ux = 0f
        uy = 0f
        uz = 0f
        prevTimeNs = Long.MIN_VALUE
        prevValue = 0f
        armedNegative = false
        lastCrossingNs = null
        periodSumSec = 0.0
        cycleCount = 0
        latestPeriodSec = null
        latestSignalValue = 0f
    }

    data class Update(
        val projectedValue: Float,
        val latestPeriodSec: Double?,
        val averagePeriodSec: Double?,
        val frequencyHz: Double?,
        val cycleCount: Int
    )

    fun update(timestampNs: Long, x: Float, y: Float, z: Float): Update {
        if (!axisInitialized) {
            val mag = sqrt(x * x + y * y + z * z)
            if (mag >= armingThreshold) {
                ux = x / mag
                uy = y / mag
                uz = z / mag
                axisInitialized = true
            }
        }

        val value = if (axisInitialized) {
            x * ux + y * uy + z * uz
        } else {
            x
        }
        latestSignalValue = value

        if (value <= -armingThreshold) {
            armedNegative = true
        }

        if (prevTimeNs != Long.MIN_VALUE && timestampNs > prevTimeNs) {
            if (armedNegative && prevValue < 0f && value >= 0f) {
                val dv = (value - prevValue).toDouble()
                val frac = if (abs(dv) > 1e-9) (-prevValue.toDouble() / dv).coerceIn(0.0, 1.0) else 0.0
                val crossingNs = prevTimeNs.toDouble() + frac * (timestampNs - prevTimeNs).toDouble()

                val prevCross = lastCrossingNs
                if (prevCross != null) {
                    val periodSec = (crossingNs - prevCross) / 1_000_000_000.0
                    if (periodSec in minPeriodSec..maxPeriodSec) {
                        latestPeriodSec = periodSec
                        periodSumSec += periodSec
                        cycleCount++
                        lastCrossingNs = crossingNs
                        armedNegative = false
                    } else if (periodSec > maxPeriodSec) {
                        // Restart cycle window after a long pause.
                        lastCrossingNs = crossingNs
                        armedNegative = false
                    }
                } else {
                    lastCrossingNs = crossingNs
                    armedNegative = false
                }
            }
        }

        prevTimeNs = timestampNs
        prevValue = value

        val avgPeriod = if (cycleCount > 0) periodSumSec / cycleCount.toDouble() else null
        val freq = avgPeriod?.takeIf { it > 0.0 }?.let { 1.0 / it }
        return Update(
            projectedValue = latestSignalValue,
            latestPeriodSec = latestPeriodSec,
            averagePeriodSec = avgPeriod,
            frequencyHz = freq,
            cycleCount = cycleCount
        )
    }
}

object PendulumMath {
    /**
     * Computes gravitational acceleration g = 4 * pi^2 * L / T^2.
     */
    fun computeGravityMps2(lengthMeters: Double, periodSeconds: Double): Double? {
        if (!lengthMeters.isFinite() || !periodSeconds.isFinite()) return null
        if (lengthMeters <= 0.0 || periodSeconds <= 0.0) return null
        return 4.0 * PI * PI * lengthMeters / (periodSeconds * periodSeconds)
    }
}

/**
 * Barometric altitude and vertical speed estimator with dt-aware low-pass filtering.
 */
class BarometerElevatorProcessor(
    private val pressureTauSec: Double = 0.45,
    private val velocityTauSec: Double = 0.55
) {
    companion object {
        const val STANDARD_SEA_LEVEL_HPA = 1013.25

        fun altitudeDifferenceMeters(pressureHpa: Double, referenceHpa: Double): Double {
            if (!pressureHpa.isFinite() || !referenceHpa.isFinite() || pressureHpa <= 0.0 || referenceHpa <= 0.0) {
                return 0.0
            }
            return 44_330.0 * (1.0 - (pressureHpa / referenceHpa).pow(1.0 / 5.255))
        }
    }

    private var referencePressureHpa: Double? = null
    private var filteredPressureHpa: Double? = null
    private var lastFilteredAltM = 0.0
    private var lastTimestampNs = Long.MIN_VALUE
    private var smoothedVelocityMps = 0.0
    private var maxAbsSpeedMps = 0.0

    data class Output(
        val pressureHpa: Float,
        val heightChangeM: Float,
        val verticalSpeedMps: Float,
        val maxSpeedMps: Float,
        val absoluteEstimateM: Float
    )

    fun resetAll() {
        referencePressureHpa = null
        filteredPressureHpa = null
        lastFilteredAltM = 0.0
        lastTimestampNs = Long.MIN_VALUE
        smoothedVelocityMps = 0.0
        maxAbsSpeedMps = 0.0
    }

    fun resetReference() {
        val currentP = filteredPressureHpa ?: return
        referencePressureHpa = currentP
        lastFilteredAltM = 0.0
        smoothedVelocityMps = 0.0
    }

    fun update(timestampNs: Long, rawPressureHpa: Float): Output {
        val p = rawPressureHpa.toDouble()
        val prevP = filteredPressureHpa
        val dtSec = if (lastTimestampNs != Long.MIN_VALUE && timestampNs > lastTimestampNs) {
            ((timestampNs - lastTimestampNs) / 1_000_000_000.0).coerceIn(1e-4, 2.0)
        } else {
            0.0
        }

        val smoothedP = if (prevP == null || dtSec <= 0.0) {
            p
        } else {
            val alphaP = dtSec / (pressureTauSec + dtSec)
            prevP + alphaP * (p - prevP)
        }
        filteredPressureHpa = smoothedP

        val refP = referencePressureHpa ?: smoothedP.also { referencePressureHpa = it }
        val altM = altitudeDifferenceMeters(smoothedP, refP)

        if (dtSec > 0.0 && prevP != null) {
            val instVel = (altM - lastFilteredAltM) / dtSec
            val alphaV = dtSec / (velocityTauSec + dtSec)
            smoothedVelocityMps += alphaV * (instVel - smoothedVelocityMps)
            val absVel = abs(smoothedVelocityMps)
            if (absVel > maxAbsSpeedMps) {
                maxAbsSpeedMps = absVel
            }
        }

        lastFilteredAltM = altM
        lastTimestampNs = timestampNs

        val absEstimate = altitudeDifferenceMeters(smoothedP, STANDARD_SEA_LEVEL_HPA)
        return Output(
            pressureHpa = smoothedP.toFloat(),
            heightChangeM = altM.toFloat(),
            verticalSpeedMps = smoothedVelocityMps.toFloat(),
            maxSpeedMps = maxAbsSpeedMps.toFloat(),
            absoluteEstimateM = absEstimate.toFloat()
        )
    }
}

/**
 * Ordinary least squares fit for Centripetal Acceleration: a = r * omega^2 + intercept.
 */
object CentripetalMath {
    data class FitResult(
        val radiusMeters: Float,
        val interceptMps2: Float,
        val rSquared: Float,
        val sampleCount: Int
    )

    fun fitRadius(omegaSquared: FloatArray, accelMps2: FloatArray, count: Int): FitResult? {
        if (count < 5) return null
        var sumX = 0.0
        var sumY = 0.0
        for (i in 0 until count) {
            sumX += omegaSquared[i].toDouble()
            sumY += accelMps2[i].toDouble()
        }
        val meanX = sumX / count
        val meanY = sumY / count

        var sxx = 0.0
        var sxy = 0.0
        var syy = 0.0
        for (i in 0 until count) {
            val dx = omegaSquared[i].toDouble() - meanX
            val dy = accelMps2[i].toDouble() - meanY
            sxx += dx * dx
            sxy += dx * dy
            syy += dy * dy
        }
        if (sxx < 0.05) return null
        val slope = sxy / sxx
        val intercept = meanY - slope * meanX
        val r2 = if (syy > 1e-9) ((sxy * sxy) / (sxx * syy)).coerceIn(0.0, 1.0) else 0.0
        return FitResult(
            radiusMeters = slope.toFloat(),
            interceptMps2 = intercept.toFloat(),
            rSquared = r2.toFloat(),
            sampleCount = count
        )
    }
}

/**
 * Roll velocity & distance integrator from gyroscope and user-supplied radius r.
 */
class RollIntegrators {
    private var lastTimestampNs = Long.MIN_VALUE
    private var distanceMeters = 0.0

    data class Output(
        val speedMps: Float,
        val distanceMeters: Float,
        val omegaRadPerSec: Float
    )

    fun reset() {
        lastTimestampNs = Long.MIN_VALUE
        distanceMeters = 0.0
    }

    fun update(timestampNs: Long, wx: Float, wy: Float, wz: Float, radiusMeters: Float): Output {
        val omega = sqrt(wx * wx + wy * wy + wz * wz)
        val speed = omega * radiusMeters.coerceAtLeast(0f)
        if (lastTimestampNs != Long.MIN_VALUE && timestampNs > lastTimestampNs) {
            val dtSec = ((timestampNs - lastTimestampNs) / 1_000_000_000.0).coerceIn(0.0, 0.5)
            distanceMeters += speed.toDouble() * dtSec
        }
        lastTimestampNs = timestampNs
        return Output(
            speedMps = speed,
            distanceMeters = distanceMeters.toFloat(),
            omegaRadPerSec = omega
        )
    }
}

/**
 * Detects acoustic bounce impacts timed strictly from sample counts and computes restitution e = dt_{k+1} / dt_k.
 */
class CollisionBounceDetector(
    private val sampleRateHz: Int = 48_000,
    private val thresholdNorm: Float = 0.14f,
    private val lockoutSamples: Long = 2_880L // 60 ms at 48 kHz
) {
    private var lastBounceSample = -lockoutSamples
    private val bounceSamples = ArrayList<Long>(32)
    private var latestRestitution: Float? = null
    private var restitutionSum = 0.0
    private var restitutionCount = 0

    data class Output(
        val bounceCount: Int,
        val lastIntervalSec: Float?,
        val latestRestitution: Float?,
        val averageRestitution: Float?,
        val estimatedBounceHeightM: Float?
    )

    fun reset() {
        lastBounceSample = -lockoutSamples
        bounceSamples.clear()
        latestRestitution = null
        restitutionSum = 0.0
        restitutionCount = 0
    }

    fun processBlock(
        pcm: ShortArray,
        count: Int,
        blockStartSample: Long,
        userThresholdNorm: Float = thresholdNorm
    ): Output {
        var peakNorm = 0f
        var peakOffset = 0
        val limit = count.coerceAtMost(pcm.size)
        for (i in 0 until limit) {
            val v = abs(pcm[i].toInt()) / 32768f
            if (v > peakNorm) {
                peakNorm = v
                peakOffset = i
            }
        }
        val peakSample = blockStartSample + peakOffset
        if (peakNorm >= userThresholdNorm && (peakSample - lastBounceSample) >= lockoutSamples) {
            lastBounceSample = peakSample
            bounceSamples.add(peakSample)
            val n = bounceSamples.size
            if (n >= 3) {
                val dtPrev = (bounceSamples[n - 2] - bounceSamples[n - 3]).toDouble() / sampleRateHz
                val dtCurr = (bounceSamples[n - 1] - bounceSamples[n - 2]).toDouble() / sampleRateHz
                if (dtPrev > 0.05 && dtCurr > 0.03) {
                    val e = (dtCurr / dtPrev).coerceIn(0.0, 1.2)
                    latestRestitution = e.toFloat()
                    restitutionSum += e
                    restitutionCount++
                }
            }
        }
        return currentOutput()
    }

    fun currentOutput(): Output {
        val n = bounceSamples.size
        val lastDt = if (n >= 2) {
            (bounceSamples[n - 1] - bounceSamples[n - 2]).toDouble() / sampleRateHz
        } else {
            null
        }
        val heightM = lastDt?.let { (0.125 * 9.80665 * it * it).toFloat() }
        val avgE = if (restitutionCount > 0) (restitutionSum / restitutionCount).toFloat() else null
        return Output(
            bounceCount = n,
            lastIntervalSec = lastDt?.toFloat(),
            latestRestitution = latestRestitution,
            averageRestitution = avgE,
            estimatedBounceHeightM = heightM
        )
    }
}

/**
 * Clap counter and applause scorer combining length and loudness.
 */
class ApplauseAnalyzer {
    private var noiseFloorDbfs = -55f
    private var prevEnvelopeDbfs = -90f
    private var lastClapNs = Long.MIN_VALUE
    private var firstActiveNs: Long? = null
    private var lastActiveNs: Long? = null
    private var clapCount = 0
    private var peakDbfs = -120f
    private var loudnessSumDb = 0.0
    private var loudnessSamples = 0

    data class Output(
        val clapCount: Int,
        val activeDurationSec: Float,
        val currentDbfs: Float,
        val peakDbfs: Float,
        val score: Int
    )

    fun reset() {
        noiseFloorDbfs = -55f
        prevEnvelopeDbfs = -90f
        lastClapNs = Long.MIN_VALUE
        firstActiveNs = null
        lastActiveNs = null
        clapCount = 0
        peakDbfs = -120f
        loudnessSumDb = 0.0
        loudnessSamples = 0
    }

    fun update(timestampNs: Long, chunkDbfs: Float): Output {
        val safeDb = chunkDbfs.coerceIn(-120f, 0f)
        if (safeDb < noiseFloorDbfs + 8f) {
            noiseFloorDbfs += 0.08f * (safeDb - noiseFloorDbfs)
        }
        if (safeDb > peakDbfs) peakDbfs = safeDb

        val aboveFloor = safeDb - noiseFloorDbfs
        val rise = safeDb - prevEnvelopeDbfs
        val minLockoutNs = 90_000_000L // 90 ms minimum gap between claps

        if (aboveFloor >= 12f && rise >= 5f && safeDb >= -38f) {
            if (lastClapNs == Long.MIN_VALUE || (timestampNs - lastClapNs) >= minLockoutNs) {
                clapCount++
                lastClapNs = timestampNs
            }
        }

        if (aboveFloor >= 8f && safeDb >= -42f) {
            if (firstActiveNs == null) firstActiveNs = timestampNs
            lastActiveNs = timestampNs
            loudnessSumDb += (safeDb + 105f).coerceAtLeast(0f).toDouble()
            loudnessSamples++
        }

        prevEnvelopeDbfs = safeDb
        val durationSec = if (firstActiveNs != null && lastActiveNs != null && lastActiveNs!! >= firstActiveNs!!) {
            ((lastActiveNs!! - firstActiveNs!!) / 1_000_000_000.0).toFloat()
        } else {
            0f
        }
        val meanApproxDba = if (loudnessSamples > 0) (loudnessSumDb / loudnessSamples).toFloat() else 0f
        val score = computeScore(clapCount, durationSec, meanApproxDba, peakDbfs)

        return Output(
            clapCount = clapCount,
            activeDurationSec = durationSec,
            currentDbfs = safeDb,
            peakDbfs = peakDbfs,
            score = score
        )
    }

    companion object {
        fun computeScore(
            clapCount: Int,
            activeDurationSec: Float,
            meanApproxDba: Float,
            peakDbfs: Float
        ): Int {
            if (clapCount <= 0 && activeDurationSec <= 0.1f) return 0
            val lengthPoints = min(activeDurationSec * 25f, 400f)
            val loudnessPoints = (((meanApproxDba - 50f).coerceIn(0f, 50f)) / 50f) * 400f
            val peakBonus = (((peakDbfs + 35f).coerceIn(0f, 35f)) / 35f) * 100f
            val clapBonus = min(clapCount * 4f, 100f)
            return (lengthPoints + loudnessPoints + peakBonus + clapBonus).toInt().coerceIn(0, 1000)
        }
    }
}

enum class StopwatchPhase {
    IDLE,
    ARMED,
    RUNNING,
    STOPPED
}

enum class TriggerDirection {
    RISING,
    FALLING
}

/**
 * Shared threshold stopwatch timed strictly from nanosecond sensor/audio timestamps.
 */
class ThresholdStopwatch(
    private val lockoutNs: Long = 200_000_000L
) {
    var phase: StopwatchPhase = StopwatchPhase.IDLE
        private set
    private var startNs = 0L
    private var stopNs = 0L
    private var prevValue: Float? = null
    private var latestTimeNs = 0L

    fun arm() {
        phase = StopwatchPhase.ARMED
        startNs = 0L
        stopNs = 0L
        prevValue = null
        latestTimeNs = 0L
    }

    fun reset() {
        phase = StopwatchPhase.IDLE
        startNs = 0L
        stopNs = 0L
        prevValue = null
        latestTimeNs = 0L
    }

    fun elapsedSeconds(): Double = when (phase) {
        StopwatchPhase.IDLE, StopwatchPhase.ARMED -> 0.0
        StopwatchPhase.RUNNING -> if (latestTimeNs > startNs) (latestTimeNs - startNs) / 1_000_000_000.0 else 0.0
        StopwatchPhase.STOPPED -> if (stopNs > startNs) (stopNs - startNs) / 1_000_000_000.0 else 0.0
    }

    fun update(
        timestampNs: Long,
        value: Float,
        threshold: Float,
        direction: TriggerDirection = TriggerDirection.RISING
    ): StopwatchPhase {
        latestTimeNs = timestampNs
        val prev = prevValue
        val crossed = if (prev == null) {
            if (direction == TriggerDirection.RISING) value >= threshold else value <= threshold
        } else {
            if (direction == TriggerDirection.RISING) {
                prev < threshold && value >= threshold
            } else {
                prev > threshold && value <= threshold
            }
        }
        prevValue = value

        when (phase) {
            StopwatchPhase.ARMED -> if (crossed) {
                startNs = timestampNs
                phase = StopwatchPhase.RUNNING
            }
            StopwatchPhase.RUNNING -> if (crossed && (timestampNs - startNs) >= lockoutNs) {
                stopNs = timestampNs
                phase = StopwatchPhase.STOPPED
            }
            StopwatchPhase.IDLE, StopwatchPhase.STOPPED -> Unit
        }
        return phase
    }
}

/**
 * Peak counter for evenly spaced magnets along a ruler/track.
 */
class MagneticRulerProcessor(
    private val prominenceUt: Float = 20f,
    private val minPeakGapNs: Long = 80_000_000L
) {
    private var baselineUt: Float? = null
    private var peakCount = 0
    private var armedHigh = false
    private var localMaxUt = 0f
    private var localMaxNs = 0L
    private var lastConfirmedNs = Long.MIN_VALUE
    private var speedMps = 0f

    data class Output(
        val peakCount: Int,
        val distanceMeters: Float,
        val speedMps: Float,
        val currentFieldUt: Float
    )

    fun reset() {
        baselineUt = null
        peakCount = 0
        armedHigh = false
        localMaxUt = 0f
        localMaxNs = 0L
        lastConfirmedNs = Long.MIN_VALUE
        speedMps = 0f
    }

    fun update(timestampNs: Long, bx: Float, by: Float, bz: Float, spacingMeters: Float): Output {
        val mag = sqrt(bx * bx + by * by + bz * bz)
        val base = baselineUt ?: mag.also { baselineUt = it }
        if (!armedHigh && mag < base + prominenceUt * 0.5f) {
            baselineUt = base + 0.05f * (mag - base)
        }

        val triggerHigh = (baselineUt ?: base) + prominenceUt
        if (!armedHigh) {
            if (mag >= triggerHigh) {
                armedHigh = true
                localMaxUt = mag
                localMaxNs = timestampNs
            }
        } else {
            if (mag > localMaxUt) {
                localMaxUt = mag
                localMaxNs = timestampNs
            } else if (mag <= localMaxUt - prominenceUt * 0.45f) {
                if (lastConfirmedNs == Long.MIN_VALUE || (localMaxNs - lastConfirmedNs) >= minPeakGapNs) {
                    peakCount++
                    if (lastConfirmedNs != Long.MIN_VALUE && localMaxNs > lastConfirmedNs) {
                        val dtSec = (localMaxNs - lastConfirmedNs) / 1_000_000_000.0
                        if (dtSec > 0.01) {
                            speedMps = (spacingMeters / dtSec).toFloat()
                        }
                    }
                    lastConfirmedNs = localMaxNs
                }
                armedHigh = false
            }
        }

        val dist = ((peakCount - 1).coerceAtLeast(0)) * spacingMeters.coerceAtLeast(0f)
        return Output(
            peakCount = peakCount,
            distanceMeters = dist,
            speedMps = speedMps,
            currentFieldUt = mag
        )
    }
}

object InclinationMath {
    data class Reading(
        val totalAngleDeg: Float,
        val pitchDeg: Float,
        val rollDeg: Float
    )

    fun compute(
        gx: Float,
        gy: Float,
        gz: Float,
        zeroPitchDeg: Float,
        zeroRollDeg: Float
    ): Reading {
        val raw = FloatArray(2)
        BubbleLevelMath.computeRawPitchRoll(gx, gy, gz, raw)
        val pitch = (raw[0] - zeroPitchDeg).coerceIn(-90f, 90f)
        val roll = (raw[1] - zeroRollDeg).coerceIn(-90f, 90f)
        val gNorm = hypot(hypot(gx.toDouble(), gy.toDouble()), gz.toDouble())
        val rawTotal = if (gNorm > 1e-3) {
            acos((gz.toDouble() / gNorm).coerceIn(-1.0, 1.0)) * (180.0 / PI)
        } else {
            0.0
        }
        val calibratedTotal = if (zeroPitchDeg == 0f && zeroRollDeg == 0f) {
            rawTotal.toFloat()
        } else {
            hypot(pitch.toDouble(), roll.toDouble()).toFloat()
        }
        return Reading(
            totalAngleDeg = calibratedTotal,
            pitchDeg = pitch,
            rollDeg = roll
        )
    }
}

/**
 * Helper for gravity fallback when TYPE_LINEAR_ACCELERATION or TYPE_GRAVITY is absent.
 */
class LinearAccelFallbackFilter(alpha: Float = 0.15f) {
    private val lp = LowPassFilter3Axis(alpha)
    private val gravity = FloatArray(3)

    fun reset() = lp.reset()

    fun extractLinear(ax: Float, ay: Float, az: Float, outLinear: FloatArray) {
        lp.filter(ax, ay, az, gravity)
        outLinear[0] = ax - gravity[0]
        outLinear[1] = ay - gravity[1]
        outLinear[2] = az - gravity[2]
    }
}
