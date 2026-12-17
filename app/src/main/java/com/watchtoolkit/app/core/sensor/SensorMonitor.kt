package com.watchtoolkit.app.core.sensor

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.watchtoolkit.app.core.lab.ExperimentId
import com.watchtoolkit.app.core.lab.LinearAccelFallbackFilter
import com.watchtoolkit.app.core.math.BubbleLevelMath
import com.watchtoolkit.app.core.math.BubbleReading
import com.watchtoolkit.app.core.math.CircularAngleSmoother
import com.watchtoolkit.app.core.math.CompassMath
import com.watchtoolkit.app.core.math.LowPassFilter3Axis
import com.watchtoolkit.app.core.math.LuxClassifier
import com.watchtoolkit.app.core.math.LuxSmoother
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.PI

enum class CompassSource {
    ROTATION_VECTOR,
    ACCEL_MAG_FALLBACK,
    NONE
}

enum class BubbleSource {
    GRAVITY,
    ACCEL_LOW_PASS,
    NONE
}

data class CompassReading(
    val degrees: Float,
    val cardinal: String,
    val isTrueNorth: Boolean,
    val needsCalibration: Boolean,
    val source: CompassSource,
    val locationUnavailableForTrueNorth: Boolean = false
)

sealed interface SensorUiState<out T> {
    data object Waiting : SensorUiState<Nothing>
    data object NoSensor : SensorUiState<Nothing>
    data class Active<T>(val data: T) : SensorUiState<T>
}

data class SensorHardwareInfo(
    val name: String,
    val vendor: String,
    val minDelayUs: Int,
    val maxDelayUs: Int,
    val maxRange: Float,
    val isOnChange: Boolean
) {
    val maxRateHz: Float
        get() = if (minDelayUs > 0) 1_000_000f / minDelayUs.toFloat() else 0f

    val minIntervalMs: Float
        get() = if (minDelayUs > 0) minDelayUs / 1_000f else 0f

    fun summaryString(): String = buildString {
        append(name)
        if (vendor.isNotBlank()) append(" (").append(vendor).append(')')
        if (minDelayUs > 0) {
            append(" | max ")
            append(String.format(java.util.Locale.US, "%.1f", maxRateHz))
            append(" Hz")
        }
        if (isOnChange) append(" | on-change")
    }
}

data class LabSensorSample(
    val timestampNs: Long,
    val x: Float,
    val y: Float,
    val z: Float,
    val accuracy: Int
)

sealed interface LabSensorStreamEvent {
    data object NoSensor : LabSensorStreamEvent
    data class Sample(
        val sample: LabSensorSample,
        val info: SensorHardwareInfo
    ) : LabSensorStreamEvent
    data class AccuracyChanged(val accuracy: Int) : LabSensorStreamEvent
}

sealed interface LabDualSensorEvent {
    data object NoSensor : LabDualSensorEvent
    data class Sample(
        val timestampNs: Long,
        val primaryX: Float,
        val primaryY: Float,
        val primaryZ: Float,
        val secondaryX: Float,
        val secondaryY: Float,
        val secondaryZ: Float
    ) : LabDualSensorEvent
}

sealed interface GpsLabEvent {
    data object NoHardware : GpsLabEvent
    data object PermissionDenied : GpsLabEvent
    data object ProviderDisabled : GpsLabEvent
    data class IgnoredWeakFix(val accuracyMeters: Float) : GpsLabEvent
    data class ValidFix(
        val timestampNs: Long,
        val latitude: Double,
        val longitude: Double,
        val altitudeMeters: Double?,
        val speedMps: Float?,
        val accuracyMeters: Float
    ) : GpsLabEvent
}

class ToolkitSensorRepository(private val context: Context) {
    private val sensorManager: SensorManager? by lazy(LazyThreadSafetyMode.NONE) {
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    }
    private val powerManager: PowerManager? by lazy(LazyThreadSafetyMode.NONE) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    private val locationManager: LocationManager? by lazy(LazyThreadSafetyMode.NONE) {
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    }

    fun hasCompassSensor(): Boolean {
        val sm = sensorManager ?: return false
        return sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null ||
            (sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null &&
                sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null)
    }

    fun hasBubbleSensor(): Boolean {
        val sm = sensorManager ?: return false
        return sm.getDefaultSensor(Sensor.TYPE_GRAVITY) != null ||
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
    }

    fun hasLightSensor(): Boolean {
        val sm = sensorManager ?: return false
        return sm.getDefaultSensor(Sensor.TYPE_LIGHT) != null
    }

    fun hasAccelerometer(): Boolean =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

    fun hasLinearAccelerationOrAccel(): Boolean {
        val sm = sensorManager ?: return false
        return sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null ||
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
    }

    fun hasGyroscope(): Boolean =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null

    fun hasMagnetometer(): Boolean =
        sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null

    fun hasPressureSensor(): Boolean =
        sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE) != null

    fun hasGpsHardware(): Boolean {
        val pm = context.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS) &&
            locationManager?.allProviders?.contains(LocationManager.GPS_PROVIDER) == true
    }

    fun hasMicrophone(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)

    fun hasAudioOutput(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_AUDIO_OUTPUT)

    fun isExperimentSupported(id: ExperimentId): Boolean = when (id) {
        ExperimentId.ACCEL_LINEAR,
        ExperimentId.SPRING,
        ExperimentId.STOPWATCH_MOTION,
        ExperimentId.ACCEL_SPECTRUM -> hasLinearAccelerationOrAccel()
        ExperimentId.ACCEL_WITH_G -> hasAccelerometer()
        ExperimentId.GYROSCOPE,
        ExperimentId.PENDULUM,
        ExperimentId.ROLL -> hasGyroscope()
        ExperimentId.CENTRIPETAL -> hasGyroscope() && hasLinearAccelerationOrAccel()
        ExperimentId.LIGHT,
        ExperimentId.STOPWATCH_OPTICAL -> hasLightSensor()
        ExperimentId.LOCATION_GPS -> hasGpsHardware()
        ExperimentId.MAGNETOMETER,
        ExperimentId.MAG_SPECTRUM,
        ExperimentId.MAGNETIC_RULER -> hasMagnetometer()
        ExperimentId.PRESSURE,
        ExperimentId.ELEVATOR -> hasPressureSensor()
        ExperimentId.INCLINATION -> hasBubbleSensor()
        ExperimentId.TONE_GENERATOR -> hasAudioOutput()
        ExperimentId.AUDIO_AMPLITUDE,
        ExperimentId.AUDIO_SCOPE,
        ExperimentId.AUDIO_SPECTRUM,
        ExperimentId.AUDIO_AUTOCORRELATION,
        ExperimentId.FREQUENCY_HISTORY,
        ExperimentId.APPLAUSE_METER,
        ExperimentId.COLLISION,
        ExperimentId.STOPWATCH_ACOUSTIC -> hasMicrophone()
    }

    fun sensorHardwareInfo(sensorType: Int): SensorHardwareInfo? {
        val sensor = sensorManager?.getDefaultSensor(sensorType) ?: return null
        return SensorHardwareInfo(
            name = sensor.name,
            vendor = sensor.vendor,
            minDelayUs = sensor.minDelay,
            maxDelayUs = sensor.maxDelay,
            maxRange = sensor.maximumRange,
            isOnChange = sensor.reportingMode == Sensor.REPORTING_MODE_ON_CHANGE
        )
    }

    fun observeSensorStream(
        sensorType: Int,
        samplingUs: Int,
        isAmbient: () -> Boolean,
        fallbackLinearAccel: Boolean = false,
        fallbackGravityFromAccel: Boolean = false
    ): Flow<LabSensorStreamEvent> = callbackFlow {
        val sm = sensorManager
        if (sm == null) {
            trySend(LabSensorStreamEvent.NoSensor)
            awaitClose { }
            return@callbackFlow
        }

        val direct = sm.getDefaultSensor(sensorType)
        val usingLinearFallback = direct == null && fallbackLinearAccel
        val usingGravityFallback = direct == null && fallbackGravityFromAccel
        val targetSensor = direct ?: if (usingLinearFallback || usingGravityFallback) {
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        } else {
            null
        }

        if (targetSensor == null) {
            trySend(LabSensorStreamEvent.NoSensor)
            awaitClose { }
            return@callbackFlow
        }

        val info = SensorHardwareInfo(
            name = targetSensor.name + when {
                usingLinearFallback -> " (HP fallback)"
                usingGravityFallback -> " (LP fallback)"
                else -> ""
            },
            vendor = targetSensor.vendor,
            minDelayUs = targetSensor.minDelay,
            maxDelayUs = targetSensor.maxDelay,
            maxRange = targetSensor.maximumRange,
            isOnChange = targetSensor.reportingMode == Sensor.REPORTING_MODE_ON_CHANGE
        )
        val linearFilter = if (usingLinearFallback) LinearAccelFallbackFilter() else null
        val gravityFilter = if (usingGravityFallback) LowPassFilter3Axis(alpha = 0.18f) else null
        val outVec = FloatArray(3)
        var lastAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
        var lastAmbientEmitNs = 0L

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (isAmbient() && lastAmbientEmitNs != 0L && (event.timestamp - lastAmbientEmitNs) < 1_000_000_000L) {
                    return
                }
                if (isAmbient()) {
                    lastAmbientEmitNs = event.timestamp
                } else {
                    lastAmbientEmitNs = 0L
                }

                val vx = event.values.getOrElse(0) { 0f }
                val vy = event.values.getOrElse(1) { 0f }
                val vz = event.values.getOrElse(2) { 0f }
                when {
                    linearFilter != null -> linearFilter.extractLinear(vx, vy, vz, outVec)
                    gravityFilter != null -> gravityFilter.filter(vx, vy, vz, outVec)
                    else -> {
                        outVec[0] = vx
                        outVec[1] = vy
                        outVec[2] = vz
                    }
                }
                trySend(
                    LabSensorStreamEvent.Sample(
                        sample = LabSensorSample(
                            timestampNs = event.timestamp,
                            x = outVec[0],
                            y = outVec[1],
                            z = outVec[2],
                            accuracy = lastAccuracy
                        ),
                        info = info
                    )
                )
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
                lastAccuracy = accuracy
                trySend(LabSensorStreamEvent.AccuracyChanged(accuracy))
            }
        }

        var registered = false
        fun register() {
            if (registered) return
            linearFilter?.reset()
            gravityFilter?.reset()
            sm.registerListener(listener, targetSensor, samplingUs)
            registered = true
        }

        fun unregister() {
            if (!registered) return
            sm.unregisterListener(listener)
            registered = false
        }

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> unregister()
                    Intent.ACTION_SCREEN_ON -> register()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        if (powerManager?.isInteractive != false) {
            register()
        }

        awaitClose {
            unregister()
            runCatching { context.unregisterReceiver(screenReceiver) }
        }
    }

    /**
     * Pairs Gyroscope (primary) with Linear Acceleration (or filtered Accelerometer fallback)
     * by matching updates within 25 ms using SensorEvent.timestamp.
     */
    fun observeGyroAndLinearAccel(
        samplingUs: Int,
        isAmbient: () -> Boolean
    ): Flow<LabDualSensorEvent> = callbackFlow {
        val sm = sensorManager
        val gyro = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val linDirect = sm?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val accelFallback = if (linDirect == null) sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        val accelSensor = linDirect ?: accelFallback

        if (sm == null || gyro == null || accelSensor == null) {
            trySend(LabDualSensorEvent.NoSensor)
            awaitClose { }
            return@callbackFlow
        }

        val linFilter = if (linDirect == null) LinearAccelFallbackFilter() else null
        val latestAccel = FloatArray(3)
        var latestAccelNs = 0L
        var lastEmitNs = 0L

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_LINEAR_ACCELERATION -> {
                        latestAccel[0] = event.values[0]
                        latestAccel[1] = event.values[1]
                        latestAccel[2] = event.values[2]
                        latestAccelNs = event.timestamp
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        linFilter?.extractLinear(
                            event.values[0],
                            event.values[1],
                            event.values[2],
                            latestAccel
                        )
                        latestAccelNs = event.timestamp
                    }
                    Sensor.TYPE_GYROSCOPE -> {
                        if (latestAccelNs == 0L) return
                        if (kotlin.math.abs(event.timestamp - latestAccelNs) > 25_000_000L) return
                        if (isAmbient() && lastEmitNs != 0L && (event.timestamp - lastEmitNs) < 1_000_000_000L) {
                            return
                        }
                        lastEmitNs = if (isAmbient()) event.timestamp else 0L
                        trySend(
                            LabDualSensorEvent.Sample(
                                timestampNs = event.timestamp,
                                primaryX = event.values[0],
                                primaryY = event.values[1],
                                primaryZ = event.values[2],
                                secondaryX = latestAccel[0],
                                secondaryY = latestAccel[1],
                                secondaryZ = latestAccel[2]
                            )
                        )
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }

        var registered = false
        fun register() {
            if (registered) return
            linFilter?.reset()
            sm.registerListener(listener, accelSensor, samplingUs)
            sm.registerListener(listener, gyro, samplingUs)
            registered = true
        }

        fun unregister() {
            if (!registered) return
            sm.unregisterListener(listener)
            registered = false
        }

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> unregister()
                    Intent.ACTION_SCREEN_ON -> register()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        if (powerManager?.isInteractive != false) {
            register()
        }

        awaitClose {
            unregister()
            runCatching { context.unregisterReceiver(screenReceiver) }
        }
    }

    @SuppressLint("MissingPermission")
    fun observeGpsLocation(
        minTimeMs: Long = 1_000L,
        maxAccuracyMeters: Float = 20f
    ): Flow<GpsLabEvent> = callbackFlow {
        if (!hasGpsHardware()) {
            trySend(GpsLabEvent.NoHardware)
            awaitClose { }
            return@callbackFlow
        }
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine) {
            trySend(GpsLabEvent.PermissionDenied)
            awaitClose { }
            return@callbackFlow
        }
        val lm = locationManager
        if (lm == null) {
            trySend(GpsLabEvent.NoHardware)
            awaitClose { }
            return@callbackFlow
        }
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            trySend(GpsLabEvent.ProviderDisabled)
        }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (!location.hasAccuracy() || location.accuracy > maxAccuracyMeters) {
                    trySend(
                        GpsLabEvent.IgnoredWeakFix(
                            if (location.hasAccuracy()) location.accuracy else Float.POSITIVE_INFINITY
                        )
                    )
                    return
                }
                val tsNs = location.elapsedRealtimeNanos.takeIf { it > 0L }
                    ?: (SystemClock.elapsedRealtimeNanos())
                trySend(
                    GpsLabEvent.ValidFix(
                        timestampNs = tsNs,
                        latitude = location.latitude,
                        longitude = location.longitude,
                        altitudeMeters = if (location.hasAltitude()) location.altitude else null,
                        speedMps = if (location.hasSpeed()) location.speed else null,
                        accuracyMeters = location.accuracy
                    )
                )
            }

            override fun onProviderDisabled(provider: String) {
                trySend(GpsLabEvent.ProviderDisabled)
            }

            @Deprecated("Deprecated in Android API")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }

        var registered = false
        fun register() {
            if (registered) return
            runCatching {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    minTimeMs,
                    0f,
                    listener,
                    Looper.getMainLooper()
                )
                registered = true
            }
        }

        fun unregister() {
            if (!registered) return
            runCatching { lm.removeUpdates(listener) }
            registered = false
        }

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> unregister()
                    Intent.ACTION_SCREEN_ON -> register()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        if (powerManager?.isInteractive != false) {
            register()
        }

        awaitClose {
            unregister()
            runCatching { context.unregisterReceiver(screenReceiver) }
        }
    }

    /**
     * Streams compass heading updates while screen is interactive.
     * Unregisters sensors immediately on screen-off or flow cancellation (onPause).
     */
    fun observeCompass(
        useTrueNorth: Boolean,
        isAmbient: () -> Boolean
    ): Flow<SensorUiState<CompassReading>> = callbackFlow {
        val sm = sensorManager
        if (sm == null) {
            trySend(SensorUiState.NoSensor)
            awaitClose { }
            return@callbackFlow
        }

        val rotationVector = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        val source = when {
            rotationVector != null -> CompassSource.ROTATION_VECTOR
            accel != null && mag != null -> CompassSource.ACCEL_MAG_FALLBACK
            else -> CompassSource.NONE
        }

        if (source == CompassSource.NONE) {
            trySend(SensorUiState.NoSensor)
            awaitClose { }
            return@callbackFlow
        }

        // Pre-allocated arrays reused across every sensor callback (zero allocations in sensor loop).
        val rotationMatrix = FloatArray(9)
        val orientationAngles = FloatArray(3)
        val lastAccel = FloatArray(3)
        val lastMag = FloatArray(3)
        var hasAccel = false
        var hasMag = false
        var accuracyLow = false
        var lastDisplayedDegrees: Float? = null
        var lastEmitTimeMs = 0L
        val smoother = CircularAngleSmoother(windowSize = 8)

        val declinationInfo = if (useTrueNorth) resolveDeclinationDegrees() else null
        val declinationDeg = declinationInfo ?: 0f
        val trueNorthActive = useTrueNorth && declinationInfo != null
        val locationUnavailable = useTrueNorth && declinationInfo == null

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rawAzimuthDeg: Float
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        rawAzimuthDeg = (orientationAngles[0] * (180.0 / PI)).toFloat()
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        System.arraycopy(event.values, 0, lastAccel, 0, 3)
                        hasAccel = true
                        if (!hasMag) return
                        if (!SensorManager.getRotationMatrix(rotationMatrix, null, lastAccel, lastMag)) return
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        rawAzimuthDeg = (orientationAngles[0] * (180.0 / PI)).toFloat()
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        System.arraycopy(event.values, 0, lastMag, 0, 3)
                        hasMag = true
                        if (!hasAccel) return
                        if (!SensorManager.getRotationMatrix(rotationMatrix, null, lastAccel, lastMag)) return
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        rawAzimuthDeg = (orientationAngles[0] * (180.0 / PI)).toFloat()
                    }
                    else -> return
                }

                val nowMs = SystemClock.elapsedRealtime()
                if (isAmbient() && (nowMs - lastEmitTimeMs) < 1_000L) {
                    return
                }

                val adjusted = CompassMath.normalizeDegrees(rawAzimuthDeg + declinationDeg)
                val smoothed = smoother.addSample(adjusted)
                if (!CompassMath.shouldUpdateDisplay(lastDisplayedDegrees, smoothed, 0.5f)) {
                    return
                }

                lastDisplayedDegrees = smoothed
                lastEmitTimeMs = nowMs
                trySend(
                    SensorUiState.Active(
                        CompassReading(
                            degrees = smoothed,
                            cardinal = CompassMath.cardinalDirection(smoothed),
                            isTrueNorth = trueNorthActive,
                            needsCalibration = accuracyLow,
                            source = source,
                            locationUnavailableForTrueNorth = locationUnavailable
                        )
                    )
                )
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
                if (sensor.type == Sensor.TYPE_ROTATION_VECTOR ||
                    sensor.type == Sensor.TYPE_MAGNETIC_FIELD
                ) {
                    val isLow = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
                        accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
                    if (isLow != accuracyLow) {
                        accuracyLow = isLow
                        val deg = lastDisplayedDegrees ?: return
                        trySend(
                            SensorUiState.Active(
                                CompassReading(
                                    degrees = deg,
                                    cardinal = CompassMath.cardinalDirection(deg),
                                    isTrueNorth = trueNorthActive,
                                    needsCalibration = accuracyLow,
                                    source = source,
                                    locationUnavailableForTrueNorth = locationUnavailable
                                )
                            )
                        )
                    }
                }
            }
        }

        val samplingUs = 50_000 // 20 Hz keeps compass fluid without high drain.
        var registered = false

        fun registerSensors() {
            if (registered) return
            smoother.reset()
            if (source == CompassSource.ROTATION_VECTOR && rotationVector != null) {
                sm.registerListener(listener, rotationVector, samplingUs)
            } else if (accel != null && mag != null) {
                sm.registerListener(listener, accel, samplingUs)
                sm.registerListener(listener, mag, samplingUs)
            }
            registered = true
        }

        fun unregisterSensors() {
            if (!registered) return
            sm.unregisterListener(listener)
            registered = false
        }

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> unregisterSensors()
                    Intent.ACTION_SCREEN_ON -> registerSensors()
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        if (powerManager?.isInteractive != false) {
            registerSensors()
        }

        awaitClose {
            unregisterSensors()
            runCatching { context.unregisterReceiver(screenReceiver) }
        }
    }

    /**
     * Streams gravity pitch/roll updates while screen is interactive.
     */
    fun observeBubbleLevel(
        zeroPitchDegProvider: () -> Float,
        zeroRollDegProvider: () -> Float,
        isAmbient: () -> Boolean
    ): Flow<SensorUiState<BubbleReading>> = callbackFlow {
        val sm = sensorManager
        if (sm == null) {
            trySend(SensorUiState.NoSensor)
            awaitClose { }
            return@callbackFlow
        }

        val gravity = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val source = when {
            gravity != null -> BubbleSource.GRAVITY
            accel != null -> BubbleSource.ACCEL_LOW_PASS
            else -> BubbleSource.NONE
        }

        if (source == BubbleSource.NONE) {
            trySend(SensorUiState.NoSensor)
            awaitClose { }
            return@callbackFlow
        }

        val lowPass = LowPassFilter3Axis(alpha = 0.18f)
        val filteredGravity = FloatArray(3)
        val rawPitchRoll = FloatArray(2)
        var lastEmitTimeMs = 0L
        var lastEmittedPitch = Float.NaN
        var lastEmittedRoll = Float.NaN

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val nowMs = SystemClock.elapsedRealtime()
                val minIntervalMs = if (isAmbient()) 1_000L else 33L
                if (lastEmitTimeMs != 0L && (nowMs - lastEmitTimeMs) < minIntervalMs) {
                    return
                }

                val gx: Float
                val gy: Float
                val gz: Float
                if (event.sensor.type == Sensor.TYPE_GRAVITY) {
                    gx = event.values[0]
                    gy = event.values[1]
                    gz = event.values[2]
                } else {
                    lowPass.filter(event.values[0], event.values[1], event.values[2], filteredGravity)
                    gx = filteredGravity[0]
                    gy = filteredGravity[1]
                    gz = filteredGravity[2]
                }

                BubbleLevelMath.computeRawPitchRoll(gx, gy, gz, rawPitchRoll)
                val reading = BubbleLevelMath.applyCalibration(
                    rawPitchDeg = rawPitchRoll[0],
                    rawRollDeg = rawPitchRoll[1],
                    zeroPitchDeg = zeroPitchDegProvider(),
                    zeroRollDeg = zeroRollDegProvider()
                )
                if (!lastEmittedPitch.isNaN() &&
                    kotlin.math.abs(reading.calibratedPitchDeg - lastEmittedPitch) < 0.1f &&
                    kotlin.math.abs(reading.calibratedRollDeg - lastEmittedRoll) < 0.1f
                ) {
                    return
                }
                lastEmittedPitch = reading.calibratedPitchDeg
                lastEmittedRoll = reading.calibratedRollDeg
                lastEmitTimeMs = nowMs
                trySend(SensorUiState.Active(reading))
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }

        val samplingUs = 50_000
        var registered = false

        fun registerSensors() {
            if (registered) return
            lowPass.reset()
            val target = if (source == BubbleSource.GRAVITY) gravity else accel
            if (target != null) {
                sm.registerListener(listener, target, samplingUs)
                registered = true
            }
        }

        fun unregisterSensors() {
            if (!registered) return
            sm.unregisterListener(listener)
            registered = false
        }

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> unregisterSensors()
                    Intent.ACTION_SCREEN_ON -> registerSensors()
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        if (powerManager?.isInteractive != false) {
            registerSensors()
        }

        awaitClose {
            unregisterSensors()
            runCatching { context.unregisterReceiver(screenReceiver) }
        }
    }

    /**
     * Streams smoothed ambient light readings while screen is interactive.
     */
    fun observeLux(
        isAmbient: () -> Boolean
    ): Flow<SensorUiState<Pair<Float, String>>> = callbackFlow {
        val sm = sensorManager
        val light = sm?.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (sm == null || light == null) {
            trySend(SensorUiState.NoSensor)
            awaitClose { }
            return@callbackFlow
        }

        val smoother = LuxSmoother(alpha = 0.25f)
        var lastEmitTimeMs = 0L
        var lastEmittedLux = Float.NaN

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val nowMs = SystemClock.elapsedRealtime()
                val minIntervalMs = if (isAmbient()) 1_000L else 33L
                if (lastEmitTimeMs != 0L && (nowMs - lastEmitTimeMs) < minIntervalMs) {
                    return
                }
                val smoothed = smoother.addSample(event.values[0])
                if (!lastEmittedLux.isNaN() && kotlin.math.abs(smoothed - lastEmittedLux) < 0.1f) {
                    return
                }
                lastEmittedLux = smoothed
                lastEmitTimeMs = nowMs
                trySend(SensorUiState.Active(smoothed to LuxClassifier.referenceLabel(smoothed)))
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }

        var registered = false
        val samplingUs = SensorManager.SENSOR_DELAY_NORMAL

        fun registerSensors() {
            if (registered) return
            smoother.reset()
            sm.registerListener(listener, light, samplingUs)
            registered = true
        }

        fun unregisterSensors() {
            if (!registered) return
            sm.unregisterListener(listener)
            registered = false
        }

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> unregisterSensors()
                    Intent.ACTION_SCREEN_ON -> registerSensors()
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        if (powerManager?.isInteractive != false) {
            registerSensors()
        }

        awaitClose {
            unregisterSensors()
            runCatching { context.unregisterReceiver(screenReceiver) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun resolveDeclinationDegrees(): Float? {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) return null
        val lm = locationManager ?: return null

        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var bestLocation: Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (bestLocation == null || loc.time > bestLocation.time) {
                bestLocation = loc
            }
        }
        val loc = bestLocation ?: return null
        val field = GeomagneticField(
            loc.latitude.toFloat(),
            loc.longitude.toFloat(),
            loc.altitude.toFloat(),
            System.currentTimeMillis()
        )
        return field.declination
    }
}
