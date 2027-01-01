package org.telegram.messenger;

/**
 * Musigram: silence at the ends of a track. It is found while the track plays as usual, and left out from the next time.
 * The sound comes in parts from the thread of the player.
 */
final class MusicSilence {

    /** Nothing above this is silence: -50 dB. */
    static final float QUIET = 0.00316f;
    /** Shorter silence stays, and no more than the longest is left out, milliseconds. */
    static final int SHORTEST = 1_000, LONGEST = 15_000;
    /** This much of it is always heard, for a soft sound not to be cut. */
    static final int MARGIN = 200;
    static final int UNKNOWN = -1;

    private final int sampleRate;
    private boolean fromStart, loud;
    private long frames, quiet;
    private int start = UNKNOWN, end = UNKNOWN;

    /** @param fromStart the sound begins with the beginning of the track */
    MusicSilence(int sampleRate, boolean fromStart) {
        this.sampleRate = sampleRate;
        this.fromStart = fromStart;
    }

    void add(int count, boolean isQuiet) {
        end = UNKNOWN; // it was not the end of the track
        if (isQuiet) {
            quiet += count;
        } else {
            if (!loud && fromStart) {
                start = toMs(frames);
            }
            loud = true;
            quiet = 0;
        }
        frames += count;
    }

    /** What comes next is from another place of the track. */
    void onMoved() {
        fromStart = fromStart && (loud || frames == 0);
        quiet = 0;
    }

    void onEnd() {
        end = loud ? toMs(quiet) : UNKNOWN;
    }

    private int toMs(long frames) {
        return (int) (frames * 1000 / sampleRate);
    }

    /** Milliseconds, {@link #UNKNOWN} when it was not heard. */
    int start() {
        return start;
    }

    int end() {
        return end;
    }

    /** How much to leave out at the start and at the end. @param duration of the track, all in milliseconds */
    static long[] trims(int start, int end, long duration) {
        final long[] result = {trim(start), trim(end)};
        return (result[0] + result[1]) * 2 > duration ? new long[2] : result;
    }

    private static long trim(int silence) {
        return silence < SHORTEST ? 0 : Math.min(silence - MARGIN, LONGEST);
    }
}
