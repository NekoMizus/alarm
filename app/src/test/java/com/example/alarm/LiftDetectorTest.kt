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
}
