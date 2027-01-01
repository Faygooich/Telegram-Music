package org.telegram.messenger;

import java.util.ArrayList;

/** Musigram: the file of {@link MusicSimilar} as SQL, apart from Android for the tests to run it. */
final class MusicSimilarTable {

    static final int VERSION = 3;

    static final String[] TABLES = {"state", "seeds", "channels", "tracks", "forwards", "starters"};

    /** What brings a file of an older version to the current one; 0 is no file yet. */
    static ArrayList<String> upgrade(int from) {
        final ArrayList<String> result = new ArrayList<>();
        if (from < 1) {
            result.add("CREATE TABLE state(id INTEGER PRIMARY KEY, user INTEGER, started INTEGER, paused INTEGER)");
            result.add("CREATE TABLE seeds(id INTEGER PRIMARY KEY, place INTEGER NOT NULL, asked INTEGER NOT NULL, similar TEXT)");
            result.add("CREATE TABLE channels(id INTEGER PRIMARY KEY, updated INTEGER NOT NULL, count INTEGER NOT NULL, data BLOB NOT NULL)");
            result.add("CREATE TABLE tracks(dialog INTEGER NOT NULL, id INTEGER NOT NULL, date INTEGER NOT NULL, data BLOB NOT NULL, PRIMARY KEY(dialog, id))");
        }
        if (from < 2) {
            // channels that posts were forwarded from, the best first, and when they were chosen
            result.add("CREATE TABLE forwards(id INTEGER PRIMARY KEY, place INTEGER NOT NULL)");
            result.add("ALTER TABLE state ADD COLUMN forwarded INTEGER NOT NULL DEFAULT 0");
        }
        if (from < 3) {
            // channels of the genres the user has chosen, the best first; 0 is not asked yet
            result.add("CREATE TABLE starters(name TEXT PRIMARY KEY, place INTEGER NOT NULL, id INTEGER NOT NULL)");
        }
        return result;
    }
}
