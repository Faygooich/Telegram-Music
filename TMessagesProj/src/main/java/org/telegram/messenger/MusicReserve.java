package org.telegram.messenger;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.SystemClock;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Musigram: a few tracks for the wave to play without the network. They are loaded over Wi-Fi while the wave plays, one
 * at a time, and are deleted once they have played. A file the user wants to have stops being a part of it: see {@link #give}.
 * <p>
 * Called on the main thread. What is loaded is written to a file of its own, which is deleted with the tracks on log out.
 */
public final class MusicReserve implements NotificationCenter.NotificationCenterDelegate {

    private static final String KEY = "musigramReserve";
    /** It is not looked through more often, milliseconds. */
    private static final long EVERY = 30 * 60 * 1000L;

    private static final DispatchQueue queue = new DispatchQueue("musicReserveQueue");
    private static final MusicReserve[] instances = new MusicReserve[UserConfig.MAX_ACCOUNT_COUNT];

    public static MusicReserve getInstance(int account) {
        MusicReserve instance = instances[account];
        if (instance == null) {
            synchronized (MusicReserve.class) {
                instance = instances[account];
                if (instance == null) {
                    instances[account] = instance = new MusicReserve(account);
                }
            }
        }
        return instance;
    }

    static final class Item {
        final long documentId, size, added;
        /** Where the file is, or will be. */
        volatile String path;
        /** The whole file is there. */
        volatile boolean ready;
        /** Null after a start of the app, until the reserve is looked through. */
        MessageObject track;

        Item(long documentId, long size, long added) {
            this.documentId = documentId;
            this.size = size;
            this.added = added;
        }
    }

    /** What {@link MusicWave} thinks should be done. */
    static final class Plan {
        final ArrayList<Item> deleted = new ArrayList<>(), given = new ArrayList<>(), unfinished = new ArrayList<>();
        final ArrayList<MessageObject> fresh = new ArrayList<>();
    }

    private final int account;
    private final Helper helper;
    /** By document. Other threads look into it too. */
    private final ConcurrentHashMap<Long, Item> items = new ConcurrentHashMap<>();
    private final ArrayDeque<Item> waiting = new ArrayDeque<>();
    private Item active;
    /** Files that did not load since the app was started. */
    private final HashSet<Long> failed = new HashSet<>();
    private boolean started, ready, planning;
    /** When it was looked through, by the clock that is never set; 0 when it was not. */
    private long planned;
    private int generation;

    private MusicReserve(int account) {
        this.account = account;
        helper = new Helper(ApplicationLoader.applicationContext, "musigram_reserve_" + account + ".db");
        AndroidUtilities.runOnUIThread(() -> {
            final NotificationCenter center = NotificationCenter.getInstance(account);
            center.addObserver(this, NotificationCenter.fileLoaded);
            center.addObserver(this, NotificationCenter.fileLoadFailed);
            center.addObserver(this, NotificationCenter.fileLoadProgressChanged);
            center.addObserver(this, NotificationCenter.didUpdateConnectionState);
        });
    }

    /* the setting, one for all accounts */

    public static boolean isOn() {
        return MessagesController.getGlobalMainSettings().getBoolean(KEY, true);
    }

    /** The files are deleted when it is turned off. */
    public static void setOn(boolean on) {
        MessagesController.getGlobalMainSettings().edit().putBoolean(KEY, on).apply();
        for (MusicReserve reserve : instances) {
            if (reserve != null) {
                reserve.planned = 0;
                if (on) {
                    reserve.refresh();
                } else {
                    reserve.clear();
                }
            }
        }
    }

    /* what there is */

    /** The file is here only because of the reserve. From any thread. */
    public static boolean has(MessageObject track) {
        if (track.getDocument() == null) {
            return false;
        }
        for (MusicReserve reserve : instances) {
            if (reserve != null && reserve.items.containsKey(track.getDocument().id)) {
                return true;
            }
        }
        return false;
    }

    public long getSize() {
        long result = 0;
        for (Item item : items.values()) {
            result += item.ready ? item.size : 0;
        }
        return result;
    }

    /** Of all accounts: the folder of the files is the same. */
    public static ArrayList<String> getPaths() {
        final ArrayList<String> result = new ArrayList<>();
        for (MusicReserve reserve : instances) {
            if (reserve != null) {
                for (Item item : reserve.items.values()) {
                    if (item.ready) {
                        result.add(item.path);
                    }
                }
            }
        }
        return result;
    }

    /** The user has downloaded, liked or saved the track: the file is not to be deleted here any more. */
    public static void give(MessageObject track) {
        if (track.getDocument() == null) {
            return;
        }
        for (MusicReserve reserve : instances) {
            final Item item = reserve == null ? null : reserve.items.get(track.getDocument().id);
            if (item != null) {
                reserve.forget(item);
                reserve.next();
            }
        }
    }

    /** The file stays as it is, or goes on loading. */
    private void forget(Item item) {
        items.remove(item.documentId);
        waiting.remove(item);
        if (active == item) {
            active = null;
        }
        write(database -> database.delete("files", "document = " + item.documentId, null));
    }

    /** Deletes everything from the phone. */
    public void clear() {
        delete(new ArrayList<>(items.values()));
    }

    private void delete(ArrayList<Item> gone) {
        if (gone.isEmpty()) {
            return;
        }
        for (Item item : gone) {
            if (active == item) {
                cancel();
            }
            items.remove(item.documentId);
            waiting.remove(item);
            if (item.track != null) {
                item.track.mediaExists = false;
            }
        }
        write(database -> {
            for (Item item : gone) {
                if (item.ready) {
                    new File(item.path).delete();
                }
                database.delete("files", "document = " + item.documentId, null);
            }
            AndroidUtilities.runOnUIThread(() -> NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.musicLibraryUpdated));
        });
    }

    /* loading */

    private static boolean isFreeNetwork() {
        return ApplicationLoader.isConnectedToWiFi() && ApplicationLoader.getAutodownloadNetworkType() == StatsController.TYPE_WIFI;
    }

    /** Called while the wave plays. */
    void refresh() {
        if (!ready || planning || !isOn() || !isFreeNetwork() || !MusicWave.getInstance(account).isPlaying()) {
            return;
        }
        if (active != null || !waiting.isEmpty()) {
            next();
            return;
        }
        if (planned != 0 && SystemClock.elapsedRealtime() - planned < EVERY) {
            return;
        }
        planning = true;
        final int currentGeneration = generation;
        MusicWave.getInstance(account).planReserve(new ArrayList<>(items.values()), new HashSet<>(failed), plan -> {
            if (currentGeneration != generation) {
                return;
            }
            planning = false;
            if (plan != null && isOn()) {
                planned = SystemClock.elapsedRealtime();
                apply(plan);
            }
        });
    }

    private void apply(Plan plan) {
        plan.deleted.removeIf(item -> items.get(item.documentId) != item); // given meanwhile
        delete(plan.deleted);
        for (Item item : plan.given) {
            forget(item);
        }
        for (Item item : plan.unfinished) {
            if (items.get(item.documentId) == item) {
                waiting.add(item);
            }
        }
        final long now = System.currentTimeMillis();
        for (MessageObject track : plan.fresh) {
            final Item item = new Item(track.getDocument().id, track.getSize(), now);
            item.track = track;
            items.put(item.documentId, item);
            waiting.add(item);
            write(database -> {
                item.path = MusicStorage.fileOf(track).getAbsolutePath();
                save(database, item);
            });
        }
        next();
    }

    private void next() {
        if (active != null || waiting.isEmpty() || !isOn() || !isFreeNetwork() || !MusicWave.getInstance(account).isPlaying()) {
            return;
        }
        final Item item = active = waiting.poll();
        final int currentGeneration = generation;
        queue.postRunnable(() -> {
            final boolean there = MusicStorage.isReady(item.track);
            AndroidUtilities.runOnUIThread(() -> {
                if (currentGeneration != generation || active != item) {
                    return;
                }
                if (there || FileLoader.getInstance(account).isLoadingFile(nameOf(item))) {
                    forget(item); // someone else needs it
                    next();
                } else {
                    FileLoader.getInstance(account).loadFile(item.track.getDocument(), item.track, FileLoader.PRIORITY_LOW, 0);
                }
            });
        });
    }

    private static String nameOf(Item item) {
        return FileLoader.getAttachFileName(item.track.getDocument());
    }

    /** Stops loading, unless the player has come to this track. */
    private void cancel() {
        final Item item = active;
        active = null;
        final MediaController player = MediaController.getInstance();
        final ArrayList<MessageObject> upNext = player.getUpNext();
        if (!isFile(player.getPlayingMessageObject(), item) && (upNext.isEmpty() || !isFile(upNext.get(0), item))) {
            FileLoader.getInstance(account).cancelLoadFile(item.track.getDocument());
        }
    }

    private static boolean isFile(MessageObject track, Item item) {
        return track != null && track.getDocument() != null && track.getDocument().id == item.documentId;
    }

    /** Only over Wi-Fi: the rest waits for it. */
    private void checkNetwork() {
        if (active != null && !isFreeNetwork()) {
            final Item item = active;
            cancel();
            waiting.addFirst(item);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didUpdateConnectionState) {
            checkNetwork();
            refresh();
            return;
        }
        final Item item = active;
        if (item == null || !nameOf(item).equals(args[0])) {
            return;
        }
        if (id == NotificationCenter.fileLoadProgressChanged) {
            checkNetwork();
            return;
        }
        active = null;
        if (id == NotificationCenter.fileLoaded) {
            if (args[1] instanceof File) {
                item.path = ((File) args[1]).getAbsolutePath();
            }
            item.ready = true;
            write(database -> save(database, item));
        } else if ((Integer) args[1] == 0) {
            failed.add(item.documentId);
            forget(item);
        } // else it was stopped, and is tried again the next time
        next();
    }

    /* the file */

    private static class Helper extends SQLiteOpenHelper {
        Helper(Context context, String name) {
            super(context, name, null, 1);
        }

        @Override
        public void onCreate(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE owner(user INTEGER)");
            database.execSQL("CREATE TABLE files(document INTEGER PRIMARY KEY, size INTEGER NOT NULL, added INTEGER NOT NULL, path TEXT, ready INTEGER NOT NULL)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase database, int from, int to) {}
    }

    /** To be called when the library is read. */
    void load() {
        if (started) {
            return;
        }
        started = true;
        final int currentGeneration = generation;
        final long userId = UserConfig.getInstance(account).getClientUserId();
        queue.postRunnable(() -> {
            final ArrayList<Item> found = new ArrayList<>();
            try {
                final SQLiteDatabase database = helper.getWritableDatabase();
                long owner = 0;
                try (Cursor cursor = database.rawQuery("SELECT user FROM owner", null)) {
                    if (cursor.moveToFirst()) {
                        owner = cursor.getLong(0);
                    }
                }
                if (owner != userId) {
                    deleteAll(database); // nothing yet, or of someone else
                    database.execSQL("INSERT INTO owner(user) VALUES(" + userId + ")");
                }
                for (Item item : read(database)) {
                    final File file = item.path == null ? null : new File(item.path);
                    final boolean there = file != null && file.isFile() && file.length() >= item.size;
                    if (item.ready && !there) {
                        database.delete("files", "document = " + item.documentId, null); // was deleted by the user
                    } else {
                        item.ready = there;
                        found.add(item);
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (currentGeneration != generation) {
                    return;
                }
                for (Item item : found) {
                    items.put(item.documentId, item);
                }
                ready = true;
                if (!isOn()) {
                    clear();
                }
            });
        });
    }

    private static ArrayList<Item> read(SQLiteDatabase database) {
        final ArrayList<Item> result = new ArrayList<>();
        try (Cursor cursor = database.rawQuery("SELECT document, size, added, path, ready FROM files", null)) {
            while (cursor.moveToNext()) {
                final Item item = new Item(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2));
                item.path = cursor.getString(3);
                item.ready = cursor.getInt(4) != 0;
                result.add(item);
            }
        }
        return result;
    }

    private static void deleteAll(SQLiteDatabase database) {
        for (Item item : read(database)) {
            if (item.ready && item.path != null) {
                new File(item.path).delete();
            }
        }
        database.delete("files", null, null);
        database.delete("owner", null, null);
    }

    /** On the queue. */
    private void save(SQLiteDatabase database, Item item) {
        if (items.get(item.documentId) != item) {
            return; // is not of the reserve any more
        }
        final ContentValues values = new ContentValues();
        values.put("document", item.documentId);
        values.put("size", item.size);
        values.put("added", item.added);
        values.put("path", item.path);
        values.put("ready", item.ready);
        database.replaceOrThrow("files", null, values);
    }

    private void write(Utilities.Callback<SQLiteDatabase> action) {
        queue.postRunnable(() -> {
            try {
                action.run(helper.getWritableDatabase());
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    /** On log out: the files go too. */
    void cleanup() {
        generation++;
        if (active != null) {
            cancel();
        }
        items.clear();
        waiting.clear();
        failed.clear();
        started = ready = planning = false;
        planned = 0;
        queue.postRunnable(() -> {
            try {
                deleteAll(helper.getWritableDatabase());
            } catch (Exception e) {
                FileLog.e(e);
            }
            helper.close();
            ApplicationLoader.applicationContext.deleteDatabase(helper.getDatabaseName());
        });
    }
}
