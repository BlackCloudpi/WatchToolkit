package com.watchtoolkit.app.core.lab

import com.watchtoolkit.app.ui.lab.LabCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class Stage3PhysicsLabTest {

    @Test
    fun all27ExperimentsRegisteredWithMetadataAndValidCategories() {
        assertEquals(27, ExperimentId.entries.size)
        assertEquals(7, ExperimentId.byCategory(LabCategory.RAW_SENSORS).size)
        assertEquals(6, ExperimentId.byCategory(LabCategory.ACOUSTICS).size)
        assertEquals(2, ExperimentId.byCategory(LabCategory.EVERYDAY).size)
        assertEquals(5, ExperimentId.byCategory(LabCategory.MECHANICS).size)
        assertEquals(3, ExperimentId.byCategory(LabCategory.TIMERS).size)
        assertEquals(4, ExperimentId.byCategory(LabCategory.TOOLS).size)

        for (id in ExperimentId.entries) {
            val meta = LabCatalog.metadata(id)
            assertTrue("Empty howToUse for $id", meta.howToUse.isNotBlank())
            assertTrue("Missing CSV columns for $id", meta.csvColumns.isNotEmpty())
            assertFalseEmDash(meta.howToUse)
            meta.staticAccuracyNote?.let { assertFalseEmDash(it) }
        }
    }

    @Test
    fun fftPeakDetection440HzReturnsWithinHalfHz() {
        val sampleRate = 48_000f
        val n = 4096
        val samples = FloatArray(n) { i ->
            0.5f * sin(2.0 * PI * 440.0 * i / sampleRate).toFloat()
        }
        val fft = RealFftProcessor(n)
        val result = fft.computeSpectrum(samples, n, sampleRate, minFreqHz = 20f, maxFreqHz = 12_000f)
        assertEquals(440.0, result.peakFreqHz.toDouble(), 0.5)

        // Check DC removal on low-rate sensor signal with +9.81 m/s^2 gravity offset
        val sensorN = 256
        val sensorFs = 100f
        val vibSamples = FloatArray(sensorN) { i ->
            9.81f + 0.4f * sin(2.0 * PI * 12.5 * i / sensorFs).toFloat()
        }
        val sensorFft = RealFftProcessor(sensorN)
        val vibResult = sensorFft.computeSpectrum(
            vibSamples,
            sensorN,
            sensorFs,
            removeDc = true,
            minFreqHz = 0.5f,
            maxFreqHz = 50f
        )
        assertEquals(12.5, vibResult.peakFreqHz.toDouble(), 0.3)
    }

    @Test
    fun autocorrelationYinDetectsNotesAndCents() {
        val sampleRate = 48_000f
        val n = 4096
        val yin = YinPitchDetector(bufferSize = n)

        val a4 = FloatArray(n) { i -> 0.4f * sin(2.0 * PI * 440.0 * i / sampleRate).toFloat() }
        val resA4 = yin.detectFloat(a4, n, sampleRate)
        assertNotNull(resA4)
        assertEquals(440.0, resA4!!.freqHz.toDouble(), 1.0)
        assertEquals("A4", resA4.noteName)
        assertTrue("Expected near 0 cents, got ${resA4.centsOffset}", abs(resA4.centsOffset) <= 4)

        val c4 = FloatArray(n) { i -> 0.4f * sin(2.0 * PI * 261.6256 * i / sampleRate).toFloat() }
        val resC4 = yin.detectFloat(c4, n, sampleRate)
        assertNotNull(resC4)
        assertEquals("C4", resC4!!.noteName)
        assertTrue(abs(resC4.centsOffset) <= 4)

        val sharpA4 = FloatArray(n) { i -> 0.4f * sin(2.0 * PI * 445.0 * i / sampleRate).toFloat() }
        val resSharp = yin.detectFloat(sharpA4, n, sampleRate)
        assertNotNull(resSharp)
        assertEquals("A4", resSharp!!.noteName)
        assertTrue("Expected ~+20 cents, got ${resSharp.centsOffset}", resSharp.centsOffset in 16..24)

        val silence = FloatArray(n)
        assertNull(yin.detectFloat(silence, n, sampleRate))
    }

    @Test
    fun pendulumGravityRecoversEarthGFromSimulatedSignal() {
        val gTrue = 9.80665
        val lengthM = 1.0
        val truePeriodSec = 2.0 * PI * kotlin.math.sqrt(lengthM / gTrue) // ~2.00641 s
        val tracker = ZeroCrossingPeriodTracker(armingThreshold = 0.08f, minPeriodSec = 0.25)

        val fsHz = 100
        val totalSamples = fsHz * 14
        var lastUpdate: ZeroCrossingPeriodTracker.Update? = null
        for (i in 0 until totalSamples) {
            val tSec = i.toDouble() / fsHz.toDouble()
            val omega = 1.25 * sin(2.0 * PI * tSec / truePeriodSec)
            val tsNs = i * 10_000_000L
            // Tilted watch axis (0.8, 0.6, 0.0) to verify axis projection.
            lastUpdate = tracker.update(tsNs, (0.8 * omega).toFloat(), (0.6 * omega).toFloat(), 0f)
        }

        assertNotNull(lastUpdate)
        assertTrue("Expected >= 5 swings, got ${lastUpdate!!.cycleCount}", lastUpdate.cycleCount >= 5)
        val avgT = lastUpdate.averagePeriodSec!!
        assertEquals(truePeriodSec, avgT, 0.005)
        val gMeasured = PendulumMath.computeGravityMps2(lengthM, avgT)!!
        assertEquals(gTrue, gMeasured, 0.05)
    }

    @Test
    fun elevatorSpeedAndHeightFromSimulatedPressure() {
        val processor = BarometerElevatorProcessor()
        val p0 = 1013.25
        val fsHz = 10 // Matches Galaxy Watch 8 barometer 10 Hz rate
        var lastOut: BarometerElevatorProcessor.Output? = null

        // 2s steady at 0 m -> 5s climbing at +1.8 m/s (to 9.0 m) -> 3s steady at 9.0 m
        for (i in 0..100) {
            val tSec = i / fsHz.toDouble()
            val heightM = when {
                tSec < 2.0 -> 0.0
                tSec <= 7.0 -> 1.8 * (tSec - 2.0)
                else -> 9.0
            }
            val pressureHpa = p0 * (1.0 - heightM / 44_330.0).pow(5.255)
            lastOut = processor.update(i * 100_000_000L, pressureHpa.toFloat())
        }

        assertNotNull(lastOut)
        assertEquals(9.0, lastOut!!.heightChangeM.toDouble(), 0.35)
        assertEquals(1.8, lastOut.maxSpeedMps.toDouble(), 0.25)

        processor.resetReference()
        val afterReset = processor.update(101 * 100_000_000L, lastOut.pressureHpa)
        assertEquals(0.0, afterReset.heightChangeM.toDouble(), 0.05)
    }

    @Test
    fun csvFormatIncludesHeadersUnitsNanosecondTimestampsAndDotDecimals() {
        val prevLocale = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            val recorder = LabSessionRecorder(axisCount = 3, maxRows = 16)
            recorder.record(1_000_000_000L, 1.25f, -0.5f, 9.81f)
            recorder.record(1_010_000_000L, 1.30f, -0.4f, 9.80f)
            recorder.record(1_020_000_000L, 1.35f, -0.3f, 9.79f)

            val meta = CsvExportMetadata(
                experimentTitle = "Accel with g (Raw Sensors)",
                deviceInfo = "Samsung SM_L320 (Android 17, SDK 37)",
                sensorInfo = "LSM6DSV Accelerometer (STM) | max 100.0 Hz",
                measuredSampleRateHz = 100.0f,
                exportedAtIso = "2026-11-28T00:00:00Z",
                columns = listOf(
                    CsvColumn("ax", "m/s^2"),
                    CsvColumn("ay", "m/s^2"),
                    CsvColumn("az", "m/s^2")
                )
            )
            val csv = LabCsvExporter.formatCsv(meta, recorder.snapshot())
            val lines = csv.trimEnd().lines()

            assertTrue(lines.any { it == "# Experiment: Accel with g (Raw Sensors)" })
            assertTrue(lines.any { it == "# Device: Samsung SM_L320 (Android 17, SDK 37)" })
            assertTrue(lines.any { it == "# Sensor: LSM6DSV Accelerometer (STM) | max 100.0 Hz" })
            assertTrue(lines.any { it == "# Measured Sample Rate (Hz): 100.00" })
            assertTrue(lines.any { it == "# Units: timestamp_ns (ns), elapsed_s (s), ax (m/s^2), ay (m/s^2), az (m/s^2)" })
            assertTrue(lines.any { it == "timestamp_ns,elapsed_s,ax,ay,az" })
            assertEquals("1000000000,0.000000,1.250000,-0.500000,9.810000", lines[lines.size - 3])
            assertEquals("1010000000,0.010000,1.300000,-0.400000,9.800000", lines[lines.size - 2])
            assertEquals("1020000000,0.020000,1.350000,-0.300000,9.790000", lines[lines.size - 1])
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun mechanicsTimersAndSynthesizerMathBehaveCorrectly() {
        // SampleRateTracker from ns timestamps
        val tracker = SampleRateTracker(windowSize = 8)
        for (i in 0..10) {
            tracker.recordTimestampNs(i * 10_000_000L)
        }
        assertEquals(100f, tracker.currentRateHz(), 0.1f)

        // Centripetal OLS fit: a = 0.35 * omega^2
        val wSq = floatArrayOf(1f, 4f, 9f, 16f, 25f)
        val aVals = floatArrayOf(0.35f, 1.40f, 3.15f, 5.60f, 8.75f)
        val fit = CentripetalMath.fitRadius(wSq, aVals, 5)!!
        assertEquals(0.35f, fit.radiusMeters, 0.001f)
        assertTrue(fit.rSquared > 0.999f)

        // Roll v = omega * r and distance
        val roll = RollIntegrators()
        roll.update(0L, 0f, 0f, 4f, 0.10f)
        val rollOut = roll.update(500_000_000L, 0f, 0f, 4f, 0.10f)
        assertEquals(0.40f, rollOut.speedMps, 0.001f)
        assertEquals(0.20f, rollOut.distanceMeters, 0.001f)

        // Collision restitution from sample-count bounce intervals: dt1 = 1.0 s, dt2 = 0.8 s -> e = 0.8
        val bounce = CollisionBounceDetector(sampleRateHz = 48_000, thresholdNorm = 0.2f)
        val silent = ShortArray(192)
        val spike = ShortArray(192).apply { this[10] = 20_000 }
        bounce.processBlock(spike, 192, 0L)
        bounce.processBlock(silent, 192, 24_000L)
        bounce.processBlock(spike, 192, 48_000L) // +1.0 s
        val resBounce = bounce.processBlock(spike, 192, 86_400L) // +0.8 s
        assertEquals(3, resBounce.bounceCount)
        assertEquals(0.80f, resBounce.latestRestitution!!, 0.005f)

        // Threshold stopwatch with lockout
        val sw = ThresholdStopwatch(lockoutNs = 200_000_000L)
        sw.arm()
        assertEquals(StopwatchPhase.ARMED, sw.update(1_000_000_000L, -30f, -20f))
        assertEquals(StopwatchPhase.RUNNING, sw.update(1_100_000_000L, -10f, -20f))
        // Bounce inside 200 ms lockout ignored
        assertEquals(StopwatchPhase.RUNNING, sw.update(1_200_000_000L, -10f, -20f))
        assertEquals(StopwatchPhase.RUNNING, sw.update(1_500_000_000L, -30f, -20f))
        assertEquals(StopwatchPhase.STOPPED, sw.update(2_350_000_000L, -10f, -20f))
        assertEquals(1.25, sw.elapsedSeconds(), 1e-6)

        // Magnetic ruler peak counter
        val ruler = MagneticRulerProcessor(prominenceUt = 20f, minPeakGapNs = 50_000_000L)
        ruler.update(0L, 40f, 0f, 0f, 0.05f)
        ruler.update(100_000_000L, 120f, 0f, 0f, 0.05f)
        ruler.update(200_000_000L, 42f, 0f, 0f, 0.05f)
        ruler.update(600_000_000L, 130f, 0f, 0f, 0.05f)
        val rulerOut = ruler.update(700_000_000L, 41f, 0f, 0f, 0.05f)
        assertEquals(2, rulerOut.peakCount)
        assertEquals(0.05f, rulerOut.distanceMeters, 0.001f)
        assertEquals(0.10f, rulerOut.speedMps, 0.01f)

        // Tone synthesizer fade-in and fade-out
        val synth = PhaseContinuousSineSynthesizer(sampleRateHz = 48_000, fadeDurationMs = 10)
        synth.reset(440f)
        val buf = ShortArray(480)
        synth.fillBlock(buf, 480, 880f, 0.5f)
        assertEquals(0, buf[0].toInt())
        synth.beginFadeOut()
        val done = synth.fillBlock(buf, 480, 880f, 0.5f)
        assertTrue(done)
        assertEquals(0, buf[479].toInt())
    }

    private fun assertFalseEmDash(text: String) {
        assertTrue("Unexpected em dash in: $text", !text.contains('\u2014'))
    }
}
