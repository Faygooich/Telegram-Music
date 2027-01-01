package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.TimeZone;
import java.util.WeakHashMap;

/**
 * Musigram: endless music of the user's own channels and playlists. Every track that starts, a like and a dislike are
 * signals: what comes after the next track is chosen anew by {@link WaveModel} and {@link WavePicker}.
 * <p>
 * Everything here is called on the main thread, the choice is made on a queue of its own.
 */
public final class MusicWave implements NotificationCenter.NotificationCenterDelegate {

    public static final int USUAL = WaveModel.MODE_USUAL, FAVORITE = WaveModel.MODE_FAVORITE, FORGOTTEN = WaveModel.MODE_FORGOTTEN, UNKNOWN = WaveModel.MODE_UNKNOWN;

    /** Tracks chosen after the next one. */
    private static final int AHEAD = 9;
    /** Songs of the queue that played before and must not come back, whatever the journal says. */
    private static final int PLAYED = 50;
    /** The latest records of the journal may still change. */
    private static final int UNSURE = 20;
    /** Files that did not open one after another: it is not about the files then. */
    private static final int MAX_FAILS = 5;
    /** So many dislikes of an artist, and it is time to ask about the artist. */
    public static final int DISLIKES = 3;
    /** The library changes many times in a row while it is loaded. */
    private static final int LIBRARY_DELAY = 300;

    private static final String KEY = "wave";
    private static final DispatchQueue queue = new DispatchQueue("musicWaveQueue");
    private static final MusicWave[] instances = new MusicWave[UserConfig.MAX_ACCOUNT_COUNT];

    public static MusicWave getInstance(int account) {
        MusicWave instance = instances[account];
        if (instance == null) {
            synchronized (MusicWave.class) {
                instance = instances[account];
                if (instance == null) {
                    instances[account] = instance = new MusicWave(account);
                }
            }
        }
        return instance;
    }

    /** What the wave thought of a track when it chose it. */
    static final class Pick {
        final int mode;
        final double expected;
        /** Of a similar channel, not of the library. */
        final boolean similar;
        /** The track has started: when it is played once more, it is not the choice of the wave. */
        private boolean started;

        Pick(int mode, double expected, boolean similar) {
            this.mode = mode;
            this.expected = expected;
            this.similar = similar;
        }
    }

    private static final WeakHashMap<MessageObject, Pick> picks = new WeakHashMap<>();

    /** @return null when it was not the wave that has chosen the track that starts */
    static Pick pickOf(MessageObject track) {
        final Pick pick = isCurrent() ? picks.get(track) : null;
        if (pick == null || pick.started) {
            return null;
        }
        pick.started = true;
        return pick;
    }

    private final int account;
    /** The latest signal: what was counted for an earlier one is of no use. */
    private volatile int lastSignal;
    private boolean libraryChanged = true;
    private boolean starting;
    /** The queue was brought back: the track that starts must not change it. */
    private boolean keepQueue;
    private int fails;
    /** Files that did not open since the app was started. */
    private final HashSet<Long> failed = new HashSet<>();

    private MusicWave(int account) {
        this.account = account;
        AndroidUtilities.runOnUIThread(() -> {
            final NotificationCenter center = NotificationCenter.getInstance(account);
            center.addObserver(this, NotificationCenter.messagePlayingDidStart);
            center.addObserver(this, NotificationCenter.musicLibraryUpdated);
            center.addObserver(this, NotificationCenter.fileLoadFailed);
        });
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.musicLibraryUpdated) {
            libraryChanged = true;
            if (isPlaying()) {
                AndroidUtilities.cancelRunOnUIThread(onLibraryChanged);
                AndroidUtilities.runOnUIThread(onLibraryChanged, LIBRARY_DELAY);
            }
        } else if (id == NotificationCenter.messagePlayingDidStart) {
            shownLiked = isPlaying() && isPlayingLiked();
            if (keepQueue) {
                keepQueue = false;
            } else if (isPlaying()) {
                signal(false, true);
            }
        } else if (id == NotificationCenter.fileLoadFailed) {
            final MessageObject playing = isPlaying() ? MediaController.getInstance().getPlayingMessageObject() : null;
            if (playing != null && (Integer) args[1] == 0 && FileLoader.getAttachFileName(playing.getDocument()).equals(args[0])) {
                MusicJournal.onFailed(playing);
                onFailed(playing);
            }
        }
    }

    /** There are other tracks of similar channels. */
    void onSimilarChanged() {
        if (isPlaying() && getMode() == UNKNOWN) {
            signal(false, true);
        }
    }

    private boolean shownLiked;

    private final Runnable onLibraryChanged = this::onLibraryChanged;

    private void onLibraryChanged() {
        if (!isPlaying()) {
            return;
        }
        signal(false, true);
        if (shownLiked != isPlayingLiked()) {
            // the heart of the notification
            shownLiked = !shownLiked;
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.messagePlayingPlayStateChanged, 0);
        }
    }

    private void notifyChanged() {
        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.musicWaveChanged);
    }

    private SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("musigram" + account, Context.MODE_PRIVATE);
    }

    /* playing */

    /** The wave of this account is what the queue is made of. */
    public boolean isPlaying() {
        return MusicController.isPlayingFrom(KEY + account);
    }

    /** The wave of any account is. */
    public static boolean isCurrent() {
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        return playing != null && getInstance(playing.currentAccount).isPlaying();
    }

    /** The first track is being chosen. */
    public boolean isStarting() {
        return starting;
    }

    public int getMode() {
        return prefs().getInt("wave_mode", USUAL);
    }

    /** The track that plays stays, what comes after it is of the new mode. */
    public void setMode(int mode) {
        if (mode == getMode()) {
            return;
        }
        prefs().edit().putInt("wave_mode", mode).apply();
        if (starting) {
            signal(true, false);
        } else if (isPlaying()) {
            signal(false, false);
        }
        notifyChanged();
    }

    private Runnable onNothing;

    /** Starts the wave, or pauses and resumes it. @param nothing runs when there is no song to play */
    public void toggle(Runnable nothing) {
        if (isPlaying()) {
            MusicController.togglePlayback();
            return;
        }
        if (starting) {
            return;
        }
        onNothing = nothing;
        starting = true;
        signal(true, false);
        notifyChanged();
    }

    /** What has to be known of the app to choose, as it is at the time of the signal. */
    private static final class Signal {
        int number, mode, queueToken;
        boolean start, keepNext;
        /** Tracks that come before those to be chosen, and those that have played. */
        final ArrayList<MusicSong> kept = new ArrayList<>(), played = new ArrayList<>();
        ArrayList<MusicJournal.Mark> marks;
        HashSet<Long> hidden;
        /** Similar channels, when the latest rest of each began. */
        HashMap<Long, Long> rests;
        /** Channels to look for similar ones from, null when it is not the time. They are cut down to the best ones. */
        ArrayList<Long> seeds;
        /** Null when it is the same as before. */
        Tracks tracks;
    }

    /** Known tracks, latest first. */
    private static final class Tracks {
        final ArrayList<MessageObject> ofChats = new ArrayList<>(), ofProfile = new ArrayList<>(), ofSimilar = new ArrayList<>();
        HashSet<Long> liked, own;
        long userId;
    }

    /** Tracks of similar channels the songs are made with: only for unknown music. */
    private ArrayList<MessageObject> similarTracks = new ArrayList<>();

    private boolean isOffline() {
        return ConnectionsManager.getInstance(account).getConnectionState() == ConnectionsManager.ConnectionStateWaitingForNetwork;
    }

    /** @param keepNext the next track stays: it is being loaded, and may be coming in already */
    private void signal(boolean start, boolean keepNext) {
        final MediaController player = MediaController.getInstance();
        final Signal signal = new Signal();
        signal.number = ++lastSignal;
        signal.start = start;
        signal.keepNext = keepNext;
        signal.mode = getMode();
        signal.queueToken = MusicController.queueToken;
        keepQueue = false;
        if (!start) {
            final ArrayList<MessageObject> tracks = player.getQueue(), upNext = player.getUpNext();
            final int current = tracks.size() - upNext.size();
            for (MessageObject track : tracks.subList(Math.max(0, current - PLAYED), current)) {
                signal.played.add(MusicSong.of(track));
            }
            for (int i = 0; i < upNext.size(); i++) {
                if (i == 0 && keepNext || !picks.containsKey(upNext.get(i))) {
                    signal.kept.add(MusicSong.of(upNext.get(i)));
                }
            }
        }
        signal.marks = new ArrayList<>(marks());
        signal.hidden = MusicController.getInstance(account).getArchivedIds();
        for (MusicJournal.Mark mark : signal.marks) {
            if (mark.isPlace()) {
                signal.hidden.add(mark.dialogId);
            }
        }
        final MusicSimilar similar = MusicSimilar.getInstance(account);
        // without the network the wave plays what the user has
        final ArrayList<MessageObject> ofSimilar = signal.mode == UNKNOWN && !isOffline() ? similar.getTracks() : new ArrayList<>();
        if (signal.mode == UNKNOWN) {
            signal.rests = similar.getRests();
            signal.seeds = similar.isDue() ? MusicController.getInstance(account).getPublicChannels() : null;
        }
        if (libraryChanged || !ofSimilar.equals(similarTracks)) {
            libraryChanged = false;
            similarTracks = ofSimilar;
            signal.tracks = takeTracks();
        }
        final long after = knownPlay;
        MusicJournal.loadWave(account, after, plays -> queue.postRunnable(() -> {
            // the library and the journal are taken in even when the choice itself comes too late
            takeIn(signal, after, plays);
            if (signal.number != lastSignal) {
                return;
            }
            final long time = System.nanoTime();
            final HashMap<Long, Long> newRests = signal.rests == null ? new HashMap<>() : WaveChannels.newRests(playEvents, signal.rests, WaveWeights.CURRENT);
            signal.hidden.addAll(newRests.keySet());
            final ArrayList<Choice> choices = choose(signal);
            if (BuildVars.LOGS_ENABLED) {
                FileLog.d("wave: " + copies.size() + " songs, " + this.plays.size() + " plays, " + (System.nanoTime() - time) / 1_000_000 + " ms");
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (signal.number == lastSignal) {
                    onRests(newRests);
                    apply(signal, choices);
                    if (signal.seeds != null) {
                        similar.start(signal.seeds);
                    }
                    if (signal.mode == UNKNOWN) {
                        similar.step();
                    }
                }
            });
        }));
    }

    private Tracks takeTracks() {
        final Tracks result = new Tracks();
        MusicController.getInstance(account).takeKnown(result.ofChats, result.ofProfile);
        result.ofSimilar.addAll(similarTracks);
        for (ArrayList<MessageObject> tracks : new ArrayList[]{result.ofChats, result.ofProfile, result.ofSimilar}) {
            for (int i = tracks.size() - 1; i >= 0; i--) {
                final MessageObject track = tracks.get(i);
                MusicSong.of(track); // kept with the track, for the queue not to touch it
                if (track.getDocument() == null || failed.contains(track.getDocument().id)) {
                    tracks.set(i, null);
                }
            }
            tracks.removeAll(Collections.singleton(null));
        }
        result.liked = new HashSet<>(MessagesController.getInstance(account).getSavedMusicIds().ids);
        result.own = MusicController.getInstance(account).getOwnIds();
        result.userId = UserConfig.getInstance(account).getClientUserId();
        return result;
    }

    /** These similar channels are not for the user: nothing more of them for a while. */
    private void onRests(HashMap<Long, Long> rests) {
        for (long channel : rests.keySet()) {
            MusicSimilar.getInstance(account).onRest(channel, rests.get(channel));
            if (isPlaying()) {
                removeUpNext(track -> track.getDialogId() == channel && picks.containsKey(track));
            }
        }
    }

    private void apply(Signal signal, ArrayList<Choice> choices) {
        final MediaController player = MediaController.getInstance();
        final ArrayList<MessageObject> tracks = new ArrayList<>();
        if (signal.start) {
            starting = false;
            if (signal.queueToken == MusicController.queueToken) { // else something else was started meanwhile
                for (Choice choice : choices) {
                    picks.put(choice.track, choice.pick);
                    tracks.add(choice.track);
                }
                if (!tracks.isEmpty()) {
                    fails = 0;
                    MusicController.play(tracks, null, false, KEY + account, LocaleController.getString(R.string.MusigramWave));
                } else if (onNothing != null) {
                    onNothing.run();
                }
            }
            onNothing = null;
            notifyChanged();
            return;
        }
        if (!isPlaying()) {
            return;
        }
        final ArrayList<MessageObject> upNext = player.getUpNext();
        final int keep = signal.keepNext && !upNext.isEmpty() ? 1 : 0;
        for (int i = keep; i < upNext.size(); i++) {
            if (!picks.containsKey(upNext.get(i))) {
                tracks.add(upNext.get(i)); // the user has put it there
            }
        }
        final MusicSong.Index<Boolean> there = new MusicSong.Index<>();
        for (MessageObject track : upNext.subList(0, keep)) {
            there.add(MusicSong.of(track), true);
        }
        for (MessageObject track : tracks) {
            there.add(MusicSong.of(track), true);
        }
        for (Choice choice : choices) {
            if (there.add(MusicSong.of(choice.track), true)) {
                picks.put(choice.track, choice.pick);
                tracks.add(choice.track);
            }
        }
        player.replaceUpNext(tracks, keep);
    }

    /* choosing: on the queue */

    /** A song of the library. */
    private static final class Copies {
        final ArrayList<MessageObject> tracks = new ArrayList<>();
        final ArrayList<Long> places = new ArrayList<>();
        final ArrayList<Integer> posts = new ArrayList<>();
        /** How many of the first tracks are of chats, the others are of the profile. */
        int ofChats;
        long date;
        /** In similar channels only. */
        boolean similar;
        boolean liked;
    }

    private static final class Choice {
        final MessageObject track;
        final Pick pick;

        Choice(MessageObject track, Pick pick) {
            this.track = track;
            this.pick = pick;
        }
    }

    private MusicSong.Index<MusicSong> songs = new MusicSong.Index<>();
    private HashMap<Object, Copies> copies = new HashMap<>();
    private WaveModel.Library library = new WaveModel.Library(new ArrayList<>(), new HashSet<>(), WaveWeights.CURRENT);
    private ArrayList<WaveModel.Event> likes = new ArrayList<>();
    private final ArrayList<MusicJournal.WavePlay> plays = new ArrayList<>();
    private ArrayList<WaveModel.Event> playEvents = new ArrayList<>();
    private long userId;
    /** Records of the journal up to this one do not have to be read again. */
    private volatile long knownPlay;

    /** One key for all copies of a song. */
    private MusicSong keyOf(MusicSong song) {
        final MusicSong known = songs.get(song);
        if (known != null) {
            return known;
        }
        songs.add(song, song);
        return song;
    }

    private void takeIn(Signal signal, long after, ArrayList<MusicJournal.WavePlay> fresh) {
        if (fresh != null) {
            int size = plays.size();
            while (size > 0 && plays.get(size - 1).id > after) {
                plays.remove(--size);
            }
            plays.addAll(fresh);
            knownPlay = plays.size() > UNSURE ? plays.get(plays.size() - 1 - UNSURE).id : 0;
            while (playEvents.size() > size) {
                playEvents.remove(playEvents.size() - 1);
            }
        }
        if (signal.tracks != null) {
            takeLibrary(signal.tracks);
            playEvents = new ArrayList<>(plays.size());
        }
        for (int i = playEvents.size(); i < plays.size(); i++) {
            final MusicJournal.WavePlay play = plays.get(i);
            // the profile is not a place: its tracks are of all channels
            final long place = play.place == userId && play.post < 0 ? 0 : play.place;
            final WaveModel.Event event = WaveModel.Event.play(keyOf(play.song), play.song.artist(), place, play.post, play.time, play.listened, play.duration, play.end, play.byHand, play.mode);
            event.similar = play.similar;
            playEvents.add(event);
        }
    }

    private void takeLibrary(Tracks tracks) {
        userId = tracks.userId;
        songs = new MusicSong.Index<>();
        copies = new HashMap<>();
        likes = new ArrayList<>();
        final ArrayList<MusicSong> keys = new ArrayList<>();
        for (MessageObject track : tracks.ofChats) {
            final Copies copy = copiesOf(track, keys);
            copy.tracks.add(copy.ofChats++, track);
            copy.liked |= tracks.liked.contains(track.getDocument().id);
            copy.date = Math.max(copy.date, track.messageOwner.date * 1000L);
            if (!copy.places.contains(track.getDialogId())) {
                copy.places.add(track.getDialogId());
                copy.posts.add(track.getId());
            }
        }
        for (MessageObject track : tracks.ofProfile) {
            final Copies copy = copiesOf(track, keys);
            copy.tracks.add(track);
            copy.liked = true;
        }
        for (MessageObject track : tracks.ofSimilar) {
            final Copies copy = copiesOf(track, keys);
            // a song the user has plays from the library, and is hidden when it is hidden there
            final boolean similar = copy.similar || copy.tracks.isEmpty();
            if (similar) {
                copy.similar = true;
                copy.tracks.add(copy.ofChats++, track);
                copy.liked |= tracks.liked.contains(track.getDocument().id);
                copy.date = Math.max(copy.date, track.messageOwner.date * 1000L);
            }
            if (!copy.places.contains(track.getDialogId())) {
                copy.places.add(track.getDialogId());
                copy.posts.add(track.getId());
            }
        }
        final ArrayList<WaveModel.Song> list = new ArrayList<>(keys.size());
        for (MusicSong key : keys) {
            final Copies copy = copies.get(key);
            final long[] places = new long[copy.places.size()];
            final int[] posts = new int[places.length];
            long channel = 0;
            boolean own = false;
            for (int i = 0; i < places.length; i++) {
                places[i] = copy.places.get(i);
                posts[i] = copy.posts.get(i);
                if (tracks.own.contains(places[i])) {
                    own = true;
                } else if (channel == 0) {
                    channel = places[i];
                }
            }
            list.add(new WaveModel.Song(key, key.artist(), places, posts, copy.date, copy.similar));
            if (copy.liked) {
                likes.add(new WaveModel.Event(WaveModel.LIKE, key, key.artist(), channel, 0));
            }
            if (own) {
                likes.add(new WaveModel.Event(WaveModel.PLAYLIST, key, key.artist(), 0, 0));
            }
        }
        library = new WaveModel.Library(list, tracks.own, WaveWeights.CURRENT);
    }

    private Copies copiesOf(MessageObject track, ArrayList<MusicSong> keys) {
        final MusicSong song = MusicSong.of(track), key = keyOf(song);
        songs.add(song, key); // the file of this copy leads to the song too
        Copies result = copies.get(key);
        if (result == null) {
            copies.put(key, result = new Copies());
            keys.add(key);
        }
        return result;
    }

    private ArrayList<Choice> choose(Signal signal) {
        final ArrayList<WaveModel.Event> events = new ArrayList<>(likes);
        events.addAll(playEvents);
        final WaveModel.Excluded excluded = new WaveModel.Excluded();
        excluded.places.addAll(signal.hidden);
        for (MusicJournal.Mark mark : signal.marks) {
            if (mark.isSong()) {
                final MusicSong key = keyOf(mark.song());
                excluded.songs.add(key);
                events.add(new WaveModel.Event(WaveModel.DISLIKE, key, mark.song().artist(), mark.dialogId, mark.created));
            } else if (mark.isArtist()) {
                excluded.artists.add(MusicSong.artistOf(mark.artist));
            }
        }
        for (WaveModel.Song song : library.songs) {
            if (trackOf(song.key, signal.hidden) == null) {
                excluded.songs.add(song.key);
            }
        }
        final WaveModel model = new WaveModel(library, events, excluded, System.currentTimeMillis(), TimeZone.getDefault(), WaveWeights.CURRENT);
        if (signal.seeds != null) {
            signal.seeds = WaveChannels.seeds(model, signal.seeds, WaveWeights.CURRENT);
        }
        final WavePicker picker = new WavePicker(model, signal.mode, new Random());
        for (MusicSong song : signal.played) {
            picker.skip(keyOf(song));
        }
        for (MusicSong song : signal.kept) {
            picker.keep(keyOf(song));
        }
        final ArrayList<WaveModel.Song> chosen = new ArrayList<>();
        final WaveModel.Song first = signal.start ? picker.first() : null;
        if (first != null) {
            chosen.add(first);
        }
        if (!signal.start || first != null) {
            chosen.addAll(picker.next(signal.start || signal.keepNext && !signal.kept.isEmpty() ? AHEAD : AHEAD + 1));
        }
        final ArrayList<Choice> result = new ArrayList<>();
        for (WaveModel.Song song : chosen) {
            result.add(new Choice(trackOf(song.key, signal.hidden), new Pick(signal.mode, model.taste(model.indexOf(song.key)), song.similar)));
        }
        return result;
    }

    /** A copy that may be played, better one that is on the phone; null when all are in hidden places. */
    private MessageObject trackOf(Object key, HashSet<Long> hidden) {
        final Copies copy = copies.get(key);
        MessageObject result = null;
        for (int i = 0; i < copy.tracks.size(); i++) {
            final MessageObject track = copy.tracks.get(i);
            if (hidden.contains(i < copy.ofChats ? track.getDialogId() : 0L)) {
                continue;
            }
            if (track.mediaExists) {
                return track;
            }
            if (result == null) {
                result = track;
            }
        }
        return result;
    }

    /* files that do not open */

    /** Another copy of the song takes the place of the track, or else the next track does. */
    static void onFailed(MessageObject track) {
        AndroidUtilities.runOnUIThread(() -> {
            final MusicWave wave = getInstance(track.currentAccount);
            if (wave.isPlaying() && MediaController.getInstance().getPlayingMessageObject() == track) {
                wave.replaceFailed(track);
            }
        });
    }

    private void replaceFailed(MessageObject track) {
        final TLRPC.Document document = track.getDocument();
        if (isOffline() || document == null || fails >= MAX_FAILS || !failed.add(document.id)) {
            return;
        }
        fails++;
        libraryChanged = true;
        final Tracks known = takeTracks();
        known.ofChats.addAll(known.ofProfile);
        final int own = known.ofChats.size();
        final Pick pick = picks.get(track);
        if (pick != null && pick.similar) {
            known.ofChats.addAll(known.ofSimilar);
        }
        MessageObject copy = null;
        boolean similar = false;
        for (int i = 0; i < known.ofChats.size() && copy == null; i++) {
            final MessageObject other = known.ofChats.get(i);
            if (MusicSong.isSame(other, track) && !isHidden(other.getDialogId())) {
                copy = other;
                similar = i >= own;
            }
        }
        if (copy != null && pick != null) {
            picks.put(copy, new Pick(pick.mode, pick.expected, similar));
        }
        MediaController.getInstance().replaceFailed(copy);
    }

    private boolean isHidden(long dialogId) {
        return isExcluded(dialogId) || MusicController.getInstance(account).isArchived(dialogId);
    }

    /** The track is heard: files open. */
    static void onHeard(MessageObject track) {
        getInstance(track.currentAccount).fails = 0;
    }

    /* what does not play in the wave */

    /** Of the user {@link #marksOf}. */
    private final ArrayList<MusicJournal.Mark> marks = new ArrayList<>();
    private long marksOf;

    private ArrayList<MusicJournal.Mark> marks() {
        final long user = UserConfig.getInstance(account).getClientUserId();
        if (marksOf != user) {
            marksOf = user;
            marks.clear();
            if (user != 0) {
                MusicJournal.loadMarks(account, loaded -> {
                    if (marksOf == user) {
                        marks.addAll(0, loaded);
                        onMarksChanged();
                    }
                });
            }
        }
        return marks;
    }

    private void onMarksChanged() {
        notifyChanged();
        if (starting) {
            signal(true, false);
        } else if (isPlaying()) {
            signal(false, true);
        }
    }

    /** The latest first. */
    public ArrayList<MusicJournal.Mark> getMarks() {
        final ArrayList<MusicJournal.Mark> result = new ArrayList<>(marks());
        Collections.reverse(result);
        return result;
    }

    private void add(MusicJournal.Mark mark) {
        marks().add(mark);
        MusicJournal.addMark(account, mark);
    }

    public void remove(MusicJournal.Mark mark) {
        if (marks().remove(mark)) {
            MusicJournal.removeMark(account, mark);
            onMarksChanged();
        }
    }

    /** Takes {@link #remove} back. */
    public void restore(MusicJournal.Mark mark) {
        if (!marks().contains(mark)) {
            add(mark);
            onMarksChanged();
        }
    }

    public boolean isDisliked(MessageObject track) {
        return !dislikesOf(track).isEmpty();
    }

    private ArrayList<MusicJournal.Mark> dislikesOf(MessageObject track) {
        final MusicSong song = MusicSong.of(track);
        final ArrayList<MusicJournal.Mark> result = new ArrayList<>();
        for (MusicJournal.Mark mark : marks()) {
            if (mark.isSong() && mark.song().isSame(song)) {
                result.add(mark);
            }
        }
        return result;
    }

    /** The song may play in the wave again. */
    public void allow(MessageObject track) {
        for (MusicJournal.Mark mark : dislikesOf(track)) {
            remove(mark);
        }
    }

    /**
     * No copy of the song plays in the wave any more. When it is what the wave plays now, the next track starts.
     *
     * @return takes it back, the queue too
     */
    public Runnable dislike(MessageObject track) {
        final MusicJournal.Mark mark = MusicJournal.Mark.ofSong(track);
        if (isDisliked(track)) {
            return () -> {};
        }
        add(mark);
        final MediaController player = MediaController.getInstance();
        final MessageObject playing = player.getPlayingMessageObject();
        if (!isPlaying() || !MusicSong.isSame(playing, track)) {
            if (isPlaying()) {
                removeUpNext(other -> MusicSong.isSame(other, track));
            }
            onMarksChanged();
            return () -> remove(mark);
        }
        final ArrayList<MessageObject> before = player.getQueue();
        final float progress = playing.audioProgress;
        removeUpNext(other -> MusicSong.isSame(other, track));
        MusicJournal.disliking = true;
        try {
            if (player.getUpNext().isEmpty()) {
                player.cleanupPlayer(true, true);
            } else {
                player.playNextMessage();
            }
        } finally {
            MusicJournal.disliking = false;
        }
        player.removeFromQueue(new ArrayList<>(Collections.singletonList(playing))); // "previous" does not lead to it either
        notifyChanged();
        return () -> {
            if (!marks().remove(mark)) {
                return;
            }
            MusicJournal.removeMark(account, mark);
            MusicSimilar.getInstance(account).undoRest(playing.getDialogId(), MusicJournal.onDislikeUndone(playing));
            if (isPlaying()) {
                lastSignal++;
                keepQueue = true;
                for (MessageObject other : before.subList(Math.max(0, before.indexOf(playing)), before.size())) {
                    final Pick pick = picks.get(other);
                    if (pick != null) {
                        pick.started = false;
                    }
                }
                playing.forceSeekTo = progress;
                player.restoreQueue(before, playing);
            }
            notifyChanged();
        };
    }

    private void removeUpNext(Utilities.CallbackReturn<MessageObject, Boolean> which) {
        final ArrayList<MessageObject> gone = new ArrayList<>();
        for (MessageObject track : MediaController.getInstance().getUpNext()) {
            if (which.run(track)) {
                gone.add(track);
            }
        }
        MediaController.getInstance().removeFromQueue(gone);
    }

    /** The name of the artist when it is time to ask whether to leave the artist out, null when it is not. */
    public String getUnwantedArtist(MessageObject track) {
        final String artist = MusicSong.of(track).artist();
        final int count = countDisliked(track);
        if (count == 0 || count % DISLIKES != 0) {
            return null;
        }
        for (MusicJournal.Mark mark : marks()) {
            if (mark.isArtist() && artist.equals(MusicSong.artistOf(mark.artist))) {
                return null;
            }
        }
        final String name = track.getMusicAuthor(false);
        // the artist may be named in the title only
        return artist.equals(MusicSong.artistOf(name)) ? name : artist;
    }

    /** Disliked songs of the artist of the track. */
    public int countDisliked(MessageObject track) {
        final String artist = MusicSong.of(track).artist();
        int count = 0;
        for (MusicJournal.Mark mark : marks()) {
            if (artist != null && mark.isSong() && artist.equals(mark.song().artist())) {
                count++;
            }
        }
        return count;
    }

    /** @return takes it back */
    public Runnable excludeArtist(String name) {
        final MusicJournal.Mark mark = MusicJournal.Mark.ofArtist(name);
        final String artist = MusicSong.artistOf(name);
        add(mark);
        if (isPlaying()) {
            removeUpNext(track -> artist != null && artist.equals(MusicSong.of(track).artist()));
        }
        onMarksChanged();
        return () -> remove(mark);
    }

    public boolean isExcluded(long dialogId) {
        for (MusicJournal.Mark mark : marks()) {
            if (mark.isPlace() && mark.dialogId == dialogId) {
                return true;
            }
        }
        return false;
    }

    public void setExcluded(long dialogId, boolean exclude) {
        if (isExcluded(dialogId) == exclude) {
            return;
        }
        if (exclude) {
            final TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
            add(MusicJournal.Mark.ofPlace(dialogId, chat == null ? null : chat.title));
            if (isPlaying()) {
                removeUpNext(track -> track.getDialogId() == dialogId);
            }
            onMarksChanged();
            return;
        }
        for (MusicJournal.Mark mark : new ArrayList<>(marks)) {
            if (mark.isPlace() && mark.dialogId == dialogId) {
                remove(mark);
            }
        }
    }

    /** A like that is given after a dislike takes the dislike away. */
    void onLiked(MessageObject track, boolean liked) {
        MusicJournal.onLiked(track, liked);
        if (liked) {
            allow(track);
        }
    }

    /* buttons of the notification and of the lock screen */

    static void tapDislike() {
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (isCurrent()) {
            getInstance(playing.currentAccount).dislike(playing);
        }
    }

    /** As the heart of the player, but never deletes a post: there is nobody to ask. */
    static void tapLike() {
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (!isCurrent()) {
            return;
        }
        final MusicController music = MusicController.getInstance(playing.currentAccount);
        final long target = music.getLikeTarget();
        if (target == 0) {
            music.toggleLike(playing, () -> {});
        } else if (!music.isInPlaylist(playing, target) && !music.isPlaylistChanging(playing, target)) {
            music.addToPlaylist(playing, target, MusicAlbums.NO_ALBUM, done -> {});
        }
    }

    static boolean isPlayingLiked() {
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        return playing != null && MusicController.getInstance(playing.currentAccount).isInLikeTarget(playing);
    }

    /* the rest */

    /** The journal was cleared. */
    void forgetPlays() {
        queue.postRunnable(() -> {
            plays.clear();
            playEvents.clear();
            knownPlay = 0;
        });
    }

    /** On log out. */
    void cleanup() {
        lastSignal++;
        starting = false;
        onNothing = null;
        marksOf = 0;
        marks.clear();
        failed.clear();
        similarTracks = new ArrayList<>();
        libraryChanged = true;
        forgetPlays();
        notifyChanged();
    }
}
