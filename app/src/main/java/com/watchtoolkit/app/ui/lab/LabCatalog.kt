package com.watchtoolkit.app.ui.lab

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.watchtoolkit.app.core.lab.CsvColumn
import com.watchtoolkit.app.core.lab.ExperimentId
import com.watchtoolkit.app.core.lab.LabCategory
import com.watchtoolkit.app.ui.icons.ToolkitIcons
import com.watchtoolkit.app.ui.theme.ToolkitPalette

data class ExperimentMetadata(
    val id: ExperimentId,
    val howToUse: String,
    val staticAccuracyNote: String? = null,
    val csvColumns: List<CsvColumn>,
    val autoStartOnOpen: Boolean = true
)

object LabCatalog {
    fun categoryAccent(category: LabCategory): Color = when (category) {
        LabCategory.RAW_SENSORS -> ToolkitPalette.CompassAccent   // #22D3EE
        LabCategory.ACOUSTICS -> ToolkitPalette.SoundAccent       // #2DD4BF
        LabCategory.EVERYDAY -> ToolkitPalette.BubbleAccent       // #4ADE80
        LabCategory.MECHANICS -> ToolkitPalette.CoinAccent        // #FB923C
        LabCategory.TIMERS -> ToolkitPalette.LuxAccent            // #FBBF24
        LabCategory.TOOLS -> ToolkitPalette.DiceAccent            // #A78BFA
    }

    fun categoryIcon(category: LabCategory): ImageVector = when (category) {
        LabCategory.RAW_SENSORS -> ToolkitIcons.RawSensors
        LabCategory.ACOUSTICS -> ToolkitIcons.SoundMeter
        LabCategory.EVERYDAY -> ToolkitIcons.Everyday
        LabCategory.MECHANICS -> ToolkitIcons.Mechanics
        LabCategory.TIMERS -> ToolkitIcons.Timers
        LabCategory.TOOLS -> ToolkitIcons.LabTools
    }

    private val metadataMap: Map<ExperimentId, ExperimentMetadata> = mapOf(
        ExperimentId.ACCEL_LINEAR to ExperimentMetadata(
            id = ExperimentId.ACCEL_LINEAR,
            howToUse = "Move or shake the watch to measure linear acceleration without gravity. Pause before exporting CSV.",
            staticAccuracyNote = "Uses hardware linear accel when available, or high-pass filtered accel.",
            csvColumns = listOf(
                CsvColumn("ax", "m/s^2"),
                CsvColumn("ay", "m/s^2"),
                CsvColumn("az", "m/s^2"),
                CsvColumn("a_mag", "m/s^2")
            )
        ),
        ExperimentId.ACCEL_WITH_G to ExperimentMetadata(
            id = ExperimentId.ACCEL_WITH_G,
            howToUse = "Rest the watch flat to observe ~9.81 m/s^2 on Z, or move to record total acceleration.",
            csvColumns = listOf(
                CsvColumn("ax", "m/s^2"),
                CsvColumn("ay", "m/s^2"),
                CsvColumn("az", "m/s^2"),
                CsvColumn("a_mag", "m/s^2")
            )
        ),
        ExperimentId.GYROSCOPE to ExperimentMetadata(
            id = ExperimentId.GYROSCOPE,
            howToUse = "Rotate your wrist or spin the watch to record angular velocity in rad/s and deg/s.",
            csvColumns = listOf(
                CsvColumn("wx", "rad/s"),
                CsvColumn("wy", "rad/s"),
                CsvColumn("wz", "rad/s"),
                CsvColumn("w_mag", "rad/s")
            )
        ),
        ExperimentId.LIGHT to ExperimentMetadata(
            id = ExperimentId.LIGHT,
            howToUse = "Point the watch face toward a light source to track illuminance over time in lux.",
            staticAccuracyNote = "Light sensor is on-change and updates only when brightness shifts.",
            csvColumns = listOf(CsvColumn("illuminance", "lx"))
        ),
        ExperimentId.LOCATION_GPS to ExperimentMetadata(
            id = ExperimentId.LOCATION_GPS,
            howToUse = "Use outdoors with clear sky view. Fixes with accuracy worse than 20 m are ignored.",
            staticAccuracyNote = "GPS updates ~1 Hz outdoors; elevation and speed depend on satellite geometry.",
            csvColumns = listOf(
                CsvColumn("speed", "m/s"),
                CsvColumn("altitude", "m"),
                CsvColumn("distance", "m"),
                CsvColumn("accuracy", "m")
            )
        ),
        ExperimentId.MAGNETOMETER to ExperimentMetadata(
            id = ExperimentId.MAGNETOMETER,
            howToUse = "Move near magnets or electronics to measure magnetic flux density in microtesla. Move in a figure-8 if calibration is low.",
            staticAccuracyNote = "Watch case and magnetic straps add local offset.",
            csvColumns = listOf(
                CsvColumn("bx", "uT"),
                CsvColumn("by", "uT"),
                CsvColumn("bz", "uT"),
                CsvColumn("b_mag", "uT")
            )
        ),
        ExperimentId.PRESSURE to ExperimentMetadata(
            id = ExperimentId.PRESSURE,
            howToUse = "Measure barometric pressure in hPa. Tap Set reference at your starting floor to measure relative height change.",
            staticAccuracyNote = "Absolute altitude uses 1013.25 hPa standard pressure and is an estimate.",
            csvColumns = listOf(
                CsvColumn("pressure", "hPa"),
                CsvColumn("rel_altitude", "m"),
                CsvColumn("abs_est", "m")
            )
        ),
        ExperimentId.AUDIO_AMPLITUDE to ExperimentMetadata(
            id = ExperimentId.AUDIO_AMPLITUDE,
            howToUse = "Measures 48 kHz microphone level over time. Audio stays on the watch and pauses Noise Guard while open.",
            staticAccuracyNote = "Uncalibrated dBA is approximate unless calibrated in Hearing Health.",
            csvColumns = listOf(
                CsvColumn("level_dbfs", "dBFS"),
                CsvColumn("approx_dba", "dBA")
            )
        ),
        ExperimentId.AUDIO_SCOPE to ExperimentMetadata(
            id = ExperimentId.AUDIO_SCOPE,
            howToUse = "Speak, whistle, or play a tone to inspect the live 48 kHz time-domain waveform.",
            staticAccuracyNote = "Amplitude normalized to 16-bit full scale (-1.0 to +1.0).",
            csvColumns = listOf(
                CsvColumn("peak_norm", "FS"),
                CsvColumn("rms_norm", "FS")
            )
        ),
        ExperimentId.AUDIO_SPECTRUM to ExperimentMetadata(
            id = ExperimentId.AUDIO_SPECTRUM,
            howToUse = "Play a sound to view the 4096-sample Hann FFT magnitude spectrum and interpolated peak frequency.",
            staticAccuracyNote = "FFT resolution is 11.7 Hz/bin, refined with parabolic interpolation.",
            csvColumns = listOf(
                CsvColumn("peak_hz", "Hz"),
                CsvColumn("peak_db", "dB")
            )
        ),
        ExperimentId.AUDIO_AUTOCORRELATION to ExperimentMetadata(
            id = ExperimentId.AUDIO_AUTOCORRELATION,
            howToUse = "Sing or play a single clean note. YIN autocorrelation estimates pitch in Hz, musical note, and cents.",
            staticAccuracyNote = "Works best on single harmonic tones (50 to 2000 Hz), not chords.",
            csvColumns = listOf(
                CsvColumn("pitch_hz", "Hz"),
                CsvColumn("cents", "cents"),
                CsvColumn("confidence", "0-1")
            )
        ),
        ExperimentId.FREQUENCY_HISTORY to ExperimentMetadata(
            id = ExperimentId.FREQUENCY_HISTORY,
            howToUse = "Track how the dominant acoustic frequency changes over time (for sweeps, sirens, or instruments).",
            staticAccuracyNote = "Uses 4096-sample Hann FFT peak interpolation at 48 kHz.",
            csvColumns = listOf(
                CsvColumn("peak_hz", "Hz"),
                CsvColumn("peak_db", "dB")
            )
        ),
        ExperimentId.TONE_GENERATOR to ExperimentMetadata(
            id = ExperimentId.TONE_GENERATOR,
            howToUse = "Set frequency (20 Hz to 20 kHz) and level, then tap Start. Output fades in and out smoothly to avoid clicks.",
            staticAccuracyNote = "Watch speaker is physically weak below ~200 Hz. Keep volume moderate near ears.",
            csvColumns = listOf(
                CsvColumn("frequency", "Hz"),
                CsvColumn("amplitude", "0-1")
            ),
            autoStartOnOpen = false
        ),
        ExperimentId.ELEVATOR to ExperimentMetadata(
            id = ExperimentId.ELEVATOR,
            howToUse = "Tap Set ref before riding an elevator to track vertical speed, height change, and peak speed.",
            staticAccuracyNote = "Barometer noise floor is ~0.1 m/s; strong drafts or HVAC can shift pressure.",
            csvColumns = listOf(
                CsvColumn("pressure", "hPa"),
                CsvColumn("height", "m"),
                CsvColumn("v_speed", "m/s")
            )
        ),
        ExperimentId.APPLAUSE_METER to ExperimentMetadata(
            id = ExperimentId.APPLAUSE_METER,
            howToUse = "Measure applause. Score combines active clapping duration, clap count, and loudness.",
            staticAccuracyNote = "Uncalibrated MEMS estimate unless mic offset is set in Hearing Health.",
            csvColumns = listOf(
                CsvColumn("level_dbfs", "dBFS"),
                CsvColumn("claps", "count"),
                CsvColumn("score", "pts")
            )
        ),
        ExperimentId.PENDULUM to ExperimentMetadata(
            id = ExperimentId.PENDULUM,
            howToUse = "Set pendulum length L below, suspend or swing the watch smoothly, and let several cycles average T to compute g.",
            staticAccuracyNote = "Measures zero crossings on gyroscope angular velocity with linear interpolation.",
            csvColumns = listOf(
                CsvColumn("omega_proj", "rad/s"),
                CsvColumn("period_avg", "s"),
                CsvColumn("gravity_g", "m/s^2")
            )
        ),
        ExperimentId.SPRING to ExperimentMetadata(
            id = ExperimentId.SPRING,
            howToUse = "Attach watch to an oscillating spring or elastic band along a single axis to measure frequency and period.",
            staticAccuracyNote = "Uses interpolated zero crossings of linear acceleration.",
            csvColumns = listOf(
                CsvColumn("a_proj", "m/s^2"),
                CsvColumn("freq_hz", "Hz"),
                CsvColumn("period_s", "s")
            )
        ),
        ExperimentId.CENTRIPETAL to ExperimentMetadata(
            id = ExperimentId.CENTRIPETAL,
            howToUse = "Spin at different speeds (e.g. rotating chair or turntable) to plot a vs omega^2 and fit radius r from the slope.",
            staticAccuracyNote = "Pairs gyroscope and linear acceleration within 25 ms by SensorEvent.timestamp.",
            csvColumns = listOf(
                CsvColumn("omega_sq", "rad^2/s^2"),
                CsvColumn("a_centripetal", "m/s^2")
            )
        ),
        ExperimentId.ROLL to ExperimentMetadata(
            id = ExperimentId.ROLL,
            howToUse = "Set the wheel or cylinder radius r, attach the watch, and roll without slipping to measure v = omega * r.",
            staticAccuracyNote = "Assumes pure rolling around the watch rotation axis.",
            csvColumns = listOf(
                CsvColumn("omega", "rad/s"),
                CsvColumn("velocity", "m/s"),
                CsvColumn("distance", "m")
            )
        ),
        ExperimentId.COLLISION to ExperimentMetadata(
            id = ExperimentId.COLLISION,
            howToUse = "Drop a ball near the watch on a hard floor. Each bounce sound computes the interval and restitution e = dt2 / dt1.",
            staticAccuracyNote = "Timed strictly from 48 kHz audio sample counts (60 ms lockout).",
            csvColumns = listOf(
                CsvColumn("peak_norm", "FS"),
                CsvColumn("restitution_e", "ratio")
            )
        ),
        ExperimentId.STOPWATCH_ACOUSTIC to ExperimentMetadata(
            id = ExperimentId.STOPWATCH_ACOUSTIC,
            howToUse = "Tap Start to arm. First loud sound starts the timer; second sound stops it, timed by 48 kHz sample counts.",
            staticAccuracyNote = "Sample-count timing (~0.02 ms step at 48 kHz), 200 ms echo lockout.",
            csvColumns = listOf(
                CsvColumn("level_dbfs", "dBFS"),
                CsvColumn("elapsed_timer", "s")
            ),
            autoStartOnOpen = false
        ),
        ExperimentId.STOPWATCH_MOTION to ExperimentMetadata(
            id = ExperimentId.STOPWATCH_MOTION,
            howToUse = "Tap Start to arm. First acceleration impact above threshold starts the timer; second impact stops it.",
            staticAccuracyNote = "Timed by SensorEvent.timestamp with 200 ms lockout.",
            csvColumns = listOf(
                CsvColumn("a_mag", "m/s^2"),
                CsvColumn("elapsed_timer", "s")
            ),
            autoStartOnOpen = false
        ),
        ExperimentId.STOPWATCH_OPTICAL to ExperimentMetadata(
            id = ExperimentId.STOPWATCH_OPTICAL,
            howToUse = "Tap Start to arm. Crossing the lux threshold starts and stops the timer (switch rising/falling edge below).",
            staticAccuracyNote = "Limited by watch light sensor polling rate.",
            csvColumns = listOf(
                CsvColumn("illuminance", "lx"),
                CsvColumn("elapsed_timer", "s")
            ),
            autoStartOnOpen = false
        ),
        ExperimentId.ACCEL_SPECTRUM to ExperimentMetadata(
            id = ExperimentId.ACCEL_SPECTRUM,
            howToUse = "Place watch on a vibrating surface or motor to inspect the acceleration FFT and dominant vibration frequency.",
            staticAccuracyNote = "Detectable frequency is limited to half the measured sample rate (Nyquist).",
            csvColumns = listOf(
                CsvColumn("a_mag", "m/s^2"),
                CsvColumn("peak_hz", "Hz")
            )
        ),
        ExperimentId.MAG_SPECTRUM to ExperimentMetadata(
            id = ExperimentId.MAG_SPECTRUM,
            howToUse = "Hold near AC coils or rotating magnets to compute the magnetic field FFT and peak frequency.",
            staticAccuracyNote = "Frequencies above fs/2 (e.g. 50/60 Hz on 100 Hz sensors) will alias.",
            csvColumns = listOf(
                CsvColumn("b_mag", "uT"),
                CsvColumn("peak_hz", "Hz")
            )
        ),
        ExperimentId.INCLINATION to ExperimentMetadata(
            id = ExperimentId.INCLINATION,
            howToUse = "Measures tilt angle from the gravity vector to 0.1 deg. Place on a reference surface and tap Calibrate flat.",
            staticAccuracyNote = "Uses gravity sensor when present, or low-pass filtered accelerometer.",
            csvColumns = listOf(
                CsvColumn("tilt", "deg"),
                CsvColumn("pitch", "deg"),
                CsvColumn("roll", "deg")
            )
        ),
        ExperimentId.MAGNETIC_RULER to ExperimentMetadata(
            id = ExperimentId.MAGNETIC_RULER,
            howToUse = "Set spacing between identical magnets, then glide the watch steadily past them to count peaks and compute distance and speed.",
            staticAccuracyNote = "Distance = (peaks - 1) * spacing. Speed uses SensorEvent.timestamp between peaks.",
            csvColumns = listOf(
                CsvColumn("b_mag", "uT"),
                CsvColumn("distance", "m"),
                CsvColumn("speed", "m/s")
            )
        )
    )

    fun metadata(id: ExperimentId): ExperimentMetadata = metadataMap.getValue(id)
}
