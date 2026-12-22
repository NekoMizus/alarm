package com.example.alarm;

import java.util.Arrays;

/** Pressure in hPa, time from the sensor's monotonic clock in milliseconds. */
final class LiftDetector {
    static final int HOLD_MS = 2_000;
    private static final int BASELINE_MS = 500;
    private static final int MOTION_WINDOW_MS = 12_000;
    private static final int MAX_SAMPLE_GAP_MS = 1_500;
    private static final int DIP_GRACE_MS = 600;
    private final boolean requireMotion;
    private final float[] samples = new float[7];
    private int count;
    private int cursor;
    private long firstMs = -1;
    private long lastMs = -1;
    private int heldTargetCm;
    private int holdMs;
    private long dipSince = -1;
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

    static boolean validPressure(float pressure) {
        return pressure >= 300 && pressure <= 1100;
    }

    // A slow sensor may have delivered only one clean reading before playback starts.
    float finishBaseline() {
        if (baseline == 0 && count > 0) baseline = median();
        return baseline;
    }

    // Return false for stale or invalid input. Never use it to advance a hold.
    boolean sample(long timeMs, float pressure, int targetCm) {
        if (!validPressure(pressure) || timeMs <= lastMs) return false;
        if (firstMs < 0) firstMs = timeMs;
        long elapsed = timeMs - lastMs;
        if (lastMs >= 0 && elapsed > MAX_SAMPLE_GAP_MS) {
            resetHold();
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

    private void resetHold() {
        heldTargetCm = 0;
        holdMs = 0;
        dipSince = -1;
    }

    private float median() {
        float[] sorted = Arrays.copyOf(samples, count);
        Arrays.sort(sorted);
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
