package org.telegram.messenger;

import java.util.ArrayList;

/** Musigram: the file of {@link MusicJournal} as SQL, apart from Android for the tests to run it. */
final class MusicJournalTable {

    static final int VERSION = 7;

    /** {@code wave_mode} of a play outside the wave; null in the records made before version 2. */
    static final int WAVE_NONE = 0;

    /**
     * {@code special} of a play: the wave was from a track, an artist or a place, or was just shaken. Null for the usual
     * one; such plays are left out when formulas are compared.
     */
    static final int FROM_TRACK = 1, FROM_ARTIST = 2, FROM_PLACE = 3, SHAKEN = 4;

    /** {@code origin} of a song that was new when the wave chose it: of the library, or of which channels out of it. Null for the others. */
    static final int NEW_OWN = 1, NEW_SIMILAR = 2, NEW_FORWARDED = 3;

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

    /** Plays after {@code afterId} from the first one, with what the wave has to know. */
    static String selectWave(long afterId) {
        return "SELECT id, started, listened, duration, " + FINISH + ", by_hand, wave_mode, artist, title, document, dialog, message, similar, uncounted, special, background, session, origin FROM plays WHERE id > " + afterId + " ORDER BY id";
    }

    static final String SELECT_MARKS = "SELECT id, kind, created, artist, title, duration, document, dialog FROM marks ORDER BY id";

    /** Rests of similar channels, the latest of each. */
    static final String SELECT_RESTS = "SELECT dialog, MAX(started) FROM rests GROUP BY dialog";

    /**
     * How the tracks went that came up by themselves, in the wave by its mode and, as 0, in the mix of everything:
     * mode, all, listened to, skipped at once, liked. Those that say nothing are left out.
     */
    static String selectMetrics(WaveWeights weights) {
        return selectMetrics("IFNULL(wave_mode, 0)", "(wave_mode > 0 OR place = 'mix' AND place_id = " + MusicController.FILTER_ALL + ")", weights);
    }

    /**
     * While the formula of this version was in use: from its first play to the first one of a later formula. Nothing while
     * it has not played.
     */
    private static String whileUsed(String id, int version) {
        return id + " >= (SELECT MIN(id) FROM plays WHERE formula = " + version + ") AND " + id + " < IFNULL((SELECT MIN(id) FROM plays WHERE formula > " + version + "), " + id + " + 1)";
    }

    /**
     * The same by the version of the formula, in sessions made for these versions to be compared. The one before was in use
     * earlier too, and was compared with its own one before: these plays are not mixed.
     *
     * @param version the later one of the two that are compared
     */
    static String selectFormulas(int version, WaveWeights weights) {
        return selectMetrics("formula", "wave_mode > 0 AND session IS NOT NULL AND " + whileUsed("id", version), weights);
    }

    /**
     * How the energy went from track to track in the usual wave, by the version of the formula: version, pairs of tracks
     * that are both measured, the mean difference, and how many of the differences are sharp ones.
     *
     * @param version as in {@link #selectFormulas}
     */
    static String selectJumps(int version, WaveWeights weights) {
        return "SELECT formula AS mode, COUNT(*), AVG(jump), SUM(jump > " + weights.energySharp + ") FROM (SELECT plays.formula AS formula, ABS(plays.energy - before.energy) AS jump"
            + " FROM plays JOIN plays AS before ON before.id = (SELECT MAX(id) FROM plays AS other WHERE other.id < plays.id)"
            + " WHERE plays.wave_mode > 0 AND before.wave_mode > 0 AND plays.session = before.session AND plays.formula = before.formula"
            + " AND plays.energy IS NOT NULL AND before.energy IS NOT NULL AND plays.by_hand = 0 AND plays.special IS NULL AND before.special IS NULL"
            + " AND " + whileUsed("plays.id", version) + ") GROUP BY formula";
    }

    /** The same for new songs by their {@code origin}. */
    static String selectNew(WaveWeights weights) {
        return selectMetrics("origin", "wave_mode > 0 AND origin IS NOT NULL", weights);
    }

    /** The same for fresh posts of loved artists: one line or none. */
    static String selectFresh(WaveWeights weights) {
        return selectMetrics("fresh", "wave_mode > 0 AND fresh = 1", weights);
    }

    /** The same for new songs by the version of the formula. */
    static String selectNewByFormula(int version, WaveWeights weights) {
        return selectMetrics("formula", "wave_mode > 0 AND origin IS NOT NULL AND session IS NOT NULL AND " + whileUsed("id", version), weights);
    }

    private static String selectMetrics(String by, String where, WaveWeights weights) {
        final String heard = "(" + HEARD + " AND finish != " + MusicJournal.END_DISLIKED + ")";
        final String early = "(finish = " + MusicJournal.END_DISLIKED + " OR finish = " + MusicJournal.END_SKIPPED
            + " AND listened < CASE WHEN duration > 0 THEN MIN(duration * " + weights.earlyShare + ", " + weights.earlyTime + ") ELSE " + weights.unknownLengthTime + " END)";
        return "SELECT mode, COUNT(*), SUM(" + heard + "), SUM(" + early + "), SUM(liked)"
            + " FROM (SELECT " + by + " AS mode, listened, duration, " + FINISH + " AS finish, IFNULL(liked, 0) AS liked FROM plays"
            + " WHERE by_hand = 0 AND uncounted IS NULL AND background IS NULL AND special IS NULL AND " + where + ")"
            + " WHERE " + heard + " OR finish IN (" + MusicJournal.END_SKIPPED + ", " + MusicJournal.END_DISLIKED + ") GROUP BY mode";
    }

    /** Days with the wave since the time. */
    static String selectWaveDays(long since) {
        return "SELECT COUNT(DISTINCT date(started / 1000, 'unixepoch', 'localtime')) FROM plays WHERE wave_mode > 0 AND started >= " + since;
    }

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
        if (from < 3) {
            // liked while it played, for the likes of the wave to be counted
            result.add("ALTER TABLE plays ADD COLUMN liked INTEGER");
        }
        if (from < 4) {
            // the track was of a similar channel, not of the library
            result.add("ALTER TABLE plays ADD COLUMN similar INTEGER");
            // since when a similar channel does not play; stays when the diary is cleared
            result.add("CREATE TABLE rests(id INTEGER PRIMARY KEY AUTOINCREMENT, dialog INTEGER NOT NULL, started INTEGER NOT NULL)");
        }
        if (from < 5) {
            // number of the session, 1 for a play that nobody was near to hear, and for one the user asked not to count
            result.add("ALTER TABLE plays ADD COLUMN session INTEGER");
            result.add("ALTER TABLE plays ADD COLUMN background INTEGER");
            result.add("ALTER TABLE plays ADD COLUMN uncounted INTEGER");
            result.add("ALTER TABLE plays ADD COLUMN special INTEGER");
        }
        if (from < 6) {
            // where a song came from that was new, and 1 for a fresh post of a loved artist
            result.add("ALTER TABLE plays ADD COLUMN origin INTEGER");
            result.add("ALTER TABLE plays ADD COLUMN fresh INTEGER");
        }
        if (from < 7) {
            // place of the song among the measured ones by its energy, from 0 to 1, as it was when the wave chose it
            result.add("ALTER TABLE plays ADD COLUMN energy REAL");
        }
        return result;
    }
}
