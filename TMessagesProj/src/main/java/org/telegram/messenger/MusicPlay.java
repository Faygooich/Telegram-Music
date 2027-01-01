package org.telegram.messenger;

/** Musigram: how much of a track was really heard. Jumping along the track does not count as listening. */
class MusicPlay {

    /** The fastest a track may be played, with a margin. */
    private static final int MAX_SPEED = 4;

    private long lastPosition = -1, lastTime;
    /** Milliseconds of the track that were played. */
    long listened;
    /** Where in the track it is, and how long the track is, milliseconds. */
    long position, duration;
    /** The file could not be played on: leaving it says nothing about the song. */
    private boolean failed;

    /** @param now a clock that never goes back, milliseconds */
    void progress(long position, long duration, long now) {
        if (lastPosition >= 0 && position > lastPosition) {
            listened += Math.min(position - lastPosition, (now - lastTime) * MAX_SPEED);
            failed = false;
        }
        lastPosition = position;
        lastTime = now;
        this.position = position;
        if (duration > 0) {
            this.duration = duration;
        }
    }

    /** What changes the position until the next {@link #progress} is not listening. */
    void pause() {
        lastPosition = -1;
    }

    void fail() {
        failed = true;
    }

    /** What starts so soon after an action is the answer to it, milliseconds. */
    private static final long ANSWER = 1_000;

    /** Nobody is near to hear a track that starts. @param chosen the user has just asked for it @param silent milliseconds since the user did anything */
    static boolean isInBackground(boolean chosen, boolean sleepTimer, long silent, WaveWeights weights) {
        return !chosen && silent > ANSWER && (sleepTimer || silent >= weights.backgroundAfter);
    }

    /** @param skipping the user asked for the next track, and not for a certain other one */
    int endOnLeaving(boolean skipping) {
        return skipping && !failed ? MusicJournal.END_SKIPPED : MusicJournal.END_LEFT;
    }
}
