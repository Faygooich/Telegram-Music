package org.telegram.messenger;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;

/**
 * Musigram: every track the app has found in the chats, with the chats themselves and the place the search has come to.
 * All of it can be asked from Telegram again, so a file that went wrong is simply made anew.
 */
final class MusicDatabase {

    /** Enough for the first screen: the rest comes a moment later. */
    private static final int FIRST = 400;

    /** How far the history of the chats is looked through. Saved together with the tracks: they never tell different things. */
    static class State implements Cloneable {
        /** Everything from {@link #syncedDate} back to this place is known. */
        int offsetRate, offsetId;
        long offsetDialogId;
        boolean endReached;
        int syncedDate;
        /** Pages passed since the search began from the top, and when that was. */
        int pages, crawlDate;

        State copy() {
            try {
                return (State) clone();
            } catch (CloneNotSupportedException e) {
                throw new RuntimeException(e);
            }
        }
    }

    interface Loaded {
        /** @param last nothing comes after it */
        void run(State state, ArrayList<MessageObject> tracks, ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats, boolean last);
    }

    private static final DispatchQueue queue = new DispatchQueue("musicDatabaseQueue");

    private final int account;
    private final Helper helper;

    MusicDatabase(int account) {
        this.account = account;
        helper = new Helper(ApplicationLoader.applicationContext, "musigram_library_" + account + ".db");
    }

    private static class Helper extends SQLiteOpenHelper {
        Helper(Context context, String name) {
            super(context, name, null, 2);
        }

        @Override
        public void onCreate(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE tracks(dialog INTEGER NOT NULL, id INTEGER NOT NULL, date INTEGER NOT NULL, data BLOB NOT NULL, PRIMARY KEY(dialog, id))");
            database.execSQL("CREATE INDEX tracks_date ON tracks(date, id)");
            database.execSQL("CREATE TABLE peers(id INTEGER PRIMARY KEY, data BLOB NOT NULL)");
            database.execSQL("CREATE TABLE state(id INTEGER PRIMARY KEY, user INTEGER, rate INTEGER, message INTEGER, dialog INTEGER, ended INTEGER, synced INTEGER, pages INTEGER, crawled INTEGER)");
            createAlbums(database);
        }

        private static void createAlbums(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE albums(dialog INTEGER NOT NULL, id INTEGER NOT NULL, title TEXT NOT NULL, cover BLOB, PRIMARY KEY(dialog, id))");
        }

        @Override
        public void onUpgrade(SQLiteDatabase database, int from, int to) {
            if (from == 1) {
                createAlbums(database); // the tracks stay
            } else {
                reset(database);
            }
        }

        void reset(SQLiteDatabase database) {
            for (String table : new String[]{"tracks", "peers", "state", "albums"}) {
                database.execSQL("DROP TABLE IF EXISTS " + table);
            }
            onCreate(database);
        }
    }

    /** Gives the latest tracks first, then all the others, on the main thread. */
    void load(long userId, Loaded loaded) {
        queue.postRunnable(() -> {
            try {
                final SQLiteDatabase database = helper.getWritableDatabase();
                importOldFile(database, userId);
                State state = null;
                try (Cursor cursor = database.rawQuery("SELECT user, rate, message, dialog, ended, synced, pages, crawled FROM state", null)) {
                    if (cursor.moveToFirst() && cursor.getLong(0) == userId) {
                        state = new State();
                        state.offsetRate = cursor.getInt(1);
                        state.offsetId = cursor.getInt(2);
                        state.offsetDialogId = cursor.getLong(3);
                        state.endReached = cursor.getInt(4) != 0;
                        state.syncedDate = cursor.getInt(5);
                        state.pages = cursor.getInt(6);
                        state.crawlDate = cursor.getInt(7);
                    }
                }
                if (state == null) {
                    // nothing yet, or the tracks of someone else
                    helper.reset(database);
                    send(loaded, new State(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), true);
                    return;
                }
                final ArrayList<TLRPC.User> users = new ArrayList<>();
                final ArrayList<TLRPC.Chat> chats = new ArrayList<>();
                readPeers(database, users, chats);
                try (Cursor cursor = database.rawQuery("SELECT data FROM tracks ORDER BY date DESC, id DESC", null)) {
                    ArrayList<MessageObject> tracks = new ArrayList<>();
                    boolean first = true;
                    while (cursor.moveToNext()) {
                        final MessageObject track = readTrack(cursor.getBlob(0));
                        if (track != null) {
                            tracks.add(track);
                        }
                        if (first && tracks.size() == FIRST) {
                            first = false;
                            send(loaded, state, tracks, users, chats, false);
                            tracks = new ArrayList<>();
                        }
                    }
                    send(loaded, state, tracks, first ? users : new ArrayList<>(), first ? chats : new ArrayList<>(), true);
                }
            } catch (Exception e) {
                FileLog.e(e);
                deleteNow();
                send(loaded, new State(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), true);
            }
        });
    }

    private static void send(Loaded loaded, State state, ArrayList<MessageObject> tracks, ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats, boolean last) {
        AndroidUtilities.runOnUIThread(() -> loaded.run(state, tracks, users, chats, last));
    }

    private MessageObject readTrack(byte[] bytes) {
        return readTrack(account, bytes);
    }

    static MessageObject readTrack(int account, byte[] bytes) {
        final MessageObject track = readMessage(account, bytes, true);
        if (track != null) {
            MusicSong.of(track); // takes a while for thousands of tracks: not on the main thread
        }
        return track;
    }

    private static MessageObject readMessage(int account, byte[] bytes, boolean checkMedia) {
        try {
            final SerializedData data = new SerializedData(bytes);
            final TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(true), true);
            data.cleanup();
            message.dialog_id = MessageObject.getPeerId(message.peer_id);
            return new MessageObject(account, message, false, checkMedia);
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    private static void readPeers(SQLiteDatabase database, ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats) {
        try (Cursor cursor = database.rawQuery("SELECT id, data FROM peers", null)) {
            while (cursor.moveToNext()) {
                try {
                    final SerializedData data = new SerializedData(cursor.getBlob(1));
                    if (cursor.getLong(0) > 0) {
                        users.add(TLRPC.User.TLdeserialize(data, data.readInt32(true), true));
                    } else {
                        chats.add(TLRPC.Chat.TLdeserialize(data, data.readInt32(true), true));
                    }
                    data.cleanup();
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
        }
    }

    /**
     * Writes only what has changed, all or nothing.
     *
     * @param removed pairs of a dialog and a message
     * @param failed runs on the main thread when nothing was written
     */
    void save(long userId, State state, ArrayList<MessageObject> added, ArrayList<long[]> removed, ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats, Runnable failed) {
        queue.postRunnable(() -> {
            try {
                final SQLiteDatabase database = helper.getWritableDatabase();
                database.beginTransaction();
                try {
                    write(database, userId, state, added, removed, users, chats);
                    database.setTransactionSuccessful();
                } finally {
                    database.endTransaction();
                }
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(failed);
            }
        });
    }

    private static void write(SQLiteDatabase database, long userId, State state, ArrayList<MessageObject> added, ArrayList<long[]> removed, ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats) {
        for (long[] track : removed) {
            database.execSQL("DELETE FROM tracks WHERE dialog = ? AND id = ?", new Object[]{track[0], track[1]});
        }
        for (MessageObject track : added) {
            writeTrack(database, track.getDialogId(), track.messageOwner);
        }
        for (TLRPC.User user : users) {
            writePeer(database, user.id, user);
        }
        for (TLRPC.Chat chat : chats) {
            writePeer(database, -chat.id, chat);
        }
        final ContentValues values = new ContentValues();
        values.put("id", 1);
        values.put("user", userId);
        values.put("rate", state.offsetRate);
        values.put("message", state.offsetId);
        values.put("dialog", state.offsetDialogId);
        values.put("ended", state.endReached);
        values.put("synced", state.syncedDate);
        values.put("pages", state.pages);
        values.put("crawled", state.crawlDate);
        database.replaceOrThrow("state", null, values);
    }

    static void writeTrack(SQLiteDatabase database, long dialogId, TLRPC.Message message) {
        final ContentValues values = new ContentValues();
        values.put("dialog", dialogId);
        values.put("id", message.id);
        values.put("date", message.date);
        values.put("data", bytesOf(message));
        database.replaceOrThrow("tracks", null, values);
    }

    private static void writePeer(SQLiteDatabase database, long dialogId, TLObject peer) {
        final ContentValues values = new ContentValues();
        values.put("id", dialogId);
        values.put("data", bytesOf(peer));
        database.replaceOrThrow("peers", null, values);
    }

    static byte[] bytesOf(TLObject object) {
        final SerializedData data = new SerializedData();
        object.serializeToStream(data);
        final byte[] bytes = data.toByteArray();
        data.cleanup();
        return bytes;
    }

    /* albums of the artists */

    /** To be called after {@link #load}: it throws away what belongs to someone else. */
    void loadAlbums(Utilities.Callback<ArrayList<MusicAlbums.Album>> loaded) {
        queue.postRunnable(() -> {
            final ArrayList<MusicAlbums.Album> result = new ArrayList<>();
            try (Cursor cursor = helper.getWritableDatabase().rawQuery("SELECT dialog, id, title, cover FROM albums", null)) {
                while (cursor.moveToNext()) {
                    result.add(new MusicAlbums.Album(cursor.getLong(0), cursor.getInt(1), cursor.getString(2), cursor.isNull(3) ? null : readMessage(account, cursor.getBlob(3), false)));
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            AndroidUtilities.runOnUIThread(() -> loaded.run(result));
        });
    }

    /** Writes all albums of an artist in place of the ones that were there. */
    void saveAlbums(long dialogId, ArrayList<MusicAlbums.Album> albums) {
        final ArrayList<ContentValues> rows = new ArrayList<>();
        for (MusicAlbums.Album album : albums) {
            final ContentValues values = new ContentValues();
            values.put("dialog", dialogId);
            values.put("id", album.id);
            values.put("title", album.title);
            values.put("cover", album.cover == null ? null : bytesOf(album.cover.messageOwner));
            rows.add(values);
        }
        queue.postRunnable(() -> {
            try {
                final SQLiteDatabase database = helper.getWritableDatabase();
                database.beginTransaction();
                try {
                    database.delete("albums", "dialog = ?", new String[]{Long.toString(dialogId)});
                    for (ContentValues values : rows) {
                        database.replaceOrThrow("albums", null, values);
                    }
                    database.setTransactionSuccessful();
                } finally {
                    database.endTransaction();
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    void delete() {
        queue.postRunnable(this::deleteNow);
    }

    private void deleteNow() {
        helper.close();
        ApplicationLoader.applicationContext.deleteDatabase(helper.getDatabaseName());
        oldFile().delete();
    }

    /* the file with the latest 600 tracks the app had before */

    private File oldFile() {
        return new File(ApplicationLoader.getFilesDirFixed(), "musigram_library_" + account + ".dat");
    }

    private void importOldFile(SQLiteDatabase database, long userId) {
        final File file = oldFile();
        if (!file.exists()) {
            return;
        }
        database.beginTransaction();
        try (FileInputStream stream = new FileInputStream(file)) {
            final byte[] bytes = new byte[(int) file.length()];
            int read = 0;
            while (read < bytes.length) {
                final int n = stream.read(bytes, read, bytes.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            final SerializedData data = new SerializedData(bytes);
            if (data.readInt32(true) == 2 && data.readInt64(true) == userId) {
                final ArrayList<TLRPC.User> users = Vector.deserialize(data, TLRPC.User::TLdeserialize, true);
                final ArrayList<TLRPC.Chat> chats = Vector.deserialize(data, TLRPC.Chat::TLdeserialize, true);
                final State state = new State();
                for (int i = data.readInt32(true); i > 0; i--) {
                    // each on its own: a message is written with a tail that its reader leaves in the stream
                    final SerializedData one = new SerializedData(data.readByteArray(true));
                    final TLRPC.Message message = TLRPC.Message.TLdeserialize(one, one.readInt32(true), true);
                    one.cleanup();
                    writeTrack(database, MessageObject.getPeerId(message.peer_id), message);
                    // what came after the latest of them is new; what was before is looked for from the top once more
                    state.syncedDate = Math.max(state.syncedDate, message.date);
                }
                write(database, userId, state, new ArrayList<>(), new ArrayList<>(), users, chats);
                database.setTransactionSuccessful();
            }
            data.cleanup();
        } catch (Exception e) {
            FileLog.e(e);
        } finally {
            database.endTransaction();
            file.delete();
        }
    }
}
