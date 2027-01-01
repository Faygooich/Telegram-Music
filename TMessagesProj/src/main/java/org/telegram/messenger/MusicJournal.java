package org.telegram.messenger;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.SystemClock;

import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Musigram: the diary of what was played. It is written while the music plays, because what was not written down can not
 * be found out later: the wave, the mixes and the results of the year are to be made of it.
 * <p>
 * It lives in a file of its own, on this phone only, and belongs to the user, not to the place of the account in the app:
 * it stays after logging out and is there again when the same person signs in.
 * <p>
 * A play keeps the names of the track as they were, and copies of a song are put together only when the journal is read:
 * better rules for that later will work for the old records too.
 */
public final class MusicJournal {

    /** Still plays, or the app was closed by the system in the middle. */
    public static final int END_NONE = 0;
    /** Came to its end by itself. */
    public static final int END_FINISHED = 1;
    /** The user asked for the next track. */
    public static final int END_SKIPPED = 2;
    /** The player was closed. */
    public static final int END_STOPPED = 3;
    /** Another track took its place: the previous one, a chosen one, or the file did not play. Says nothing about the song. */
    public static final int END_LEFT = 4;
    /** The user asked never to play it in the wave again. */
    public static final int END_DISLIKED = 5;

    /** As long as this may be lost when the system closes the app, milliseconds. */
    private static final int SAVE_EVERY = 20_000;

    /** One play of a track. */
    public static class Entry {
        public long id;
        /** Time of the clock, milliseconds. */
        public long started;
        /** Milliseconds of the track. */
        public long listened, position, duration;
        public int end;
        public boolean heard;
        public String artist, title;
        public long documentId, dialogId;
        public int messageId;
        /** Name of what it was started from, null when not known. */
        public String place;

        public MusicSong song() {
            return new MusicSong(artist, title, duration / 1000., documentId);
        }

        /** The track is on now. */
        public boolean isCurrent() {
            return end == END_NONE && current != null && current.id == id;
        }
    }

    /** All plays of a song, of any of its copies. */
    public static class Stats {
        /** The latest play. */
        public Entry last;
        /** Plays listened to, and the ones left before that for another track. */
        public int plays, skips;
        public long listened;
    }

    /** What is kept out of the wave: a song, an artist or a channel. */
    public static class Mark {
        /** Known once it is written, on the queue. */
        volatile long id;
        final int kind;
        final long created;
        public final String artist, title;
        final long duration, documentId;
        public final long dialogId;

        Mark(int kind, long created, String artist, String title, long duration, long documentId, long dialogId) {
            this.kind = kind;
            this.created = created;
            this.artist = artist;
            this.title = title;
            this.duration = duration;
            this.documentId = documentId;
            this.dialogId = dialogId;
        }

        static Mark ofSong(MessageObject track) {
            final TLRPC.Document document = track.getDocument();
            return new Mark(MusicJournalTable.MARK_SONG, System.currentTimeMillis(), track.getMusicAuthor(false), track.getMusicTitle(), (long) (track.getDuration() * 1000),
                document == null || document.access_hash == 0 ? 0 : document.id, track.getDialogId());
        }

        static Mark ofArtist(String name) {
            return new Mark(MusicJournalTable.MARK_ARTIST, System.currentTimeMillis(), name, null, 0, 0, 0);
        }

        /** @param name for a channel that the app may not know later */
        static Mark ofPlace(long dialogId, String name) {
            return new Mark(MusicJournalTable.MARK_CHANNEL, System.currentTimeMillis(), null, name, 0, 0, dialogId);
        }

        public boolean isSong() {
            return kind == MusicJournalTable.MARK_SONG;
        }

        public boolean isArtist() {
            return kind == MusicJournalTable.MARK_ARTIST;
        }

        public boolean isPlace() {
            return kind == MusicJournalTable.MARK_CHANNEL;
        }

        private MusicSong song;

        /** Of a song only. */
        MusicSong song() {
            if (song == null) {
                song = new MusicSong(artist, title, duration / 1000., documentId);
            }
            return song;
        }

        /** The song as a record of the diary. */
        public Entry entry() {
            final Entry entry = new Entry();
            entry.id = id;
            entry.artist = artist;
            entry.title = title;
            entry.duration = duration;
            entry.documentId = documentId;
            entry.dialogId = dialogId;
            return entry;
        }
    }

    /** A play as the wave reads it. */
    static class WavePlay {
        long id, time, listened, duration, place;
        int post, end, mode;
        boolean byHand, similar, uncounted, background;
        /** Of {@link MusicJournalTable#FROM_TRACK} and others, 0 when the wave was the usual one. */
        int special;
        /** Of {@link WaveSessions}, 0 outside the wave and in old records. */
        int session;
        /** {@link MusicJournalTable#NEW_OWN} and others, 0 when the song was not new or that is not known. */
        int origin;
        MusicSong song;
    }

    /** How the tracks went that came up by themselves: by mode of the wave, the first are those of the mix of everything. */
    public static class Metrics {
        public final int[] all = new int[MusicWave.UNKNOWN + 1], heard = new int[all.length], early = new int[all.length], liked = new int[all.length];
        /** Of the last seven, those with the wave. */
        public int days;
        /** The formulas that are compared: the one in use and the one before it. */
        public final Formula formula = new Formula(WaveWeights.CURRENT.version), previous = new Formula(WaveWeights.PREVIOUS.version);
        /** What was compared before the formula in use, the latest first. */
        public final Comparison[] past = {new Comparison(4), new Comparison(3)};
        /** New songs by where they came from, and by the formula. */
        public final Formula newOwn = new Formula(MusicJournalTable.NEW_OWN), newSimilar = new Formula(MusicJournalTable.NEW_SIMILAR), newForwarded = new Formula(MusicJournalTable.NEW_FORWARDED);
        public final Formula fresh = new Formula(1), newFormula = new Formula(formula.version), newPrevious = new Formula(previous.version);
    }

    /** A formula that was in use and the one before it, and how both went with new songs. */
    public static class Comparison {
        public final Formula formula, previous, newFormula, newPrevious;

        Comparison(int version) {
            formula = new Formula(version);
            previous = new Formula(version - 1);
            newFormula = new Formula(version);
            newPrevious = new Formula(version - 1);
        }
    }

    /** Plays of a version of the formula, or of another part of the wave by its number. */
    public static class Formula {
        public final int version;
        public int all, heard, early, liked;
        /** Neighbours that are both measured, sharp jumps of the energy between them, and the mean difference from 0 to 1. */
        public int pairs, jumps;
        public double difference;

        Formula(int version) {
            this.version = version;
        }
    }

    /* writing: on the main thread, called by the player */

    private static class Play extends MusicPlay {
        final MessageObject track;
        final long userId;
        /** Of the wave that has chosen it, 0 when it was not the wave. */
        int waveMode;
        /** It began when nobody was near, and nobody has shown up since. */
        boolean background;
        final long started = System.currentTimeMillis();
        long savedAt = SystemClock.elapsedRealtime();
        /** Known once the first record is made, on the queue. */
        volatile long id = -1;

        Play(MessageObject track, long userId) {
            this.track = track;
            this.userId = userId;
        }
    }

    private static volatile Play current;
    /** The track that starts was chosen itself and did not just come up in the queue. */
    static boolean byHand;
    /** The track that plays is being left with "next", from any place: the player, a swipe, the notification, a headset. */
    static boolean skipping;
    /** The track that plays is being left because the user does not want it in the wave any more. */
    static boolean disliking;
    private static Play disliked;
    /** When the user last touched the app or a button of the player, by the clock that never goes back. */
    private static long lastAction = SystemClock.elapsedRealtime();

    /** The user is here: on the main thread, at every touch of the app and every button of the notification or a headset. */
    public static void onAction() {
        lastAction = SystemClock.elapsedRealtime();
        final Play play = current;
        if (play != null && play.background) {
            play.background = false;
            final ContentValues values = new ContentValues();
            values.putNull("background");
            run(play.userId, database -> database.update("plays", values, "id = " + play.id, null));
        }
    }

    /** Tracks left with "next" or a dislike since the app was started. */
    private static int skips;

    public static int getSkips() {
        return skips;
    }

    static void onStarted(MessageObject track) {
        final long userId = UserConfig.getInstance(track.currentAccount).getClientUserId();
        if (!track.isMusic() || userId == 0) {
            return;
        }
        final MusicWave wave = MusicWave.getInstance(track.currentAccount);
        wave.onStarting(track);
        final Play play = current = new Play(track, userId);
        play.duration = (long) (track.getDuration() * 1000);
        final TLRPC.Document document = track.getDocument();
        final ContentValues values = new ContentValues();
        values.put("started", play.started);
        values.put("duration", play.duration);
        values.put("by_hand", byHand);
        final MusicWave.Pick pick = MusicWave.pickOf(track);
        play.waveMode = pick == null ? MusicJournalTable.WAVE_NONE : pick.mode;
        values.put("wave_mode", play.waveMode);
        if (pick != null) {
            values.put("expected", pick.expected);
            values.put("formula", pick.formula);
            values.put("session", pick.session);
            values.put("similar", pick.similar);
            if (pick.origin != 0) {
                values.put("origin", pick.origin);
            }
            if (pick.fresh) {
                values.put("fresh", 1);
            }
            if (pick.special != 0) {
                values.put("special", pick.special);
            }
            if (!Double.isNaN(pick.energy)) {
                values.put("energy", pick.energy);
            }
        }
        play.background = MusicPlay.isInBackground(byHand || skipping, MusicController.getSleepMinutes() != 0, SystemClock.elapsedRealtime() - lastAction, WaveWeights.CURRENT);
        if (play.background) {
            values.put("background", 1);
        }
        if (wave.isUncounted()) {
            values.put("uncounted", 1);
        }
        values.put("artist", track.getMusicAuthor(false));
        values.put("title", track.getMusicTitle());
        // files of the phone have made up numbers that may go to another file later
        values.put("document", document == null || document.access_hash == 0 ? 0 : document.id);
        values.put("dialog", track.getDialogId());
        values.put("message", track.getId());
        putPlace(values, MusicController.playingKey, MusicController.playingTitle);
        run(userId, database -> play.id = database.insert("plays", null, values));
    }

    static void onProgress(MessageObject track, long position, long duration) {
        final Play play = current;
        if (play == null || play.track != track) {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        play.progress(position, duration, now);
        if (now - play.savedAt >= SAVE_EVERY) {
            save(play, END_NONE);
            MusicWave.onHeard(track);
            MusicWave.getInstance(track.currentAccount).onSound();
        }
    }

    /** The track ends before its end, and has begun after its beginning: what was left out is silence, nothing was missed. */
    static void onSilence(long silence) {
        if (current != null) {
            current.listened += silence;
        }
    }

    static void onPaused() {
        if (current != null) {
            current.pause();
            save(current, END_NONE);
        }
    }

    /** Another track is about to take the place of the current one, or the same one starts anew. */
    static void onLeft() {
        if (current != null) {
            close(current.endOnLeaving(skipping));
        }
    }

    static void onFailed(MessageObject track) {
        if (current != null && current.track == track) {
            current.fail();
        }
    }

    static void onFinished() {
        close(END_FINISHED);
    }

    static void onStopped() {
        close(END_STOPPED);
    }

    private static void close(int end) {
        final Play play = current;
        current = null;
        if (play != null) {
            if (disliking || end == END_SKIPPED) {
                skips++;
            }
            disliked = disliking ? play : null;
            save(play, disliking ? END_DISLIKED : end);
        }
    }

    /**
     * The dislike was taken back at once: the play says nothing about the song.
     *
     * @return when that play began, 0 when it is not known
     */
    static long onDislikeUndone(MessageObject track) {
        if (disliked == null || disliked.track != track) {
            return 0;
        }
        save(disliked, END_LEFT);
        final long started = disliked.started;
        disliked = null;
        return started;
    }

    /** The track that plays says nothing about the taste. */
    static void onUncounted(int account) {
        final Play play = current;
        if (play != null && play.track.currentAccount == account) {
            final ContentValues values = new ContentValues();
            values.put("uncounted", 1);
            run(play.userId, database -> database.update("plays", values, "id = " + play.id, null));
        }
    }

    /** The heart was tapped, or the track was put to a playlist, or that was taken back. */
    static void onLiked(MessageObject track, boolean liked) {
        final Play play = current;
        if (play == null || play.waveMode == MusicJournalTable.WAVE_NONE || !MusicSong.isSame(play.track, track)) {
            return;
        }
        final ContentValues values = new ContentValues();
        values.put("liked", liked);
        run(play.userId, database -> database.update("plays", values, "id = " + play.id, null));
    }

    /* what is kept out of the wave: it stays when the diary is cleared */

    static void addMark(int account, Mark mark) {
        final ContentValues values = new ContentValues();
        values.put("kind", mark.kind);
        values.put("created", mark.created);
        values.put("artist", mark.artist);
        values.put("title", mark.title);
        values.put("duration", mark.duration);
        values.put("document", mark.documentId);
        values.put("dialog", mark.dialogId);
        run(UserConfig.getInstance(account).getClientUserId(), database -> mark.id = database.insert("marks", null, values));
    }

    static void removeMark(int account, Mark mark) {
        run(UserConfig.getInstance(account).getClientUserId(), database -> database.delete("marks", "id = " + mark.id, null));
    }

    static void loadMarks(int account, Utilities.Callback<ArrayList<Mark>> callback) {
        final long userId = UserConfig.getInstance(account).getClientUserId();
        queue.postRunnable(() -> {
            ArrayList<Mark> marks = new ArrayList<>();
            try {
                marks = readMarks(open(userId));
            } catch (Exception e) {
                FileLog.e(e);
            }
            final ArrayList<Mark> result = marks;
            AndroidUtilities.runOnUIThread(() -> callback.run(result));
        });
    }

    private static ArrayList<Mark> readMarks(SQLiteDatabase database) {
        final ArrayList<Mark> result = new ArrayList<>();
        try (Cursor cursor = database.rawQuery(MusicJournalTable.SELECT_MARKS, null)) {
            while (cursor.moveToNext()) {
                final Mark mark = new Mark(cursor.getInt(1), cursor.getLong(2), cursor.getString(3), cursor.getString(4), cursor.getLong(5), cursor.getLong(6), cursor.getLong(7));
                mark.id = cursor.getLong(0);
                result.add(mark);
            }
        }
        return result;
    }

    /* similar channels that rest: this stays too */

    static void addRest(int account, long dialogId, long started) {
        final ContentValues values = new ContentValues();
        values.put("dialog", dialogId);
        values.put("started", started);
        run(UserConfig.getInstance(account).getClientUserId(), database -> database.insert("rests", null, values));
    }

    /** The dislike it began with was taken back. */
    static void removeRest(int account, long dialogId, long started) {
        run(UserConfig.getInstance(account).getClientUserId(), database -> database.delete("rests", "dialog = " + dialogId + " AND started = " + started, null));
    }

    /** By channel, when its latest rest began. Gives nothing at all when the file can not be read. */
    static void loadRests(int account, Utilities.Callback<HashMap<Long, Long>> callback) {
        read(account, callback, database -> {
            final HashMap<Long, Long> result = new HashMap<>();
            try (Cursor cursor = database.rawQuery(MusicJournalTable.SELECT_RESTS, null)) {
                while (cursor.moveToNext()) {
                    result.put(cursor.getLong(0), cursor.getLong(1));
                }
            }
            return result;
        });
    }

    private static void save(Play play, int end) {
        play.savedAt = SystemClock.elapsedRealtime();
        final ContentValues values = new ContentValues();
        values.put("listened", play.listened);
        values.put("position", play.position);
        values.put("duration", play.duration);
        values.put("finish", end);
        run(play.userId, database -> database.update("plays", values, "id = " + play.id, null));
    }

    private static final Pattern PLACE = Pattern.compile("([a-z]+)\\d*_?(-?\\d+)?.*", Pattern.DOTALL);

    /** @param key one of the keys of {@link MusicController#play}, the number of the account in it means nothing later */
    private static void putPlace(ContentValues values, String key, CharSequence title) {
        final Matcher matcher = key == null ? null : PLACE.matcher(key);
        if (matcher == null || !matcher.matches()) {
            return;
        }
        final String kind = matcher.group(1);
        values.put("place", kind);
        values.put("place_title", title == null ? null : title.toString());
        if (("source".equals(kind) || "mix".equals(kind)) && matcher.group(2) != null) {
            values.put("place_id", Long.parseLong(matcher.group(2)));
        }
    }

    /* reading */

    /** Plays from the latest one, those before {@code beforeId}, or from the start when it is 0. */
    public static void load(int account, long beforeId, int limit, Utilities.Callback<ArrayList<Entry>> callback) {
        read(account, callback, database -> {
            final ArrayList<Entry> result = new ArrayList<>();
            try (Cursor cursor = database.rawQuery(MusicJournalTable.selectPlays(beforeId, limit), null)) {
                while (cursor.moveToNext()) {
                    result.add(readEntry(cursor));
                }
            }
            return result;
        });
    }

    private static Entry readEntry(Cursor cursor) {
        final Entry entry = new Entry();
        entry.id = cursor.getLong(0);
        entry.started = cursor.getLong(1);
        entry.listened = cursor.getLong(2);
        entry.position = cursor.getLong(3);
        entry.duration = cursor.getLong(4);
        entry.end = cursor.getInt(5);
        entry.heard = cursor.getInt(6) != 0;
        entry.artist = cursor.getString(7);
        entry.title = cursor.getString(8);
        entry.documentId = cursor.getLong(9);
        entry.dialogId = cursor.getLong(10);
        entry.messageId = cursor.getInt(11);
        entry.place = cursor.getString(12);
        return entry;
    }

    /** Every song that was ever played, the most played first. */
    public static void loadStats(int account, Utilities.Callback<ArrayList<Stats>> callback) {
        read(account, callback, database -> {
            final ArrayList<Stats> result = new ArrayList<>();
            final MusicSong.Index<Stats> songs = new MusicSong.Index<>();
            // the plays of a file are put together by the database, with the names from the latest one; the files of a song here
            try (Cursor cursor = database.rawQuery(MusicJournalTable.SELECT_STATS, null)) {
                while (cursor.moveToNext()) {
                    final Entry entry = readEntry(cursor);
                    final MusicSong song = entry.song();
                    Stats stats = songs.get(song);
                    if (stats == null) {
                        result.add(stats = new Stats());
                    }
                    songs.add(song, stats);
                    stats.plays += cursor.getInt(13);
                    stats.skips += cursor.getInt(14);
                    stats.listened += entry.listened;
                    if (stats.last == null || stats.last.id < entry.id) {
                        stats.last = entry;
                    }
                }
            }
            Collections.sort(result, (a, b) -> a.plays != b.plays ? Integer.compare(b.plays, a.plays) : Long.compare(b.listened, a.listened));
            return result;
        });
    }

    /**
     * Plays after {@code afterId} from the first one, for the wave.
     *
     * @param callback on the queue of the journal, gets null when the file can not be read
     */
    static void loadWave(int account, long afterId, Utilities.Callback<ArrayList<WavePlay>> callback) {
        final long userId = UserConfig.getInstance(account).getClientUserId();
        queue.postRunnable(() -> {
            ArrayList<WavePlay> plays = new ArrayList<>();
            try (Cursor cursor = open(userId).rawQuery(MusicJournalTable.selectWave(afterId), null)) {
                while (cursor.moveToNext()) {
                    final WavePlay play = new WavePlay();
                    play.id = cursor.getLong(0);
                    play.time = cursor.getLong(1);
                    play.listened = cursor.getLong(2);
                    play.duration = cursor.getLong(3);
                    play.end = cursor.getInt(4);
                    play.byHand = cursor.getInt(5) != 0;
                    play.mode = cursor.getInt(6);
                    play.song = new MusicSong(cursor.getString(7), cursor.getString(8), play.duration / 1000., cursor.getLong(9));
                    play.place = cursor.getLong(10);
                    play.post = cursor.getInt(11);
                    play.similar = cursor.getInt(12) != 0;
                    play.uncounted = cursor.getInt(13) != 0;
                    play.special = cursor.getInt(14);
                    play.background = cursor.getInt(15) != 0;
                    play.session = cursor.getInt(16);
                    play.origin = cursor.getInt(17);
                    plays.add(play);
                }
            } catch (Exception e) {
                FileLog.e(e);
                plays = null;
            }
            callback.run(plays);
        });
    }

    public static void loadMetrics(int account, Utilities.Callback<Metrics> callback) {
        final long weekAgo = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L;
        read(account, callback, database -> {
            final Metrics result = new Metrics();
            try (Cursor cursor = database.rawQuery(MusicJournalTable.selectMetrics(WaveWeights.CURRENT), null)) {
                while (cursor.moveToNext()) {
                    final int mode = cursor.getInt(0);
                    if (mode < result.all.length) {
                        result.all[mode] = cursor.getInt(1);
                        result.heard[mode] = cursor.getInt(2);
                        result.early[mode] = cursor.getInt(3);
                        result.liked[mode] = cursor.getInt(4);
                    }
                }
            }
            readFormulas(database, MusicJournalTable.selectFormulas(result.formula.version, WaveWeights.CURRENT), result.formula, result.previous);
            for (Comparison past : result.past) {
                readFormulas(database, MusicJournalTable.selectFormulas(past.formula.version, WaveWeights.CURRENT), past.formula, past.previous);
                readFormulas(database, MusicJournalTable.selectNewByFormula(past.formula.version, WaveWeights.CURRENT), past.newFormula, past.newPrevious);
            }
            try (Cursor cursor = database.rawQuery(MusicJournalTable.selectJumps(result.formula.version, WaveWeights.CURRENT), null)) {
                while (cursor.moveToNext()) {
                    for (Formula formula : new Formula[]{result.formula, result.previous}) {
                        if (formula.version == cursor.getInt(0)) {
                            formula.pairs = cursor.getInt(1);
                            formula.difference = cursor.getDouble(2);
                            formula.jumps = cursor.getInt(3);
                        }
                    }
                }
            }
            readFormulas(database, MusicJournalTable.selectNew(WaveWeights.CURRENT), result.newOwn, result.newSimilar, result.newForwarded);
            readFormulas(database, MusicJournalTable.selectFresh(WaveWeights.CURRENT), result.fresh);
            readFormulas(database, MusicJournalTable.selectNewByFormula(result.formula.version, WaveWeights.CURRENT), result.newFormula, result.newPrevious);
            try (Cursor cursor = database.rawQuery(MusicJournalTable.selectWaveDays(weekAgo), null)) {
                if (cursor.moveToNext()) {
                    result.days = cursor.getInt(0);
                }
            }
            return result;
        });
    }

    private static void readFormulas(SQLiteDatabase database, String query, Formula... formulas) {
        try (Cursor cursor = database.rawQuery(query, null)) {
            while (cursor.moveToNext()) {
                for (Formula formula : formulas) {
                    if (formula.version == cursor.getInt(0)) {
                        formula.all = cursor.getInt(1);
                        formula.heard = cursor.getInt(2);
                        formula.early = cursor.getInt(3);
                        formula.liked = cursor.getInt(4);
                    }
                }
            }
        }
    }

    /** Forgets everything the user played. */
    public static void clear(int account, Runnable done) {
        read(account, ignored -> {
            MusicWave.getInstance(account).forgetPlays();
            done.run();
        }, database -> database.delete("plays", null, null));
    }

    /* the file */

    private static final DispatchQueue queue = new DispatchQueue("musicJournalQueue");
    /** By user, on the queue. */
    private static final HashMap<Long, Helper> helpers = new HashMap<>();

    private static class Helper extends SQLiteOpenHelper {
        Helper(Context context, long userId) {
            super(context, "musigram_journal_" + userId + ".db", null, MusicJournalTable.VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase database) {
            for (String statement : MusicJournalTable.upgrade(0)) {
                database.execSQL(statement);
            }
        }

        /** The records can not be made again: a new version only adds to the table and never drops it. */
        @Override
        public void onUpgrade(SQLiteDatabase database, int from, int to) {
            for (String statement : MusicJournalTable.upgrade(from)) {
                database.execSQL(statement);
            }
        }
    }

    private interface Read<T> {
        T run(SQLiteDatabase database);
    }

    private static SQLiteDatabase open(long userId) {
        Helper helper = helpers.get(userId);
        if (helper == null) {
            helpers.put(userId, helper = new Helper(ApplicationLoader.applicationContext, userId));
        }
        return helper.getWritableDatabase();
    }

    private static void run(long userId, Utilities.Callback<SQLiteDatabase> action) {
        queue.postRunnable(() -> {
            try {
                action.run(open(userId));
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    /** @param callback on the main thread; gets nothing when the file can not be read */
    private static <T> void read(int account, Utilities.Callback<T> callback, Read<T> action) {
        final long userId = UserConfig.getInstance(account).getClientUserId();
        if (userId == 0) {
            return;
        }
        run(userId, database -> {
            final T result = action.run(database);
            AndroidUtilities.runOnUIThread(() -> callback.run(result));
        });
    }
}
