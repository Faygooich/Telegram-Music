package org.telegram.messenger;

import java.util.ArrayList;
import java.util.function.IntPredicate;

/** Musigram: the order of a queue while there is no network: only what is on the phone can play. */
final class MusicOffline {

    private MusicOffline() {}

    /** A file of the phone itself is marked apart from a loaded one. */
    static boolean isOnPhone(MessageObject track) {
        return track != null && (track.mediaExists || track.attachPathExists);
    }

    /**
     * @param direction +1 or -1, over the end the queue begins again
     * @param canPlay by the place in the queue
     * @return the place of the next track, or the same one when there is nothing else to play
     */
    static int next(int size, int current, int direction, IntPredicate canPlay) {
        for (int step = 1; step <= size; step++) {
            final int index = Math.floorMod(current + step * direction, size);
            if (index == current || canPlay.test(index)) {
                return index;
            }
        }
        return current;
    }

    /** Document of a loaded file by its name, as "2_5301234567890.mp3"; 0 for other files. */
    static long documentOf(String fileName) {
        final int from = fileName.indexOf('_') + 1, dot = fileName.lastIndexOf('.');
        try {
            return from == 0 ? 0 : Long.parseLong(fileName.substring(from, dot < from ? fileName.length() : dot));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** The file has come: the player passes by tracks it does not know to be on the phone. */
    static void onLoaded(ArrayList<MessageObject> tracks, String fileName) {
        final long documentId = documentOf(fileName);
        if (documentId == 0) {
            return;
        }
        for (MessageObject track : tracks) {
            if (track.getDocument() != null && track.getDocument().id == documentId) {
                track.mediaExists = true;
            }
        }
    }
}
