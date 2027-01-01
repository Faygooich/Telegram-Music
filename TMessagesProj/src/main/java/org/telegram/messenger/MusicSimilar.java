package org.telegram.messenger;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.SystemClock;
import android.text.TextUtils;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Musigram: tracks of public channels that are similar to those of the user, or that posts of the library were forwarded
 * from, for the wave. They are kept apart from the library: neither its tracks nor its sources know about them.
 * {@link WaveChannels} tells what to ask for.
 * <p>
 * Called on the main thread. The file can be made again from Telegram, and is deleted on log out.
 */
public final class MusicSimilar {

    /** The wave is told about new tracks not for every channel. */
    private static final int TELL_EVERY = 5;

    private static final DispatchQueue queue = new DispatchQueue("musicSimilarQueue");
    private static final MusicSimilar[] instances = new MusicSimilar[UserConfig.MAX_ACCOUNT_COUNT];

    public static MusicSimilar getInstance(int account) {
        MusicSimilar instance = instances[account];
        if (instance == null) {
            synchronized (MusicSimilar.class) {
                instance = instances[account];
                if (instance == null) {
                    instances[account] = instance = new MusicSimilar(account);
                }
            }
        }
        return instance;
    }

    private final int account;
    private final Helper helper;

    private WaveChannels plan = new WaveChannels(WaveWeights.CURRENT);
    /** Found channels as they came. */
    private HashMap<Long, TLRPC.Chat> chats = new HashMap<>();
    private HashMap<Long, ArrayList<MessageObject>> tracks = new HashMap<>();
    /** By channel, when its latest rest began. */
    private HashMap<Long, Long> rests = new HashMap<>();
    private MusicSong.Index<MessageObject> songs;
    private boolean started, ready, loading;
    /** Channels that posts were forwarded from are being looked up. */
    private boolean choosing;
    /** Channels with new tracks the wave was not told about. */
    private int untold;
    private boolean told;
    private int generation;
    /** When the latest answer came, by the clock that is never set. */
    private long answered = -WaveWeights.CURRENT.similarDelay;

    private MusicSimilar(int account) {
        this.account = account;
        helper = new Helper(ApplicationLoader.applicationContext, "musigram_similar_" + account + ".db");
    }

    private MusicController music() {
        return MusicController.getInstance(account);
    }

    private MessagesController messages() {
        return MessagesController.getInstance(account);
    }

    /* channels of the chosen genres */

    /** To be called when the genres or the list of their channels have changed, and after the file is read. */
    void applyGenres() {
        if (!ready) {
            return;
        }
        final ArrayList<String> genres = MusicWave.getInstance(account).getGenres();
        final ArrayList<String> names = genres == null ? new ArrayList<>() : WaveStarters.channels(genres, MusicUpdate.getStarters());
        if (plan.setStarters(names)) {
            saveState();
            tell(); // some are gone at once
        }
        if (!names.isEmpty()) {
            MusicUpdate.checkStarters(this::applyGenres);
        }
    }

    /** The first tracks of the chosen genres are on their way. */
    boolean isStarting() {
        return ready ? plan.isStarting(banned(), System.currentTimeMillis()) : started;
    }

    /** The user has asked for this channel by its genre. */
    public static boolean isStarter(MessageObject track) {
        return track != null && getInstance(track.currentAccount).plan.starters.containsValue(track.getDialogId());
    }

    /** Somebody waits for the very first tracks: two requests bring them. */
    private static final long START_DELAY = 500;

    private long delay() {
        return plan.isStarting(banned(), System.currentTimeMillis()) ? START_DELAY : WaveWeights.CURRENT.similarDelay;
    }

    /* what there is */

    /** Of the channels of {@link #getTracks}, those that posts were forwarded from. */
    HashSet<Long> getForwarded() {
        return ready ? new HashSet<>(plan.keptForwarded(banned())) : new HashSet<>();
    }

    /** Tracks the wave may play now, those of similar channels first. */
    ArrayList<MessageObject> getTracks() {
        final ArrayList<MessageObject> result = new ArrayList<>();
        if (ready) {
            for (long channel : plan.kept(banned())) {
                result.addAll(tracksOf(channel));
            }
        }
        return result;
    }

    private ArrayList<MessageObject> tracksOf(long channel) {
        final ArrayList<MessageObject> result = tracks.get(channel);
        return result == null ? new ArrayList<>() : result;
    }

    /** Every track that is kept, those of resting channels too. */
    public ArrayList<MessageObject> getAllTracks() {
        final ArrayList<MessageObject> result = new ArrayList<>();
        for (ArrayList<MessageObject> list : tracks.values()) {
            result.addAll(list);
        }
        return result;
    }

    MessageObject findSong(MusicSong song) {
        if (songs == null) {
            songs = new MusicSong.Index<>();
            for (MessageObject track : getAllTracks()) {
                songs.add(MusicSong.of(track), track);
            }
        }
        return songs.get(song);
    }

    /** The track is of a channel that was found here and is not one of the user. */
    public static boolean isSimilar(MessageObject track) {
        return track != null && track.getDialogId() < 0 && getInstance(track.currentAccount).isSimilar(track.getDialogId());
    }

    private boolean isSimilar(long channel) {
        return tracks.containsKey(channel) && ChatObject.isNotInChat(chatOf(channel));
    }

    /** Telegram knows better than what was kept here: the user may have joined the channel. */
    private TLRPC.Chat chatOf(long channel) {
        final TLRPC.Chat known = messages().getChat(-channel);
        return isWhole(known) || !chats.containsKey(channel) ? known : chats.get(channel);
    }

    /** A public channel the user is not in. */
    private boolean isSuitable(TLRPC.Chat chat) {
        return ChatObject.isChannelAndNotMegaGroup(chat) && ChatObject.isNotInChat(chat) && !ChatObject.isKickedFromChat(chat)
            && !TextUtils.isEmpty(ChatObject.getPublicUsername(chat)) && messages().getRestrictionReason(chat.restriction_reason) == null;
    }

    /** Channels that must not play: hidden ones, those that rest, own ones and those the user has left. */
    private HashSet<Long> banned() {
        final HashSet<Long> result = music().getLibraryIds();
        final MusicWave wave = MusicWave.getInstance(account);
        final long now = System.currentTimeMillis();
        for (long channel : plan.channels.keySet()) {
            if (!isSuitable(chatOf(channel)) || music().isArchived(channel) || wave.isExcluded(channel) || WaveChannels.isResting(rests.get(channel), now, WaveWeights.CURRENT)) {
                result.add(channel);
            }
        }
        return result;
    }

    /* rests */

    HashMap<Long, Long> getRests() {
        return new HashMap<>(rests);
    }

    void onRest(long channel, long since) {
        final Long known = rests.put(channel, since);
        if (known != null && known == since) {
            return;
        }
        MusicJournal.addRest(account, channel, since);
    }

    /** The dislike of the track that began then was taken back. */
    void undoRest(long channel, long since) {
        final Long rest = rests.get(channel);
        if (since != 0 && rest != null && rest == since) {
            rests.remove(channel);
            MusicJournal.removeRest(account, channel, since);
        }
    }

    /* asking Telegram: one request at a time, with silence between them */

    /** It is time to choose the channels to look from: see {@link #start}. */
    boolean isDue() {
        return ready && music().hasLoaded() && plan.isDue(System.currentTimeMillis());
    }

    void start(ArrayList<Long> own) {
        final ArrayList<Long> seeds = plan.withStarters(own);
        if (isDue() && !seeds.isEmpty()) {
            plan.start(seeds, System.currentTimeMillis());
            saveState();
        }
    }

    /** It is time to choose the channels that posts were forwarded from: see {@link #startForwarded}. */
    boolean isForwardedDue() {
        return ready && !choosing && music().hasLoaded() && plan.isForwardedDue(System.currentTimeMillis());
    }

    /** More than are ever looked into: some are private, or of the library. */
    private static final int MAX_FORWARDED = 200;

    /** @param from channels, the best first. What Telegram has told of them with the posts is enough, nothing is asked. */
    void startForwarded(ArrayList<Long> from) {
        if (!isForwardedDue()) {
            return;
        }
        choosing = true;
        final ArrayList<Long> channels = new ArrayList<>(from.subList(0, Math.min(from.size(), MAX_FORWARDED)));
        final ArrayList<Long> ids = new ArrayList<>();
        for (long channel : channels) {
            ids.add(-channel);
        }
        final int currentGeneration = generation;
        final MessagesStorage storage = MessagesStorage.getInstance(account);
        storage.getStorageQueue().postRunnable(() -> {
            final ArrayList<TLRPC.Chat> stored = new ArrayList<>();
            if (!ids.isEmpty()) {
                try {
                    storage.getChatsInternal(TextUtils.join(",", ids), stored);
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (currentGeneration == generation) {
                    choosing = false;
                    chooseForwarded(channels, stored);
                }
            });
        });
    }

    private void chooseForwarded(ArrayList<Long> channels, ArrayList<TLRPC.Chat> stored) {
        final HashMap<Long, TLRPC.Chat> known = new HashMap<>();
        for (TLRPC.Chat chat : stored) {
            known.put(-chat.id, chat);
        }
        final HashSet<Long> own = music().getLibraryIds();
        final ArrayList<Long> result = new ArrayList<>();
        for (long channel : channels) {
            TLRPC.Chat chat = messages().getChat(-channel);
            if (!isWhole(chat)) {
                chat = isWhole(known.get(channel)) ? known.get(channel) : chats.get(channel);
            }
            if (isWhole(chat) && isSuitable(chat) && !own.contains(channel) && !music().isArchived(channel) && !MusicWave.getInstance(account).isExcluded(channel)) {
                result.add(channel);
                chats.put(channel, chat);
            }
        }
        plan.startForwarded(result, System.currentTimeMillis());
        saveState();
        for (long channel : result) {
            saveChannel(channel);
        }
        step();
    }

    /** Telegram may tell of a chat only its name: nothing can be asked from such a one. */
    private static boolean isWhole(TLRPC.Chat chat) {
        return chat != null && !chat.min && chat.access_hash != 0;
    }

    private final Runnable stepRunnable = this::step;

    private void later(long delay) {
        AndroidUtilities.cancelRunOnUIThread(stepRunnable);
        AndroidUtilities.runOnUIThread(stepRunnable, delay);
    }

    /** Asks for what is missing or has got old. Called only when the user plays unknown music. */
    void step() {
        if (!ready || loading || !UserConfig.getInstance(account).isClientActivated()) {
            return;
        }
        final long now = System.currentTimeMillis();
        if (now < plan.pausedUntil) {
            later(plan.pausedUntil - now + 1000);
            return;
        }
        final long wait = answered + delay() - SystemClock.elapsedRealtime();
        if (wait > 0) {
            later(wait);
            return;
        }
        final WaveChannels.Request request = plan.next(banned(), now);
        if (request == null) {
            finish();
        } else if (request.name != null) {
            askName(request.name);
        } else if (request.similar) {
            askSimilar(request.channel);
        } else {
            askTracks(request.channel);
        }
    }

    private void finish() {
        final ArrayList<Long> lost = plan.forgetLost();
        if (!lost.isEmpty()) {
            for (long channel : lost) {
                chats.remove(channel);
                tracks.remove(channel);
            }
            songs = null;
            write(database -> {
                for (long channel : lost) {
                    database.execSQL("DELETE FROM channels WHERE id = " + channel);
                    database.execSQL("DELETE FROM tracks WHERE dialog = " + channel);
                }
            });
        }
        if (untold > 0 || !lost.isEmpty()) {
            tell();
        }
    }

    private void tell() {
        untold = 0;
        told = true;
        MusicWave.getInstance(account).onSimilarChanged();
    }

    private interface Answer {
        /** @param response null when the server refused, and only because of this channel */
        void run(TLObject response);
    }

    private void send(TLObject request, Answer answer) {
        loading = true;
        final int currentGeneration = generation;
        // otherwise a request that was refused would be sent again and again without a word
        ConnectionsManager.getInstance(account).sendRequest(request, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (currentGeneration != generation) {
                return;
            }
            loading = false;
            answered = SystemClock.elapsedRealtime();
            final long pause = response != null ? 0 : error == null ? WaveWeights.CURRENT.similarPause : WaveChannels.pauseAfter(error.code, error.text, WaveWeights.CURRENT);
            if (pause > 0) {
                plan.pausedUntil = System.currentTimeMillis() + pause;
                saveState();
                if (untold > 0) {
                    tell();
                }
                later(pause + 1000);
                return;
            }
            answer.run(response);
            later(delay());
        }), ConnectionsManager.RequestFlagDoNotWaitFloodWait);
    }

    private void askName(String name) {
        final TLRPC.TL_contacts_resolveUsername req = new TLRPC.TL_contacts_resolveUsername();
        req.username = name;
        send(req, response -> {
            Long channel = null;
            if (response instanceof TLRPC.TL_contacts_resolvedPeer) {
                final TLRPC.TL_contacts_resolvedPeer res = (TLRPC.TL_contacts_resolvedPeer) response;
                final long id = MessageObject.getPeerId(res.peer);
                for (TLRPC.Chat chat : res.chats) {
                    if (-chat.id == id && ChatObject.isChannelAndNotMegaGroup(chat)) {
                        channel = id;
                        chats.put(id, chat);
                    }
                }
            }
            plan.onNamed(name, channel);
            saveState();
            if (channel != null) {
                saveChannel(channel);
            }
        });
    }

    private void askSimilar(long seed) {
        final TLRPC.Chat chat = chatOf(seed);
        if (!ChatObject.isChannel(chat)) {
            plan.onSimilar(seed, null, System.currentTimeMillis());
            saveState();
            later(0);
            return;
        }
        final TLRPC.TL_channels_getChannelRecommendations req = new TLRPC.TL_channels_getChannelRecommendations();
        req.flags |= 1;
        req.channel = MessagesController.getInputChannel(chat);
        send(req, response -> {
            ArrayList<Long> similar = null;
            final ArrayList<TLRPC.Chat> fresh = new ArrayList<>();
            if (response instanceof TLRPC.messages_Chats) {
                similar = new ArrayList<>();
                for (TLRPC.Chat found : ((TLRPC.messages_Chats) response).chats) {
                    if (isSuitable(found) && similar.size() < WaveWeights.CURRENT.similarChannels) {
                        similar.add(-found.id);
                        chats.put(-found.id, found);
                        fresh.add(found);
                    }
                }
            }
            plan.onSimilar(seed, similar, System.currentTimeMillis());
            saveState();
            for (TLRPC.Chat found : fresh) {
                saveChannel(-found.id);
            }
        });
    }

    private void askTracks(long channel) {
        final TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
        req.peer = MessagesController.getInputPeer(chatOf(channel));
        req.q = "";
        req.filter = new TLRPC.TL_inputMessagesFilterMusic();
        req.saved_reaction = null; // not a search by tags of the saved messages
        req.limit = WaveWeights.CURRENT.similarTracks;
        send(req, response -> {
            final ArrayList<MessageObject> fresh = new ArrayList<>();
            if (response instanceof TLRPC.messages_Messages) {
                final TLRPC.messages_Messages res = (TLRPC.messages_Messages) response;
                messages().putUsers(res.users, false);
                messages().putChats(res.chats, false);
                final TLRPC.Chat chat = messages().getChat(-channel);
                if (chat != null) {
                    chats.put(channel, chat);
                } else {
                    messages().putChat(chats.get(channel), true); // files are asked for by it
                }
                for (MessageObject track : music().toTracks(res.messages)) {
                    if (track.getDocument() != null) {
                        fresh.add(track);
                    }
                }
            }
            plan.onTracks(channel, fresh.size(), System.currentTimeMillis());
            tracks.put(channel, fresh);
            songs = null;
            saveChannel(channel);
            saveTracks(channel, fresh);
            untold++;
            if (!fresh.isEmpty() && !told || untold >= TELL_EVERY) {
                tell();
            }
        });
    }

    /* the file */

    private static class Helper extends SQLiteOpenHelper {
        Helper(Context context, String name) {
            super(context, name, null, MusicSimilarTable.VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase database) {
            onUpgrade(database, 0, MusicSimilarTable.VERSION);
        }

        @Override
        public void onUpgrade(SQLiteDatabase database, int from, int to) {
            for (String statement : MusicSimilarTable.upgrade(from)) {
                database.execSQL(statement);
            }
        }

        void reset(SQLiteDatabase database) {
            for (String table : MusicSimilarTable.TABLES) {
                database.execSQL("DROP TABLE IF EXISTS " + table);
            }
            onCreate(database);
        }
    }

    /** To be called when the library is read: its channels are known better there. */
    void load() {
        if (started) {
            return;
        }
        started = true;
        final int currentGeneration = generation;
        final long userId = UserConfig.getInstance(account).getClientUserId();
        queue.postRunnable(() -> {
            WaveChannels readPlan = new WaveChannels(WaveWeights.CURRENT);
            HashMap<Long, TLRPC.Chat> readChats = new HashMap<>();
            HashMap<Long, ArrayList<MessageObject>> readTracks = new HashMap<>();
            try {
                read(helper.getWritableDatabase(), userId, readPlan, readChats, readTracks);
            } catch (Exception e) {
                FileLog.e(e);
                deleteNow();
                readPlan = new WaveChannels(WaveWeights.CURRENT);
                readChats = new HashMap<>();
                readTracks = new HashMap<>();
            }
            final WaveChannels newPlan = readPlan;
            final HashMap<Long, TLRPC.Chat> newChats = readChats;
            final HashMap<Long, ArrayList<MessageObject>> newTracks = readTracks;
            final MessagesStorage storage = MessagesStorage.getInstance(account);
            storage.getStorageQueue().postRunnable(() -> {
                // a channel the user has joined since then is kept by Telegram itself
                final ArrayList<TLRPC.Chat> stored = new ArrayList<>();
                final ArrayList<Long> ids = new ArrayList<>();
                for (long channel : newTracks.keySet()) {
                    ids.add(-channel);
                }
                if (!ids.isEmpty()) {
                    try {
                        storage.getChatsInternal(TextUtils.join(",", ids), stored);
                    } catch (Exception e) {
                        FileLog.e(e);
                    }
                }
                AndroidUtilities.runOnUIThread(() -> {
                    if (currentGeneration != generation) {
                        return;
                    }
                    for (TLRPC.Chat chat : stored) {
                        if (isWhole(chat)) {
                            newChats.put(-chat.id, chat);
                        }
                    }
                    for (long channel : newTracks.keySet()) {
                        if (messages().getChat(-channel) == null) {
                            messages().putChat(newChats.get(channel), true);
                        }
                    }
                    MusicJournal.loadRests(account, loaded -> {
                        if (currentGeneration != generation) {
                            return;
                        }
                        plan = newPlan;
                        chats = newChats;
                        tracks = newTracks;
                        rests = loaded;
                        songs = null;
                        ready = true;
                        applyGenres();
                        if (!tracks.isEmpty() || MusicWave.getInstance(account).isStarting()) {
                            tell();
                        }
                    });
                });
            });
        });
    }

    private void read(SQLiteDatabase database, long userId, WaveChannels plan, HashMap<Long, TLRPC.Chat> chats, HashMap<Long, ArrayList<MessageObject>> tracks) {
        boolean own = false;
        try (Cursor cursor = database.rawQuery("SELECT user, started, paused, forwarded FROM state", null)) {
            if (cursor.moveToFirst() && cursor.getLong(0) == userId) {
                own = true;
                plan.started = cursor.getLong(1);
                plan.pausedUntil = cursor.getLong(2);
                plan.forwardedStarted = cursor.getLong(3);
            }
        }
        if (!own) {
            helper.reset(database); // nothing yet, or of someone else
            return;
        }
        try (Cursor cursor = database.rawQuery("SELECT id, updated, count, data FROM channels", null)) {
            while (cursor.moveToNext()) {
                final SerializedData data = new SerializedData(cursor.getBlob(3));
                final TLRPC.Chat chat = TLRPC.Chat.TLdeserialize(data, data.readInt32(true), true);
                data.cleanup();
                final WaveChannels.Channel channel = new WaveChannels.Channel();
                channel.updated = cursor.getLong(1);
                channel.tracks = cursor.getInt(2);
                plan.channels.put(cursor.getLong(0), channel);
                chats.put(cursor.getLong(0), chat);
            }
        }
        try (Cursor cursor = database.rawQuery("SELECT id FROM forwards ORDER BY place", null)) {
            while (cursor.moveToNext()) {
                if (plan.channels.containsKey(cursor.getLong(0))) {
                    plan.forwarded.add(cursor.getLong(0));
                }
            }
        }
        try (Cursor cursor = database.rawQuery("SELECT name, id FROM starters ORDER BY place", null)) {
            while (cursor.moveToNext()) {
                final long id = cursor.getLong(1);
                plan.starters.put(cursor.getString(0), id < 0 && !plan.channels.containsKey(id) ? 0 : id);
            }
        }
        try (Cursor cursor = database.rawQuery("SELECT id, place, asked, similar FROM seeds ORDER BY place", null)) {
            while (cursor.moveToNext()) {
                if (cursor.getInt(1) >= 0) {
                    plan.seeds.put(cursor.getLong(0), cursor.getLong(2));
                }
                if (!cursor.isNull(3)) {
                    final ArrayList<Long> similar = new ArrayList<>();
                    for (String id : cursor.getString(3).split(",")) {
                        if (!id.isEmpty() && plan.channels.containsKey(Long.parseLong(id))) {
                            similar.add(Long.parseLong(id));
                        }
                    }
                    plan.found.put(cursor.getLong(0), similar);
                }
            }
        }
        try (Cursor cursor = database.rawQuery("SELECT dialog, data FROM tracks ORDER BY date DESC, id DESC", null)) {
            while (cursor.moveToNext()) {
                final MessageObject track = plan.channels.containsKey(cursor.getLong(0)) ? MusicDatabase.readTrack(account, cursor.getBlob(1)) : null;
                if (track != null) {
                    ArrayList<MessageObject> list = tracks.get(cursor.getLong(0));
                    if (list == null) {
                        tracks.put(cursor.getLong(0), list = new ArrayList<>());
                    }
                    list.add(track);
                }
            }
        }
    }

    private void write(Utilities.Callback<SQLiteDatabase> action) {
        queue.postRunnable(() -> {
            try {
                final SQLiteDatabase database = helper.getWritableDatabase();
                database.beginTransaction();
                try {
                    action.run(database);
                    database.setTransactionSuccessful();
                } finally {
                    database.endTransaction();
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    private void saveState() {
        final ContentValues state = new ContentValues();
        state.put("id", 1);
        state.put("user", UserConfig.getInstance(account).getClientUserId());
        state.put("started", plan.started);
        state.put("paused", plan.pausedUntil);
        state.put("forwarded", plan.forwardedStarted);
        final ArrayList<Long> forwarded = new ArrayList<>(plan.forwarded);
        final ArrayList<ContentValues> starters = new ArrayList<>();
        for (Map.Entry<String, Long> starter : plan.starters.entrySet()) {
            final ContentValues row = new ContentValues();
            row.put("name", starter.getKey());
            row.put("place", starters.size());
            row.put("id", starter.getValue());
            starters.add(row);
        }
        final ArrayList<ContentValues> rows = new ArrayList<>();
        for (Map.Entry<Long, Long> seed : plan.seeds.entrySet()) {
            rows.add(seedRow(seed.getKey(), rows.size(), seed.getValue()));
        }
        for (long seed : plan.found.keySet()) {
            if (!plan.seeds.containsKey(seed)) {
                rows.add(seedRow(seed, -1, 0)); // of the last time, until all the new ones are asked
            }
        }
        write(database -> {
            database.replaceOrThrow("state", null, state);
            database.delete("seeds", null, null);
            for (ContentValues row : rows) {
                database.insertOrThrow("seeds", null, row);
            }
            database.delete("starters", null, null);
            for (ContentValues row : starters) {
                database.insertOrThrow("starters", null, row);
            }
            database.delete("forwards", null, null);
            for (int i = 0; i < forwarded.size(); i++) {
                final ContentValues row = new ContentValues();
                row.put("id", forwarded.get(i));
                row.put("place", i);
                database.insertOrThrow("forwards", null, row);
            }
        });
    }

    private ContentValues seedRow(long seed, int place, long asked) {
        final List<Long> similar = plan.found.get(seed);
        final ContentValues values = new ContentValues();
        values.put("id", seed);
        values.put("place", place);
        values.put("asked", asked);
        values.put("similar", similar == null ? null : TextUtils.join(",", similar));
        return values;
    }

    private void saveChannel(long id) {
        final WaveChannels.Channel channel = plan.channels.get(id);
        final TLRPC.Chat chat = chats.get(id);
        if (channel == null || chat == null) {
            return;
        }
        final ContentValues values = new ContentValues();
        values.put("id", id);
        values.put("updated", channel.updated);
        values.put("count", channel.tracks);
        values.put("data", MusicDatabase.bytesOf(chat));
        write(database -> database.replaceOrThrow("channels", null, values));
    }

    private void saveTracks(long channel, ArrayList<MessageObject> list) {
        final ArrayList<MessageObject> saved = new ArrayList<>(list);
        write(database -> {
            database.execSQL("DELETE FROM tracks WHERE dialog = " + channel);
            for (MessageObject track : saved) {
                MusicDatabase.writeTrack(database, channel, track.messageOwner);
            }
        });
    }

    private void deleteNow() {
        helper.close();
        ApplicationLoader.applicationContext.deleteDatabase(helper.getDatabaseName());
    }

    /** On log out. The rests stay with the journal. */
    void cleanup() {
        generation++;
        AndroidUtilities.cancelRunOnUIThread(stepRunnable);
        started = ready = loading = choosing = told = false;
        untold = 0;
        plan = new WaveChannels(WaveWeights.CURRENT);
        chats = new HashMap<>();
        tracks = new HashMap<>();
        rests = new HashMap<>();
        songs = null;
        queue.postRunnable(this::deleteNow);
    }
}
