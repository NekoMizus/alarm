package com.example.alarm;

/** Measures only intervals bounded by moves, using monotonic milliseconds. */
final class PlayTime {
    private static final int MIN_GAP_MS = 150;

    private final PuzzleTiming timing;
    private long first;
    private long last;
    private long lastInput;
    private int lastTile = -1;
    private int moves;
    private long total;

    PlayTime(long savedTotal, PuzzleTiming timing) {
        this.timing = timing;
        total = savedTotal;
    }

    void pause() {
        moves = 0;
        lastTile = -1;
    }

    void expire(long now) {
        if (moves > 0 && now - last > timing.getGapMs()) pause();
    }

    void move(long now, int tile) {
        expire(now);
        long gap = now - lastInput;
        lastInput = now;
        if (tile == lastTile || (moves > 0 && gap < MIN_GAP_MS)) return;
        if (moves == 0) first = now;
        moves++;
        // Credit the first two intervals together only after sustained input.
        if (moves == 3) total += now - first;
        if (moves > 3) total += now - last;
        last = now;
        lastTile = tile;
    }

    int getMoves() { return moves; }
    long getStreakMs() { return moves >= 3 ? last - first : 0; }
    long getTotalMs() { return total; }
    boolean isComplete() {
        return getStreakMs() >= timing.getNonstopMs() || total >= timing.getTotalMs();
    }
}
