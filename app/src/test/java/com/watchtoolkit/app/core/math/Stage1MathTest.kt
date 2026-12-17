package com.watchtoolkit.app.core.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class Stage1MathTest {

    @Test
    fun circularMeanHandlesWrapAroundZero() {
        val smoother = CircularAngleSmoother(windowSize = 4)
        smoother.addSample(359f)
        val result = smoother.addSample(1f)
        // Average of 359 and 1 on a circle is 0 (or 360 normalized to 0), never ~180.
        assertTrue("Expected ~0 deg, got $result", CompassMath.angularDistanceDegrees(result, 0f) < 0.05f)
    }

    @Test
    fun circularMeanAcrossMultipleWrapSamplesStaysNearNorth() {
        val smoother = CircularAngleSmoother(windowSize = 4)
        val samples = floatArrayOf(355f, 358f, 2f, 5f)
        var mean = 0f
        for (s in samples) {
            mean = smoother.addSample(s)
        }
        assertTrue("Expected ~0 deg, got $mean", CompassMath.angularDistanceDegrees(mean, 0f) < 0.1f)
    }

    @Test
    fun circularMeanHandlesAntipodalAnglesWithoutCrashing() {
        val smoother = CircularAngleSmoother(windowSize = 2)
        smoother.addSample(90f)
        val result = smoother.addSample(270f)
        assertTrue(result in 0f..360f)
    }

    @Test
    fun displayThresholdRespectsHalfDegreeAcrossWrap() {
        assertTrue(CompassMath.shouldUpdateDisplay(null, 12f))
        assertFalse(CompassMath.shouldUpdateDisplay(359.8f, 0.1f, 0.5f))
        assertTrue(CompassMath.shouldUpdateDisplay(359.7f, 0.3f, 0.5f))
    }

    @Test
    fun cardinalDirectionsMapCorrectly() {
        assertEquals("N", CompassMath.cardinalDirection(0f))
        assertEquals("N", CompassMath.cardinalDirection(359f))
        assertEquals("E", CompassMath.cardinalDirection(90f))
        assertEquals("S", CompassMath.cardinalDirection(180f))
        assertEquals("NW", CompassMath.cardinalDirection(315f))
    }

    @Test
    fun bubbleLevelComputesZeroWhenFlatAndAppliesCalibrationOffset() {
        val out = FloatArray(2)
        BubbleLevelMath.computeRawPitchRoll(0f, 0f, 9.81f, out)
        assertEquals(0f, out[0], 0.05f)
        assertEquals(0f, out[1], 0.05f)

        val reading = BubbleLevelMath.applyCalibration(
            rawPitchDeg = 3.2f,
            rawRollDeg = -1.8f,
            zeroPitchDeg = 3.1f,
            zeroRollDeg = -1.7f
        )
        assertEquals(0.1f, reading.calibratedPitchDeg, 0.01f)
        assertEquals(-0.1f, reading.calibratedRollDeg, 0.01f)
        assertTrue(reading.isLevel)
    }

    @Test
    fun luxClassifierAndSmootherBehaveDeterministically() {
        val smoother = LuxSmoother(alpha = 0.5f)
        assertEquals(100f, smoother.addSample(100f), 0.01f)
        assertEquals(200f, smoother.addSample(300f), 0.01f)

        assertEquals("Dark", LuxClassifier.referenceLabel(2f))
        assertEquals("Dim room", LuxClassifier.referenceLabel(25f))
        assertEquals("Indoor", LuxClassifier.referenceLabel(120f))
        assertEquals("Office", LuxClassifier.referenceLabel(500f))
        assertEquals("Overcast", LuxClassifier.referenceLabel(3500f))
        assertEquals("Daylight", LuxClassifier.referenceLabel(25000f))
    }

    @Test
    fun diceAndCoinStayInValidBounds() {
        val rng = FairRandom(Random(42L))
        val faces = (1..200).map { rng.rollD6() }
        assertTrue(faces.all { it in 1..6 })
        assertEquals(setOf(1, 2, 3, 4, 5, 6), faces.toSet())

        val flips = (1..100).map { rng.flipCoin() }.toSet()
        assertEquals(setOf(CoinSide.HEADS, CoinSide.TAILS), flips)
    }

    @Test
    fun counterOperationsRespectBounds() {
        assertEquals(1, CounterMath.increment(0))
        assertEquals(-1, CounterMath.decrement(0))
        assertEquals(0, CounterMath.reset())
        assertEquals(Int.MAX_VALUE, CounterMath.increment(Int.MAX_VALUE))
        assertEquals(Int.MIN_VALUE, CounterMath.decrement(Int.MIN_VALUE))
    }
}
