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
    /** The user went on to another track. */
    public static final int END_SKIPPED = 2;
    /** The player was closed. */
    public static final int END_STOPPED = 3;

    /** As long as this may be lost when the system closes the app, milliseconds. */
    private static final int SAVE_EVERY = 20_000;

    /** Half of the track or four minutes: such a play counts as a listened one. */
    private static final String HEARD = "(CASE WHEN duration > 0 THEN listened * 2 >= duration OR listened >= 240000 ELSE listened >= 30000 END)";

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

    /* writing: on the main thread, called by the player */

    private static class Play extends MusicPlay {
        final MessageObject track;
        final long userId;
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

    static void onStarted(MessageObject track) {
        close(END_SKIPPED);
        final long userId = UserConfig.getInstance(track.currentAccount).getClientUserId();
        if (!track.isMusic() || userId == 0) {
            return;
        }
        final Play play = current = new Play(track, userId);
        play.duration = (long) (track.getDuration() * 1000);
        final TLRPC.Document document = track.getDocument();
        final ContentValues values = new ContentValues();
        values.put("started", play.started);
        values.put("duration", play.duration);
        values.put("by_hand", byHand);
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
        }
    }

    static void onPaused() {
        if (current != null) {
            current.pause();
            save(current, END_NONE);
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
            save(play, end);
        }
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
            try (Cursor cursor = database.rawQuery("SELECT id, started, listened, position, duration, finish, " + HEARD + ", artist, title, document, dialog, message, place_title FROM plays"
                + (beforeId == 0 ? "" : " WHERE id < " + beforeId) + " ORDER BY id DESC LIMIT " + limit, null)) {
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
            try (Cursor cursor = database.rawQuery("SELECT MAX(id), started, SUM(listened), position, duration, finish, 0, artist, title, document, dialog, message, place_title,"
                + " SUM(" + HEARD + "), SUM(finish = " + END_SKIPPED + " AND NOT " + HEARD + ") FROM plays GROUP BY document, artist, title, document = 0, duration / 1000 * (document = 0)", null)) {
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

    /** Forgets everything the user played. */
    public static void clear(int account, Runnable done) {
        read(account, ignored -> done.run(), database -> database.delete("plays", null, null));
    }

    /* the file */

    private static final DispatchQueue queue = new DispatchQueue("musicJournalQueue");
    /** By user, on the queue. */
    private static final HashMap<Long, Helper> helpers = new HashMap<>();

    private static class Helper extends SQLiteOpenHelper {
        Helper(Context context, long userId) {
            super(context, "musigram_journal_" + userId + ".db", null, 1);
        }

        @Override
        public void onCreate(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE plays("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, started INTEGER NOT NULL, "
                + "listened INTEGER NOT NULL DEFAULT 0, position INTEGER NOT NULL DEFAULT 0, duration INTEGER NOT NULL DEFAULT 0, "
                + "finish INTEGER NOT NULL DEFAULT 0, by_hand INTEGER NOT NULL DEFAULT 0, "
                + "artist TEXT, title TEXT, document INTEGER NOT NULL DEFAULT 0, dialog INTEGER NOT NULL DEFAULT 0, message INTEGER NOT NULL DEFAULT 0, "
                + "place TEXT, place_id INTEGER, place_title TEXT)");
        }

        /** The records can not be made again: a new version only adds to the table and never drops it. */
        @Override
        public void onUpgrade(SQLiteDatabase database, int from, int to) {}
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
