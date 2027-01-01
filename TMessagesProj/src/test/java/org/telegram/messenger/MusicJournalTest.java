package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MusicJournalTest {

    /** As version 1 made it: must not change together with the code. */
    private static final String VERSION_1 = "CREATE TABLE plays("
        + "id INTEGER PRIMARY KEY AUTOINCREMENT, started INTEGER NOT NULL, "
        + "listened INTEGER NOT NULL DEFAULT 0, position INTEGER NOT NULL DEFAULT 0, duration INTEGER NOT NULL DEFAULT 0, "
        + "finish INTEGER NOT NULL DEFAULT 0, by_hand INTEGER NOT NULL DEFAULT 0, "
        + "artist TEXT, title TEXT, document INTEGER NOT NULL DEFAULT 0, dialog INTEGER NOT NULL DEFAULT 0, message INTEGER NOT NULL DEFAULT 0, "
        + "place TEXT, place_id INTEGER, place_title TEXT)";
    private static final String COLUMNS_1 = "id, started, listened, position, duration, finish, by_hand, artist, title, document, dialog, message, place, place_id, place_title";

    /** What version 2 added. */
    private static final String[] VERSION_2 = {
        "ALTER TABLE plays ADD COLUMN expected REAL", "ALTER TABLE plays ADD COLUMN wave_mode INTEGER", "ALTER TABLE plays ADD COLUMN formula INTEGER",
        "CREATE TABLE marks(id INTEGER PRIMARY KEY AUTOINCREMENT, kind INTEGER NOT NULL, created INTEGER NOT NULL, "
            + "artist TEXT, title TEXT, duration INTEGER NOT NULL DEFAULT 0, document INTEGER NOT NULL DEFAULT 0, dialog INTEGER NOT NULL DEFAULT 0)"
    };

    /** What version 3 added. */
    private static final String VERSION_3 = "ALTER TABLE plays ADD COLUMN liked INTEGER";

    /** What version 4 added. */
    private static final String[] VERSION_4 = {
        "ALTER TABLE plays ADD COLUMN similar INTEGER", "CREATE TABLE rests(id INTEGER PRIMARY KEY AUTOINCREMENT, dialog INTEGER NOT NULL, started INTEGER NOT NULL)"
    };

    /** What version 5 added. */
    private static final String[] VERSION_5 = {
        "ALTER TABLE plays ADD COLUMN session INTEGER", "ALTER TABLE plays ADD COLUMN background INTEGER", "ALTER TABLE plays ADD COLUMN uncounted INTEGER", "ALTER TABLE plays ADD COLUMN special INTEGER"
    };

    /** What version 6 added. */
    private static final String[] VERSION_6 = {"ALTER TABLE plays ADD COLUMN origin INTEGER", "ALTER TABLE plays ADD COLUMN fresh INTEGER"};

    private Connection connection;
    private Statement database;

    @Before
    public void open() throws SQLException {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        database = connection.createStatement();
    }

    @After
    public void close() throws SQLException {
        connection.close();
    }

    @Test
    public void upgradeKeepsRecords() throws SQLException {
        database.execute(VERSION_1);
        database.execute("INSERT INTO plays VALUES(3, 1000, 200000, 200000, 203000, 1, 1, 'Artist', 'Song', 77, -100, 5, 'source', -100, 'Channel')");
        database.execute("INSERT INTO plays VALUES(4, 2000, 9000, 9000, 180000, 2, 0, NULL, 'It''s', 0, 0, 0, NULL, NULL, NULL)");
        database.execute("INSERT INTO plays VALUES(9, 3000, 0, 0, 0, 0, 1, 'Артист', NULL, 78, 1, 6, 'mix', 2, 'Все')");
        final List<List<Object>> before = rows("SELECT " + COLUMNS_1 + " FROM plays ORDER BY id");
        upgrade(1);
        assertEquals(3, before.size());
        assertEquals(before, rows("SELECT " + COLUMNS_1 + " FROM plays ORDER BY id"));
        for (List<Object> added : rows("SELECT expected, wave_mode, formula FROM plays")) {
            assertEquals(Arrays.asList(null, null, null), added);
        }
        // the numbers of the records go on
        assertEquals(10, play(1, MusicJournal.END_FINISHED, false, 100_000, 0));
    }

    @Test
    public void upgradeOfVersion2KeepsRecords() throws SQLException {
        database.execute(VERSION_1);
        for (String statement : VERSION_2) {
            database.execute(statement);
        }
        play(1, MusicJournal.END_FINISHED, false, 100_000, 0);
        play(2, MusicJournal.END_SKIPPED, true, 5_000, null);
        database.execute("INSERT INTO marks(kind, created, artist, title) VALUES(1, 5, 'Artist', 'Song')");
        final String plays = "SELECT " + COLUMNS_1 + ", expected, wave_mode, formula FROM plays ORDER BY id";
        final List<List<Object>> before = rows(plays), marks = rows(MusicJournalTable.SELECT_MARKS);
        upgrade(2);
        assertEquals(2, before.size());
        assertEquals(before, rows(plays));
        assertEquals(1, marks.size());
        assertEquals(marks, rows(MusicJournalTable.SELECT_MARKS));
        assertEquals(0, number("SELECT COUNT(liked) FROM plays"));
    }

    @Test
    public void upgradeOfVersion3KeepsRecords() throws SQLException {
        database.execute(VERSION_1);
        for (String statement : VERSION_2) {
            database.execute(statement);
        }
        database.execute(VERSION_3);
        play(1, MusicJournal.END_FINISHED, false, 100_000, 4);
        database.execute("UPDATE plays SET liked = 1");
        play(2, MusicJournal.END_SKIPPED, true, 5_000, null);
        database.execute("INSERT INTO marks(kind, created, dialog) VALUES(3, 5, -100)");
        final String plays = "SELECT " + COLUMNS_1 + ", expected, wave_mode, formula, liked FROM plays ORDER BY id";
        final List<List<Object>> before = rows(plays), marks = rows(MusicJournalTable.SELECT_MARKS);
        upgrade(3);
        assertEquals(2, before.size());
        assertEquals(before, rows(plays));
        assertEquals(1, marks.size());
        assertEquals(marks, rows(MusicJournalTable.SELECT_MARKS));
        assertEquals(0, number("SELECT COUNT(similar) FROM plays"));
        assertTrue(rows(MusicJournalTable.SELECT_RESTS).isEmpty());
    }

    @Test
    public void upgradeOfVersion4KeepsRecords() throws SQLException {
        database.execute(VERSION_1);
        for (String statement : VERSION_2) {
            database.execute(statement);
        }
        database.execute(VERSION_3);
        for (String statement : VERSION_4) {
            database.execute(statement);
        }
        play(1, MusicJournal.END_FINISHED, false, 100_000, 4);
        database.execute("UPDATE plays SET liked = 1, similar = 1, expected = 0.4, formula = 2");
        play(2, MusicJournal.END_SKIPPED, true, 5_000, null);
        database.execute("INSERT INTO marks(kind, created, dialog) VALUES(3, 5, -100)");
        database.execute("INSERT INTO rests(dialog, started) VALUES(-5, 10)");
        final String plays = "SELECT " + COLUMNS_1 + ", expected, wave_mode, formula, liked, similar FROM plays ORDER BY id";
        final List<List<Object>> before = rows(plays), marks = rows(MusicJournalTable.SELECT_MARKS), rests = rows(MusicJournalTable.SELECT_RESTS);
        upgrade(4);
        assertEquals(2, before.size());
        assertEquals(before, rows(plays));
        assertEquals(1, marks.size());
        assertEquals(marks, rows(MusicJournalTable.SELECT_MARKS));
        assertEquals(1, rests.size());
        assertEquals(rests, rows(MusicJournalTable.SELECT_RESTS));
        assertEquals(0, number("SELECT COUNT(session) + COUNT(background) + COUNT(uncounted) + COUNT(special) FROM plays"));
        assertEquals(2, rows(MusicJournalTable.selectWave(0)).size());
        // the numbers of the records go on
        assertEquals(3, play(3, MusicJournal.END_FINISHED, false, 100_000, 1));
    }

    @Test
    public void upgradeOfVersion5KeepsRecords() throws SQLException {
        database.execute(VERSION_1);
        for (String statement : VERSION_2) {
            database.execute(statement);
        }
        database.execute(VERSION_3);
        for (String[] version : new String[][]{VERSION_4, VERSION_5}) {
            for (String statement : version) {
                database.execute(statement);
            }
        }
        play(1, MusicJournal.END_FINISHED, false, 100_000, 4);
        database.execute("UPDATE plays SET liked = 1, similar = 1, expected = 0.4, formula = 3, session = 7, background = 1, uncounted = 1, special = 2");
        play(2, MusicJournal.END_SKIPPED, true, 5_000, null);
        database.execute("INSERT INTO marks(kind, created, dialog) VALUES(3, 5, -100)");
        database.execute("INSERT INTO rests(dialog, started) VALUES(-5, 10)");
        final String plays = "SELECT " + COLUMNS_1 + ", expected, wave_mode, formula, liked, similar, session, background, uncounted, special FROM plays ORDER BY id";
        final List<List<Object>> before = rows(plays), marks = rows(MusicJournalTable.SELECT_MARKS), rests = rows(MusicJournalTable.SELECT_RESTS);
        upgrade(5);
        assertEquals(2, before.size());
        assertEquals(before, rows(plays));
        assertEquals(1, marks.size());
        assertEquals(marks, rows(MusicJournalTable.SELECT_MARKS));
        assertEquals(1, rests.size());
        assertEquals(rests, rows(MusicJournalTable.SELECT_RESTS));
        assertEquals(0, number("SELECT COUNT(origin) + COUNT(fresh) FROM plays"));
        assertEquals(3, play(3, MusicJournal.END_FINISHED, false, 100_000, 1));
    }

    @Test
    public void upgradeOfVersion6KeepsRecords() throws SQLException {
        database.execute(VERSION_1);
        for (String statement : VERSION_2) {
            database.execute(statement);
        }
        database.execute(VERSION_3);
        for (String[] version : new String[][]{VERSION_4, VERSION_5, VERSION_6}) {
            for (String statement : version) {
                database.execute(statement);
            }
        }
        play(1, MusicJournal.END_FINISHED, false, 100_000, 4);
        database.execute("UPDATE plays SET liked = 1, similar = 1, expected = 0.4, formula = 4, session = 7, background = 1, uncounted = 1, special = 2, origin = 3, fresh = 1");
        play(2, MusicJournal.END_SKIPPED, true, 5_000, null);
        database.execute("INSERT INTO marks(kind, created, dialog) VALUES(3, 5, -100)");
        database.execute("INSERT INTO rests(dialog, started) VALUES(-5, 10)");
        final String plays = "SELECT " + COLUMNS_1 + ", expected, wave_mode, formula, liked, similar, session, background, uncounted, special, origin, fresh FROM plays ORDER BY id";
        final List<List<Object>> before = rows(plays), marks = rows(MusicJournalTable.SELECT_MARKS), rests = rows(MusicJournalTable.SELECT_RESTS);
        upgrade(6);
        assertEquals(2, before.size());
        assertEquals(before, rows(plays));
        assertEquals(1, marks.size());
        assertEquals(marks, rows(MusicJournalTable.SELECT_MARKS));
        assertEquals(1, rests.size());
        assertEquals(rests, rows(MusicJournalTable.SELECT_RESTS));
        assertEquals(0, number("SELECT COUNT(energy) FROM plays"));
        assertEquals(3, play(3, MusicJournal.END_FINISHED, false, 100_000, 1));
    }

    @Test
    public void jumpsOfEnergy() throws SQLException {
        upgrade(0);
        final double[] energies = {0.1, 0.9, 0.8, 0.2, 0.3, 0.3, 0.9, 0.1, 0.2, 0.9};
        for (int i = 1; i <= energies.length; i++) {
            play(i, MusicJournal.END_FINISHED, false, 100_000, 1);
            database.execute("UPDATE plays SET formula = 5, session = 1, energy = " + energies[i - 1] + " WHERE document = " + i);
        }
        database.execute("UPDATE plays SET energy = NULL WHERE document = 4");  // neither of its two pairs counts
        database.execute("UPDATE plays SET formula = 4, session = 2 WHERE document IN (6, 7)"); // another session is no pair
        database.execute("UPDATE plays SET session = 3 WHERE document >= 8");
        database.execute("UPDATE plays SET by_hand = 1 WHERE document = 10");
        final List<List<Object>> jumps = rows(MusicJournalTable.selectJumps(5, new WaveWeights()) + " ORDER BY mode");
        assertEquals(2, jumps.size());
        assertEquals(Arrays.asList((Object) 4, 1), jumps.get(0).subList(0, 2));
        assertEquals(0.6, (Double) jumps.get(0).get(2), 1e-9);
        assertEquals(1, jumps.get(0).get(3));
        assertEquals(Arrays.asList((Object) 5, 3), jumps.get(1).subList(0, 2)); // 1-2, 2-3 and 8-9
        assertEquals(1 / 3., (Double) jumps.get(1).get(2), 1e-9);
        assertEquals(1, jumps.get(1).get(3));
    }

    @Test
    public void similarFileIsKeptByTheUpgrade() throws SQLException {
        // as version 1 made it
        database.execute("CREATE TABLE state(id INTEGER PRIMARY KEY, user INTEGER, started INTEGER, paused INTEGER)");
        database.execute("CREATE TABLE seeds(id INTEGER PRIMARY KEY, place INTEGER NOT NULL, asked INTEGER NOT NULL, similar TEXT)");
        database.execute("CREATE TABLE channels(id INTEGER PRIMARY KEY, updated INTEGER NOT NULL, count INTEGER NOT NULL, data BLOB NOT NULL)");
        database.execute("CREATE TABLE tracks(dialog INTEGER NOT NULL, id INTEGER NOT NULL, date INTEGER NOT NULL, data BLOB NOT NULL, PRIMARY KEY(dialog, id))");
        database.execute("INSERT INTO state VALUES(1, 10, 20, 30)");
        database.execute("INSERT INTO seeds VALUES(-1, 0, 5, '-2')");
        database.execute("INSERT INTO channels VALUES(-2, 5, 1, x'00')");
        database.execute("INSERT INTO tracks VALUES(-2, 1, 5, x'00')");
        for (String statement : MusicSimilarTable.upgrade(1)) {
            database.execute(statement);
        }
        assertEquals(Arrays.asList((Object) 1, 10, 20, 30, 0), rows("SELECT id, user, started, paused, forwarded FROM state").get(0));
        assertEquals(3, number("SELECT (SELECT COUNT(*) FROM seeds) + (SELECT COUNT(*) FROM channels) + (SELECT COUNT(*) FROM tracks)"));
        assertEquals(0, number("SELECT COUNT(*) FROM forwards"));
        assertEquals(0, number("SELECT COUNT(*) FROM starters"));
        for (String table : MusicSimilarTable.TABLES) {
            database.execute("DROP TABLE " + table);
        }
        for (String statement : MusicSimilarTable.upgrade(0)) {
            database.execute(statement);
        }
        assertEquals(0, number("SELECT COUNT(forwarded) FROM state"));
        database.execute("DROP TABLE starters"); // as version 2 was
        database.execute("INSERT INTO forwards VALUES(-3, 0)");
        for (String statement : MusicSimilarTable.upgrade(2)) {
            database.execute(statement);
        }
        assertEquals(1, number("SELECT COUNT(*) FROM forwards"));
        assertEquals(0, number("SELECT COUNT(name) + COUNT(place) + COUNT(id) FROM starters"));
    }

    /** The plays of version 3 from before version 4 stay with their own comparison. */
    @Test
    public void comparisonsAreNotMixed() throws SQLException {
        upgrade(0);
        // the formulas as they went one after another: 3 against 2, 4 against 3, and 5 against 4
        final int[] formulas = {3, 2, 3, 3, 4, 3, 4, 4, 5, 4, 5};
        final String[] compared = new String[3];
        for (int i = 0; i < 3; i++) {
            compared[i] = MusicJournalTable.selectFormulas(3 + i, new WaveWeights()) + " ORDER BY mode";
        }
        for (int i = 0; i < formulas.length; i++) {
            if (i == 8) {
                assertTrue(rows(compared[2]).isEmpty()); // formula 5 has not played yet
                assertEquals(Arrays.asList(Arrays.asList((Object) 3, 1, 1, 0, 0), Arrays.asList((Object) 4, 3, 3, 0, 0)), rows(compared[1]));
            }
            play(i + 1, MusicJournal.END_FINISHED, false, 100_000, 1);
            database.execute("UPDATE plays SET session = 1, formula = " + formulas[i] + " WHERE document = " + (i + 1));
        }
        assertEquals(Arrays.asList(Arrays.asList((Object) 2, 1, 1, 0, 0), Arrays.asList((Object) 3, 3, 3, 0, 0)), rows(compared[0]));
        assertEquals(Arrays.asList(Arrays.asList((Object) 3, 1, 1, 0, 0), Arrays.asList((Object) 4, 3, 3, 0, 0)), rows(compared[1]));
        assertEquals(Arrays.asList(Arrays.asList((Object) 4, 1, 1, 0, 0), Arrays.asList((Object) 5, 2, 2, 0, 0)), rows(compared[2]));
    }

    @Test
    public void newMusicByItsOrigin() throws SQLException {
        upgrade(0);
        for (int i = 1; i <= 7; i++) {
            play(i, i == 3 ? MusicJournal.END_SKIPPED : MusicJournal.END_FINISHED, false, i == 3 ? 5_000 : 100_000, 4);
        }
        database.execute("UPDATE plays SET session = 1, formula = 4");
        database.execute("UPDATE plays SET origin = 1, fresh = 1 WHERE document = 1");
        database.execute("UPDATE plays SET origin = 2, formula = 3 WHERE document = 2");
        database.execute("UPDATE plays SET origin = 3 WHERE document IN (3, 4, 5)");
        database.execute("UPDATE plays SET uncounted = 1 WHERE document = 5");
        final WaveWeights weights = new WaveWeights();
        assertEquals(Arrays.asList(Arrays.asList((Object) 1, 1, 1, 0, 0), Arrays.asList((Object) 2, 1, 1, 0, 0), Arrays.asList((Object) 3, 2, 1, 1, 0)), rows(MusicJournalTable.selectNew(weights) + " ORDER BY mode"));
        assertEquals(Arrays.asList(Arrays.asList((Object) 1, 1, 1, 0, 0)), rows(MusicJournalTable.selectFresh(weights)));
        assertEquals(Arrays.asList(Arrays.asList((Object) 3, 1, 1, 0, 0), Arrays.asList((Object) 4, 3, 2, 1, 0)), rows(MusicJournalTable.selectNewByFormula(4, weights) + " ORDER BY mode"));
        assertEquals(3, rows(MusicJournalTable.selectWave(0)).get(2).get(17));
    }

    @Test
    public void backgroundIsReadAndNotCompared() throws SQLException {
        upgrade(0);
        play(1, MusicJournal.END_FINISHED, false, 100_000, 1);
        play(2, MusicJournal.END_FINISHED, false, 100_000, 1);
        database.execute("UPDATE plays SET background = 1 WHERE document = 2");
        assertEquals(1, rows(MusicJournalTable.selectMetrics(new WaveWeights())).get(0).get(1));
        assertEquals(1, rows(MusicJournalTable.selectWave(0)).get(1).get(15));
        database.execute("UPDATE plays SET background = NULL WHERE document = 2"); // the user has shown up
        assertEquals(2, rows(MusicJournalTable.selectMetrics(new WaveWeights())).get(0).get(1));
    }

    @Test
    public void metricsLeaveOutWhatWasAskedFor() throws SQLException {
        upgrade(0);
        play(1, MusicJournal.END_FINISHED, false, 100_000, 1);
        play(2, MusicJournal.END_FINISHED, false, 100_000, 1);
        play(3, MusicJournal.END_FINISHED, false, 100_000, 1);
        database.execute("UPDATE plays SET uncounted = 1 WHERE document = 2");
        database.execute("UPDATE plays SET special = " + MusicJournalTable.SHAKEN + " WHERE document = 3");
        final List<List<Object>> metrics = rows(MusicJournalTable.selectMetrics(new WaveWeights()));
        assertEquals(1, metrics.size());
        assertEquals(1, metrics.get(0).get(1));
        final List<List<Object>> wave = rows(MusicJournalTable.selectWave(0));
        assertEquals(1, wave.get(1).get(13));
        assertEquals(MusicJournalTable.SHAKEN, wave.get(2).get(14));
    }

    @Test
    public void formulasAreCompared() throws SQLException {
        upgrade(0);
        for (int i = 1; i <= 8; i++) {
            play(i, i == 2 ? MusicJournal.END_SKIPPED : MusicJournal.END_FINISHED, false, i == 2 ? 5_000 : 100_000, 1);
        }
        database.execute("UPDATE plays SET formula = 4, session = 1");
        database.execute("UPDATE plays SET formula = 3, session = 5, liked = 1 WHERE document = 3");
        database.execute("UPDATE plays SET formula = 3, session = NULL WHERE document = 4"); // before there were sessions
        database.execute("UPDATE plays SET special = " + MusicJournalTable.SHAKEN + " WHERE document = 5");
        database.execute("UPDATE plays SET background = 1 WHERE document = 6");
        database.execute("UPDATE plays SET uncounted = 1 WHERE document = 7");
        database.execute("UPDATE plays SET wave_mode = 0, formula = NULL, session = NULL WHERE document = 8");
        final List<List<Object>> formulas = rows(MusicJournalTable.selectFormulas(4, new WaveWeights()) + " ORDER BY mode");
        assertEquals(Arrays.asList(Arrays.asList((Object) 3, 1, 1, 0, 1), Arrays.asList((Object) 4, 2, 1, 1, 0)), formulas);
        final List<List<Object>> wave = rows(MusicJournalTable.selectWave(0));
        assertEquals(5, wave.get(2).get(16));
        assertNull(wave.get(3).get(16));
    }

    /** As when the diary is cleared. */
    @Test
    public void restsStayWithoutPlays() throws SQLException {
        upgrade(0);
        play(1, MusicJournal.END_SKIPPED, false, 5_000, 4);
        database.execute("INSERT INTO rests(dialog, started) VALUES(-5, 10), (-5, 30), (-6, 20)");
        database.execute("DELETE FROM plays");
        final List<List<Object>> rests = rows(MusicJournalTable.SELECT_RESTS + " ORDER BY dialog");
        assertEquals(2, rests.size());
        assertEquals(20, ((Number) rests.get(0).get(1)).longValue());
        assertEquals(30, ((Number) rests.get(1).get(1)).longValue());
    }

    @Test
    public void waveReadsOnFromTheLastPlay() throws SQLException {
        upgrade(0);
        play(1, MusicJournal.END_SKIPPED, false, 5_000, null);
        final long second = play(2, MusicJournal.END_FINISHED, true, 100_000, 0);
        final long third = play(3, MusicJournal.END_DISLIKED, false, 7_000, 2);
        assertEquals(3, rows(MusicJournalTable.selectWave(0)).size());
        assertEquals(MusicJournal.END_LEFT, rows(MusicJournalTable.selectWave(0)).get(0).get(4)); // an old one before a chosen one
        final List<List<Object>> rest = rows(MusicJournalTable.selectWave(second));
        assertEquals(1, rest.size());
        assertEquals(third, ((Number) rest.get(0).get(0)).longValue());
        assertEquals(MusicJournal.END_DISLIKED, rest.get(0).get(4));
        assertEquals(2, rest.get(0).get(6));
    }

    @Test
    public void metricsOfWaveAndMix() throws SQLException {
        upgrade(0);
        play(1, MusicJournal.END_FINISHED, false, 100_000, 1);
        database.execute("UPDATE plays SET liked = 1");
        play(2, MusicJournal.END_SKIPPED, false, 5_000, 1);
        play(3, MusicJournal.END_SKIPPED, false, 25_000, 1);  // neither listened to nor skipped at once
        play(4, MusicJournal.END_DISLIKED, false, 60_000, 1); // however long it played
        play(5, MusicJournal.END_LEFT, false, 5_000, 1);      // says nothing
        play(6, MusicJournal.END_FINISHED, true, 100_000, 1); // chosen by hand
        play(7, MusicJournal.END_FINISHED, false, 100_000, 0); // of a channel
        play(8, MusicJournal.END_FINISHED, false, 100_000, 0);
        database.execute("UPDATE plays SET place = 'mix', place_id = " + MusicController.FILTER_ALL + " WHERE document = 8");
        final List<List<Object>> metrics = rows(MusicJournalTable.selectMetrics(new WaveWeights()) + " ORDER BY mode");
        assertEquals(Arrays.asList(Arrays.asList((Object) 0, 1, 1, 0, 0), Arrays.asList((Object) 1, 4, 1, 2, 1)), metrics);
        assertEquals(1, number(MusicJournalTable.selectWaveDays(0)));
        assertEquals(0, number(MusicJournalTable.selectWaveDays(2)));
    }

    @Test
    public void upgradedIsTheSameAsNew() throws SQLException {
        database.execute(VERSION_1);
        upgrade(1);
        final List<List<Object>> plays = rows("PRAGMA table_info(plays)"), marks = rows("PRAGMA table_info(marks)"), rests = rows("PRAGMA table_info(rests)");
        close();
        open();
        upgrade(0);
        assertEquals(rows("PRAGMA table_info(plays)"), plays);
        assertEquals(rows("PRAGMA table_info(marks)"), marks);
        assertEquals(rows("PRAGMA table_info(rests)"), rests);
        assertFalse(marks.isEmpty());
    }

    @Test
    public void currentVersionNeedsNothing() {
        assertTrue(MusicJournalTable.upgrade(MusicJournalTable.VERSION).isEmpty());
    }

    @Test
    public void oldSkipBeforeChosenTrackIsNotSkip() throws SQLException {
        database.execute(VERSION_1);
        upgrade(1);
        play(1, MusicJournal.END_SKIPPED, false, 5_000, null);  // left for a chosen one
        play(2, MusicJournal.END_SKIPPED, true, 5_000, null);   // "next"
        play(3, MusicJournal.END_FINISHED, false, 100_000, null);
        play(4, MusicJournal.END_STOPPED, true, 5_000, null);
        play(5, MusicJournal.END_SKIPPED, false, 5_000, null);  // nothing after it
        assertEquals(Arrays.asList(MusicJournal.END_SKIPPED, MusicJournal.END_STOPPED, MusicJournal.END_FINISHED, MusicJournal.END_SKIPPED, MusicJournal.END_LEFT), ends(0));
        assertEquals(0, skips(1));
        assertEquals(1, skips(2));
        assertEquals(1, skips(5));
        // only read so
        assertEquals(3, number("SELECT COUNT(*) FROM plays WHERE finish = " + MusicJournal.END_SKIPPED));
    }

    @Test
    public void repairLooksPastThePage() throws SQLException {
        upgrade(0);
        play(1, MusicJournal.END_SKIPPED, false, 5_000, null);
        final long chosen = play(2, MusicJournal.END_FINISHED, true, 100_000, 0);
        assertEquals(Arrays.asList(MusicJournal.END_LEFT), ends(chosen));
    }

    @Test
    public void newSkipStaysSkip() throws SQLException {
        upgrade(0);
        // the track after "next" did not start, and another one was chosen
        play(1, MusicJournal.END_SKIPPED, false, 5_000, MusicJournalTable.WAVE_NONE);
        play(2, MusicJournal.END_FINISHED, true, 100_000, MusicJournalTable.WAVE_NONE);
        assertEquals(Arrays.asList(MusicJournal.END_FINISHED, MusicJournal.END_SKIPPED), ends(0));
        assertEquals(1, skips(1));
    }

    @Test
    public void statsOfSong() throws SQLException {
        upgrade(0);
        play(1, MusicJournal.END_FINISHED, false, 100_000, 0);
        play(1, MusicJournal.END_SKIPPED, false, 60_000, 0); // heard by then
        play(1, MusicJournal.END_SKIPPED, false, 5_000, 0);
        final long last = play(1, MusicJournal.END_LEFT, false, 4_000, 0);
        final List<List<Object>> stats = rows(MusicJournalTable.SELECT_STATS);
        assertEquals(1, stats.size());
        final List<Object> song = stats.get(0);
        assertEquals(last, ((Number) song.get(0)).longValue());
        assertEquals(169_000, ((Number) song.get(2)).longValue());
        assertEquals(MusicJournal.END_LEFT, song.get(5));
        assertEquals(2, song.get(13));
        assertEquals(1, song.get(14));
        assertNull(song.get(12));
    }

    private void upgrade(int from) throws SQLException {
        for (String statement : MusicJournalTable.upgrade(from)) {
            database.execute(statement);
        }
    }

    /** A play of a track of 100 seconds. */
    private long play(int document, int end, boolean byHand, int listened, Integer waveMode) throws SQLException {
        database.execute("INSERT INTO plays(started, listened, duration, finish, by_hand, artist, title, document, wave_mode) VALUES(1, "
            + listened + ", 100000, " + end + ", " + (byHand ? 1 : 0) + ", 'Artist', 'Song " + document + "', " + document + ", " + waveMode + ")");
        return number("SELECT MAX(id) FROM plays");
    }

    /** Kinds of the end as the diary reads them, the latest first. */
    private List<Object> ends(long beforeId) throws SQLException {
        final List<Object> result = new ArrayList<>();
        for (List<Object> row : rows(MusicJournalTable.selectPlays(beforeId, 100))) {
            result.add(row.get(5));
        }
        return result;
    }

    private int skips(int document) throws SQLException {
        for (List<Object> row : rows(MusicJournalTable.SELECT_STATS)) {
            if (((Number) row.get(9)).intValue() == document) {
                return ((Number) row.get(14)).intValue();
            }
        }
        throw new AssertionError("no song " + document);
    }

    private long number(String query) throws SQLException {
        return ((Number) rows(query).get(0).get(0)).longValue();
    }

    private List<List<Object>> rows(String query) throws SQLException {
        final List<List<Object>> result = new ArrayList<>();
        try (ResultSet cursor = database.executeQuery(query)) {
            while (cursor.next()) {
                final List<Object> row = new ArrayList<>();
                for (int i = 1; i <= cursor.getMetaData().getColumnCount(); i++) {
                    row.add(cursor.getObject(i));
                }
                result.add(row);
            }
        }
        return result;
    }
}
