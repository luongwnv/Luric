package com.example.akplayer.playback;

/**
 * Holds the scrubbed position until the source acknowledges the seek. Times are elapsed realtime.
 */
public final class SeekPositionTracker {
    private static final long TIMEOUT_MS = 4000;
    private static final long ACK_TOLERANCE_MS = 1500;
    private long target = -1, requestedAt;

    public void begin(long position, long now) {
        target = position;
        requestedAt = now;
    }

    public void clear() {
        target = -1;
    }

    public boolean isPending() {
        return target >= 0;
    }

    public long displayedPosition(long actual, long now, long sourceUpdatedAt) {
        if (!isPending()) return actual;
        if (now - requestedAt >= TIMEOUT_MS
                || (sourceUpdatedAt >= requestedAt && Math.abs(actual - target) <= ACK_TOLERANCE_MS)) {
            clear();
            return actual;
        }
        return target;
    }
}
