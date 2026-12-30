package org.telegram.messenger;

/** Musigram: how long the end of a track sounds together with the start of the next one, and how loud both are. */
public final class MusicCrossfade {

    public static final int DEFAULT_SECONDS = 3;
    private static final String KEY = "musigramCrossfade";

    private static int seconds = -1;

    private MusicCrossfade() {}

    /** 0 when turned off. */
    public static int getSeconds() {
        if (seconds < 0) {
            seconds = Math.max(0, MessagesController.getGlobalMainSettings().getInt(KEY, DEFAULT_SECONDS));
        }
        return seconds;
    }

    public static void setSeconds(int value) {
        seconds = Math.max(0, value);
        MessagesController.getGlobalMainSettings().edit().putInt(KEY, seconds).apply();
    }

    /** The overlap in milliseconds: never more than a third of either track, so that short ones are still heard. */
    static long overlap(int seconds, long durationMs, long nextDurationMs) {
        long result = Math.min(seconds * 1000L, durationMs / 3);
        if (nextDurationMs > 0) {
            result = Math.min(result, nextDurationMs / 3);
        }
        return Math.max(0, result);
    }

    /** Two different songs keep the same loudness together when the squares of their volumes add up to one. */
    static float volumeIn(float progress) {
        return (float) Math.sin(Utilities.clamp01(progress) * Math.PI / 2);
    }

    static float volumeOut(float progress) {
        return (float) Math.cos(Utilities.clamp01(progress) * Math.PI / 2);
    }
}
