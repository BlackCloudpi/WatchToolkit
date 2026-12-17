package com.watchtoolkit.app.core.lab

enum class LabCategory(
    val id: String,
    val title: String,
    val summary: String
) {
    RAW_SENSORS("raw_sensors", "Raw Sensors", "Accel, gyro, light, GPS, mag, baro"),
    ACOUSTICS("acoustics", "Acoustics", "Level, scope, FFT, pitch, tone"),
    EVERYDAY("everyday", "Everyday Life", "Elevator speed and applause meter"),
    MECHANICS("mechanics", "Mechanics", "Pendulum, spring, centripetal, roll, bounce"),
    TIMERS("timers", "Timers", "Acoustic, motion, and optical stopwatches"),
    TOOLS("tools", "Tools", "Vibration FFT, magnetic FFT, tilt, ruler");

    companion object {
        fun fromId(id: String?): LabCategory? = entries.firstOrNull { it.id == id }
    }
}

enum class LabGraphMode {
    TIME_SERIES_1D,
    TIME_SERIES_3D,
    WAVEFORM,
    SPECTRUM,
    XY_SCATTER_FIT
}

data class CsvColumn(
    val name: String,
    val unit: String
)

enum class ExperimentId(
    val routeId: String,
    val category: LabCategory,
    val title: String,
    val shortSubtitle: String,
    val graphMode: LabGraphMode,
    val requiresMic: Boolean = false,
    val requiresFineLocation: Boolean = false,
    val usesToneOutput: Boolean = false,
    val heavyMathOnlyWhileVisible: Boolean = false
) {
    // Raw Sensors (7)
    ACCEL_LINEAR(
        routeId = "lab_accel_linear",
        category = LabCategory.RAW_SENSORS,
        title = "Accel without g",
        shortSubtitle = "Linear acceleration m/s^2",
        graphMode = LabGraphMode.TIME_SERIES_3D
    ),
    ACCEL_WITH_G(
        routeId = "lab_accel_with_g",
        category = LabCategory.RAW_SENSORS,
        title = "Accel with g",
        shortSubtitle = "Total acceleration m/s^2",
        graphMode = LabGraphMode.TIME_SERIES_3D
    ),
    GYROSCOPE(
        routeId = "lab_gyroscope",
        category = LabCategory.RAW_SENSORS,
        title = "Gyroscope",
        shortSubtitle = "Rotation rate rad/s & deg/s",
        graphMode = LabGraphMode.TIME_SERIES_3D
    ),
    LIGHT(
        routeId = "lab_light",
        category = LabCategory.RAW_SENSORS,
        title = "Light",
        shortSubtitle = "Illuminance in lux",
        graphMode = LabGraphMode.TIME_SERIES_1D
    ),
    LOCATION_GPS(
        routeId = "lab_location_gps",
        category = LabCategory.RAW_SENSORS,
        title = "Location (GPS)",
        shortSubtitle = "Speed, altitude, distance",
        graphMode = LabGraphMode.TIME_SERIES_1D,
        requiresFineLocation = true
    ),
    MAGNETOMETER(
        routeId = "lab_magnetometer",
        category = LabCategory.RAW_SENSORS,
        title = "Magnetometer",
        shortSubtitle = "Magnetic flux density uT",
        graphMode = LabGraphMode.TIME_SERIES_3D
    ),
    PRESSURE(
        routeId = "lab_pressure",
        category = LabCategory.RAW_SENSORS,
        title = "Pressure",
        shortSubtitle = "Barometer hPa & rel. height",
        graphMode = LabGraphMode.TIME_SERIES_1D
    ),

    // Acoustics (6)
    AUDIO_AMPLITUDE(
        routeId = "lab_audio_amplitude",
        category = LabCategory.ACOUSTICS,
        title = "Audio Amplitude",
        shortSubtitle = "Sound level over time",
        graphMode = LabGraphMode.TIME_SERIES_1D,
        requiresMic = true
    ),
    AUDIO_SCOPE(
        routeId = "lab_audio_scope",
        category = LabCategory.ACOUSTICS,
        title = "Audio Scope",
        shortSubtitle = "48 kHz waveform",
        graphMode = LabGraphMode.WAVEFORM,
        requiresMic = true
    ),
    AUDIO_SPECTRUM(
        routeId = "lab_audio_spectrum",
        category = LabCategory.ACOUSTICS,
        title = "Audio Spectrum",
        shortSubtitle = "4096-pt Hann FFT & peak Hz",
        graphMode = LabGraphMode.SPECTRUM,
        requiresMic = true,
        heavyMathOnlyWhileVisible = true
    ),
    AUDIO_AUTOCORRELATION(
        routeId = "lab_audio_autocorrelation",
        category = LabCategory.ACOUSTICS,
        title = "Audio Pitch (YIN)",
        shortSubtitle = "Hz, musical note & cents",
        graphMode = LabGraphMode.TIME_SERIES_1D,
        requiresMic = true,
        heavyMathOnlyWhileVisible = true
    ),
    FREQUENCY_HISTORY(
        routeId = "lab_frequency_history",
        category = LabCategory.ACOUSTICS,
        title = "Frequency History",
        shortSubtitle = "Peak Hz over time",
        graphMode = LabGraphMode.TIME_SERIES_1D,
        requiresMic = true,
        heavyMathOnlyWhileVisible = true
    ),
    TONE_GENERATOR(
        routeId = "lab_tone_generator",
        category = LabCategory.ACOUSTICS,
        title = "Tone Generator",
        shortSubtitle = "20 Hz to 20 kHz sine",
        graphMode = LabGraphMode.WAVEFORM,
        usesToneOutput = true
    ),

    // Everyday Life (2)
    ELEVATOR(
        routeId = "lab_elevator",
        category = LabCategory.EVERYDAY,
        title = "Elevator",
        shortSubtitle = "Vertical speed & height",
        graphMode = LabGraphMode.TIME_SERIES_1D
    ),
    APPLAUSE_METER(
        routeId = "lab_applause",
        category = LabCategory.EVERYDAY,
        title = "Applause Meter",
        shortSubtitle = "Claps, loudness & score",
        graphMode = LabGraphMode.TIME_SERIES_1D,
        requiresMic = true
    ),

    // Mechanics (5)
    PENDULUM(
        routeId = "lab_pendulum",
        category = LabCategory.MECHANICS,
        title = "Pendulum",
        shortSubtitle = "Period T & gravity g",
        graphMode = LabGraphMode.TIME_SERIES_1D
    ),
    SPRING(
        routeId = "lab_spring",
        category = LabCategory.MECHANICS,
        title = "Spring",
        shortSubtitle = "Oscillation Hz & period",
        graphMode = LabGraphMode.TIME_SERIES_1D
    ),
    CENTRIPETAL(
        routeId = "lab_centripetal",
        category = LabCategory.MECHANICS,
        title = "Centripetal Accel",
        shortSubtitle = "a vs omega^2 radius fit",
        graphMode = LabGraphMode.XY_SCATTER_FIT
    ),
    ROLL(
        routeId = "lab_roll",
        category = LabCategory.MECHANICS,
        title = "Roll",
        shortSubtitle = "Velocity v = omega * r",
        graphMode = LabGraphMode.TIME_SERIES_1D
    ),
    COLLISION(
        routeId = "lab_collision",
        category = LabCategory.MECHANICS,
        title = "(In)elastic Bounce",
        shortSubtitle = "Restitution e from impacts",
        graphMode = LabGraphMode.TIME_SERIES_1D,
        requiresMic = true
    ),

    // Timers (3)
    STOPWATCH_ACOUSTIC(
        routeId = "lab_stopwatch_acoustic",
        category = LabCategory.TIMERS,
        title = "Acoustic Stopwatch",
        shortSubtitle = "Start/stop on sound threshold",
        graphMode = LabGraphMode.TIME_SERIES_1D,
        requiresMic = true
    ),
    STOPWATCH_MOTION(
        routeId = "lab_stopwatch_motion",
        category = LabCategory.TIMERS,
        title = "Motion Stopwatch",
        shortSubtitle = "Start/stop on accel threshold",
        graphMode = LabGraphMode.TIME_SERIES_1D
    ),
    STOPWATCH_OPTICAL(
        routeId = "lab_stopwatch_optical",
        category = LabCategory.TIMERS,
        title = "Optical Stopwatch",
        shortSubtitle = "Start/stop on light threshold",
        graphMode = LabGraphMode.TIME_SERIES_1D
    ),

    // Tools (4)
    ACCEL_SPECTRUM(
        routeId = "lab_accel_spectrum",
        category = LabCategory.TOOLS,
        title = "Accel Spectrum",
        shortSubtitle = "Vibration FFT & peak Hz",
        graphMode = LabGraphMode.SPECTRUM,
        heavyMathOnlyWhileVisible = true
    ),
    MAG_SPECTRUM(
        routeId = "lab_mag_spectrum",
        category = LabCategory.TOOLS,
        title = "Magnetic Spectrum",
        shortSubtitle = "Magnetic FFT & peak Hz",
        graphMode = LabGraphMode.SPECTRUM,
        heavyMathOnlyWhileVisible = true
    ),
    INCLINATION(
        routeId = "lab_inclination",
        category = LabCategory.TOOLS,
        title = "Inclination",
        shortSubtitle = "Gravity angle to 0.1 deg",
        graphMode = LabGraphMode.TIME_SERIES_1D
    ),
    MAGNETIC_RULER(
        routeId = "lab_magnetic_ruler",
        category = LabCategory.TOOLS,
        title = "Magnetic Ruler",
        shortSubtitle = "Magnet peak spacing distance",
        graphMode = LabGraphMode.TIME_SERIES_1D
    );

    companion object {
        fun fromRoute(routeId: String?): ExperimentId? = entries.firstOrNull { it.routeId == routeId }
        fun byCategory(category: LabCategory): List<ExperimentId> = entries.filter { it.category == category }
    }
}
