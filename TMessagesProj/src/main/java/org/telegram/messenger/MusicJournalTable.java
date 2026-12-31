package org.telegram.messenger;

import java.util.ArrayList;

/** Musigram: the file of {@link MusicJournal} as SQL, apart from Android for the tests to run it. */
final class MusicJournalTable {

    static final int VERSION = 2;

    /** {@code wave_mode} of a play outside the wave; null in the records made before version 2. */
    static final int WAVE_NONE = 0;

    /** {@code kind} of a mark: what is kept out of the wave. */
    static final int MARK_SONG = 1, MARK_ARTIST = 2, MARK_CHANNEL = 3;

    /** Half of the track or four minutes: such a play counts as a listened one. */
    private static final String HEARD = "(CASE WHEN duration > 0 THEN listened * 2 >= duration OR listened >= 240000 ELSE listened >= 30000 END)";

    /**
     * Before version 2 any change of the track was written as a skip. When the next one was chosen by hand it was not,
     * and it is read so; the records stay as they are. Newer records tell the reason themselves.
     */
    private static final String FINISH = "(CASE WHEN finish = " + MusicJournal.END_SKIPPED + " AND wave_mode IS NULL"
        + " AND (SELECT next.by_hand FROM plays AS next WHERE next.id > plays.id ORDER BY next.id LIMIT 1) = 1"
        + " THEN " + MusicJournal.END_LEFT + " ELSE finish END)";

    /** Every song file with the sums of its plays, the rest from the latest one. */
    static final String SELECT_STATS = "SELECT MAX(id), started, SUM(listened), position, duration, finish, 0, artist, title, document, dialog, message, place_title,"
        + " SUM(" + HEARD + "), SUM(finish = " + MusicJournal.END_SKIPPED + " AND NOT " + HEARD + ")"
        + " FROM (SELECT id, started, listened, position, duration, " + FINISH + " AS finish, artist, title, document, dialog, message, place_title FROM plays)"
        + " GROUP BY document, artist, title, document = 0, duration / 1000 * (document = 0)";

    /** The latest plays, those before {@code beforeId} when it is not 0. */
    static String selectPlays(long beforeId, int limit) {
        return "SELECT id, started, listened, position, duration, " + FINISH + ", " + HEARD + ", artist, title, document, dialog, message, place_title FROM plays"
            + (beforeId == 0 ? "" : " WHERE id < " + beforeId) + " ORDER BY id DESC LIMIT " + limit;
    }

    /** What brings a file of an older version to the current one; 0 is no file yet. */
    static ArrayList<String> upgrade(int from) {
        final ArrayList<String> result = new ArrayList<>();
        if (from < 1) {
            result.add("CREATE TABLE plays("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, started INTEGER NOT NULL, "
                + "listened INTEGER NOT NULL DEFAULT 0, position INTEGER NOT NULL DEFAULT 0, duration INTEGER NOT NULL DEFAULT 0, "
                + "finish INTEGER NOT NULL DEFAULT 0, by_hand INTEGER NOT NULL DEFAULT 0, "
                + "artist TEXT, title TEXT, document INTEGER NOT NULL DEFAULT 0, dialog INTEGER NOT NULL DEFAULT 0, message INTEGER NOT NULL DEFAULT 0, "
                + "place TEXT, place_id INTEGER, place_title TEXT)");
        }
        if (from < 2) {
            // how much the wave expected the song to be liked, its mode and the version of its formula
            result.add("ALTER TABLE plays ADD COLUMN expected REAL");
            result.add("ALTER TABLE plays ADD COLUMN wave_mode INTEGER");
            result.add("ALTER TABLE plays ADD COLUMN formula INTEGER");
            // a song is kept by its names, length and file, an artist by the name, a channel by the dialog
            result.add("CREATE TABLE marks("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, kind INTEGER NOT NULL, created INTEGER NOT NULL, "
                + "artist TEXT, title TEXT, duration INTEGER NOT NULL DEFAULT 0, document INTEGER NOT NULL DEFAULT 0, dialog INTEGER NOT NULL DEFAULT 0)");
        }
        return result;
    }
}
