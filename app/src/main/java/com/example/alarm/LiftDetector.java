package com.example.alarm;

import java.util.Arrays;

/** Pressure in hPa, time from the sensor's monotonic clock in milliseconds. */
final class LiftDetector {
    static final int HOLD_MS = 2_000;
    private static final int BASELINE_MS = 500;
    private static final int FILTER_MS = 1_000;
    private static final int ACCELERATION_MS = 100;
    private static final int MOTION_WINDOW_MS = 12_000;
    private static final int MAX_SAMPLE_GAP_MS = 1_500;
    private static final int DIP_GRACE_MS = 600;
    private final boolean requireMotion;
    // At the requested 25 Hz this holds a second of readings with room for faster devices.
    private final float[] samples = new float[64];
    private final long[] times = new long[samples.length];
    private final float[] sorted = new float[samples.length];
    private int count;
    private long firstMs = -1;
    private long lastMs = -1;
    private int heldTargetCm;
    private int holdMs;
    private long dipSince = -1;
    private long motionMs = -1;
    private long lastAccelerationMs = -1;
    private long blockStartMs;
    private int blockCount;
    private double sumX, sumY, sumZ;
    private int previousDirection;
    private float baseline;
    private int heightCm;

    LiftDetector(float savedBaseline, boolean requireMotion) {
        baseline = savedBaseline;
        this.requireMotion = requireMotion;
    }

    void onMotion(long timeMs) {
        motionMs = timeMs;
    }

    // Average the axes before taking magnitude so back-and-forth vibration cancels.
    // Require two consecutive blocks of acceleration or deceleration, not a single jolt.
    void acceleration(long timeMs, float x, float y, float z) {
        if (timeMs <= lastAccelerationMs) return;
        if (timeMs - lastAccelerationMs > ACCELERATION_MS) {
            blockCount = previousDirection = 0;
        }
        lastAccelerationMs = timeMs;
        if (blockCount == 0) {
            blockStartMs = timeMs;
            sumX = sumY = sumZ = 0;
        }
        sumX += x;
        sumY += y;
        sumZ += z;
        blockCount++;
        if (timeMs - blockStartMs < ACCELERATION_MS) return;
        double magnitude = Math.sqrt(sumX * sumX + sumY * sumY + sumZ * sumZ) / blockCount;
        double change = magnitude - 9.80665;
        int direction = change > 0.65 ? 1 : change < -0.65 ? -1 : 0;
        if (direction != 0 && direction == previousDirection) onMotion(timeMs);
        previousDirection = direction;
        blockCount = 0;
    }

    // A slow sensor may have delivered only one clean reading before playback starts.
    float finishBaseline() {
        if (baseline == 0 && count > 0) baseline = median();
        return baseline;
    }

    // Return false for stale or invalid input. Never use it to advance a hold.
    boolean sample(long timeMs, float pressure, int targetCm) {
        return sample(timeMs, pressure, targetCm, true);
    }

    boolean sample(long timeMs, float pressure, int targetCm, boolean measure) {
        if (!(pressure >= 300 && pressure <= 1100) || timeMs <= lastMs) return false;
        if (firstMs < 0) firstMs = timeMs;
        long elapsed = timeMs - lastMs;
        if (lastMs >= 0 && elapsed > MAX_SAMPLE_GAP_MS) {
            resetHold();
            if (baseline != 0) count = 0;
        }
        lastMs = timeMs;
        // Keep the first pressure if the next reading arrives well after pickup.
        if (baseline == 0 && timeMs - firstMs > BASELINE_MS && count > 0) {
            baseline = median();
        }
        // Keep a trailing second, retaining at least three readings for slow sensors.
        int drop = count == samples.length ? 1 : 0;
        while (count - drop > 2 && timeMs - times[drop] >= FILTER_MS) drop++;
        if (drop > 0) {
            count -= drop;
            System.arraycopy(samples, drop, samples, 0, count);
            System.arraycopy(times, drop, times, 0, count);
        }
        times[count] = timeMs;
        samples[count++] = pressure;

        if (baseline == 0) {
            if (timeMs - firstMs < BASELINE_MS && count < samples.length) return true;
            baseline = median();
        }
        // Keep the sensor watchdog and motion clock running even during speaker noise.
        if (!measure) {
            clearPressureWindow();
            return true;
        }
        // Use pairs when possible. An unmatched high or low reading in an alternating
        // signal would otherwise make the estimated height jump at every sample.
        int size = count >= 6 ? count - count % 2 : count;
        sortLatest(size);
        // Discard short pressure bursts at both ends before averaging the remaining readings.
        int trim = Math.round(size * .2f);
        double sum = 0;
        for (int i = trim; i < size - trim; i++) sum += sorted[i];
        double filtered = sum / (size - 2 * trim);
        heightCm = (int) Math.round(4_433_000 * (1 - Math.pow(filtered / baseline, 1 / 5.255)));

        updateHold(targetCm, elapsed);
        return true;
    }

    private void updateHold(int targetCm, long elapsed) {
        if (heldTargetCm != targetCm || (dipSince >= 0 && lastMs - dipSince > DIP_GRACE_MS)) {
            resetHold();
        }
        if (!isHolding()) {
            // Require the full lift and recent pickup only on entry. Holding still is expected.
            if (count >= 3 && heightCm >= targetCm && !needsMotion()) heldTargetCm = targetCm;
            return;
        }

        // Pressure jitter near the threshold should not keep restarting an overhead hold.
        int toleranceCm = Math.min(20, Math.round(targetCm * 0.12f));
        if (heightCm < targetCm - toleranceCm) {
            if (dipSince < 0) dipSince = lastMs;
        } else if (dipSince >= 0) {
            // Resume after a brief larger dip without counting the time spent below the band.
            dipSince = -1;
        } else {
            holdMs = (int) Math.min(HOLD_MS, holdMs + elapsed);
        }
    }

    void clearPressureWindow() {
        count = heightCm = 0;
        resetHold();
    }

    private void resetHold() {
        heldTargetCm = 0;
        holdMs = 0;
        dipSince = -1;
    }

    private void sortLatest(int size) {
        System.arraycopy(samples, count - size, sorted, 0, size);
        Arrays.sort(sorted, 0, size);
    }

    private float median() {
        sortLatest(count);
        return (sorted[(count - 1) / 2] + sorted[count / 2]) / 2;
    }

    boolean needsMotion() {
        return !isHolding() && requireMotion && (motionMs < 0 || lastMs - motionMs > MOTION_WINDOW_MS);
    }

    float getBaseline() { return baseline; }
    int getHeightCm() { return heightCm; }
    boolean isHolding() { return heldTargetCm != 0; }
    int getHoldMs() { return holdMs; }
}
