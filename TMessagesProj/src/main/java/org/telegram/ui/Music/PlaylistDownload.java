package org.telegram.ui.Music;

import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MusicAlbums;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicReserve;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;

/**
 * Musigram: all the tracks of one playlist, artist or album to the phone. First the whole list is read page by page, then the missing files
 * are loaded a few at a time, so that what is listened to is not held back. Lives on the UI thread as long as the app does.
 */
final class PlaylistDownload implements NotificationCenter.NotificationCenterDelegate {

    private static final int AT_ONCE = 2;
    /** Instead of an album: the whole chat. */
    static final int WHOLE = 0;

    private static final HashMap<String, PlaylistDownload> running = new HashMap<>();
    private static final ArrayList<Runnable> listeners = new ArrayList<>();

    private final int account;
    private final long dialogId, userId;
    private final int albumId;
    private final String name;

    private final ArrayList<MessageObject> found = new ArrayList<>();
    private final HashSet<Long> documents = new HashSet<>();
    private final ArrayDeque<MessageObject> waiting = new ArrayDeque<>();
    private final ArrayList<MessageObject> failed = new ArrayList<>();
    private final HashMap<String, MessageObject> active = new HashMap<>();
    private MessagesController.SavedMusicList liked;
    private int likedSize;
    private int total, done, checking;
    private boolean listed, retried, finished;

    private PlaylistDownload(int account, long dialogId, int albumId) {
        this.albumId = albumId;
        this.account = account;
        this.dialogId = dialogId;
        userId = UserConfig.getInstance(account).getClientUserId();
        name = name(account, dialogId, albumId);
    }

    /* from the screens */

    /** The files of the phone are there already. */
    static boolean canDownload(long dialogId) {
        return dialogId != MusicController.LOCAL_ID;
    }

    private static String key(int account, long dialogId, int albumId) {
        return albumId == WHOLE ? MusicController.sourceKey(account, dialogId) : MusicAlbums.key(account, dialogId, albumId);
    }

    private static String name(int account, long dialogId, int albumId) {
        final MusicAlbums.Album album = albumId == WHOLE ? null : MusicController.getInstance(account).albums().getAlbum(dialogId, albumId);
        return album != null ? album.title : MusicUi.peerName(account, dialogId);
    }

    static PlaylistDownload of(int account, long dialogId, int albumId) {
        return running.get(key(account, dialogId, albumId));
    }

    static void toggle(int account, long dialogId, int albumId) {
        final PlaylistDownload current = of(account, dialogId, albumId);
        if (current != null) {
            current.stop();
            return;
        }
        final PlaylistDownload download = new PlaylistDownload(account, dialogId, albumId);
        running.put(key(account, dialogId, albumId), download);
        download.start();
    }

    static void addListener(Runnable listener) {
        listeners.add(listener);
    }

    static void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    /** What is going on, in a few words. */
    CharSequence status() {
        return listed ? formatString(R.string.MusigramDownloadProgress, done, total) : getString(R.string.MusigramDownloadListing);
    }

    private static void changed() {
        for (Runnable listener : new ArrayList<>(listeners)) {
            listener.run();
        }
    }

    private static void say(int icon, CharSequence text) {
        if (!ApplicationLoader.mainInterfacePaused) {
            BulletinFactory.global().createSimpleBulletin(icon, text).show();
        }
    }

    /* what is on the phone already */

    /** By the key of the place: whether all of it is on the phone, and how many tracks it had when that was found out. */
    private static final HashMap<String, Boolean> ready = new HashMap<>();
    private static final HashMap<String, Integer> looked = new HashMap<>();

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("musigram_downloads", Context.MODE_PRIVATE);
    }

    /** The whole list was read and loaded once: since then only new tracks can be missing, and those are known. */
    private static String listedKey(int account, long dialogId, int albumId) {
        return UserConfig.getInstance(account).getClientUserId() + "_" + dialogId + "_" + albumId;
    }

    static ArrayList<MessageObject> known(int account, long dialogId, int albumId) {
        final MusicController music = MusicController.getInstance(account);
        if (albumId != WHOLE) {
            return music.albums().getTracks(dialogId, albumId);
        }
        final MusicController.Source source = music.getSource(dialogId);
        return source == null ? new ArrayList<>() : new ArrayList<>(source.tracks);
    }

    private static boolean isListed(int account, long dialogId, int albumId) {
        final MusicController.Source source = MusicController.getInstance(account).getSource(dialogId);
        return source != null && source.count >= 0 && source.tracks.size() >= source.count
            || prefs().getBoolean(listedKey(account, dialogId, albumId), false)
            || prefs().getBoolean(listedKey(account, dialogId, WHOLE), false);
    }

    /** As far as it is known now, see {@link #look}. */
    static boolean isReady(int account, long dialogId, int albumId) {
        return Boolean.TRUE.equals(ready.get(key(account, dialogId, albumId)));
    }

    /**
     * Finds out whether everything is on the phone; the listeners are told when the answer is another one.
     * @param again even when nothing was added since the last time
     */
    static void look(int account, long dialogId, int albumId, boolean again) {
        if (!canDownload(dialogId)) {
            return;
        }
        final String key = key(account, dialogId, albumId);
        final ArrayList<MessageObject> tracks = known(account, dialogId, albumId);
        final Integer before = looked.put(key, tracks.size());
        if (!again && before != null && before == tracks.size()) {
            return;
        }
        if (tracks.isEmpty() || !isListed(account, dialogId, albumId)) {
            setReady(key, false);
            return;
        }
        TrackDownload.onFiles(() -> {
            boolean all = true;
            for (int i = 0; i < tracks.size() && all; i++) {
                all = TrackDownload.isReady(tracks.get(i)) && !MusicReserve.has(tracks.get(i));
            }
            final boolean result = all;
            AndroidUtilities.runOnUIThread(() -> setReady(key, result));
        });
    }

    private static void setReady(String key, boolean value) {
        final Boolean before = ready.put(key, value);
        if (value != Boolean.TRUE.equals(before)) {
            changed();
        }
    }

    /** Files were removed: everything has to be looked at again. */
    static void forgetReady() {
        ready.clear();
        looked.clear();
    }

    /** Deletes the files of the tracks from the phone; the tracks stay in Telegram. */
    static void removeFiles(int account, ArrayList<MessageObject> tracks, Runnable done) {
        TrackDownload.onFiles(() -> {
            for (MessageObject track : tracks) {
                final File file = TrackActions.isOnServer(track) ? TrackDownload.fileOf(track) : null;
                if (file != null && file.isFile()) {
                    file.delete();
                }
            }
            AndroidUtilities.runOnUIThread(() -> {
                forgetReady();
                for (MessageObject track : tracks) {
                    MusicReserve.give(track); // has no file any more
                    track.mediaExists = false;
                }
                changed();
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.musicLibraryUpdated);
                done.run();
            });
        });
    }

    static void askRemove(BaseFragment fragment, long dialogId, int albumId) {
        final int account = fragment.getCurrentAccount();
        AlbumMenu.ask(fragment, getString(R.string.MusigramStorageRemoveTitle), formatString(R.string.MusigramStorageRemoveText, name(account, dialogId, albumId)), getString(R.string.MusigramJournalClearButton), () -> {
            final PlaylistDownload download = of(account, dialogId, albumId);
            if (download != null) {
                download.stop();
            }
            removeFiles(account, known(account, dialogId, albumId), () -> say(R.raw.contact_check, getString(R.string.MusigramRemovedDownload)));
        });
    }

    /** The row of a menu: download, stop, or remove what is downloaded. */
    static ItemOptions addTo(ItemOptions options, BaseFragment fragment, long dialogId, int albumId) {
        final int account = fragment.getCurrentAccount();
        if (!canDownload(dialogId)) {
            return options;
        }
        if (of(account, dialogId, albumId) == null && isReady(account, dialogId, albumId)) {
            return options.add(R.drawable.msg_clear, getString(R.string.MusigramDownloaded), () -> askRemove(fragment, dialogId, albumId));
        }
        final boolean downloading = of(account, dialogId, albumId) != null;
        return options.add(downloading ? R.drawable.msg_cancel : R.drawable.msg_download, getString(downloading ? R.string.MusigramDownloadStop : R.string.MusigramDownloadAll), () -> toggle(account, dialogId, albumId));
    }

    /* the list */

    private void start() {
        final NotificationCenter center = NotificationCenter.getInstance(account);
        center.addObserver(this, NotificationCenter.fileLoaded);
        center.addObserver(this, NotificationCenter.fileLoadFailed);
        say(R.raw.ic_download, formatString(R.string.MusigramDownloadStarted, name));
        changed();
        if (albumId != WHOLE) {
            final MusicAlbums albums = MusicController.getInstance(account).albums();
            albums.loadTracks(dialogId, success -> {
                if (finished || loggedOut()) {
                    return;
                }
                if (success) {
                    add(albums.getTracks(dialogId, albumId));
                    load();
                } else {
                    fail();
                }
            });
        } else if (dialogId == 0) {
            center.addObserver(this, NotificationCenter.musicListLoaded);
            liked = MusicController.getInstance(account).getLikedList();
            likedSize = -1;
            listLiked();
        } else {
            listPage(0);
        }
    }

    private void listPage(int offsetId) {
        MusicController.getInstance(account).loadTracks(dialogId, offsetId, (page, more, count) -> {
            if (finished || loggedOut()) {
                return;
            }
            if (page == null) {
                fail();
                return;
            }
            add(page);
            final int next = page.isEmpty() ? 0 : page.get(page.size() - 1).getId();
            if (more && next > 0 && (offsetId == 0 || next < offsetId)) {
                listPage(next);
            } else {
                load();
            }
        });
    }

    private void listLiked() {
        if (liked.endReached) {
            add(liked.list);
            load();
        } else if (!liked.loading) {
            if (liked.list.size() == likedSize) {
                fail(); // the last request has brought nothing
                return;
            }
            likedSize = liked.list.size();
            liked.load();
        }
    }

    private void add(ArrayList<MessageObject> tracks) {
        for (MessageObject track : tracks) {
            if (TrackActions.isOnServer(track) && documents.add(track.getDocument().id)) {
                found.add(track);
            }
        }
    }

    /* the files */

    private void load() {
        listed = true;
        total = found.size();
        for (MessageObject track : found) {
            MusicReserve.give(track);
        }
        waiting.addAll(found);
        changed();
        next();
    }

    private void next() {
        if (finished || loggedOut()) {
            return;
        }
        while (active.size() + checking < AT_ONCE && !waiting.isEmpty()) {
            final MessageObject track = waiting.poll();
            checking++;
            TrackDownload.check(track, ready -> {
                checking--;
                if (finished) {
                    return;
                }
                if (ready) {
                    done++;
                    changed();
                } else {
                    active.put(FileLoader.getAttachFileName(track.getDocument()), track);
                    FileLoader.getInstance(account).loadFile(track.getDocument(), track, FileLoader.PRIORITY_NORMAL, 0);
                }
                next();
            });
        }
        if (!active.isEmpty() || checking > 0 || !waiting.isEmpty()) {
            return;
        }
        if (!failed.isEmpty() && !retried) {
            // the player stops the loading of a track it has left: once more for those
            retried = true;
            waiting.addAll(failed);
            failed.clear();
            next();
            return;
        }
        if (total > 0 && failed.isEmpty()) {
            prefs().edit().putBoolean(listedKey(account, dialogId, albumId), true).apply();
        }
        end();
        if (total == 0) {
            say(R.raw.error, getString(R.string.MusigramPlaylistEmpty));
        } else if (failed.isEmpty()) {
            say(R.raw.contact_check, formatString(R.string.MusigramDownloadDone, name));
        } else {
            say(R.raw.error, formatString(R.string.MusigramDownloadPartly, name, failed.size(), total));
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (finished || loggedOut()) {
            return;
        }
        if (id == NotificationCenter.musicListLoaded) {
            if (!listed && args[0] == liked) {
                listLiked();
            }
            return;
        }
        final MessageObject track = active.remove((String) args[0]);
        if (track == null) {
            return;
        }
        if (id == NotificationCenter.fileLoaded) {
            done++;
            changed();
        } else {
            failed.add(track);
        }
        next();
    }

    /* the end */

    private boolean loggedOut() {
        if (UserConfig.getInstance(account).getClientUserId() == userId) {
            return false;
        }
        end();
        return true;
    }

    private void fail() {
        end();
        say(R.raw.error, getString(R.string.MusigramFailed));
    }

    private void stop() {
        end();
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        for (MessageObject track : active.values()) {
            // what is being listened to or belongs to another playlist goes on loading
            if (!MediaController.isSameTrack(track, playing) && !isWanted(track)) {
                FileLoader.getInstance(account).cancelLoadFile(track.getDocument());
            }
        }
    }

    private boolean isWanted(MessageObject track) {
        final String file = FileLoader.getAttachFileName(track.getDocument());
        for (PlaylistDownload other : running.values()) {
            if (other.account == account && other.active.containsKey(file)) {
                return true;
            }
        }
        return false;
    }

    private void end() {
        finished = true;
        final NotificationCenter center = NotificationCenter.getInstance(account);
        center.removeObserver(this, NotificationCenter.fileLoaded);
        center.removeObserver(this, NotificationCenter.fileLoadFailed);
        center.removeObserver(this, NotificationCenter.musicListLoaded);
        running.remove(key(account, dialogId, albumId));
        look(account, dialogId, albumId, true);
        changed();
    }
}
