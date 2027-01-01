package org.telegram.messenger;

/**
 * Musigram: which audio files of the chats are not music: records of calls, lectures, ringtones, sounds without a name.
 * They stay in the library and in the search, only the wave passes them by. Knows nothing about Android and messages.
 */
final class WaveJunk {

    /** A song is not shorter and not longer than this, seconds. */
    static final int SHORTEST = 45, LONGEST = 15 * 60;
    /** A channel with so many files, at least this share of them with an artist, is one of music: there a file without tags is a song too. */
    static final int CHANNEL_FILES = 10;
    static final double CHANNEL_NAMED = 0.5;

    private WaveJunk() {}

    /** @param duration seconds, 0 when not known @param named the tags tell the artist @param ofMusic see {@link #isMusic} */
    static boolean isJunk(int duration, boolean named, boolean ofMusic) {
        return duration > 0 && (duration < SHORTEST || duration > LONGEST) || !named && !ofMusic;
    }

    /** @param files in the channel @param named those of them with an artist */
    static boolean isMusic(int files, int named) {
        return files >= CHANNEL_FILES && named >= files * CHANNEL_NAMED;
    }
}
