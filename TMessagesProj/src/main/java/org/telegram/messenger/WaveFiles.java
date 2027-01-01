package org.telegram.messenger;

import java.util.ArrayList;

/** Musigram: what the wave does with files: what plays without the network, and what is kept on the phone for that. */
final class WaveFiles {

    /** What is to be done with a file of the reserve. */
    static final int KEEP = 0, DELETE = 1;
    /** The user has chosen the track: the file is not of the reserve any more, and stays. */
    static final int GIVE = 2;

    private WaveFiles() {}

    interface Check {
        boolean is(int copy);
    }

    /**
     * The copy of a song that may be played, better one that is on the phone; -1 when there is none.
     *
     * @param offline there is no network: only what is on the phone plays
     */
    static int copyOf(int count, Check hidden, Check onPhone, boolean offline) {
        int result = -1;
        for (int i = 0; i < count; i++) {
            if (hidden.is(i)) {
                continue;
            }
            if (onPhone.is(i)) {
                return i;
            }
            if (result < 0 && !offline) {
                result = i;
            }
        }
        return result;
    }

    /**
     * @param inQueue it plays now or is about to
     * @param allowed it is still in the library and nothing of it is hidden
     * @param played in the wave since it was loaded
     * @param chosen played since then outside the wave or by hand
     */
    static int fate(long added, long now, boolean inQueue, boolean allowed, boolean played, boolean chosen, WaveWeights weights) {
        if (chosen) {
            return GIVE;
        }
        return !inQueue && (!allowed || played || now - added > weights.reserveTime) ? DELETE : KEEP;
    }

    static boolean isSmall(long size, WaveWeights weights) {
        return size > 0 && size <= weights.reserveFile;
    }

    /** Which of the files to load, in their order. @param count and bytes are what the reserve has already */
    static ArrayList<Integer> take(long[] sizes, int count, long bytes, WaveWeights weights) {
        final ArrayList<Integer> result = new ArrayList<>();
        for (int i = 0; i < sizes.length && count + result.size() < weights.reserveTracks; i++) {
            if (isSmall(sizes[i], weights) && bytes + sizes[i] <= weights.reserveBytes) {
                bytes += sizes[i];
                result.add(i);
            }
        }
        return result;
    }
}
