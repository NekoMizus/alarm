package com.example.alarm;

import java.util.Arrays;

/** Pressure in hPa, time from the sensor's monotonic clock in milliseconds. */
final class LiftDetector {
    static final int HOLD_MS = 2_000;
    private static final int BASELINE_MS = 500;
    private static final int MOTION_WINDOW_MS = 12_000;
    private final boolean requireMotion;
    private final float[] samples = new float[7];
    private int count;
    private int cursor;
    private long firstMs = -1;
    private long lastMs = -1;
    private long highSince = -1;
    private long motionMs = -1;
    private float baseline;
    private int heightCm;

    LiftDetector(float savedBaseline, boolean requireMotion) {
        baseline = savedBaseline;
        this.requireMotion = requireMotion;
    }

    void onMotion(long timeMs) {
        motionMs = timeMs;
    }

    // Return false for stale or invalid input. Never use it to advance a hold.
    boolean sample(long timeMs, float pressure, int targetCm) {
        if (!(pressure >= 300 && pressure <= 1100) || timeMs <= lastMs) return false;
        if (firstMs < 0) firstMs = timeMs;
        if (lastMs >= 0 && timeMs - lastMs > 1_500) {
            highSince = -1;
            if (baseline != 0) count = cursor = 0;
        }
        lastMs = timeMs;
        // Keep the first pressure if the next reading arrives well after pickup.
        if (baseline == 0 && timeMs - firstMs > BASELINE_MS && count > 0) {
            baseline = median();
        }
        samples[cursor] = pressure;
        cursor = (cursor + 1) % samples.length;
        count = Math.min(count + 1, samples.length);

        if (baseline == 0) {
            if (timeMs - firstMs < BASELINE_MS && count < samples.length) return true;
            baseline = median();
        }
        float[] sorted = Arrays.copyOf(samples, count);
        Arrays.sort(sorted);
        // Trim one extreme at each end to reduce pressure jitter without tracking a peak.
        int trim = count >= 3 ? 1 : 0;
        double sum = 0;
        for (int i = trim; i < count - trim; i++) sum += sorted[i];
        double filtered = sum / (count - 2 * trim);
        heightCm = (int) Math.round(4_433_000 * (1 - Math.pow(filtered / baseline, 1 / 5.255)));

        if (needsMotion() || heightCm < targetCm || count < 3) highSince = -1;
        else if (highSince < 0) highSince = timeMs;
        return true;
    }

    private float median() {
        float[] sorted = Arrays.copyOf(samples, count);
        Arrays.sort(sorted);
        return (sorted[(count - 1) / 2] + sorted[count / 2]) / 2;
    }

    boolean needsMotion() {
        return requireMotion && (motionMs < 0 || lastMs - motionMs > MOTION_WINDOW_MS);
    }

    float getBaseline() { return baseline; }
    int getHeightCm() { return heightCm; }
    int getHoldMs() {
        return highSince < 0 ? 0 : (int) Math.min(HOLD_MS, lastMs - highSince);
    }
}
