package com.example.alarm

import org.junit.Assert.*
import org.junit.Test

class LiftDetectorTest {
    private val detector = LiftDetector(0f, true)
    private var time = 0L

    private fun feed(pressure: Float, samples: Int, goal: Int = Alarm.DEFAULT_LIFT) {
        repeat(samples) {
            detector.sample(time, pressure, goal)
            time += 100
        }
    }

    @Test fun lowLiftAndShortSpikeCannotDismiss() {
        feed(1000f, 8)
        detector.onMotion(time)
        feed(999.84f, 36) // Roughly 1.35 m from the nightstand.
        assertEquals(0, detector.holdMs)
        feed(999.75f, 9)
        assertTrue(detector.holdMs in 1 until LiftDetector.HOLD_MS)
        feed(999.84f, 20)
        assertEquals(0, detector.holdMs)
        assertEquals(1000f, detector.baseline, 0f)
    }

    @Test fun overheadLiftMustBeSustained() {
        feed(980f, 7)
        detector.onMotion(time)
        feed(979.78f, 19)
        assertTrue(detector.holdMs < LiftDetector.HOLD_MS)
        feed(979.78f, 10)
        assertEquals(LiftDetector.HOLD_MS, detector.holdMs)
        assertTrue(detector.heightCm in 185..193)
    }

    @Test fun noisyOverheadHoldFinishesWithoutAnotherMovement() {
        feed(1000f, 8)
        detector.onMotion(time)
        feed(999.79f, 9) // 177 cm, just above the 165 cm target.
        val started = detector.holdMs
        assertTrue(started > 0)
        feed(999.82f, 8) // 152 cm, a small dip after crossing.
        assertTrue(detector.holdMs > started)
        feed(999.79f, 8)
        feed(999.82f, 8)
        assertEquals(LiftDetector.HOLD_MS, detector.holdMs)
    }

    @Test fun briefLargeDipPausesButCannotCompleteAHold() {
        feed(1000f, 8)
        detector.onMotion(time)
        feed(999.79f, 22)
        feed(999.86f, 5)
        assertTrue(detector.holdMs in 1 until LiftDetector.HOLD_MS)
        feed(999.79f, 10)
        assertEquals(LiftDetector.HOLD_MS, detector.holdMs)
    }

    @Test fun motionWindowCanExpireWhileHoldingStill() {
        feed(1000f, 8)
        detector.onMotion(time)
        feed(1000f, 110)
        feed(999.78f, 30)
        assertEquals(LiftDetector.HOLD_MS, detector.holdMs)
    }

    @Test fun stayingJustBelowTargetNeverStartsAHold() {
        feed(1000f, 8)
        detector.onMotion(time)
        feed(999.81f, 50)
        assertEquals(0, detector.holdMs)
    }

    @Test fun loweringRequiresReachingTheFullTargetAgain() {
        feed(1000f, 8)
        detector.onMotion(time)
        feed(999.79f, 17)
        feed(999.85f, 12)
        feed(999.82f, 30)
        assertEquals(0, detector.holdMs)
        feed(999.79f, 30)
        assertEquals(LiftDetector.HOLD_MS, detector.holdMs)
    }

    @Test fun higherOverlappingTargetCannotInheritHoldTime() {
        feed(1000f, 8)
        detector.onMotion(time)
        feed(999.79f, 19, 130)
        feed(999.79f, 10, 165)
        assertTrue(detector.holdMs < LiftDetector.HOLD_MS)
    }

    @Test fun driftWithoutMotionAndInvalidSamplesAreRejected() {
        feed(1000f, 7)
        feed(999.70f, 50)
        assertEquals(0, detector.holdMs)
        assertFalse(detector.sample(time, Float.NaN, 165))
        assertFalse(detector.sample(time, 0f, 165))
        assertFalse(detector.sample(0, 999f, 165))
    }

    @Test fun customThresholdAndMissingSamplesRestartHold() {
        feed(1000f, 7)
        detector.onMotion(time)
        feed(999.87f, 18, 95)
        assertTrue(detector.holdMs > 0)
        time += 3000
        feed(999.87f, 1, 95)
        assertEquals(0, detector.holdMs)
        feed(999.87f, 25, 95)
        assertEquals(LiftDetector.HOLD_MS, detector.holdMs)
    }

    @Test fun restoredServiceUsesOriginalPressure() {
        val restored = LiftDetector(1013.25f, false)
        repeat(30) { restored.sample(it * 100L, 1013.03f, 165) }
        assertEquals(1013.25f, restored.baseline, 0f)
        assertEquals(LiftDetector.HOLD_MS, restored.holdMs)
    }

    @Test fun slowSecondReadingDoesNotReplaceBedsidePressure() {
        detector.sample(0, 1000f, 165)
        detector.sample(1000, 999.78f, 165)
        assertEquals(1000f, detector.baseline, 0f)
    }

    @Test fun initialMotionDoesNotAuthorizeMuchLaterPressureDrift() {
        feed(1000f, 8)
        detector.onMotion(time)
        feed(1000f, 130)
        feed(999.75f, 30)
        assertTrue(detector.needsMotion())
        assertEquals(0, detector.holdMs)
    }

    @Test fun speakerBurstsAndAlternatingNoiseDoNotDefeatTheLiftAtDifferentRates() {
        for (period in listOf(40L, 50L, 100L)) {
            val lift = LiftDetector(1000f, true)
            lift.onMotion(0)
            var timestamp = 0L
            fun noisySecond(center: Float) {
                repeat((1000 / period).toInt()) { index ->
                    // A short one-sided pressure burst and oscillation around the true height.
                    val noise = when {
                        index < 200 / period -> -0.6f
                        index % 2 == 0 -> 0.035f
                        else -> -0.035f
                    }
                    lift.sample(timestamp, center + noise, 165)
                    timestamp += period
                }
            }
            repeat(4) { noisySecond(1000f) }
            assertTrue(lift.heightCm in -15..15)
            assertEquals(0, lift.holdMs)
            repeat(4) { noisySecond(999.75f) }
            assertEquals(LiftDetector.HOLD_MS, lift.holdMs)
            assertTrue(lift.heightCm in 195..225)
        }
    }

    @Test fun briefMotorShockAndOscillationAreNotPickupButSustainedLiftIs() {
        feed(1000f, 7)
        repeat(300) {
            val side = if (it % 2 == 0) 5f else -5f
            val vertical = if (it == 40) 30f else 9.8f + side
            detector.acceleration(time, side, 0f, vertical)
            if (it % 4 == 0) detector.sample(time, 999.70f, 165)
            time += 10
        }
        assertTrue(detector.needsMotion())
        assertEquals(0, detector.holdMs)
        repeat(40) {
            val side = if (it % 2 == 0) 2f else -2f
            detector.acceleration(time, side, 0f, 11.5f + side)
            time += 10
        }
        feed(999.75f, 30)
        assertEquals(LiftDetector.HOLD_MS, detector.holdMs)
    }

    @Test fun alternatingPressureDoesNotStallARealHoldOrFlickerByHalfAMeter() {
        val lift = LiftDetector(1000f, true)
        lift.onMotion(0)
        repeat(100) { index ->
            val center = if (index < 20) 1000f else 999.80f
            val wave = if (index % 2 == 0) 0.5f else -0.5f
            lift.sample(index * 40L, center + wave, 165)
            if (index > 50) assertTrue("height = ${lift.heightCm}", lift.heightCm in 160..178)
        }
        assertEquals(LiftDetector.HOLD_MS, lift.holdMs)
    }
}
