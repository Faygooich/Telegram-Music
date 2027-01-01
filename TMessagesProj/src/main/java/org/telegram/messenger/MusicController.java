package org.telegram.messenger;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Build;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.LongSparseArray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;

/**
 * Musigram: everything the user can listen to.
 * <p>
 * Telegram keeps a track as a message with an audio file. This class turns the tracks of all chats into a library:
 * a list of {@link Source}s (a channel, a friend, an own playlist, the liked tracks), each with its tracks.
 * No other kind of message ever gets here.
 */
public class MusicController extends BaseController implements NotificationCenter.NotificationCenterDelegate {

    public static final int TYPE_LIKED = 0;
    public static final int TYPE_CHANNEL = 1;
    public static final int TYPE_OWN = 2;
    public static final int TYPE_FRIEND = 3;
    public static final int TYPE_LOCAL = 4;
    /** An own group with topics: they are the albums, see {@link MusicAlbums}. */
    public static final int TYPE_ARTIST = 5;

    /** Stands for a dialog id of the music files of the phone: no chat has this one. */
    public static final long LOCAL_ID = Long.MIN_VALUE;

    public static final int FILTER_ALL = 0;
    public static final int FILTER_NEW = 1;
    public static final int FILTER_CHANNELS = 2;
    public static final int FILTER_OWN = 3;
    public static final int FILTER_FRIENDS = 4;

    private static final int PAGE = 100;
    /** Pages of the global history loaded one right after another on the very first start, for the list of sources to fill up. */
    private static final int AUTO_PAGES = 8;
    /** The rest of the history is looked through little by little while the app is open: up to so many pages, with such a pause. */
    private static final int CRAWL_PAGES = 100;
    private static final int CRAWL_DELAY = 3000;
    /** The next one of the pages somebody waits for. */
    private static final int NEXT_DELAY = 350;
    /** The list on screen is not disturbed by every page nobody waits for. */
    private static final int QUIET_PAGES = 5;
    /** The history is looked through anew after so many seconds: a channel joined meanwhile brings its old tracks. */
    private static final int CRAWL_AGAIN = 3 * 24 * 60 * 60;
    /** Liked tracks loaded without a scroll, so that shuffling them is not limited to the first page. */
    private static final int LIKED_AUTO_LOAD = 300;

    private static final MusicController[] instances = new MusicController[UserConfig.MAX_ACCOUNT_COUNT];

    public static MusicController getInstance(int account) {
        MusicController instance = instances[account];
        if (instance == null) {
            synchronized (MusicController.class) {
                instance = instances[account];
                if (instance == null) {
                    instances[account] = instance = new MusicController(account);
                }
            }
        }
        return instance;
    }

    public static class Source {
        public final long dialogId;
        /** Changes when a group gets topics or loses them. */
        public int type;
        /** Latest track first. */
        public final ArrayList<MessageObject> tracks = new ArrayList<>();
        /** All tracks of the chat, -1 while not known. */
        public int count = -1;
        public int unseen;

        private Source(long dialogId, int type) {
            this.dialogId = dialogId;
            this.type = type;
        }

        public MessageObject last() {
            return tracks.isEmpty() ? null : tracks.get(0);
        }

        public int date() {
            final MessageObject last = last();
            return last == null ? 0 : last.messageOwner.date;
        }
    }

    public interface TracksCallback {
        void run(ArrayList<MessageObject> tracks, boolean hasMore, int total);
    }

    /** Known tracks of all chats, latest first. */
    private final ArrayList<MessageObject> library = new ArrayList<>();
    private final HashSet<String> libraryIds = new HashSet<>();
    private final LongSparseArray<Source> sources = new LongSparseArray<>();
    private final Source liked = new Source(0, TYPE_LIKED);
    /** Its count stays -1 until the phone lets the app see the files. */
    private final Source local = new Source(LOCAL_ID, TYPE_LOCAL);
    private MessagesController.SavedMusicList likedList;

    private final MusicDatabase database;
    private final MusicAlbums albums;
    /** The tracks of the database are in the library: before that it is not known what is new. */
    private boolean started, ready;
    private boolean loading, loadedOnce;
    private MusicDatabase.State state = new MusicDatabase.State();
    /** The latest tracks are being asked for, page by page until they meet the known ones. */
    private boolean catchingUp;
    private int latestRate, latestId, latestDate;
    private long latestDialogId;
    /** Somebody waits for older tracks: the end of the list of sources is on screen. */
    private boolean wanted;
    private boolean firstLaunch;

    private MusicController(int account) {
        super(account);
        database = new MusicDatabase(account);
        albums = new MusicAlbums(account, this, database);
        firstLaunch = !prefs().getBoolean("opened", false);
        AndroidUtilities.runOnUIThread(() -> {
            final NotificationCenter center = getNotificationCenter();
            center.addObserver(this, NotificationCenter.didReceiveNewMessages);
            center.addObserver(this, NotificationCenter.messagesDeleted);
            center.addObserver(this, NotificationCenter.musicListLoaded);
            center.addObserver(this, NotificationCenter.musicIdsLoaded);
            center.addObserver(this, NotificationCenter.messagePlayingDidStart);
            center.addObserver(this, NotificationCenter.fileLoaded);
        });
    }

    @Override
    @SuppressWarnings("unchecked")
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didReceiveNewMessages) {
            if (!(Boolean) args[2]) {
                onNewMessages((ArrayList<MessageObject>) args[1]);
            }
        } else if (id == NotificationCenter.messagesDeleted) {
            if (!(Boolean) args[2]) {
                onMessagesDeleted((ArrayList<Integer>) args[0], (Long) args[1]);
            }
        } else if (id == NotificationCenter.musicListLoaded) {
            onLikedLoaded((MessagesController.SavedMusicList) args[0]);
        } else if (id == NotificationCenter.musicIdsLoaded) {
            notifyChanged();
        } else if (id == NotificationCenter.messagePlayingDidStart) {
            getPreviousTrack(); // takes down what played before
            checkQueueEnd();
        } else if (id == NotificationCenter.fileLoaded) {
            MusicOffline.onLoaded(library, (String) args[0]);
            MusicOffline.onLoaded(liked.tracks, (String) args[0]);
        }
    }

    /** Files were deleted past the tracks: they look for theirs again. */
    public void checkFiles() {
        final ArrayList<MessageObject> tracks = getKnownTracks();
        Utilities.globalQueue.postRunnable(() -> {
            final MusicStorage.Phone phone = new MusicStorage.Phone();
            final ArrayList<MessageObject> gone = new ArrayList<>();
            for (MessageObject track : tracks) {
                if (track.mediaExists && !phone.has(track)) {
                    gone.add(track);
                }
            }
            AndroidUtilities.runOnUIThread(() -> {
                for (MessageObject track : gone) {
                    track.mediaExists = false;
                }
            });
        });
    }

    public MusicAlbums albums() {
        return albums;
    }

    private SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("musigram" + currentAccount, Context.MODE_PRIVATE);
    }

    void notifyChanged() {
        likedSongs = null;
        songs = null;
        getNotificationCenter().postNotificationName(NotificationCenter.musicLibraryUpdated);
    }

    /** Forgets everything, on log out. */
    public void cleanup() {
        AndroidUtilities.runOnUIThread(() -> {
            library.clear();
            libraryIds.clear();
            sources.clear();
            liked.tracks.clear();
            liked.count = -1;
            local.tracks.clear();
            local.count = -1;
            likedList = refreshedList = null;
            likeTokens.clear();
            profileChanges = new ArrayDeque<>();
            refreshWanted = false;
            archived = null;
            pinned = null;
            folders = null;
            likeTarget = null;
            playlistChanges.clear();
            forgetPlayed(currentAccount);
            MusicSimilar.getInstance(currentAccount).cleanup();
            MusicReserve.getInstance(currentAccount).cleanup();
            MusicMeasure.getInstance(currentAccount).cleanup();
            MusicWave.getInstance(currentAccount).cleanup();
            started = ready = loading = loadedOnce = catchingUp = wanted = false;
            state = new MusicDatabase.State();
            unsaved.clear();
            removed.clear();
            savedPeers.clear();
            albums.cleanup();
            deletedEarly.clear();
            titleKeys.clear();
            AndroidUtilities.cancelRunOnUIThread(stepRunnable);
            AndroidUtilities.cancelRunOnUIThread(saveRunnable);
            generation++;
            firstLaunch = true;
            prefs().edit().clear().apply();
            database.delete(); // the journal stays: it is not known to anyone else, and is there when the user is back
            notifyChanged();
        });
    }

    private int generation;

    /* library */

    public boolean isLoading() {
        return !loadedOnce || loading;
    }

    /** The music of the account is being found for the first time: how much of it there is, is not known yet. */
    boolean isFirstLaunch() {
        return firstLaunch;
    }

    public boolean hasLoaded() {
        return loadedOnce;
    }

    public void start() {
        if (started) {
            return;
        }
        started = true;
        loadDatabase();
        getLikedList().load();
    }

    private long lastRefresh;

    /** Asks for the latest tracks again: the list on screen stays until the answer comes. */
    public void reload() {
        if (!ready) {
            return;
        }
        if (state.syncedDate != 0 && !catchingUp && (!loadedOnce || System.currentTimeMillis() - lastRefresh > 30_000)) {
            catchingUp = true;
            latestRate = latestId = latestDate = 0;
            latestDialogId = 0;
        }
        step(0);
    }

    /** Older tracks: the end of the list of sources is on screen. */
    public void loadMore() {
        if (loadedOnce) {
            wanted = true;
            step(0);
        }
    }

    private final Runnable stepRunnable = this::loadNext;

    private void step(int delay) {
        AndroidUtilities.cancelRunOnUIThread(stepRunnable);
        if (delay == 0) {
            loadNext();
        } else {
            AndroidUtilities.runOnUIThread(stepRunnable, delay);
        }
    }

    /** One more page: of the latest tracks while they are not joined with the known ones, then of the old ones. */
    private void loadNext() {
        if (!ready || loading || !getUserConfig().isClientActivated()) {
            return;
        }
        if (catchingUp) {
            loadPage(true);
        } else if (!state.endReached && (wanted || !loadedOnce || state.pages < CRAWL_PAGES && !ApplicationLoader.mainInterfacePaused)) {
            loadPage(false); // when the app is away, it goes on from reload()
        }
    }

    /** @param latest a page from the top, not the next one of the old tracks */
    private void loadPage(boolean latest) {
        loading = true;
        final int currentGeneration = generation;
        final long offsetDialogId = latest ? latestDialogId : state.offsetDialogId;
        final TLRPC.TL_messages_searchGlobal req = new TLRPC.TL_messages_searchGlobal();
        req.q = "";
        req.filter = new TLRPC.TL_inputMessagesFilterMusic();
        req.limit = PAGE;
        req.offset_rate = latest ? latestRate : state.offsetRate;
        req.offset_id = latest ? latestId : state.offsetId;
        req.offset_peer = offsetDialogId == 0 ? new TLRPC.TL_inputPeerEmpty() : getMessagesController().getInputPeer(offsetDialogId);
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (currentGeneration != generation) {
                return;
            }
            loading = false;
            lastRefresh = System.currentTimeMillis();
            if (!(response instanceof TLRPC.messages_Messages)) {
                notifyChanged();
                step(60_000);
                return;
            }
            final TLRPC.messages_Messages res = (TLRPC.messages_Messages) response;
            putPeers(res.users, res.chats);
            final ArrayList<MessageObject> fresh = addAll(toTracks(res.messages));
            final boolean ended = res.messages.isEmpty() || !(res instanceof TLRPC.TL_messages_messagesSlice);
            final boolean waited = wanted || !loadedOnce || firstLaunch;
            if (latest) {
                onLatestPage(res, ended);
            } else {
                onOldPage(res, ended, fresh);
            }
            loadedOnce = true;
            saveLibrary();
            if (latest || waited || state.endReached || state.pages % QUIET_PAGES == 0) {
                rebuildSources();
                if (firstLaunch && (state.endReached || state.pages >= AUTO_PAGES)) {
                    firstLaunch = false;
                    prefs().edit().putBoolean("opened", true).apply();
                }
                notifyChanged();
            }
            step(catchingUp || firstLaunch || wanted ? NEXT_DELAY : CRAWL_DELAY);
        }));
    }

    private void onLatestPage(TLRPC.messages_Messages res, boolean ended) {
        final TLRPC.Message last = res.messages.isEmpty() ? null : res.messages.get(res.messages.size() - 1);
        if (last != null) {
            latestDate = Math.max(latestDate, res.messages.get(0).date);
            latestId = last.id;
            latestDialogId = MessageObject.getPeerId(last.peer_id);
            latestRate = res.next_rate != 0 ? res.next_rate : last.date;
        }
        if (ended || last.date <= state.syncedDate) {
            catchingUp = false;
            state.syncedDate = Math.max(state.syncedDate, latestDate);
            final int now = getConnectionsManager().getCurrentTime();
            if ((state.endReached || state.pages >= CRAWL_PAGES) && now - state.crawlDate > CRAWL_AGAIN) {
                state.offsetRate = state.offsetId = state.pages = 0;
                state.offsetDialogId = 0;
                state.endReached = false;
            }
        }
    }

    private void onOldPage(TLRPC.messages_Messages res, boolean ended, ArrayList<MessageObject> fresh) {
        if (state.pages == 0) {
            state.crawlDate = getConnectionsManager().getCurrentTime();
        }
        if (state.syncedDate == 0) {
            state.syncedDate = res.messages.isEmpty() ? 1 : res.messages.get(0).date;
        }
        if (!res.messages.isEmpty()) {
            final TLRPC.Message last = res.messages.get(res.messages.size() - 1);
            state.offsetId = last.id;
            state.offsetDialogId = MessageObject.getPeerId(last.peer_id);
            state.offsetRate = res.next_rate != 0 ? res.next_rate : last.date;
        }
        state.endReached = ended;
        state.pages++;
        if (ended || !fresh.isEmpty()) {
            wanted = false; // pages without news are skipped over
        }
        markOld(fresh);
    }

    /** What is found deep in the history is not new, whether its chat has been opened or not. */
    private void markOld(ArrayList<MessageObject> tracks) {
        final HashMap<Long, Integer> seen = new HashMap<>();
        for (MessageObject track : tracks) {
            final Integer known = seen.get(track.getDialogId());
            seen.put(track.getDialogId(), Math.max(track.getId(), known == null ? getSeenId(track.getDialogId()) : known));
        }
        final SharedPreferences.Editor editor = prefs().edit();
        for (long dialogId : seen.keySet()) {
            editor.putInt("seen_" + dialogId, seen.get(dialogId));
        }
        editor.apply();
    }

    void putPeers(ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats) {
        getMessagesStorage().putUsersAndChats(users, chats, true, true);
        getMessagesController().putUsers(users, false);
        getMessagesController().putChats(chats, false);
    }

    private static String key(MessageObject track) {
        return track.getDialogId() + "_" + track.getId();
    }

    private boolean addToLibrary(MessageObject track) {
        if (track == null || !track.isMusic() || !libraryIds.add(key(track))) {
            return false;
        }
        library.add(track);
        unsaved.add(track);
        return true;
    }

    /** @return the ones that were not known */
    private ArrayList<MessageObject> addAll(ArrayList<MessageObject> tracks) {
        final ArrayList<MessageObject> fresh = new ArrayList<>();
        for (MessageObject track : tracks) {
            if (addToLibrary(track)) {
                fresh.add(track);
            }
        }
        return fresh;
    }

    /** @return whether there was something to remove */
    private boolean removeFromLibrary(Utilities.CallbackReturn<MessageObject, Boolean> which) {
        final int before = library.size();
        final ArrayList<MessageObject> left = new ArrayList<>(before);
        for (MessageObject track : library) {
            if (which.run(track)) {
                libraryIds.remove(key(track));
                unsaved.remove(track);
                removed.add(new long[]{track.getDialogId(), track.getId()});
            } else {
                left.add(track);
            }
        }
        if (left.size() == before) {
            return false;
        }
        library.clear();
        library.addAll(left);
        return true;
    }

    private void rebuildSources() {
        Collections.sort(library, (a, b) -> {
            final int byDate = Integer.compare(b.messageOwner.date, a.messageOwner.date);
            return byDate != 0 ? byDate : Integer.compare(b.getId(), a.getId());
        });
        for (int i = sources.size() - 1; i >= 0; i--) {
            sources.valueAt(i).tracks.clear();
            if (isLeft(sources.keyAt(i))) {
                sources.removeAt(i);
            } else {
                sources.valueAt(i).type = typeOf(sources.keyAt(i));
            }
        }
        for (MessageObject track : library) {
            final long dialogId = track.getDialogId();
            Source source = sources.get(dialogId);
            if (source == null) {
                source = createSource(dialogId);
                if (source == null) {
                    continue;
                }
            }
            source.tracks.add(track);
        }
        final SharedPreferences preferences = prefs();
        SharedPreferences.Editor editor = null;
        for (int i = 0; i < sources.size(); i++) {
            final Source source = sources.valueAt(i);
            final MessageObject last = source.last();
            if (last == null) {
                continue;
            }
            final String seenKey = "seen_" + source.dialogId;
            int seen = preferences.getInt(seenKey, -1);
            if (seen < 0) {
                // on the very first launch everything is old; a source that appears later is new as a whole
                seen = firstLaunch ? last.getId() : 0;
                if (editor == null) {
                    editor = preferences.edit();
                }
                editor.putInt(seenKey, seen);
            }
            int unseen = 0;
            for (MessageObject track : source.tracks) {
                if (track.getId() > seen && !track.isOut()) {
                    unseen++;
                }
            }
            source.unseen = source.type == TYPE_OWN || source.type == TYPE_ARTIST ? 0 : unseen;
        }
        if (editor != null) {
            editor.apply();
        }
    }

    /** The user has left the chat: its tracks can not be played any more. They are kept in case the user comes back. */
    private boolean isLeft(long dialogId) {
        return dialogId < 0 && ChatObject.isNotInChat(getMessagesController().getChat(-dialogId));
    }

    private Source createSource(long dialogId) {
        if (dialogId == 0 || DialogObject.isEncryptedDialog(dialogId) || isLeft(dialogId)) {
            return null;
        }
        final Source source = new Source(dialogId, typeOf(dialogId));
        source.count = prefs().getInt("count_" + dialogId, -1);
        sources.put(dialogId, source);
        return source;
    }

    /** The chat has to be known. */
    private int typeOf(long dialogId) {
        if (dialogId > 0) {
            return dialogId == getUserConfig().getClientUserId() ? TYPE_OWN : TYPE_FRIEND;
        }
        final TLRPC.Chat chat = getMessagesController().getChat(-dialogId);
        if (ChatObject.isChannelAndNotMegaGroup(chat)) {
            return chat.creator ? TYPE_OWN : TYPE_CHANNEL;
        }
        return chat.creator && ChatObject.isForum(chat) ? TYPE_ARTIST : TYPE_FRIEND;
    }

    public Source getSource(long dialogId) {
        return dialogId == 0 ? liked : dialogId == LOCAL_ID ? local : sources.get(dialogId);
    }

    public Source getOrCreateSource(long dialogId) {
        final Source source = getSource(dialogId);
        return source != null ? source : createSource(dialogId);
    }

    /* archive: places that are out of the folders and are never shuffled with the others; kept on this phone only */

    private HashSet<Long> archived;

    private HashSet<Long> archivedIds() {
        if (archived == null) {
            archived = new HashSet<>();
            for (String id : prefs().getString("archived", "").split(",")) {
                if (!id.isEmpty()) {
                    archived.add(Long.parseLong(id));
                }
            }
        }
        return archived;
    }

    public boolean isArchived(long dialogId) {
        return archivedIds().contains(dialogId);
    }

    public void setArchived(long dialogId, boolean archive) {
        if (!(archive ? archivedIds().add(dialogId) : archivedIds().remove(dialogId))) {
            return;
        }
        saveArchived();
        if (archive && playingKey != null && (playingKey.startsWith("mix" + currentAccount + "_") || MusicWave.getInstance(currentAccount).isPlaying())) {
            // the mix or the wave that plays goes on without it
            if (dialogId == 0 || dialogId == LOCAL_ID) {
                MediaController.getInstance().removeFromQueue(getSource(dialogId).tracks);
            } else {
                MediaController.getInstance().removeFromQueue(currentAccount, dialogId);
            }
        }
        if (archive) {
            MusicWave.getInstance(currentAccount).renewContinuation();
        }
        saveLibrary();
        notifyChanged();
    }

    private void saveArchived() {
        prefs().edit().putString("archived", TextUtils.join(",", archivedIds())).apply();
    }

    /* pinned places: over the others in their folders, the last pinned one first; kept on this phone only */

    private ArrayList<Long> pinned;

    private ArrayList<Long> pinnedIds() {
        if (pinned == null) {
            pinned = new ArrayList<>();
            // the liked tracks are pinned until the user decides otherwise
            for (String id : prefs().getString("pinned", "0").split(",")) {
                if (!id.isEmpty()) {
                    pinned.add(Long.parseLong(id));
                }
            }
        }
        return pinned;
    }

    /** What is in the archive keeps its pin for the time it comes back, but does not show it. */
    public boolean isPinned(long dialogId) {
        return pinnedIds().contains(dialogId) && !isArchived(dialogId);
    }

    public void setPinned(long dialogId, boolean pin) {
        if (pinnedIds().contains(dialogId) == pin) {
            return;
        }
        if (pin) {
            pinnedIds().add(0, dialogId);
        } else {
            pinnedIds().remove((Long) dialogId);
        }
        savePinned();
        saveLibrary();
        notifyChanged();
    }

    /** @param order pinned places of one folder; the others keep theirs */
    public void setPinnedOrder(ArrayList<Long> order) {
        final ArrayList<Long> ids = pinnedIds();
        final ArrayList<Long> moved = new ArrayList<>(order);
        moved.retainAll(ids);
        int next = 0;
        for (int i = 0; i < ids.size() && next < moved.size(); i++) {
            if (moved.contains(ids.get(i))) {
                ids.set(i, moved.get(next++));
            }
        }
        savePinned();
        notifyChanged();
    }

    private void savePinned() {
        prefs().edit().putString("pinned", TextUtils.join(",", pinnedIds())).apply();
    }

    /* folders the user makes: tabs after the usual ones; kept on this phone only */

    /** Numbers of the folders of the user begin here, the lower ones are the FILTER_ constants. */
    private static final int FIRST_FOLDER = 100;

    public static class Folder {
        public final int id;
        public String name;
        public final ArrayList<Long> places = new ArrayList<>();

        private Folder(int id) {
            this.id = id;
        }
    }

    private ArrayList<Folder> folders;

    public ArrayList<Folder> getFolders() {
        if (folders == null) {
            folders = new ArrayList<>();
            try {
                final JSONArray list = new JSONArray(prefs().getString("folders", "[]"));
                for (int i = 0; i < list.length(); i++) {
                    final JSONObject json = list.getJSONObject(i);
                    final Folder folder = new Folder(json.getInt("id"));
                    folder.name = json.getString("name");
                    final JSONArray places = json.getJSONArray("places");
                    for (int j = 0; j < places.length(); j++) {
                        folder.places.add(places.getLong(j));
                    }
                    folders.add(folder);
                }
            } catch (JSONException e) {
                FileLog.e(e);
            }
        }
        return folders;
    }

    /** @return null for the usual folders and for one that is deleted */
    public Folder getFolder(int id) {
        for (Folder folder : getFolders()) {
            if (folder.id == id) {
                return folder;
            }
        }
        return null;
    }

    /** @param id 0 for a new folder  @return the number of the folder, what {@link #getSources} takes */
    public int saveFolder(int id, String name, ArrayList<Long> places) {
        Folder folder = getFolder(id);
        if (folder == null) {
            // a number is never used twice: the mix that plays and the diary know the folder by it
            final int next = prefs().getInt("next_folder", FIRST_FOLDER);
            prefs().edit().putInt("next_folder", next + 1).apply();
            folder = new Folder(next);
            getFolders().add(folder);
        }
        folder.name = name;
        final ArrayList<Long> chosen = new ArrayList<>(places);
        folder.places.clear();
        folder.places.addAll(chosen);
        saveFolders();
        return folder.id;
    }

    public void deleteFolder(int id) {
        if (getFolders().remove(getFolder(id))) {
            saveFolders();
        }
    }

    /** @param by -1 is one place to the left, 1 to the right */
    public void moveFolder(int id, int by) {
        final int from = getFolders().indexOf(getFolder(id)), to = from + by;
        if (from >= 0 && to >= 0 && to < getFolders().size()) {
            Collections.swap(getFolders(), from, to);
            saveFolders();
        }
    }

    private void saveFolders() {
        writeFolders();
        saveLibrary();
        notifyChanged();
    }

    private void writeFolders() {
        final JSONArray list = new JSONArray();
        try {
            for (Folder folder : getFolders()) {
                list.put(new JSONObject().put("id", folder.id).put("name", folder.name).put("places", new JSONArray(folder.places)));
            }
        } catch (JSONException e) {
            FileLog.e(e);
            return;
        }
        prefs().edit().putString("folders", list.toString()).apply();
    }

    /** Whether the user has put the place into this folder; never so for the usual folders. */
    private boolean isChosen(int filter, long dialogId) {
        final Folder folder = filter < FIRST_FOLDER ? null : getFolder(filter);
        return folder != null && folder.places.contains(dialogId);
    }

    /** What is in the archive, the freshest first. */
    public ArrayList<Source> getArchivedSources() {
        final ArrayList<Source> result = new ArrayList<>();
        for (long dialogId : archivedIds()) {
            final Source source = getOrCreateSource(dialogId);
            if (source != null) {
                result.add(source);
            }
        }
        Collections.sort(result, (a, b) -> Integer.compare(sortDate(b), sortDate(a)));
        return result;
    }

    /** Sources of a folder: the pinned ones, the liked tracks, in the own ones the music of the phone, then by the date of the latest track. */
    public ArrayList<Source> getSources(int filter) {
        final ArrayList<Source> result = new ArrayList<>();
        for (long dialogId : pinnedIds()) {
            getOrCreateSource(dialogId); // a pinned one is there even before its tracks are loaded
        }
        final Folder folder = getFolder(filter);
        if (folder != null) {
            for (long dialogId : folder.places) {
                getOrCreateSource(dialogId);
            }
        }
        for (int i = 0; i < sources.size(); i++) {
            final Source source = sources.valueAt(i);
            if ((!source.tracks.isEmpty() || isPinned(source.dialogId) || folder != null || isOwnPlaylist(source.dialogId)) && matches(source, filter) && !isArchived(source.dialogId)) {
                result.add(source);
            }
        }
        Collections.sort(result, (a, b) -> Integer.compare(sortDate(b), sortDate(a)));
        if ((filter == FILTER_OWN || isChosen(filter, LOCAL_ID)) && !isArchived(LOCAL_ID)) {
            result.add(0, local);
        }
        if (((filter == FILTER_ALL || filter == FILTER_OWN) && !liked.tracks.isEmpty() || isChosen(filter, 0)) && !isArchived(0)) {
            result.add(0, liked);
        }
        // stable: the others keep their order
        Collections.sort(result, (a, b) -> Integer.compare(pinnedPlace(a), pinnedPlace(b)));
        return result;
    }

    /**
     * Sources whose name or public link has every word of the query, the ones that begin with it first. The case, "ё" and
     * Latin letters typed for Russian ones, or the other way round, do not matter. The archive is searched too.
     */
    public ArrayList<Source> searchSources(String query) {
        final ArrayList<Source> result = new ArrayList<>();
        final String[] words = plain(query).split("\\s+");
        final java.util.IdentityHashMap<Source, Integer> ranks = new java.util.IdentityHashMap<>();
        final ArrayList<Source> places = getSources(FILTER_ALL);
        places.addAll(getArchivedSources());
        for (Source source : places) {
            String name;
            String link = null;
            if (source.type == TYPE_LIKED) {
                name = LocaleController.getString(R.string.MusigramLiked);
            } else if (source.type == TYPE_LOCAL) {
                name = LocaleController.getString(R.string.MusigramLocal);
            } else if (source.dialogId == getUserConfig().getClientUserId()) {
                name = LocaleController.getString(R.string.MusigramSavedMessages);
            } else {
                final TLObject peer = getMessagesController().getUserOrChat(source.dialogId);
                name = peer instanceof TLRPC.User ? UserObject.getUserName((TLRPC.User) peer) : peer instanceof TLRPC.Chat ? ((TLRPC.Chat) peer).title : null;
                link = DialogObject.getPublicUsername(peer);
            }
            final String text = plain((name == null ? "" : name) + (link == null ? "" : " " + link));
            boolean all = true;
            for (String word : words) {
                all &= text.contains(word);
            }
            if (all) {
                ranks.put(source, text.startsWith(words[0]) ? 0 : text.contains(" " + words[0]) ? 1 : 2);
                result.add(source);
            }
        }
        // stable: the freshest go first among equals
        Collections.sort(result, (a, b) -> Integer.compare(ranks.get(a), ranks.get(b)));
        return result;
    }

    private static String plain(String text) {
        final String lower = text.toLowerCase(Locale.getDefault()).replace('ё', 'е').trim();
        final String latin = LocaleController.getInstance().getTranslitString(lower, false);
        return latin == null ? lower : latin;
    }

    /** Older music of the chats may still bring sources that are not known yet. */
    public boolean canLoadMore() {
        return loadedOnce && !state.endReached;
    }

    private int pinnedPlace(Source source) {
        final int index = pinnedIds().indexOf(source.dialogId);
        return index < 0 ? Integer.MAX_VALUE : index;
    }

    private int sortDate(Source source) {
        return Math.max(source.date(), prefs().getInt("created_" + source.dialogId, 0));
    }

    private boolean matches(Source source, int filter) {
        switch (filter) {
            case FILTER_NEW:
                return source.unseen > 0;
            case FILTER_CHANNELS:
                return source.type == TYPE_CHANNEL;
            case FILTER_OWN:
                return source.type == TYPE_OWN || source.type == TYPE_ARTIST;
            case FILTER_FRIENDS:
                return source.type == TYPE_FRIEND;
            case FILTER_ALL:
                return true;
            default:
                return isChosen(filter, source.dialogId);
        }
    }

    /** Known tracks of a folder, latest first, every song once. Nothing from the archive. */
    public ArrayList<MessageObject> getFolderTracks(int filter) {
        return getFolderTracks(filter, false);
    }

    private ArrayList<MessageObject> getFolderTracks(int filter, boolean withArchive) {
        final ArrayList<MessageObject> result = new ArrayList<>();
        if ((filter == FILTER_ALL || filter == FILTER_OWN || isChosen(filter, 0)) && (withArchive || !isArchived(0))) {
            result.addAll(liked.tracks);
        }
        if ((filter == FILTER_OWN || isChosen(filter, LOCAL_ID)) && (withArchive || !isArchived(LOCAL_ID))) {
            result.addAll(local.tracks);
        }
        for (MessageObject track : library) {
            final Source source = sources.get(track.getDialogId());
            if (source == null || !matches(source, filter) || !withArchive && isArchived(source.dialogId)) {
                continue;
            }
            if (filter == FILTER_NEW && track.getId() <= getSeenId(source.dialogId)) {
                continue;
            }
            result.add(track);
        }
        return MusicSong.unique(result);
    }

    /** Any known copy of every song, what is on the phone and in the archive too. */
    private MusicSong.Index<MessageObject> songs;

    public MessageObject findSong(MusicSong song) {
        if (songs == null) {
            songs = new MusicSong.Index<>();
            for (MessageObject track : getFolderTracks(FILTER_ALL, true)) {
                songs.add(MusicSong.of(track), track);
            }
            for (MessageObject track : local.tracks) {
                songs.add(MusicSong.of(track), track);
            }
        }
        return songs.get(song);
    }

    private static void addUnique(ArrayList<MessageObject> to, HashSet<Long> documents, ArrayList<MessageObject> from) {
        for (MessageObject track : from) {
            final TLRPC.Document document = track.getDocument();
            if (document != null && documents.add(document.id)) {
                to.add(track);
            }
        }
    }

    /** Places of the titles in the alphabet: too slow to be found for thousands of tracks every time. */
    private final HashMap<String, java.text.CollationKey> titleKeys = new HashMap<>();
    private Locale titleLocale;

    /** All known tracks by title. */
    public ArrayList<MessageObject> getAlphabetical() {
        final ArrayList<MessageObject> result = getFolderTracks(FILTER_ALL);
        final Locale locale = Locale.getDefault();
        if (!locale.equals(titleLocale)) {
            titleKeys.clear();
            titleLocale = locale;
        }
        final java.text.Collator collator = java.text.Collator.getInstance(locale);
        for (MessageObject track : result) {
            final String title = track.getMusicTitle();
            if (!titleKeys.containsKey(title)) {
                titleKeys.put(title, collator.getCollationKey(title.trim()));
            }
        }
        Collections.sort(result, (a, b) -> titleKeys.get(a.getMusicTitle()).compareTo(titleKeys.get(b.getMusicTitle())));
        return result;
    }

    /** Known tracks with every word of the query, in any order: shown at once, before the server answers. */
    public ArrayList<MessageObject> searchKnown(String query) {
        final ArrayList<MessageObject> result = new ArrayList<>();
        final String[] words = MusicSong.searchable(query).split("\\s+");
        for (MessageObject track : getFolderTracks(FILTER_ALL, true)) {
            final String text = MusicSong.of(track).text;
            boolean all = true;
            for (int i = 0; i < words.length && all; i++) {
                all = text.contains(words[i]);
            }
            if (all) {
                result.add(track);
            }
        }
        return result;
    }

    /* new tracks */

    public int getSeenId(long dialogId) {
        return prefs().getInt("seen_" + dialogId, 0);
    }

    public void markSeen(long dialogId) {
        final Source source = sources.get(dialogId);
        if (source == null || source.last() == null) {
            return;
        }
        prefs().edit().putInt("seen_" + dialogId, Math.max(getSeenId(dialogId), source.last().getId())).apply();
        if (source.unseen != 0) {
            source.unseen = 0;
            notifyChanged();
        }
    }

    /** New messages of the account: only the ones with music are kept. */
    public void onNewMessages(ArrayList<MessageObject> messages) {
        if (!started || messages == null) {
            return;
        }
        boolean changed = false;
        for (MessageObject message : messages) {
            if (message.getId() > 0 && !message.scheduled && addToLibrary(message)) {
                changed = true;
                final Source source = getOrCreateSource(message.getDialogId());
                if (source != null && source.count >= 0) {
                    source.count++;
                }
            }
        }
        if (changed) {
            rebuildSources();
            saveLibrary();
            notifyChanged();
        }
    }

    /** Deleted while the database was still being read. */
    private final ArrayList<Runnable> deletedEarly = new ArrayList<>();

    public void onMessagesDeleted(ArrayList<Integer> ids, long channelId) {
        if (!ready) {
            if (started) {
                deletedEarly.add(() -> onMessagesDeleted(ids, channelId));
            }
            return;
        }
        final HashSet<Integer> deleted = new HashSet<>(ids);
        final boolean changed = removeFromLibrary(track -> {
            final long dialogId = track.getDialogId();
            if (!deleted.contains(track.getId()) || !(channelId != 0 ? dialogId == -channelId : !ChatObject.isChannel(-dialogId, currentAccount))) {
                return false;
            }
            final Source source = sources.get(dialogId);
            if (source != null && source.count > 0) {
                source.count--;
            }
            return true;
        });
        if (changed) {
            rebuildSources();
            saveLibrary();
            notifyChanged();
        }
    }

    /* tracks of one source */

    /** @param offsetId id of the last track already shown, 0 for the first page */
    public void loadTracks(long dialogId, int offsetId, TracksCallback callback) {
        loadTracks(dialogId, "", offsetId, callback);
    }

    public void loadTracks(long dialogId, String query, int offsetId, TracksCallback callback) {
        final int currentGeneration = generation;
        final Source before = getSource(dialogId);
        final int knownId = before == null || before.last() == null ? 0 : before.last().getId();
        final TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
        req.peer = getMessagesController().getInputPeer(dialogId);
        req.q = query;
        req.filter = new TLRPC.TL_inputMessagesFilterMusic();
        req.offset_id = offsetId;
        req.saved_reaction = null; // not a search by tags of the saved messages
        req.limit = PAGE;
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (!(response instanceof TLRPC.messages_Messages)) {
                callback.run(null, true, -1);
                return;
            }
            final TLRPC.messages_Messages res = (TLRPC.messages_Messages) response;
            putPeers(res.users, res.chats);
            final ArrayList<MessageObject> tracks = toTracks(res.messages);
            final int total = Math.max(res.count, res.messages.size());
            if (offsetId == 0 && query.isEmpty()) {
                final Source source = getOrCreateSource(dialogId);
                if (source != null) {
                    source.count = total;
                    prefs().edit().putInt("count_" + dialogId, total).apply();
                }
            }
            final boolean changed = query.isEmpty() && currentGeneration == generation && ready
                && addPage(dialogId, tracks, res.messages, offsetId, offsetId == 0 ? knownId : offsetId - 1);
            callback.run(tracks, res.messages.size() >= PAGE, total);
            if (changed) {
                notifyChanged();
            }
        }));
    }

    /**
     * A page of one chat gets to the library. The known tracks of a chat always go from the latest one back without holes:
     * the queue goes on from the oldest of them.
     *
     * @param topId the latest track that could be on this page: a known one up to it that is not there has been deleted
     */
    private boolean addPage(long dialogId, ArrayList<MessageObject> tracks, ArrayList<TLRPC.Message> messages, int offsetId, int topId) {
        final Source source = getOrCreateSource(dialogId);
        if (source == null || messages.isEmpty()) {
            return false;
        }
        final int oldestKnown = source.tracks.isEmpty() ? Integer.MAX_VALUE : source.tracks.get(source.tracks.size() - 1).getId();
        final int lastId = messages.get(messages.size() - 1).id;
        final HashSet<Integer> ids = new HashSet<>();
        for (MessageObject track : tracks) {
            ids.add(track.getId());
        }
        final boolean cleaned = removeFromLibrary(track -> track.getDialogId() == dialogId && track.getId() >= lastId && track.getId() <= topId && !ids.contains(track.getId()));
        final ArrayList<MessageObject> fresh = addAll(tracks);
        if (!cleaned && fresh.isEmpty()) {
            return false;
        }
        final ArrayList<MessageObject> old = new ArrayList<>();
        for (MessageObject track : fresh) {
            if (track.getId() < oldestKnown) {
                old.add(track);
            }
        }
        markOld(old);
        rebuildSources();
        saveLibrary();
        if (oldestKnown < lastId && !fresh.isEmpty() && fresh.get(fresh.size() - 1).getId() == lastId) {
            loadTracks(dialogId, lastId, (page, hasMore, total) -> {}); // it does not reach the known ones yet
        }
        return true;
    }

    ArrayList<MessageObject> toTracks(ArrayList<TLRPC.Message> messages) {
        final ArrayList<MessageObject> tracks = new ArrayList<>();
        for (TLRPC.Message message : messages) {
            final MessageObject track = new MessageObject(currentAccount, message, false, true);
            if (track.isMusic()) {
                tracks.add(track);
            }
        }
        return tracks;
    }

    /* liked tracks: the music of the user's profile */

    public MessagesController.SavedMusicList getLikedList() {
        if (likedList == null) {
            likedList = new MessagesController.SavedMusicList(currentAccount, getUserConfig().getClientUserId());
        }
        return likedList;
    }

    private MessagesController.SavedMusicList refreshedList;

    /** The profile may have been changed in another Telegram app: asks for it again, the old list stays meanwhile. */
    public void refreshLiked() {
        if (!profileChanges.isEmpty()) {
            refreshWanted = true; // the server does not know of the change yet, its answer would take the heart back
            return;
        }
        if (!started || refreshedList != null || getLikedList().loading) {
            return;
        }
        refreshedList = new MessagesController.SavedMusicList(currentAccount, getUserConfig().getClientUserId());
        refreshedVersion = likedVersion;
        refreshedList.load();
        final MessagesController.SavedMusicIds ids = getMessagesController().getSavedMusicIds();
        ids.loaded = false;
        ids.load();
    }

    private void onLikedLoaded(MessagesController.SavedMusicList list) {
        if (list == refreshedList && list != null) {
            refreshedList = null;
            if (list.totalCount == 0 && !list.endReached) {
                return; // no answer: keep what is shown
            }
            if (refreshedVersion != likedVersion) {
                return; // liked, removed or moved meanwhile: the answer may be older than that
            }
            if (list.totalCount == likedList.totalCount && sameStart(list.list, likedList.list)) {
                return;
            }
            likedList = list;
        } else if (list != likedList) {
            return;
        }
        syncLiked();
    }

    private static boolean sameStart(ArrayList<MessageObject> fresh, ArrayList<MessageObject> old) {
        if (fresh.size() > old.size()) {
            return false;
        }
        for (int i = 0; i < fresh.size(); i++) {
            if (!MediaController.isSameTrack(fresh.get(i), old.get(i))) {
                return false;
            }
        }
        return true;
    }

    private void syncLiked() {
        liked.tracks.clear();
        // a page asked for before a change of the list may bring a track once more
        addUnique(liked.tracks, new HashSet<>(), getLikedList().list);
        liked.count = Math.max(getLikedList().totalCount, liked.tracks.size());
        if (!getLikedList().endReached && !liked.tracks.isEmpty() && liked.tracks.size() < LIKED_AUTO_LOAD) {
            getLikedList().load();
        }
        notifyChanged();
    }

    /** Copies of the songs that are in the profile: a like belongs to a song, whatever channel it was given in. */
    private MusicSong.Index<ArrayList<MessageObject>> likedSongs;

    private ArrayList<MessageObject> likedCopies(MessageObject track) {
        final HashSet<Long> ids = getMessagesController().getSavedMusicIds().ids;
        if (likedSongs == null) {
            likedSongs = new MusicSong.Index<>();
            final ArrayList<MessageObject> all = new ArrayList<>(liked.tracks);
            for (MessageObject known : library) {
                if (known.getDocument() != null && ids.contains(known.getDocument().id)) {
                    all.add(known); // the list of the profile is loaded by parts, this one may be further in it
                }
            }
            for (MessageObject known : all) {
                final MusicSong song = MusicSong.of(known);
                ArrayList<MessageObject> copies = likedSongs.get(song);
                if (copies == null) {
                    copies = new ArrayList<>(1);
                }
                likedSongs.add(song, copies);
                if (!contains(copies, known.getDocument())) {
                    copies.add(known);
                }
            }
        }
        final ArrayList<MessageObject> copies = likedSongs.get(MusicSong.of(track));
        final ArrayList<MessageObject> result = copies == null ? new ArrayList<>() : new ArrayList<>(copies);
        if (track.getDocument() != null && ids.contains(track.getDocument().id) && !contains(result, track.getDocument())) {
            result.add(track);
        }
        return result;
    }

    public boolean isLiked(MessageObject track) {
        return track != null && !likedCopies(track).isEmpty();
    }

    /** Counts the local changes of the liked list, to tell an older answer of the server from a newer one. */
    private int likedVersion, refreshedVersion;
    /** The latest tap on the heart of a file: an answer to an earlier one changes nothing. */
    private final LongSparseArray<Integer> likeTokens = new LongSparseArray<>();
    private int lastLikeToken;

    /**
     * Changes of the profile the server has not answered to, the first one is on its way. They go one by one: a like
     * takes several requests, and another change between them would mix up which track is the first.
     */
    private ArrayDeque<Utilities.Callback<Runnable>> profileChanges = new ArrayDeque<>();
    /** The list was to be asked for again while it was being changed. */
    private boolean refreshWanted;

    /** @param change gets what to run when it is over */
    private void changeProfile(Utilities.Callback<Runnable> change) {
        profileChanges.add(change);
        if (profileChanges.size() == 1) {
            runProfileChange();
        }
    }

    private void runProfileChange() {
        final ArrayDeque<Utilities.Callback<Runnable>> changes = profileChanges;
        changes.element().run(() -> {
            if (changes != profileChanges) {
                return; // logged out meanwhile
            }
            changes.remove();
            if (!changes.isEmpty()) {
                runProfileChange();
            } else if (refreshWanted) {
                refreshWanted = false;
                refreshLiked();
            }
        });
    }

    /** @param failed runs when the server did not take it and the heart went back */
    public void toggleLike(MessageObject track, Runnable failed) {
        final ArrayList<MessageObject> copies = likedCopies(track);
        if (copies.isEmpty()) {
            setLiked(track, true, failed);
        }
        for (MessageObject copy : copies) {
            setLiked(copy, false, failed);
        }
    }

    private void setLiked(MessageObject track, boolean like, Runnable failed) {
        final TLRPC.Document document = track.getDocument();
        if (document == null || document.access_hash == 0) {
            return;
        }
        final int token = ++lastLikeToken;
        likeTokens.put(document.id, token);
        applyLike(document, like);
        MusicWave.getInstance(currentAccount).onLiked(track, like);
        final Utilities.Callback<Boolean> done = success -> {
            if (!isLatest(document, token)) {
                return;
            }
            likeTokens.remove(document.id);
            if (!success) {
                applyLike(document, !like);
                MusicJournal.onLiked(track, !like);
                failed.run();
            } else if (like && !contains(getLikedList().list, document)) {
                refreshLiked(); // the list was not known when the heart was tapped
            }
        };
        changeProfile(next -> {
            final Utilities.Callback<Boolean> finish = success -> {
                done.run(success);
                next.run();
            };
            if (!like) {
                sendLike(track, false, false, finish);
                return;
            }
            if (!isLatest(document, token)) {
                next.run(); // taken back before it was sent
                return;
            }
            loadFirstLiked((known, first) -> {
                if (!isLatest(document, token)) {
                    next.run();
                } else if (!known) {
                    finish.run(false); // without the first track the new one would take its place
                } else if (first != null && first.id == document.id) {
                    finish.run(true);
                } else {
                    sendLike(track, true, false, success -> {
                        if (!success || first == null) {
                            finish.run(success);
                            return;
                        }
                        // it is on the top now: the track that was there goes back
                        sendMove(getLikedList().toMessageObject(first), null, false, moved -> {
                            if (!moved) {
                                likedVersion++;
                                reloadLiked(); // the order on screen is not the one of the server
                            }
                            finish.run(true);
                        });
                    });
                }
            });
        });
    }

    private boolean isLatest(TLRPC.Document document, int token) {
        final Integer latest = likeTokens.get(document.id);
        return latest != null && latest == token;
    }

    /**
     * The first track of the profile, the one Telegram shows under the user's name. It is asked for every time: it may
     * have been changed in another app, and the reference to its file has to be fresh.
     */
    private void loadFirstLiked(Utilities.Callback2<Boolean, TLRPC.Document> callback) {
        final TLRPC.TL_getSavedMusic req = new TLRPC.TL_getSavedMusic();
        req.id = new TLRPC.TL_inputUserSelf();
        req.limit = 1;
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (response instanceof TLRPC.TL_savedMusic) {
                final ArrayList<TLRPC.Document> documents = ((TLRPC.TL_savedMusic) response).documents;
                callback.run(true, documents.isEmpty() ? null : documents.get(0));
                return;
            }
            final TLRPC.Document first = getLikedList().getFirstDocument();
            callback.run(first != null || getLikedList().endReached, first);
        }));
    }

    /**
     * A new track always goes to the top. The request has a field for the track to go after, but it is only for moving
     * those that are in the profile: with it the server answers that all is well and does not save a new one.
     */
    private void sendLike(MessageObject track, boolean like, boolean retried, Utilities.Callback<Boolean> done) {
        final TLRPC.TL_account_saveMusic req = new TLRPC.TL_account_saveMusic();
        req.unsave = !like;
        req.id = inputDocument(track.getDocument());
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (error == null) {
                done.run(!like || !(response instanceof TLRPC.TL_boolFalse));
            } else if (!retried && FileRefController.isFileRefError(error.text)) {
                refreshTrack(track, fresh -> {
                    if (fresh != null) {
                        sendLike(fresh, like, true, done);
                    } else {
                        done.run(false);
                    }
                });
            } else {
                done.run(false);
            }
        }));
    }

    private static TLRPC.TL_inputDocument inputDocument(TLRPC.Document document) {
        final TLRPC.TL_inputDocument input = new TLRPC.TL_inputDocument();
        input.id = document.id;
        input.access_hash = document.access_hash;
        input.file_reference = document.file_reference != null ? document.file_reference : new byte[0];
        return input;
    }

    private static int indexOf(ArrayList<MessageObject> tracks, TLRPC.Document document) {
        for (int i = 0; i < tracks.size(); i++) {
            final TLRPC.Document other = tracks.get(i).getDocument();
            if (other != null && other.id == document.id) {
                return i;
            }
        }
        return -1;
    }

    private static boolean contains(ArrayList<MessageObject> tracks, TLRPC.Document document) {
        return indexOf(tracks, document) >= 0;
    }

    /** A new track is the second one: the first is the status in the profile, and it stays. */
    private void applyLike(TLRPC.Document document, boolean like) {
        likedVersion++;
        getMessagesController().getSavedMusicIds().update(document.id, like);
        final MessagesController.SavedMusicList list = getLikedList();
        final int index = indexOf(list.list, document);
        if (like && index < 0) {
            if (!list.list.isEmpty()) {
                list.totalCount++;
                list.list.add(1, list.toMessageObject(document));
            } else if (list.endReached) {
                list.totalCount++;
                list.add(document);
            }
        } else if (!like && index >= 0) {
            list.totalCount = Math.max(0, list.totalCount - 1);
            list.remove(list.list.get(index));
        }
        syncLiked();
    }

    /** The first track of the profile: every Telegram app shows it under the user's name. */
    public boolean isFirstInProfile(MessageObject track) {
        final ArrayList<MessageObject> list = getLikedList().list;
        return track != null && !list.isEmpty() && MusicSong.isSame(list.get(0), track);
    }

    /** Moves a liked track right after another one, or to the top when {@code after} is null. */
    public void moveLiked(MessageObject track, MessageObject after, Utilities.Callback<Boolean> done) {
        final MessagesController.SavedMusicList list = getLikedList();
        final int from = track.getDocument() == null ? -1 : indexOf(list.list, track.getDocument());
        if (from < 0) {
            done.run(false);
            return;
        }
        likedVersion++;
        final TLRPC.Document first = list.getFirstDocument();
        final MessageObject moved = list.list.remove(from);
        final int to = after == null || after.getDocument() == null ? 0 : indexOf(list.list, after.getDocument()) + 1;
        list.list.add(to, moved);
        if (list.getFirstDocument() != first) {
            list.updateFirstMusic();
        }
        syncLiked();
        final MessageObject previous = to == 0 ? null : list.list.get(to - 1);
        changeProfile(next -> sendMove(moved, previous, false, success -> {
            if (!success) {
                likedVersion++;
                reloadLiked();
            }
            done.run(success);
            next.run();
        }));
    }

    private void sendMove(MessageObject track, MessageObject after, boolean retried, Utilities.Callback<Boolean> done) {
        final TLRPC.TL_account_saveMusic req = new TLRPC.TL_account_saveMusic();
        req.id = inputDocument(track.getDocument());
        if (after != null) {
            req.flags |= 2;
            req.after_id = inputDocument(after.getDocument());
        }
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (error == null) {
                done.run(true);
            } else if (!retried && FileRefController.isFileRefError(error.text)) {
                // it does not say which of the two references is old
                refreshTrack(track, freshTrack -> {
                    if (freshTrack == null) {
                        done.run(false);
                    } else if (after == null) {
                        sendMove(freshTrack, null, true, done);
                    } else {
                        refreshTrack(after, freshAfter -> {
                            if (freshAfter == null) {
                                done.run(false);
                            } else {
                                sendMove(freshTrack, freshAfter, true, done);
                            }
                        });
                    }
                });
            } else {
                done.run(false);
            }
        }));
    }

    /** The order on screen is not the one of the server: the list is asked for from the start. */
    private void reloadLiked() {
        refreshedList = null;
        refreshLiked();
    }

    /** Puts the track first in the profile, adding it when needed: every Telegram app shows it under the user's name. */
    public void pinToProfile(MessageObject track, Utilities.Callback<Boolean> done) {
        final ArrayList<MessageObject> copies = likedCopies(track);
        // the copy that is there already moves up, for the song not to be in the profile twice
        final MessageObject pinned = copies.isEmpty() || contains(copies, track.getDocument()) ? track : copies.get(0);
        changeProfile(next -> pinToProfile(pinned, false, success -> {
            done.run(success);
            next.run();
        }));
    }

    private void pinToProfile(MessageObject track, boolean retried, Utilities.Callback<Boolean> done) {
        final TLRPC.Document document = track.getDocument();
        if (document == null || document.access_hash == 0) {
            done.run(false);
            return;
        }
        final TLRPC.TL_account_saveMusic req = new TLRPC.TL_account_saveMusic();
        req.id = inputDocument(document);
        getConnectionsManager().sendRequest(req, (response, error) -> {
            if (error != null && !retried && FileRefController.isFileRefError(error.text)) {
                refreshTrack(track, fresh -> {
                    if (fresh != null) {
                        pinToProfile(fresh, true, done);
                    } else {
                        done.run(false);
                    }
                });
                return;
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (error == null) {
                    likedVersion++;
                    getMessagesController().getSavedMusicIds().update(document.id, true);
                    final MessagesController.SavedMusicList list = getLikedList();
                    boolean known = false;
                    for (int i = list.list.size() - 1; i >= 0; i--) {
                        final TLRPC.Document other = list.list.get(i).getDocument();
                        if (other != null && other.id == document.id) {
                            list.list.remove(i);
                            known = true;
                        }
                    }
                    if (!known) {
                        list.totalCount++;
                    }
                    list.add(document);
                    syncLiked();
                }
                done.run(error == null);
            });
        });
    }

    /** Asks for the message of a track again, for a fresh reference to its file. */
    private void refreshTrack(MessageObject track, Utilities.Callback<MessageObject> callback) {
        final long dialogId = track.getDialogId();
        final int id = track.getId();
        final TLObject request;
        if (id <= 0) {
            // not a message: a track of the profile, known to the server by its file
            final TLRPC.TL_getSavedMusicByID req = new TLRPC.TL_getSavedMusicByID();
            req.id = new TLRPC.TL_inputUserSelf();
            req.documents.add(inputDocument(track.getDocument()));
            getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                final ArrayList<TLRPC.Document> documents = response instanceof TLRPC.TL_savedMusic ? ((TLRPC.TL_savedMusic) response).documents : new ArrayList<>();
                callback.run(documents.isEmpty() ? null : getLikedList().toMessageObject(documents.get(0)));
            }));
            return;
        }
        if (dialogId < 0 && ChatObject.isChannel(-dialogId, currentAccount)) {
            final TLRPC.TL_channels_getMessages req = new TLRPC.TL_channels_getMessages();
            req.channel = getMessagesController().getInputChannel(-dialogId);
            req.id.add(id);
            request = req;
        } else {
            final TLRPC.TL_messages_getMessages req = new TLRPC.TL_messages_getMessages();
            req.id.add(id);
            request = req;
        }
        getConnectionsManager().sendRequest(request, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (response instanceof TLRPC.messages_Messages) {
                final ArrayList<MessageObject> tracks = toTracks(((TLRPC.messages_Messages) response).messages);
                if (!tracks.isEmpty()) {
                    callback.run(tracks.get(0));
                    return;
                }
            }
            callback.run(null);
        }));
    }

    /* own playlists: private channels, so they sync and open in any Telegram app */

    public boolean isOwnPlaylist(long dialogId) {
        return prefs().contains("created_" + dialogId);
    }

    /** @param done gets the id of the new channel, or 0 */
    public void createPlaylist(String title, File cover, Utilities.Callback2<Long, Boolean> done) {
        createChat(title, false, cover, done);
    }

    /** An artist is a group with topics. */
    public void createArtist(String title, File cover, Utilities.Callback2<Long, Boolean> done) {
        createChat(title, true, cover, done);
    }

    /** @param done gets the id of the chat, 0 when it was not made, and whether the cover is in its place */
    private void createChat(String title, boolean artist, File cover, Utilities.Callback2<Long, Boolean> done) {
        final TLRPC.TL_channels_createChannel req = new TLRPC.TL_channels_createChannel();
        req.broadcast = !artist;
        req.megagroup = artist;
        req.forum = artist;
        req.title = title;
        req.about = "Musigram";
        getConnectionsManager().sendRequest(req, (response, error) -> {
            if (!(response instanceof TLRPC.Updates)) {
                AndroidUtilities.runOnUIThread(() -> done.run(0L, false));
                return;
            }
            final TLRPC.Updates updates = (TLRPC.Updates) response;
            getMessagesController().processUpdates(updates, false);
            AndroidUtilities.runOnUIThread(() -> {
                if (updates.chats.isEmpty()) {
                    done.run(0L, false);
                    return;
                }
                putPeers(updates.users, updates.chats);
                final TLRPC.Chat chat = updates.chats.get(0);
                final Runnable ready = () -> onChatCreated(-chat.id, cover, done);
                if (artist && !ChatObject.isForum(getMessagesController().getChat(chat.id))) {
                    enableTopics(chat, ready);
                } else {
                    ready.run();
                }
            });
        }, ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private void enableTopics(TLRPC.Chat chat, Runnable done) {
        final TLRPC.TL_channels_toggleForum req = new TLRPC.TL_channels_toggleForum();
        req.channel = MessagesController.getInputChannel(chat);
        req.enabled = true;
        editChat(req, success -> done.run());
    }

    private void onChatCreated(long dialogId, File cover, Utilities.Callback2<Long, Boolean> done) {
        prefs().edit().putInt("created_" + dialogId, getConnectionsManager().getCurrentTime()).apply();
        final Source source = getOrCreateSource(dialogId);
        if (source != null) {
            source.type = typeOf(dialogId);
            source.count = 0;
        }
        saveLibrary();
        notifyChanged();
        if (cover == null) {
            done.run(dialogId, true);
        } else {
            setCover(dialogId, cover, success -> done.run(dialogId, success));
        }
    }

    /** Sends a request that changes a chat; the new look of the chat comes with the answer. */
    private void editChat(TLObject req, Utilities.Callback<Boolean> done) {
        final int currentGeneration = generation;
        getConnectionsManager().sendRequest(req, (response, error) -> {
            if (response instanceof TLRPC.Updates) {
                getMessagesController().processUpdates((TLRPC.Updates) response, false);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (currentGeneration != generation) {
                    return;
                }
                if (response instanceof TLRPC.Updates) {
                    putPeers(((TLRPC.Updates) response).users, ((TLRPC.Updates) response).chats);
                    saveLibrary();
                    notifyChanged();
                }
                done.run(error == null || "CHAT_NOT_MODIFIED".equals(error.text));
            });
        }, ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    /** The cover of a playlist or an artist is the photo of its chat. */
    public void setCover(long dialogId, File file, Utilities.Callback<Boolean> done) {
        final int currentGeneration = generation;
        getFileLoader().uploadFile(file.getAbsolutePath(), uploaded -> {
            if (currentGeneration != generation) {
                return;
            }
            if (uploaded == null) {
                done.run(false);
                return;
            }
            final TLRPC.TL_inputChatUploadedPhoto photo = new TLRPC.TL_inputChatUploadedPhoto();
            photo.file = uploaded;
            photo.flags |= 1;
            setPhoto(dialogId, photo, success -> {
                if (success) {
                    file.delete();
                }
                done.run(success);
            });
        });
    }

    public void removeCover(long dialogId, Utilities.Callback<Boolean> done) {
        setPhoto(dialogId, new TLRPC.TL_inputChatPhotoEmpty(), done);
    }

    private void setPhoto(long dialogId, TLRPC.InputChatPhoto photo, Utilities.Callback<Boolean> done) {
        final TLRPC.TL_channels_editPhoto req = new TLRPC.TL_channels_editPhoto();
        req.channel = getMessagesController().getInputChannel(-dialogId);
        req.photo = photo;
        editChat(req, done);
    }

    public boolean hasCover(long dialogId) {
        final TLRPC.Chat chat = dialogId < 0 ? getMessagesController().getChat(-dialogId) : null;
        return chat != null && chat.photo != null && !(chat.photo instanceof TLRPC.TL_chatPhotoEmpty);
    }

    public void rename(long dialogId, String title, Utilities.Callback<Boolean> done) {
        final TLRPC.TL_channels_editTitle req = new TLRPC.TL_channels_editTitle();
        req.channel = getMessagesController().getInputChannel(-dialogId);
        req.title = title;
        editChat(req, done);
    }

    /** Only what the user has made: the liked tracks, the phone, the saved messages and the chats of others stay as they are. */
    public boolean canEdit(Source source) {
        return (source.type == TYPE_OWN || source.type == TYPE_ARTIST) && source.dialogId < 0;
    }

    /** A track in one of the artists made by the user. */
    public boolean isOfOwnArtist(MessageObject track) {
        final Source source = track.getId() > 0 && track.getDialogId() < 0 ? sources.get(track.getDialogId()) : null;
        return source != null && source.type == TYPE_ARTIST;
    }

    /** Deletes the whole channel of a playlist, for everyone and in every Telegram app. */
    public void deletePlaylist(Source source, Utilities.Callback<Boolean> done) {
        final long dialogId = source.dialogId;
        final TLRPC.Chat chat = getMessagesController().getChat(-dialogId);
        if (!canEdit(source) || chat == null) {
            done.run(false);
            return;
        }
        final int currentGeneration = generation;
        final TLRPC.TL_channels_deleteChannel req = new TLRPC.TL_channels_deleteChannel();
        req.channel = MessagesController.getInputChannel(chat);
        getConnectionsManager().sendRequest(req, (response, error) -> {
            if (response instanceof TLRPC.Updates) {
                getMessagesController().processUpdates((TLRPC.Updates) response, false);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (currentGeneration != generation) {
                    return;
                }
                if (error == null) {
                    forgetSource(dialogId);
                }
                done.run(error == null);
            });
        }, ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private void forgetSource(long dialogId) {
        if (queueAccount == currentAccount && queueDialogId == dialogId) {
            queueToken++;
            queueHasMore = queueLoading = false;
        }
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (playing != null && playing.currentAccount == currentAccount && playing.getDialogId() == dialogId) {
            MediaController.getInstance().cleanupPlayer(true, true);
        } else {
            MediaController.getInstance().removeFromQueue(currentAccount, dialogId);
        }
        removeFromLibrary(track -> track.getDialogId() == dialogId);
        sources.remove(dialogId);
        albums.forget(dialogId);
        if (archivedIds().remove(dialogId)) {
            saveArchived();
        }
        if (pinnedIds().remove((Long) dialogId)) {
            savePinned();
        }
        for (Folder folder : getFolders()) {
            if (folder.places.remove((Long) dialogId)) {
                writeFolders();
            }
        }
        if (prefs().getLong("like_target", 0) == dialogId) {
            setLikeTarget(0);
        }
        prefs().edit().remove("created_" + dialogId).remove("seen_" + dialogId).remove("count_" + dialogId).apply();
        saveLibrary();
        notifyChanged();
    }

    /** These tracks are deleted for good. */
    void forgetTracks(Utilities.CallbackReturn<MessageObject, Boolean> which) {
        final ArrayList<MessageObject> gone = new ArrayList<>();
        for (MessageObject track : library) {
            if (which.run(track)) {
                gone.add(track);
                final Source source = sources.get(track.getDialogId());
                if (source != null && source.count > 0) {
                    source.count--;
                    prefs().edit().putInt("count_" + source.dialogId, source.count).apply();
                }
            }
        }
        if (gone.isEmpty()) {
            return;
        }
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (playing != null && playing.currentAccount == currentAccount && which.run(playing)) {
            MediaController.getInstance().cleanupPlayer(true, true);
        } else {
            MediaController.getInstance().removeFromQueue(gone);
        }
        final HashSet<MessageObject> set = new HashSet<>(gone);
        removeFromLibrary(set::contains);
        rebuildSources();
        saveLibrary();
        notifyChanged();
    }

    /** Every track of the chats and of the profile known by now. */
    public ArrayList<MessageObject> getKnownTracks() {
        final ArrayList<MessageObject> result = new ArrayList<>(library);
        result.addAll(liked.tracks);
        return result;
    }

    /** For the wave: all copies of all songs, those of the profile apart. */
    void takeKnown(ArrayList<MessageObject> ofChats, ArrayList<MessageObject> ofProfile) {
        ofChats.addAll(library);
        ofProfile.addAll(liked.tracks);
    }

    /** Chats with known tracks, also those the user has left. */
    HashSet<Long> getLibraryIds() {
        final HashSet<Long> result = new HashSet<>();
        for (MessageObject track : library) {
            result.add(track.getDialogId());
        }
        return result;
    }

    /** Public channels of the user that play in the wave: similar ones are looked for from them. */
    ArrayList<Long> getPublicChannels() {
        final ArrayList<Long> result = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            final Source source = sources.valueAt(i);
            if (source.type == TYPE_CHANNEL && !isArchived(source.dialogId) && !MusicWave.getInstance(currentAccount).isExcluded(source.dialogId)
                && !TextUtils.isEmpty(ChatObject.getPublicUsername(getMessagesController().getChat(-source.dialogId)))) {
                result.add(source.dialogId);
            }
        }
        return result;
    }

    HashSet<Long> getArchivedIds() {
        return new HashSet<>(archivedIds());
    }

    /** Playlists and artists of the user. */
    HashSet<Long> getOwnIds() {
        final HashSet<Long> result = new HashSet<>();
        for (int i = 0; i < sources.size(); i++) {
            final Source source = sources.valueAt(i);
            if (source.type == TYPE_OWN || source.type == TYPE_ARTIST) {
                result.add(source.dialogId);
            }
        }
        return result;
    }

    /** Playlists a track can be put to. */
    public ArrayList<Source> getEditablePlaylists() {
        return getEditable(TYPE_OWN);
    }

    /** Artists made by the user. */
    public ArrayList<Source> getArtists() {
        return getEditable(TYPE_ARTIST);
    }

    private ArrayList<Source> getEditable(int type) {
        final ArrayList<Source> result = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            final Source source = sources.valueAt(i);
            if (source.type == type && source.dialogId < 0) {
                result.add(source);
            }
        }
        Collections.sort(result, (a, b) -> Integer.compare(sortDate(b), sortDate(a)));
        return result;
    }

    /** What was sent to the server and is not answered yet, by playlist and file: true is added, false is removed. */
    private final HashMap<String, Boolean> playlistChanges = new HashMap<>();

    private static String changeKey(MessageObject track, long dialogId) {
        return dialogId + "_" + (track.getDocument() == null ? 0 : track.getDocument().id);
    }

    public boolean isPlaylistChanging(MessageObject track, long dialogId) {
        return playlistChanges.containsKey(changeKey(track, dialogId));
    }

    /** Whether any copy of the song is in the playlist, as far as its tracks are known. */
    public boolean isInPlaylist(MessageObject track, long dialogId) {
        final Boolean change = playlistChanges.get(changeKey(track, dialogId));
        return change != null ? change : !copiesIn(track, dialogId).isEmpty();
    }

    private ArrayList<Integer> copiesIn(MessageObject track, long dialogId) {
        final ArrayList<Integer> ids = new ArrayList<>();
        final MusicSong song = MusicSong.of(track);
        for (MessageObject known : library) {
            if (known.getDialogId() == dialogId && song.isSame(MusicSong.of(known))) {
                ids.add(known.getId());
            }
        }
        return ids;
    }

    /** Runs {@code done} when the server answers; until then the playlist looks as if it was already changed. */
    private Utilities.Callback<Boolean> startChange(MessageObject track, long dialogId, boolean add, Utilities.Callback<Boolean> done) {
        final String key = changeKey(track, dialogId);
        final int currentGeneration = generation;
        playlistChanges.put(key, add);
        notifyChanged();
        return success -> {
            if (currentGeneration != generation) {
                return;
            }
            playlistChanges.remove(key);
            notifyChanged();
            done.run(success);
        };
    }

    /** @param albumId a topic of an artist, {@link MusicAlbums#NO_ALBUM} for a playlist or for no album */
    public void addToPlaylist(MessageObject track, long dialogId, int albumId, Utilities.Callback<Boolean> done) {
        addToPlaylist(track, dialogId, albumId, false, startChange(track, dialogId, true, success -> {
            if (success) {
                MusicWave.getInstance(currentAccount).onLiked(track, true);
            }
            done.run(success);
        }));
    }

    /** Deletes the posts with the song from the channel of the playlist. */
    public void removeFromPlaylist(MessageObject track, long dialogId, Utilities.Callback<Boolean> done) {
        final boolean saved = dialogId == getUserConfig().getClientUserId();
        final TLRPC.Chat chat = saved ? null : getMessagesController().getChat(-dialogId);
        final ArrayList<Integer> ids = copiesIn(track, dialogId);
        if (chat == null && !saved || ids.isEmpty()) {
            done.run(false);
            return;
        }
        final Utilities.Callback<Boolean> finish = startChange(track, dialogId, false, done);
        final int currentGeneration = generation;
        final TLObject req;
        if (saved) {
            final TLRPC.TL_messages_deleteMessages delete = new TLRPC.TL_messages_deleteMessages();
            delete.id = ids;
            req = delete;
        } else {
            final TLRPC.TL_channels_deleteMessages delete = new TLRPC.TL_channels_deleteMessages();
            delete.channel = MessagesController.getInputChannel(chat);
            delete.id = ids;
            req = delete;
        }
        getConnectionsManager().sendRequest(req, (response, error) -> {
            if (response instanceof TLRPC.TL_messages_affectedMessages) {
                final TLRPC.TL_messages_affectedMessages res = (TLRPC.TL_messages_affectedMessages) response;
                if (saved) {
                    getMessagesController().processNewDifferenceParams(-1, res.pts, -1, res.pts_count);
                } else {
                    getMessagesController().processNewChannelDifferenceParams(res.pts, res.pts_count, chat.id);
                }
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (error == null && currentGeneration == generation) {
                    onMessagesDeleted(ids, saved ? 0 : chat.id);
                    if (dialogId == getLikeTarget()) {
                        MusicJournal.onLiked(track, false);
                    }
                }
                finish.run(error == null);
            });
        });
    }

    /* where the heart of the player puts a track: the profile, or one of the own playlists; kept on this phone only */

    private Long likeTarget;

    /** @return 0 for the profile, also when the chosen playlist is gone */
    public long getLikeTarget() {
        if (likeTarget == null) {
            likeTarget = prefs().getLong("like_target", 0);
            if (likeTarget != 0) {
                if (likeTarget < 0 && getMessagesController().getChat(-likeTarget) == null) {
                    // an empty playlist is not among the known tracks, and its channel is not loaded with them
                    final TLRPC.Chat chat = getMessagesStorage().getChatSync(-likeTarget);
                    if (chat != null) {
                        getMessagesController().putChat(chat, true);
                    }
                }
                getOrCreateSource(likeTarget);
            }
        }
        return likeTarget != 0 && isLeft(likeTarget) ? 0 : likeTarget;
    }

    public void setLikeTarget(long dialogId) {
        likeTarget = dialogId;
        prefs().edit().putLong("like_target", dialogId).apply();
        notifyChanged();
    }

    /** Whether the heart of the player is filled. */
    public boolean isInLikeTarget(MessageObject track) {
        final long target = getLikeTarget();
        return target == 0 ? isLiked(track) : isInPlaylist(track, target);
    }

    private void addToPlaylist(MessageObject track, long dialogId, int albumId, boolean retried, Utilities.Callback<Boolean> done) {
        final TLRPC.Document document = track.getDocument();
        if (document == null || document.access_hash == 0) {
            done.run(false);
            return;
        }
        final int currentGeneration = generation;
        // the file itself, not a forward: the post has no author and no text
        final TLRPC.TL_messages_sendMedia req = new TLRPC.TL_messages_sendMedia();
        req.peer = getMessagesController().getInputPeer(dialogId);
        req.silent = true;
        req.random_id = Utilities.random.nextLong();
        req.message = "";
        final TLRPC.TL_inputMediaDocument media = new TLRPC.TL_inputMediaDocument();
        media.id = inputDocument(document);
        req.media = media;
        if (albumId != MusicAlbums.NO_ALBUM) {
            req.reply_to = MusicAlbums.inTopic(albumId);
            req.flags |= 1;
        }
        getConnectionsManager().sendRequest(req, (response, error) -> {
            if (error != null && !retried && FileRefController.isFileRefError(error.text)) {
                refreshTrack(track, fresh -> {
                    if (fresh != null) {
                        addToPlaylist(fresh, dialogId, albumId, true, done);
                    } else {
                        done.run(false);
                    }
                });
                return;
            }
            final ArrayList<TLRPC.Message> sent = MusicAlbums.messagesOf(response);
            if (response instanceof TLRPC.Updates) {
                getMessagesController().processUpdates((TLRPC.Updates) response, false);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (currentGeneration == generation) {
                    onNewMessages(toTracks(sent)); // there at once, and only once
                }
                done.run(error == null);
            });
        });
    }

    /* search all over Telegram */

    /** An inline bot with a large catalogue. What is typed goes to it: the settings and the readme say so. */
    private static final String CATALOGUE_BOT = "vkmusic_bot";

    private final HashMap<String, TLRPC.User> searchBots = new HashMap<>();
    private int searchBotId = -2000000000;

    /** Tracks of the user's chats and public channels found by the server. */
    public int searchChats(String query, Utilities.Callback<ArrayList<MessageObject>> callback) {
        final TLRPC.TL_messages_searchGlobal req = new TLRPC.TL_messages_searchGlobal();
        req.q = query;
        req.filter = new TLRPC.TL_inputMessagesFilterMusic();
        req.limit = 50;
        req.offset_peer = new TLRPC.TL_inputPeerEmpty();
        return getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (response instanceof TLRPC.messages_Messages) {
                final TLRPC.messages_Messages res = (TLRPC.messages_Messages) response;
                putPeers(res.users, res.chats);
                callback.run(toTracks(res.messages));
            } else {
                callback.run(new ArrayList<>());
            }
        }));
    }

    /** The same music search the attachment menu of Telegram has: an inline bot named by the server. */
    public void searchEverywhere(String query, Utilities.Callback<ArrayList<MessageObject>> callback) {
        searchBot(getMessagesController().config.musicSearchUsername.get(), query, callback);
    }

    /** The same through the bot with the catalogue; nothing when it is the one the server names. */
    public void searchCatalogue(String query, Utilities.Callback<ArrayList<MessageObject>> callback) {
        final boolean same = CATALOGUE_BOT.equalsIgnoreCase(getMessagesController().config.musicSearchUsername.get());
        searchBot(same ? null : CATALOGUE_BOT, query, callback);
    }

    private void searchBot(String username, String query, Utilities.Callback<ArrayList<MessageObject>> callback) {
        if (TextUtils.isEmpty(username) || query.length() < 3) {
            callback.run(new ArrayList<>());
            return;
        }
        TLRPC.User known = searchBots.get(username);
        if (known == null) {
            known = getMessagesController().getUser(username);
        }
        final TLRPC.User searchBot = known;
        if (searchBot == null) {
            getMessagesController().getUserNameResolver().resolve(username, botId -> {
                final TLRPC.User bot = botId == null ? null : getMessagesController().getUser(botId);
                if (bot == null) {
                    callback.run(new ArrayList<>());
                } else {
                    searchBots.put(username, bot);
                    searchBot(username, query, callback);
                }
            });
            return;
        }
        final long selfId = getUserConfig().getClientUserId();
        final TLRPC.TL_messages_getInlineBotResults req = new TLRPC.TL_messages_getInlineBotResults();
        req.bot = getMessagesController().getInputUser(searchBot);
        req.peer = getMessagesController().getInputPeer(selfId);
        req.offset = "";
        req.query = query;
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            final ArrayList<MessageObject> result = new ArrayList<>();
            if (response instanceof TLRPC.messages_BotResults) {
                final TLRPC.messages_BotResults res = (TLRPC.messages_BotResults) response;
                getMessagesController().putUsers(res.users, false);
                for (TLRPC.BotInlineResult item : res.results) {
                    if (item instanceof TLRPC.TL_botInlineMediaResult && item.document != null) {
                        final TLRPC.TL_message message = new TLRPC.TL_message();
                        message.out = true;
                        message.id = searchBotId--;
                        message.peer_id = new TLRPC.TL_peerUser();
                        message.from_id = new TLRPC.TL_peerUser();
                        message.peer_id.user_id = message.from_id.user_id = selfId;
                        message.date = (int) (System.currentTimeMillis() / 1000);
                        message.message = "";
                        message.media = new TLRPC.TL_messageMediaDocument();
                        message.media.flags |= 3;
                        message.media.document = item.document;
                        message.flags |= TLRPC.MESSAGE_FLAG_HAS_MEDIA | TLRPC.MESSAGE_FLAG_HAS_FROM_ID;
                        final MessageObject track = new MessageObject(currentAccount, message, false, true);
                        if (track.isMusic()) {
                            result.add(track);
                        }
                    }
                }
            }
            callback.run(result);
        }));
    }

    /* playback: what the queue was started from */

    static String playingKey;
    static CharSequence playingTitle;
    private static long queueDialogId;
    /** Changes with every new queue. */
    static int queueToken;
    private static int queueAccount, queueOffsetId;
    private static boolean queueHasMore, queueLoading;

    /**
     * Plays a list; {@code key} names the place it was started from, for the row of that place to show it.
     *
     * @param current the track the user has chosen, null when it is up to the list
     */
    public static void play(ArrayList<MessageObject> tracks, MessageObject current, boolean shuffle, String key, CharSequence title) {
        queueToken++;
        queueHasMore = queueLoading = false;
        playingKey = key;
        playingTitle = title;
        MusicJournal.byHand = current != null;
        MediaController.getInstance().playMusicQueue(tracks, current, shuffle);
        MusicJournal.byHand = false;
    }

    /** The queue goes on with older tracks of the chat when it comes to its end. */
    public void continueWith(long dialogId, int offsetId) {
        queueAccount = currentAccount;
        queueDialogId = dialogId;
        queueOffsetId = offsetId;
        queueHasMore = true;
        checkQueueEnd();
    }

    /** Called when a track starts. */
    public static void checkQueueEnd() {
        if (!queueHasMore || queueLoading || !MediaController.getInstance().isMusicQueue() || MediaController.getInstance().getUpNext().size() > 5) {
            return;
        }
        queueLoading = true;
        final int token = queueToken;
        getInstance(queueAccount).loadTracks(queueDialogId, queueOffsetId, (tracks, hasMore, total) -> {
            if (token != queueToken) {
                return;
            }
            queueLoading = false;
            if (tracks == null) {
                return;
            }
            queueHasMore = hasMore && !tracks.isEmpty();
            if (!tracks.isEmpty()) {
                queueOffsetId = tracks.get(tracks.size() - 1).getId();
                MediaController.getInstance().appendToQueue(tracks);
            }
            MusicWave.getInstance(queueAccount).checkContinuation();
        });
    }

    /** What plays is a playlist, a channel, an artist, an album or a mix, and not one track, and no more of it is being loaded. */
    static boolean isWholePlaylist() {
        final String key = playingKey;
        return key != null && !queueLoading && MediaController.getInstance().isMusicQueue() && MediaController.getInstance().getQueue().size() > 1
            && (key.startsWith("source") && !key.endsWith("_" + LOCAL_ID) || key.startsWith("mix") || key.startsWith("album") || key.startsWith("profile"));
    }

    /* what has been played */

    private static final int HISTORY_LIMIT = 100;
    /** Tracks that played before the current one, the latest at the end. */
    private static final ArrayList<MessageObject> history = new ArrayList<>();
    private static MessageObject lastPlayed;

    /** The track that played right before the current one, null when there was none. */
    public static MessageObject getPreviousTrack() {
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (playing != null && playing.isMusic() && playing != lastPlayed) {
            if (!MediaController.isSameTrack(playing, lastPlayed)) {
                final int last = history.size() - 1;
                if (last >= 0 && MediaController.isSameTrack(history.get(last), playing)) {
                    history.remove(last); // a step back: the track left for it is the next one now
                } else if (lastPlayed != null) {
                    history.add(lastPlayed);
                    if (history.size() > HISTORY_LIMIT) {
                        history.remove(0);
                    }
                }
            }
            lastPlayed = playing;
        }
        return history.isEmpty() ? null : history.get(history.size() - 1);
    }

    private static void forgetPlayed(int account) {
        for (int i = history.size() - 1; i >= 0; i--) {
            if (history.get(i).currentAccount == account) {
                history.remove(i);
            }
        }
        if (lastPlayed != null && lastPlayed.currentAccount == account) {
            lastPlayed = null;
        }
    }

    public static String sourceKey(int account, long dialogId) {
        return "source" + account + "_" + dialogId;
    }

    public static String mixKey(int account, int filter) {
        return "mix" + account + "_" + filter;
    }

    public static boolean isPlayingFrom(String key) {
        return key != null && key.equals(playingKey) && MediaController.getInstance().isMusicQueue() && MediaController.getInstance().getPlayingMessageObject() != null;
    }

    public static CharSequence getPlayingTitle() {
        return MediaController.getInstance().isMusicQueue() ? playingTitle : null;
    }

    /** Plays a source from its latest track, or resumes and pauses it when it already plays. */
    public void toggleSource(Source source, CharSequence title) {
        final String key = sourceKey(currentAccount, source.dialogId);
        if (isPlayingFrom(key)) {
            togglePlayback();
            return;
        }
        if (source.tracks.isEmpty()) {
            shuffleOrPlaySource(source, title, false);
            return;
        }
        play(inOrder(source), null, false, key, title);
        if (source.type != TYPE_LIKED && source.type != TYPE_LOCAL) {
            continueWith(source.dialogId, source.tracks.get(source.tracks.size() - 1).getId());
        }
    }

    /** Known tracks as they are played: an artist goes album by album, everything else from the latest track. */
    private ArrayList<MessageObject> inOrder(Source source) {
        return source.type == TYPE_ARTIST ? albums.getAllTracks(source.dialogId) : source.tracks;
    }

    /** Asks for the whole first page before it plays: for shuffling the known latest tracks are too few. */
    public void shuffleOrPlaySource(Source source, CharSequence title, boolean shuffle) {
        final String key = sourceKey(currentAccount, source.dialogId);
        if (source.type == TYPE_LIKED || source.type == TYPE_LOCAL) {
            if (!source.tracks.isEmpty()) {
                play(source.tracks, null, shuffle, key, title);
            }
            return;
        }
        final int token = ++queueToken;
        loadTracks(source.dialogId, 0, (tracks, hasMore, total) -> {
            if (token != queueToken) {
                return;
            }
            // the page is among the known tracks by now, with all the older ones
            final ArrayList<MessageObject> list = tracks == null || source.tracks.size() > tracks.size() ? new ArrayList<>(source.tracks) : tracks;
            if (list.isEmpty()) {
                return;
            }
            play(source.type == TYPE_ARTIST && !source.tracks.isEmpty() ? inOrder(source) : list, null, shuffle, key, title);
            if (hasMore) {
                continueWith(source.dialogId, list.get(list.size() - 1).getId());
            }
        });
    }

    public static void togglePlayback() {
        final MediaController controller = MediaController.getInstance();
        final MessageObject playing = controller.getPlayingMessageObject();
        if (playing == null) {
            return;
        }
        if (controller.isMessagePaused()) {
            controller.playMessage(playing);
        } else {
            controller.pauseMessage(playing);
        }
    }

    /* recent searches */

    private static final String RECENT_SEPARATOR = "\n";

    public ArrayList<String> getRecentSearches() {
        final ArrayList<String> result = new ArrayList<>();
        for (String query : prefs().getString("recent", "").split(RECENT_SEPARATOR)) {
            if (!query.isEmpty()) {
                result.add(query);
            }
        }
        return result;
    }

    public void addRecentSearch(String query) {
        final String text = query.replace("\n", " ").trim();
        if (text.length() < 2) {
            return;
        }
        final ArrayList<String> recent = getRecentSearches();
        for (int i = recent.size() - 1; i >= 0; i--) {
            if (recent.get(i).equalsIgnoreCase(text)) {
                recent.remove(i);
            }
        }
        recent.add(0, text);
        while (recent.size() > 8) {
            recent.remove(recent.size() - 1);
        }
        prefs().edit().putString("recent", TextUtils.join(RECENT_SEPARATOR, recent)).apply();
    }

    /* tracks stored on the phone */

    private boolean localLoading;

    public static String localPermission() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    public static boolean hasLocalPermission() {
        return Build.VERSION.SDK_INT < 23 || ApplicationLoader.applicationContext.checkSelfPermission(localPermission()) == PackageManager.PERMISSION_GRANTED;
    }

    /** Files come and go while the app is away. Never asks for the permission: that is up to the screen of the playlist. */
    public void refreshLocal() {
        if (localLoading) {
            return;
        }
        if (!hasLocalPermission()) {
            if (local.count >= 0) {
                setLocalTracks(new ArrayList<>(), -1);
            }
            return;
        }
        localLoading = true;
        loadLocalTracks(tracks -> localLoading = false);
    }

    private void setLocalTracks(ArrayList<MessageObject> tracks, int count) {
        boolean changed = local.count != count;
        for (int i = 0; i < tracks.size() && !changed; i++) {
            changed = tracks.get(i).getId() != local.tracks.get(i).getId();
        }
        local.tracks.clear();
        local.tracks.addAll(tracks);
        local.count = count;
        if (changed) {
            notifyChanged();
        }
    }

    /** A track that is not on Telegram, as a message. */
    private static TLRPC.TL_message audioMessage(long selfId, int id, String title, String artist, int duration) {
        final TLRPC.TL_message message = new TLRPC.TL_message();
        message.out = true;
        message.id = id;
        message.peer_id = new TLRPC.TL_peerUser();
        message.from_id = new TLRPC.TL_peerUser();
        message.peer_id.user_id = message.from_id.user_id = selfId;
        message.date = (int) (System.currentTimeMillis() / 1000);
        message.message = "";
        message.media = new TLRPC.TL_messageMediaDocument();
        message.media.flags |= 3;
        message.media.document = new TLRPC.TL_document();
        message.flags |= TLRPC.MESSAGE_FLAG_HAS_MEDIA | TLRPC.MESSAGE_FLAG_HAS_FROM_ID;
        final TLRPC.Document document = message.media.document;
        document.id = id;
        document.file_reference = new byte[0];
        document.date = message.date;
        document.mime_type = "audio/mpeg";
        final TLRPC.TL_documentAttributeAudio audio = new TLRPC.TL_documentAttributeAudio();
        audio.duration = duration;
        audio.title = title;
        audio.performer = artist;
        audio.flags |= 3;
        document.attributes.add(audio);
        return message;
    }

    /** A track to play for a record of the journal: of the library or else of a similar channel. Null when there is none. */
    public MessageObject findFile(MusicJournal.Entry entry) {
        final MessageObject known = findSong(entry.song());
        return known != null ? known : MusicSimilar.getInstance(currentAccount).findSong(entry.song());
    }

    /** The track of a record of the journal; one that is not among the known ones any more is only good for its name. */
    public MessageObject findPlayed(MusicJournal.Entry entry) {
        final MessageObject known = findFile(entry);
        return known != null ? known : new MessageObject(currentAccount, audioMessage(getUserConfig().getClientUserId(), -1700000000 - (int) (entry.id % 100000000),
            entry.title == null ? "" : entry.title, entry.artist == null ? "" : entry.artist, (int) (entry.duration / 1000)), false, false);
    }

    public void loadLocalTracks(Utilities.Callback<ArrayList<MessageObject>> callback) {
        final long selfId = getUserConfig().getClientUserId();
        Utilities.globalQueue.postRunnable(() -> {
            final ArrayList<MessageObject> result = new ArrayList<>();
            final String[] projection = {
                MediaStore.Audio.Media._ID, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.MIME_TYPE
            };
            try (Cursor cursor = ApplicationLoader.applicationContext.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, MediaStore.Audio.Media.IS_MUSIC + " != 0", null, MediaStore.Audio.Media.TITLE)) {
                while (cursor != null && cursor.moveToNext()) {
                    final String path = cursor.getString(3);
                    if (TextUtils.isEmpty(path)) {
                        continue;
                    }
                    final File file = new File(path);
                    final String artist = cursor.getString(1);
                    // the id is stable between scans, so that the track that plays is recognised in a new list
                    final TLRPC.TL_message message = audioMessage(selfId, -1500000000 - (int) (cursor.getLong(0) % 100000000), cursor.getString(2),
                        artist == null || MediaStore.UNKNOWN_STRING.equals(artist) ? "" : artist, (int) (cursor.getLong(4) / 1000));
                    message.attachPath = path;
                    final TLRPC.Document document = message.media.document;
                    document.mime_type = cursor.getString(5) != null ? cursor.getString(5) : "audio/mpeg";
                    document.size = (int) file.length();
                    final TLRPC.TL_documentAttributeFilename name = new TLRPC.TL_documentAttributeFilename();
                    name.file_name = file.getName();
                    document.attributes.add(name);
                    final MessageObject track = new MessageObject(currentAccount, message, false, true);
                    MusicSong.of(track); // here and not on the main thread
                    result.add(track);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            AndroidUtilities.runOnUIThread(() -> {
                setLocalTracks(result, result.size());
                callback.run(result);
            });
        });
    }

    /* what is kept on the phone */

    private void loadDatabase() {
        final int currentGeneration = generation;
        database.load(getUserConfig().getClientUserId(), (saved, tracks, users, chats, last) -> {
            if (currentGeneration != generation) {
                return;
            }
            getMessagesController().putUsers(users, true);
            getMessagesController().putChats(chats, true);
            for (MessageObject track : tracks) {
                if (track.isMusic() && libraryIds.add(key(track))) {
                    library.add(track);
                }
            }
            if (last) {
                state = saved;
                ready = true;
                restoreCreated();
                for (Runnable deletion : deletedEarly) {
                    deletion.run();
                }
                deletedEarly.clear();
            }
            rebuildSources();
            notifyChanged();
            if (last) {
                MusicSimilar.getInstance(currentAccount).load();
                MusicReserve.getInstance(currentAccount).load();
                MusicMeasure.getInstance(currentAccount).load();
            }
            if (last) {
                if (!unsaved.isEmpty()) {
                    saveLibrary();
                }
                reload();
            }
        });
        albums.restore();
    }

    /** What was made here is there also without tracks: nothing else tells about it. */
    private void restoreCreated() {
        for (String name : prefs().getAll().keySet()) {
            if (name.startsWith("created_")) {
                getOrCreateSource(Long.parseLong(name.substring("created_".length())));
            }
        }
    }

    /** What the database does not know yet. */
    private final ArrayList<MessageObject> unsaved = new ArrayList<>();
    private final ArrayList<long[]> removed = new ArrayList<>();
    /** Users and chats as they were written: a changed one comes from the server as a new object. */
    private final HashMap<Long, TLObject> savedPeers = new HashMap<>();
    private final Runnable saveRunnable = this::saveNow;

    private void saveLibrary() {
        AndroidUtilities.cancelRunOnUIThread(saveRunnable);
        AndroidUtilities.runOnUIThread(saveRunnable, 1500);
    }

    private void saveNow() {
        final long selfId = getUserConfig().getClientUserId();
        if (selfId == 0 || !ready) {
            return; // goes with the next one, once the database is read
        }
        final HashSet<Long> peers = new HashSet<>(archivedIds());
        for (Folder folder : getFolders()) {
            peers.addAll(folder.places);
        }
        peers.addAll(pinnedIds()); // the archive, the folders and the pinned places are shown whole, also the ones without tracks
        for (int i = 0; i < sources.size(); i++) {
            peers.add(sources.keyAt(i));
        }
        for (MessageObject track : unsaved) {
            peers.add(track.getDialogId());
        }
        final ArrayList<TLRPC.User> users = new ArrayList<>();
        final ArrayList<TLRPC.Chat> chats = new ArrayList<>();
        for (long dialogId : peers) {
            final TLObject peer = dialogId == 0 || dialogId == LOCAL_ID ? null : getMessagesController().getUserOrChat(dialogId);
            if (peer == null || savedPeers.put(dialogId, peer) == peer) {
                continue;
            }
            if (peer instanceof TLRPC.User) {
                users.add((TLRPC.User) peer);
            } else if (peer instanceof TLRPC.Chat) {
                chats.add((TLRPC.Chat) peer);
            }
        }
        final ArrayList<MessageObject> added = new ArrayList<>(unsaved);
        final ArrayList<long[]> gone = new ArrayList<>(removed);
        unsaved.clear();
        removed.clear();
        final int currentGeneration = generation;
        database.save(selfId, state.copy(), added, gone, users, chats, () -> {
            if (currentGeneration == generation) {
                // for the next time
                for (MessageObject track : added) {
                    if (libraryIds.contains(key(track))) {
                        unsaved.add(track);
                    }
                }
                removed.addAll(gone);
                savedPeers.clear();
            }
        });
    }

    /* sleep timer */

    private static long sleepAt;
    private static final Runnable sleepRunnable = () -> {
        sleepAt = 0;
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (playing != null && !MediaController.getInstance().isMessagePaused()) {
            MediaController.getInstance().pauseMessage(playing);
        }
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.musicSleepTimerChanged);
    };

    /** Pauses the music after a while; 0 turns the timer off. */
    public static void setSleepTimer(int minutes) {
        AndroidUtilities.cancelRunOnUIThread(sleepRunnable);
        sleepAt = minutes <= 0 ? 0 : System.currentTimeMillis() + minutes * 60_000L;
        if (sleepAt != 0) {
            AndroidUtilities.runOnUIThread(sleepRunnable, minutes * 60_000L);
        }
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.musicSleepTimerChanged);
    }

    /** Minutes left, rounded up; 0 when off. */
    public static int getSleepMinutes() {
        return sleepAt == 0 ? 0 : (int) Math.max(1, (sleepAt - System.currentTimeMillis() + 59_999) / 60_000);
    }
}
