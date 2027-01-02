package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Arrays;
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
        /** Of a channel that is not of the user, not of the library. */
        final boolean similar;
        /** {@link MusicJournalTable#NEW_OWN} and others, 0 when the song was not new. */
        final int origin;
        /** A fresh post of a loved artist. */
        final boolean fresh;
        /** {@link MusicJournalTable#FROM_TRACK} and others, 0 for the usual wave. */
        final int special;
        final int reason;
        /** Version of the formula, and the session of {@link WaveSessions} it was for. */
        final int formula, session;
        /** Of {@link WaveEnergy}, NaN when it was not known. */
        final double energy;
        /** The track has started: when it is played once more, it is not the choice of the wave. */
        private boolean started;

        Pick(int mode, double expected, boolean similar, int origin, boolean fresh, int special, int reason, int formula, int session, double energy) {
            this.mode = mode;
            this.expected = expected;
            this.similar = similar;
            this.origin = origin;
            this.fresh = fresh;
            this.special = special;
            this.reason = reason;
            this.formula = formula;
            this.session = session;
            this.energy = energy;
        }
    }

    /** Why the wave plays a track; {@link #NO_REASON} when it was not chosen by the wave. */
    public static final int NO_REASON = -1, LIBRARY = WaveModel.REASON_LIBRARY, SEED = WaveModel.REASON_SEED, SIMILAR = WaveModel.REASON_SIMILAR, FRESH = WaveModel.REASON_NEW,
        LONG_AGO = WaveModel.REASON_FORGOTTEN, ARTIST = WaveModel.REASON_ARTIST, SESSION = WaveModel.REASON_SESSION, HOURS = WaveModel.REASON_HOURS,
        FORWARDED = WaveModel.REASON_FORWARDED, FRESH_POST = WaveModel.REASON_FRESH;

    public static int reasonOf(MessageObject track) {
        final Pick pick = track == null || !isCurrent() ? null : picks.get(track);
        return pick == null ? NO_REASON : pick.reason;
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
    /** Changes on log out: what was read for the account before is not to be taken in. */
    private volatile int generation;
    private boolean libraryChanged = true;
    private boolean starting;
    /** The queue was brought back: the track that starts must not change it. */
    private boolean keepQueue;
    private int fails;
    /** Files that did not open since the app was started. */
    private final HashSet<Long> failed = new HashSet<>();

    private MusicWave(int account) {
        this.account = account;
        around = new MusicAround(account);
        AndroidUtilities.runOnUIThread(() -> {
            final NotificationCenter center = NotificationCenter.getInstance(account);
            center.addObserver(this, NotificationCenter.messagePlayingDidStart);
            center.addObserver(this, NotificationCenter.musicLibraryUpdated);
            center.addObserver(this, NotificationCenter.fileLoadFailed);
            center.addObserver(this, NotificationCenter.didUpdateConnectionState);
            wasOffline = isOffline();
        });
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.musicLibraryUpdated) {
            libraryChanged = true;
            if (isPlaying() || !continuation.isEmpty()) {
                AndroidUtilities.cancelRunOnUIThread(onLibraryChanged);
                AndroidUtilities.runOnUIThread(onLibraryChanged, LIBRARY_DELAY);
            }
        } else if (id == NotificationCenter.messagePlayingDidStart) {
            shownLiked = isPlaying() && isPlayingLiked();
            if (keepQueue) {
                keepQueue = false;
            } else if (isPlaying()) {
                signal(false, true);
            } else {
                AndroidUtilities.runOnUIThread(this::checkContinuation); // once it is known whether there is more of the playlist
            }
        } else if (id == NotificationCenter.didUpdateConnectionState) {
            AndroidUtilities.cancelRunOnUIThread(onNetworkChanged);
            AndroidUtilities.runOnUIThread(onNetworkChanged, NETWORK_DELAY);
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
        if (waiting) {
            stopWaiting(false);
        } else if (isPlaying() && usesGuests()) {
            signal(false, true);
        }
    }

    /* genres, for those who have little music */

    /** The wave does not wait for the first tracks of the genres longer, milliseconds. */
    private static final int START_WAIT = 20_000;
    /** Own songs the wave may play, -1 when they were not counted yet. */
    private volatile int ownSongs = -1;
    /** The wave starts as soon as there are tracks of the genres. */
    private boolean waiting;
    /** It has waited long enough, and plays what there is. */
    private boolean waited;
    /** What was played when the wave was asked to start. */
    private int startToken;
    private Runnable onGenres;

    private final Runnable onWaited = () -> stopWaiting(true);

    /** Null when the user was not asked, empty when the user has chosen nothing. */
    public ArrayList<String> getGenres() {
        return WaveStarters.load(prefs().getString("wave_genres", null));
    }

    public void setGenres(ArrayList<String> genres) {
        prefs().edit().putString("wave_genres", WaveStarters.save(genres)).apply();
        final MusicSimilar similar = MusicSimilar.getInstance(account);
        similar.applyGenres();
        if (usesGuests()) {
            similar.step();
        }
    }

    private boolean hasGenres() {
        final ArrayList<String> genres = getGenres();
        return genres != null && !genres.isEmpty();
    }

    /** Music of channels that are not of the user plays now: always the unknown one, and the usual one while there is little own music. */
    private boolean usesGuests() {
        return getMode() == UNKNOWN || getMode() == USUAL && ownSongs < WaveStarters.ENOUGH && hasGenres();
    }

    private void stopWaiting(boolean late) {
        AndroidUtilities.cancelRunOnUIThread(onWaited);
        if (!waiting) {
            return;
        }
        waiting = false;
        waited |= late;
        if (!starting) {
            return;
        }
        if (startToken == MusicController.queueToken) {
            signal(true, false);
        } else { // something else was started meanwhile
            starting = false;
            onNothing = onGenres = null;
            notifyChanged();
        }
    }

    /** There is too little own music to start with. @return whether the start is put off: the genres are asked for, or their tracks are waited for */
    private boolean putOff(Signal signal) {
        if (signal.seed != null || signal.offline || signal.mode != USUAL && signal.mode != UNKNOWN || ownSongs >= WaveStarters.ASK_UNDER) {
            return false;
        }
        if (getGenres() == null) {
            if (onGenres == null || MusicController.getInstance(account).isFirstLaunch()) {
                return false;
            }
            final Runnable ask = onGenres;
            starting = false;
            onNothing = onGenres = null;
            notifyChanged();
            ask.run();
            return true;
        }
        final MusicSimilar similar = MusicSimilar.getInstance(account);
        if (waited || !hasGenres() || !similar.isStarting()) {
            return false;
        }
        waiting = true;
        AndroidUtilities.cancelRunOnUIThread(onWaited);
        AndroidUtilities.runOnUIThread(onWaited, START_WAIT);
        similar.step();
        return true;
    }

    /** The network comes and goes for a moment. */
    private static final int NETWORK_DELAY = 1_000;
    private boolean wasOffline;

    /** Without the network only what is on the phone is left in the queue, and with it everything is back. */
    private final Runnable onNetworkChanged = () -> {
        if (isOffline() == wasOffline) {
            return;
        }
        wasOffline = !wasOffline;
        if (starting) {
            signal(true, false);
        } else if (isPlaying()) {
            signal(false, true);
        } else {
            renewContinuation();
        }
    };

    private boolean shownLiked;

    private final Runnable onLibraryChanged = this::onLibraryChanged;

    private void onLibraryChanged() {
        if (!isPlaying()) {
            renewContinuation();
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

    /**
     * Starts the wave, or pauses and resumes it.
     *
     * @param nothing runs when there is no song to play
     * @param genres runs instead of the start when there is little own music and the genres were not asked for: see {@link #setGenres}
     */
    public void toggle(Runnable nothing, Runnable genres) {
        if (isPlaying()) {
            MusicController.togglePlayback();
            return;
        }
        if (starting) {
            return;
        }
        onNothing = nothing;
        onGenres = genres;
        startToken = MusicController.queueToken;
        waited = false;
        starting = true;
        signal(true, false);
        notifyChanged();
    }

    /* the wave from a track, an artist or a place */

    /** What the wave is from, as it is kept between the starts of the app. */
    public static final class Seed {
        final int kind;
        public final String name;
        /** As in {@link MusicSong}. */
        final String artist;
        /** Null when it is not from a track. */
        final MusicSong song;
        private final String songArtist, songTitle;
        final long place;
        final int post;
        final long started;

        private Seed(int kind, String name, String artist, String songArtist, String songTitle, double duration, long documentId, long place, int post, long started) {
            this.kind = kind;
            this.name = name;
            this.artist = artist;
            this.songArtist = songArtist;
            this.songTitle = songTitle;
            this.song = kind == MusicJournalTable.FROM_TRACK ? new MusicSong(songArtist, songTitle, duration, documentId) : null;
            this.place = place;
            this.post = post;
            this.started = started;
        }

        private String save() {
            try {
                final JSONObject json = new JSONObject().put("kind", kind).put("name", name).put("artist", artist).put("place", place).put("post", post).put("started", started);
                if (song != null) {
                    json.put("songArtist", songArtist).put("songTitle", songTitle).put("duration", song.duration).put("document", song.documentId);
                }
                return json.toString();
            } catch (JSONException e) {
                FileLog.e(e);
                return null;
            }
        }

        private static Seed load(String text) {
            try {
                final JSONObject json = new JSONObject(text);
                return new Seed(json.getInt("kind"), json.getString("name"), json.isNull("artist") ? null : json.getString("artist"),
                    json.isNull("songArtist") ? null : json.getString("songArtist"), json.isNull("songTitle") ? null : json.getString("songTitle"),
                    json.optDouble("duration", 0), json.optLong("document"), json.getLong("place"), json.getInt("post"), json.getLong("started"));
            } catch (JSONException e) {
                FileLog.e(e);
                return null;
            }
        }
    }

    private Seed seed;
    private boolean seedKnown;
    /** The track the wave starts with. */
    private MessageObject firstTrack;

    /** Null for the usual wave: it is so again after an hour of silence, and when what it was from is kept out of the wave. */
    public Seed getSeed() {
        if (!seedKnown) {
            seedKnown = true;
            final String saved = prefs().getString("wave_seed", null);
            seed = saved == null ? null : Seed.load(saved);
        }
        if (seed != null && (isLongSilent() || !mayPlay(seed.song, seed.artist, seed.place))) {
            setSeed(null);
        }
        return seed;
    }

    /** Music for the wave from a track or an artist that the user does not have. */
    private final MusicAround around;

    /** More of it was found, or there will be none. */
    void onAroundChanged() {
        if (getSeed() == null) {
            return;
        }
        if (!starting) {
            if (isPlaying()) {
                // what was chosen before anything was found may be nothing like it
                final ArrayList<MessageObject> upNext = MediaController.getInstance().getUpNext();
                final Pick next = upNext.isEmpty() ? null : picks.get(upNext.get(0));
                signal(false, next == null || next.reason == SEED);
            }
        } else if (startToken == MusicController.queueToken) {
            signal(true, false);
        } else { // something else was started meanwhile
            starting = false;
            setSeed(null);
            onNothing = null;
            notifyChanged();
        }
    }

    private void setSeed(Seed value) {
        if (value == null) {
            around.stop();
        }
        seed = value;
        seedKnown = true;
        if (value == null) {
            firstTrack = null;
            prefs().edit().remove("wave_seed").apply();
        } else {
            prefs().edit().putString("wave_seed", value.save()).putLong("wave_sound", System.currentTimeMillis()).apply();
        }
    }

    /** The usual wave goes on after the track that plays. */
    public void clearSeed() {
        if (getSeed() == null) {
            return;
        }
        setSeed(null);
        if (starting) {
            signal(true, false);
        } else if (isPlaying()) {
            signal(false, false);
        }
        notifyChanged();
    }

    /** Nothing of this is kept out of the wave. @param song and the others may be null, or 0 for the place */
    private boolean mayPlay(MusicSong song, String artist, long place) {
        for (MusicJournal.Mark mark : marks()) {
            if (song != null && mark.isSong() && mark.song().isSame(song) || artist != null && mark.isArtist() && artist.equals(MusicSong.artistOf(mark.artist))) {
                return false;
            }
        }
        return place == 0 || !isHidden(place);
    }

    public boolean canStartFromTrack(MessageObject track) {
        // the music of other channels plays only where it may
        return track.getDocument() != null && track.getDocument().access_hash != 0 && (usesGuests() || !MusicSimilar.isSimilar(track))
            && mayPlay(MusicSong.of(track), MusicSong.of(track).artist(), track.getDialogId());
    }

    public boolean canStartFromArtist(MessageObject track) {
        final String artist = MusicSong.of(track).artist();
        return artist != null && mayPlay(null, artist, 0);
    }

    /** For a channel, a playlist or an own artist. */
    public boolean canStartFrom(MusicController.Source source) {
        return source.type != MusicController.TYPE_LIKED && source.type != MusicController.TYPE_LOCAL && source.type != MusicController.TYPE_FRIEND && source.dialogId != 0
            && mayPlay(null, source.type == MusicController.TYPE_ARTIST ? artistOf(source) : null, source.dialogId);
    }

    /** The one most of the tracks are by. */
    private static String artistOf(MusicController.Source source) {
        final HashMap<String, Integer> counts = new HashMap<>();
        String result = null;
        for (MessageObject track : source.tracks) {
            final String artist = MusicSong.of(track).artist();
            if (artist != null && counts.merge(artist, 1, Integer::sum) > (result == null ? 0 : counts.get(result))) {
                result = artist;
            }
        }
        return result;
    }

    /** The track plays first. @param nothing runs when there is nothing to play */
    public void startFromTrack(MessageObject track, Runnable nothing) {
        final MusicSong song = MusicSong.of(track);
        final boolean ofProfile = track.getId() < 0 || track.getDialogId() == UserConfig.getInstance(account).getClientUserId();
        firstTrack = track;
        startFrom(new Seed(MusicJournalTable.FROM_TRACK, track.getMusicTitle(), song.artist(), track.getMusicAuthor(false), track.getMusicTitle(), track.getDuration(), song.documentId,
            ofProfile ? 0 : track.getDialogId(), track.getId(), System.currentTimeMillis()), nothing);
    }

    public void startFromArtist(MessageObject track, Runnable nothing) {
        final String artist = MusicSong.of(track).artist(), name = track.getMusicAuthor(false);
        firstTrack = null;
        // the artist may be named in the title only
        startFrom(new Seed(MusicJournalTable.FROM_ARTIST, artist.equals(MusicSong.artistOf(name)) ? name : artist, artist, null, null, 0, 0, 0, 0, System.currentTimeMillis()), nothing);
    }

    public void startFrom(MusicController.Source source, String name, Runnable nothing) {
        final String artist = source.type == MusicController.TYPE_ARTIST ? artistOf(source) : null;
        firstTrack = null;
        startFrom(artist != null ? new Seed(MusicJournalTable.FROM_ARTIST, name, artist, null, null, 0, 0, 0, 0, System.currentTimeMillis())
            : new Seed(MusicJournalTable.FROM_PLACE, name, null, null, null, 0, 0, source.dialogId, 0, System.currentTimeMillis()), nothing);
    }

    private void startFrom(Seed from, Runnable nothing) {
        setSeed(from);
        onNothing = nothing;
        onGenres = null;
        startToken = MusicController.queueToken;
        starting = true;
        signal(true, false);
        notifyChanged();
    }

    /* "do not count" and "shake" */

    /** Nothing has played for so long that what was asked for is over. */
    private boolean isLongSilent() {
        return System.currentTimeMillis() - prefs().getLong("wave_sound", 0) > WaveWeights.CURRENT.sessionGap;
    }

    /** What plays now, in the wave and out of it, does not change the taste. */
    public boolean isUncounted() {
        if (!prefs().getBoolean("wave_uncounted", false)) {
            return false;
        }
        if (isLongSilent()) {
            prefs().edit().remove("wave_uncounted").apply();
            return false;
        }
        return true;
    }

    /** The track that plays is not counted either; it stays so when this is turned off. */
    public void setUncounted(boolean uncounted) {
        if (isUncounted() == uncounted) {
            return;
        }
        if (uncounted) {
            prefs().edit().putBoolean("wave_uncounted", true).putLong("wave_sound", System.currentTimeMillis()).apply();
            MusicJournal.onUncounted(account);
        } else {
            prefs().edit().remove("wave_uncounted").apply();
        }
        notifyChanged();
    }

    /** Music of this account is heard: after an hour without it what was asked for is over. */
    void onSound() {
        final boolean uncounted = isUncounted();
        if (uncounted || getSeed() != null) {
            prefs().edit().putLong("wave_sound", System.currentTimeMillis()).apply();
        }
        checkContinuation();
    }

    /** Forgets what has played in this session and brings more of the forgotten music for a while. The taste stays. */
    public void shake() {
        prefs().edit().putLong("wave_shaken", System.currentTimeMillis()).apply();
        shaking = true;
        if (starting) {
            signal(true, false);
        } else if (isPlaying()) {
            signal(false, false);
        }
        shaking = false;
    }

    private boolean shaking;

    /* after a playlist */

    private static final String AFTER_PLAYLISTS = "musigramWaveAfter";
    /** Tracks of the wave that wait after the last one of a playlist. */
    private final ArrayList<MessageObject> continuation = new ArrayList<>();
    /** Signal of the continuation that is being chosen. */
    private int continuationSignal = -1;

    /** The wave goes on when a playlist is over. */
    public static boolean isAfterPlaylists() {
        return MessagesController.getGlobalMainSettings().getBoolean(AFTER_PLAYLISTS, true);
    }

    public static void setAfterPlaylists(boolean after) {
        MessagesController.getGlobalMainSettings().edit().putBoolean(AFTER_PLAYLISTS, after).apply();
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (playing != null) {
            getInstance(playing.currentAccount).checkContinuation();
        }
    }

    private boolean mayContinue() {
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        return playing != null && playing.isMusic() && playing.currentAccount == account && !isPlaying() && !starting
            && isAfterPlaylists() && SharedConfig.repeatMode == 0 && MusicController.isWholePlaylist();
    }

    /** When the last track of a playlist plays, the wave gets ready to come after it. */
    void checkContinuation() {
        if (isPlaying()) {
            continuation.clear();
            return;
        }
        final ArrayList<MessageObject> upNext = MediaController.getInstance().getUpNext();
        continuation.retainAll(upNext);
        final boolean may = mayContinue();
        // what the user or the playlist has added meanwhile goes first
        if (!continuation.isEmpty() && (!may || continuation.size() != upNext.size())) {
            dropContinuation();
        }
        if (may && MediaController.getInstance().getUpNext().isEmpty() && continuationSignal != lastSignal) {
            continuationSignal = lastSignal + 1;
            signal(false, false);
        }
    }

    private void dropContinuation() {
        lastSignal++;
        final ArrayList<MessageObject> gone = new ArrayList<>(continuation);
        continuation.clear();
        MediaController.getInstance().removeFromQueue(gone);
    }

    /** What may play has changed. */
    void renewContinuation() {
        if (!continuation.isEmpty()) {
            dropContinuation();
        } else if (continuationSignal == lastSignal) {
            lastSignal++;
        } else {
            return;
        }
        checkContinuation();
    }

    /** A track begins, and is not in the journal yet. */
    void onStarting(MessageObject track) {
        if (!isPlaying()) {
            if (continuation.contains(track)) {
                // from now on it is the wave, as if it was started itself
                MusicController.playingKey = KEY + account;
                MusicController.playingTitle = LocaleController.getString(R.string.MusigramWave);
                MediaController.getInstance().keepQueueOrder();
                continuation.clear();
                fails = 0;
                AndroidUtilities.runOnUIThread(this::notifyChanged);
            } else if (!starting && getSeed() != null) {
                setSeed(null);
            }
        }
        onSound();
    }

    /** What has to be known of the app to choose, as it is at the time of the signal. */
    private static final class Signal {
        int number, generation, mode, queueToken;
        boolean start, keepNext;
        /** Music of channels that are not of the user may play. */
        boolean guests;
        /** The wave was just shaken: the first track may be of any energy. */
        boolean shaking;
        /** Only files that are on the phone may play. */
        boolean offline;
        /** The tracks are for the end of a playlist. */
        boolean continuation;
        Seed seed;
        /** Songs of the artist the wave is from are still being looked for. */
        boolean looking;
        /** Comes before the chosen ones, null when there is none. */
        MessageObject first;
        long shaken;
        /** Tracks that come before those to be chosen, and those that have played. */
        final ArrayList<MusicSong> kept = new ArrayList<>(), played = new ArrayList<>();
        ArrayList<MusicJournal.Mark> marks;
        HashSet<Long> hidden;
        /** Similar channels, when the latest rest of each began. */
        HashMap<Long, Long> rests;
        /** Channels to look for similar ones from, null when it is not the time. They are cut down to the best ones. */
        ArrayList<Long> seeds;
        /** It is time to choose the channels that posts were forwarded from, and they, the best first. */
        boolean needsForwarded;
        ArrayList<Long> forwarded;
        /** Null when it is the same as before. */
        Tracks tracks;
    }

    /** Known tracks, latest first. */
    private static final class Tracks {
        final ArrayList<MessageObject> ofChats = new ArrayList<>(), ofProfile = new ArrayList<>(), ofSimilar = new ArrayList<>();
        HashSet<Long> liked, own;
        /** Of the channels of {@link #ofSimilar}, those that posts were forwarded from. */
        HashSet<Long> forwarded;
        /** Of {@link #ofSimilar}, those of {@link MusicAround}, and the channels they say something about. */
        HashSet<MessageObject> around;
        HashSet<Long> aroundPlaces;
        long userId;
    }

    /** Tracks of similar channels the songs are made with: only for unknown music. */
    private ArrayList<MessageObject> similarTracks = new ArrayList<>();
    private HashSet<Long> forwardedChannels = new HashSet<>();
    private ArrayList<MessageObject> aroundTracks = new ArrayList<>();
    private HashSet<Long> aroundPlaces = new HashSet<>();

    public boolean isOffline() {
        return ConnectionsManager.getInstance(account).getConnectionState() == ConnectionsManager.ConnectionStateWaitingForNetwork;
    }

    /** @param keepNext the next track stays: it is being loaded, and may be coming in already */
    private void signal(boolean start, boolean keepNext) {
        final MediaController player = MediaController.getInstance();
        final Signal signal = new Signal();
        signal.number = ++lastSignal;
        signal.generation = generation;
        signal.start = start;
        signal.shaking = shaking;
        signal.offline = isOffline();
        signal.keepNext = keepNext;
        signal.mode = getMode();
        signal.queueToken = MusicController.queueToken;
        signal.continuation = signal.number == continuationSignal;
        signal.seed = signal.continuation ? null : getSeed();
        signal.first = start && signal.seed != null ? firstTrack : null;
        signal.shaken = prefs().getLong("wave_shaken", 0);
        keepQueue = false;
        if (!start) {
            final ArrayList<MessageObject> tracks = player.getQueue(), upNext = player.getUpNext();
            if (signal.offline && !upNext.isEmpty() && !MusicOffline.isOnPhone(upNext.get(0))) {
                signal.keepNext = false;
            }
            final int current = tracks.size() - upNext.size();
            for (MessageObject track : tracks.subList(signal.continuation ? 0 : Math.max(0, current - PLAYED), current)) {
                signal.played.add(MusicSong.of(track));
            }
            for (int i = 0; i < upNext.size(); i++) {
                if (i == 0 && signal.keepNext || !picks.containsKey(upNext.get(i))) {
                    signal.kept.add(MusicSong.of(upNext.get(i)));
                }
            }
        }
        takeBans(signal);
        final MusicSimilar similar = MusicSimilar.getInstance(account);
        // without the network the wave plays what the user has
        signal.guests = usesGuests();
        final ArrayList<MessageObject> ofSimilar = signal.guests && !signal.offline ? similar.getTracks() : new ArrayList<>();
        if (signal.guests) {
            signal.rests = similar.getRests();
            signal.seeds = similar.isDue() ? MusicController.getInstance(account).getPublicChannels() : null;
            signal.needsForwarded = similar.isForwardedDue();
        }
        final HashSet<Long> forwarded = ofSimilar.isEmpty() ? new HashSet<>() : similar.getForwarded();
        if (signal.seed != null && !signal.offline) {
            around.look(signal.seed);
            signal.looking = around.isStarting();
        }
        final ArrayList<MessageObject> ofAround = signal.seed == null || signal.offline ? new ArrayList<>() : around.getTracks();
        if (libraryChanged || !ofSimilar.equals(similarTracks) || !forwarded.equals(forwardedChannels) || !ofAround.equals(aroundTracks)) {
            libraryChanged = false;
            aroundTracks = ofAround;
            aroundPlaces = ofAround.isEmpty() ? new HashSet<>() : around.getPlaces();
            similarTracks = ofSimilar;
            forwardedChannels = forwarded;
            signal.tracks = takeTracks();
        }
        final long after = knownPlay;
        MusicJournal.loadWave(account, after, plays -> queue.postRunnable(() -> {
            if (signal.generation != generation) {
                return; // of the account that was here before
            }
            // the library and the journal are taken in even when the choice itself comes too late
            takeIn(signal, after, plays);
            if (signal.number != lastSignal) {
                return;
            }
            final long time = System.nanoTime();
            final HashMap<Long, Long> newRests = signal.rests == null ? new HashMap<>() : WaveChannels.newRests(playEvents, signal.rests, WaveWeights.CURRENT);
            signal.hidden.addAll(newRests.keySet());
            final ArrayList<Choice> choices = choose(signal);
            lastChoice = (int) ((System.nanoTime() - time) / 1_000_000);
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
                    if (signal.forwarded != null) {
                        similar.startForwarded(signal.forwarded);
                    }
                    if (signal.guests) {
                        similar.step();
                    }
                    MusicReserve.getInstance(account).refresh();
                }
            });
        }));
    }

    private void takeBans(Signal signal) {
        signal.marks = new ArrayList<>(marks());
        signal.hidden = getHiddenIds();
    }

    /** Places that are hidden in the library or kept out of the wave. */
    HashSet<Long> getHiddenIds() {
        final HashSet<Long> result = MusicController.getInstance(account).getArchivedIds();
        for (MusicJournal.Mark mark : marks()) {
            if (mark.isPlace()) {
                result.add(mark.dialogId);
            }
        }
        return result;
    }

    private Tracks takeTracks() {
        final Tracks result = new Tracks();
        MusicController.getInstance(account).takeKnown(result.ofChats, result.ofProfile);
        result.around = new HashSet<>(aroundTracks);
        result.aroundPlaces = aroundPlaces;
        result.ofSimilar.addAll(aroundTracks);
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
        result.forwarded = forwardedChannels;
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
            if (signal.queueToken == MusicController.queueToken && (putOff(signal) || signal.looking && signal.first == null && choices.isEmpty())) {
                return; // in the second case see onAroundChanged
            }
            starting = false;
            if (signal.queueToken == MusicController.queueToken) { // else something else was started meanwhile
                if (signal.first != null) {
                    tracks.add(signal.first); // the user has chosen it, not the wave
                }
                for (Choice choice : choices) {
                    picks.put(choice.track, choice.pick);
                    tracks.add(choice.track);
                }
                if (!tracks.isEmpty()) {
                    fails = 0;
                    MusicController.play(tracks, signal.first, false, KEY + account, LocaleController.getString(R.string.MusigramWave));
                } else {
                    setSeed(null);
                    if (onNothing != null) {
                        onNothing.run();
                    }
                }
            } else {
                setSeed(null);
            }
            firstTrack = null;
            onNothing = onGenres = null;
            notifyChanged();
            return;
        }
        if (signal.continuation) {
            continuationSignal = -1;
            if (signal.queueToken == MusicController.queueToken && mayContinue() && player.getUpNext().isEmpty()) {
                for (Choice choice : choices) {
                    picks.put(choice.track, choice.pick);
                    continuation.add(choice.track);
                }
                player.continueQueue(continuation);
            }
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
        /** Of the latest post, and of the first sign of any copy. */
        long date, first;
        /** Only in channels that are not of the user, and of these only in those that posts were forwarded from. */
        boolean similar, forwarded;
        /** Found for what the wave is from, see {@link MusicAround}. */
        boolean around;
        /** As in {@link WaveGenres}. */
        long genres;
        boolean altered;
        boolean liked;
        /** One of the copies is a song, see {@link WaveJunk}. */
        boolean music;
    }

    /** A post of the library was forwarded from the channel. */
    private static final class Origin {
        final long place, channel;
        final MusicSong song;

        Origin(long place, long channel, MusicSong song) {
            this.place = place;
            this.channel = channel;
            this.song = song;
        }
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
    /** The same for the formula before this one, null until a session goes by it. */
    private WaveModel.Library previousLibrary;
    private HashSet<Long> ownPlaces = new HashSet<>();
    private ArrayList<WaveModel.Event> likes = new ArrayList<>();
    /** Songs of the library by the channels they were forwarded from. */
    private ArrayList<Origin> origins = new ArrayList<>();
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
            event.forwarded = play.origin == MusicJournalTable.NEW_FORWARDED;
            event.uncounted = play.uncounted;
            event.special = play.special;
            event.background = play.background;
            playEvents.add(event);
        }
    }

    private void takeLibrary(Tracks tracks) {
        userId = tracks.userId;
        songs = new MusicSong.Index<>();
        copies = new HashMap<>();
        likes = new ArrayList<>();
        origins = new ArrayList<>();
        kept = new HashSet<>();
        junk = new HashSet<>();
        final ArrayList<MusicSong> keys = new ArrayList<>();
        final HashSet<Long> ofMusic = musicChannels(tracks);
        final WaveGenres.Albums albums = new WaveGenres.Albums();
        final HashMap<MessageObject, Long> genres = new HashMap<>();
        for (ArrayList<MessageObject> list : new ArrayList[]{tracks.ofChats, tracks.ofSimilar}) {
            for (MessageObject track : list) {
                final long ofTrack = genresOf(track.messageOwner);
                if (ofTrack != 0) {
                    genres.put(track, ofTrack);
                    albums.add(track.messageOwner.grouped_id, ofTrack);
                }
            }
        }
        for (MessageObject track : tracks.ofChats) {
            final Copies copy = copiesOf(track, keys);
            takePost(copy, track, genres, albums);
            final long origin = originOf(track.messageOwner);
            if (origin != 0 && origin != track.getDialogId()) {
                origins.add(new Origin(track.getDialogId(), origin, keyOf(MusicSong.of(track))));
            }
            copy.tracks.add(copy.ofChats++, track);
            copy.music |= isMusic(track, ofMusic);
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
            copy.first = WaveModel.Song.earliest(copy.first, track.getDocument().date);
            copy.liked = true;
        }
        for (MessageObject track : tracks.ofSimilar) {
            final Copies copy = copiesOf(track, keys);
            takePost(copy, track, genres, albums);
            final boolean forwarded = tracks.forwarded.contains(track.getDialogId());
            final boolean isAround = tracks.around.contains(track);
            copy.around |= isAround;
            copy.forwarded |= copy.tracks.isEmpty() && forwarded; // those of similar channels go first
            // a song the user has plays from the library, and is hidden when it is hidden there
            final boolean similar = (copy.similar || copy.tracks.isEmpty()) && copy.forwarded == forwarded;
            if (similar) {
                copy.similar = true;
                copy.music |= isMusic(track, ofMusic);
                copy.tracks.add(copy.ofChats++, track);
                copy.liked |= tracks.liked.contains(track.getDocument().id);
                copy.date = Math.max(copy.date, track.messageOwner.date * 1000L);
            }
            // a channel where only songs of one artist were looked for would say that the artist is like nobody
            if (!copy.places.contains(track.getDialogId()) && (!isAround || tracks.aroundPlaces.contains(track.getDialogId()))) {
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
            list.add(new WaveModel.Song(key, key.artist(), places, posts, copy.date, copy.similar, copy.altered, copy.forwarded, copy.first, copy.genres));
            if (copy.liked || own) {
                kept.add(key);
            } else if (!copy.music) {
                junk.add(key);
            }
            if (copy.liked) {
                likes.add(new WaveModel.Event(WaveModel.LIKE, key, key.artist(), channel, 0));
            }
            if (own) {
                likes.add(new WaveModel.Event(WaveModel.PLAYLIST, key, key.artist(), 0, 0));
            }
        }
        library = new WaveModel.Library(list, tracks.own, WaveWeights.CURRENT);
        previousLibrary = null;
        ownPlaces = tracks.own;
    }

    /** Songs that are liked or are in a playlist of the user. */
    private HashSet<Object> kept = new HashSet<>();
    /** What is no music and was not kept by the user. */
    private HashSet<Object> junk = new HashSet<>();

    /** Channels where a file without tags is a song too. */
    private static HashSet<Long> musicChannels(Tracks tracks) {
        final HashMap<Long, int[]> counts = new HashMap<>();
        for (ArrayList<MessageObject> list : new ArrayList[]{tracks.ofChats, tracks.ofSimilar}) {
            for (MessageObject track : list) {
                if (track.messageOwner.post) {
                    int[] count = counts.get(track.getDialogId());
                    if (count == null) {
                        counts.put(track.getDialogId(), count = new int[2]);
                    }
                    count[0]++;
                    count[1] += MusicSong.of(track).artist() == null ? 0 : 1;
                }
            }
        }
        final HashSet<Long> result = new HashSet<>();
        for (long channel : counts.keySet()) {
            if (WaveJunk.isMusic(counts.get(channel)[0], counts.get(channel)[1])) {
                result.add(channel);
            }
        }
        return result;
    }

    private static boolean isMusic(MessageObject track, HashSet<Long> ofMusic) {
        final MusicSong song = MusicSong.of(track);
        return !WaveJunk.isJunk(song.duration, song.artist() != null, ofMusic.contains(track.getDialogId()));
    }

    private static void takePost(Copies copy, MessageObject track, HashMap<MessageObject, Long> genres, WaveGenres.Albums albums) {
        final TLRPC.Message message = track.messageOwner;
        copy.first = WaveModel.Song.earliest(copy.first, message.date, message.fwd_from == null ? 0 : message.fwd_from.date, track.getDocument().date);
        final Long own = genres.get(track);
        copy.genres |= albums.of(message.grouped_id, own == null ? 0 : own);
    }

    private static long genresOf(TLRPC.Message message) {
        if (message.message == null || message.entities == null || message.entities.isEmpty()) {
            return 0;
        }
        final ArrayList<String> hashtags = new ArrayList<>();
        for (TLRPC.MessageEntity entity : message.entities) {
            if (entity instanceof TLRPC.TL_messageEntityHashtag && entity.offset >= 0 && entity.length > 0 && entity.offset + entity.length <= message.message.length()) {
                hashtags.add(message.message.substring(entity.offset, entity.offset + entity.length));
            }
        }
        return hashtags.isEmpty() ? 0 : WaveGenres.of(hashtags);
    }

    /** The channel the post was forwarded from; 0 when it was not, when it is of a person or of someone hidden. */
    private static long originOf(TLRPC.Message message) {
        return message.fwd_from != null && message.fwd_from.from_id instanceof TLRPC.TL_peerChannel ? -message.fwd_from.from_id.channel_id : 0;
    }

    /** @param excluded what the user does not want to hear brings nothing, and neither do hidden places */
    private ArrayList<Long> rankForwarded(WaveModel.Excluded excluded) {
        final ArrayList<WaveChannels.Forward> forwards = new ArrayList<>();
        for (Origin origin : origins) {
            final String artist = origin.song.artist();
            if (!excluded.places.contains(origin.place) && !excluded.places.contains(origin.channel) && !excluded.songs.contains(origin.song)
                && (artist == null || !excluded.artists.contains(artist))) {
                forwards.add(new WaveChannels.Forward(origin.channel, origin.song, kept.contains(origin.song)));
            }
        }
        return WaveChannels.rankForwarded(forwards, WaveWeights.CURRENT);
    }

    private WaveModel.Library libraryOf(WaveWeights weights) {
        if (weights == WaveWeights.CURRENT) {
            return library;
        }
        if (previousLibrary == null) {
            previousLibrary = new WaveModel.Library(library.songs, ownPlaces, weights);
        }
        return previousLibrary;
    }

    private Copies copiesOf(MessageObject track, ArrayList<MusicSong> keys) {
        final MusicSong song = MusicSong.of(track), key = keyOf(song);
        songs.add(song, key); // the file of this copy leads to the song too
        Copies result = copies.get(key);
        if (result == null) {
            copies.put(key, result = new Copies());
            keys.add(key);
        }
        result.altered |= song.altered;
        return result;
    }

    /** What the user has asked to keep out of the wave; the dislikes are added to the events. */
    private WaveModel.Excluded excludedBy(Signal signal, ArrayList<WaveModel.Event> events) {
        final WaveModel.Excluded excluded = new WaveModel.Excluded();
        excluded.places.addAll(signal.hidden);
        excluded.songs.addAll(junk);
        for (WaveModel.Event event : playEvents) {
            if (event.byHand && !event.uncounted && event.isHeard(WaveWeights.CURRENT)) {
                excluded.songs.remove(event.song); // the user knows better what music is
            }
        }
        if (signal.seed != null && signal.seed.kind == MusicJournalTable.FROM_PLACE) {
            for (Object song : junk) {
                if (copies.get(song).places.contains(signal.seed.place)) {
                    excluded.songs.remove(song); // and has asked for this very place
                }
            }
        }
        for (MusicJournal.Mark mark : signal.marks) {
            if (mark.isSong()) {
                final MusicSong key = keyOf(mark.song());
                excluded.songs.add(key);
                events.add(new WaveModel.Event(WaveModel.DISLIKE, key, mark.song().artist(), mark.dialogId, mark.created));
            } else if (mark.isArtist()) {
                excluded.artists.add(MusicSong.artistOf(mark.artist));
            }
        }
        return excluded;
    }

    private ArrayList<Choice> choose(Signal signal) {
        final ArrayList<WaveModel.Event> events = new ArrayList<>(likes);
        events.addAll(playEvents);
        final WaveModel.Excluded excluded = excludedBy(signal, events);
        if (signal.needsForwarded) {
            signal.forwarded = rankForwarded(excluded);
        }
        final MusicStorage.Phone phone = signal.offline ? new MusicStorage.Phone() : null;
        if (phone != null && signal.first != null && !phone.has(signal.first)) {
            signal.first = null;
        }
        final HashMap<Object, MessageObject> playable = new HashMap<>();
        int own = 0;
        for (WaveModel.Song song : library.songs) {
            own += song.similar || excluded.songs.contains(song.key) || song.artist != null && excluded.artists.contains(song.artist)
                || trackOf(song.key, signal.hidden, null) == null ? 0 : 1;
        }
        ownSongs = own;
        final double guests = signal.guests && signal.mode == USUAL ? WaveStarters.share(own) : 0;
        boolean found = false;
        for (WaveModel.Song song : library.songs) {
            final boolean ofAround = signal.seed != null && copies.get(song.key).around;
            found |= ofAround && song.similar;
            if (song.similar && !ofAround && guests == 0 && signal.mode != UNKNOWN) {
                excluded.songs.add(song.key);
                continue;
            }
            final MessageObject track = trackOf(song.key, signal.hidden, phone);
            if (track == null) {
                excluded.songs.add(song.key);
            } else {
                playable.put(song.key, track);
            }
        }
        final long now = System.currentTimeMillis();
        final int session = WaveSessions.number(plays, now, WaveWeights.CURRENT);
        final WaveWeights weights = WaveSessions.formula(session);
        final Seed from = signal.seed;
        final WaveModel.Seed seed = from == null ? null : new WaveModel.Seed(from.kind, from.song == null ? null : keyOf(from.song), from.artist, from.place, from.post, from.started);
        final WaveModel model = new WaveModel(libraryOf(weights), events, excluded, seed, signal.shaken, now, TimeZone.getDefault(), weights);
        if (signal.seeds != null) {
            signal.seeds = WaveChannels.seeds(model, signal.seeds, WaveWeights.CURRENT);
        }
        final WaveEnergy energies = energies(playable);
        final WavePicker picker = new WavePicker(model, signal.mode, new Random(), energies, found ? Math.max(guests, weights.seedFound) : guests);
        for (WaveModel.Song song : found ? model.library.songs : new ArrayList<WaveModel.Song>()) {
            if (song.similar && copies.get(song.key).around && model.side(model.indexOf(song.key)) == WaveModel.OTHER) {
                picker.skip(song.key); // it was looked for only to be like the seed
            }
        }
        for (MusicSong song : signal.played) {
            picker.skip(keyOf(song));
        }
        if (!signal.played.isEmpty()) {
            picker.after(keyOf(signal.played.get(signal.played.size() - 1))); // it plays now
        }
        for (MusicSong song : signal.kept) {
            picker.keep(keyOf(song));
        }
        if (signal.shaking) {
            picker.afterNothing();
        }
        final ArrayList<WaveModel.Song> chosen = new ArrayList<>();
        if (signal.start && seed != null) {
            if (signal.first != null) {
                picker.keep(keyOf(MusicSong.of(signal.first)));
            }
            chosen.addAll(picker.next(signal.first != null ? AHEAD : AHEAD + 1));
            if (signal.first == null && !hasSide(model, chosen, WaveModel.OWN | (signal.looking ? 0 : WaveModel.RELATED))) {
                chosen.clear(); // other music under this name would be a lie; songs of the artist may still come
            }
        } else {
            final WaveModel.Song first = signal.start ? picker.first() : null;
            if (first != null) {
                chosen.add(first);
            }
            if (!signal.start || first != null) {
                chosen.addAll(picker.next(signal.start || signal.keepNext && !signal.kept.isEmpty() ? AHEAD : AHEAD + 1));
            }
        }
        final int special = seed != null ? seed.kind : model.isShaken() ? MusicJournalTable.SHAKEN : 0;
        final ArrayList<Choice> result = new ArrayList<>();
        for (WaveModel.Song song : chosen) {
            final int index = model.indexOf(song.key);
            final MessageObject track = playable.get(song.key);
            if (phone != null) {
                track.mediaExists = true; // the player passes by those it does not know to be on the phone
            }
            result.add(new Choice(track, new Pick(signal.mode, model.taste(index), song.similar, originOf(model.group(index)), model.isFresh(index), special, model.reason(index), weights.version, session, energies.of(song.key))));
        }
        return result;
    }

    /** How long the latest choice took, milliseconds; 0 when there was none yet. */
    private static volatile int lastChoice;

    public static int getLastChoice() {
        return lastChoice;
    }

    /** Energy by song: of the copy that is to play, or else of any other one. @param playable by song */
    private WaveEnergy energies(HashMap<Object, MessageObject> playable) {
        final MusicMeasure measure = MusicMeasure.getInstance(account);
        final HashMap<Object, Float> result = new HashMap<>();
        final float[] own = new float[library.songs.size()];
        int count = 0;
        for (WaveModel.Song song : library.songs) {
            final MessageObject track = playable.get(song.key);
            float energy = track == null ? Float.NaN : measure.energyOf(track.getDocument().id);
            final ArrayList<MessageObject> tracks = copies.get(song.key).tracks;
            for (int i = 0; i < tracks.size() && Float.isNaN(energy); i++) {
                energy = measure.energyOf(tracks.get(i).getDocument().id);
            }
            if (!Float.isNaN(energy)) {
                result.put(song.key, energy);
                if (!song.similar) {
                    own[count++] = energy;
                }
            }
        }
        return new WaveEnergy(result, Arrays.copyOf(own, count), WaveWeights.CURRENT);
    }

    private static int originOf(int group) {
        return group == WaveModel.NEW ? MusicJournalTable.NEW_OWN : group == WaveModel.SIMILAR ? MusicJournalTable.NEW_SIMILAR
            : group == WaveModel.FORWARDED ? MusicJournalTable.NEW_FORWARDED : 0;
    }

    /* tracks for the time without the network */

    /** @param failed documents that do not load @param callback on the main thread; gets null when nothing is known of the library yet */
    void planReserve(ArrayList<MusicReserve.Item> items, HashSet<Long> failed, Utilities.Callback<MusicReserve.Plan> callback) {
        final Signal signal = new Signal();
        signal.mode = getMode();
        signal.shaken = prefs().getLong("wave_shaken", 0);
        takeBans(signal);
        final ArrayList<MessageObject> tracks = MediaController.getInstance().getQueue();
        final int current = Math.max(0, tracks.size() - MediaController.getInstance().getUpNext().size() - 1);
        for (int i = Math.max(0, current - PLAYED); i < tracks.size(); i++) {
            (i < current ? signal.played : signal.kept).add(MusicSong.of(tracks.get(i)));
        }
        queue.postRunnable(() -> {
            final MusicReserve.Plan plan = library.songs.isEmpty() ? null : planReserve(signal, items, failed);
            AndroidUtilities.runOnUIThread(() -> callback.run(plan));
        });
    }

    private MusicReserve.Plan planReserve(Signal signal, ArrayList<MusicReserve.Item> items, HashSet<Long> failed) {
        final WaveWeights weights = WaveWeights.CURRENT;
        final long now = System.currentTimeMillis();
        final MusicReserve.Plan result = new MusicReserve.Plan();
        final ArrayList<WaveModel.Event> events = new ArrayList<>(likes);
        events.addAll(playEvents);
        final WaveModel.Excluded excluded = excludedBy(signal, events);
        final HashSet<Object> inQueue = new HashSet<>();
        for (MusicSong song : signal.kept) {
            inQueue.add(keyOf(song));
        }

        // what is there already
        final HashMap<Long, MusicReserve.Item> held = new HashMap<>();
        for (MusicReserve.Item item : items) {
            held.put(item.documentId, item);
        }
        final HashMap<MusicReserve.Item, Object> songOf = new HashMap<>();
        final HashSet<MusicReserve.Item> shown = new HashSet<>();
        for (WaveModel.Song song : library.songs) {
            final Copies copy = copies.get(song.key);
            for (int i = 0; i < copy.tracks.size(); i++) {
                final MusicReserve.Item item = held.get(copy.tracks.get(i).getDocument().id);
                if (item != null) {
                    songOf.put(item, song.key);
                    if (!copy.similar && !isHidden(copy, i, signal.hidden) && !excluded.songs.contains(song.key) && !(song.artist != null && excluded.artists.contains(song.artist))) {
                        shown.add(item);
                        item.track = copy.tracks.get(i);
                    }
                }
            }
        }
        int count = 0;
        long bytes = 0;
        for (MusicReserve.Item item : items) {
            final Object key = songOf.get(item);
            boolean played = false, chosen = false;
            for (int i = plays.size() - 1; i >= 0 && key != null && plays.get(i).time >= item.added; i--) {
                if (playEvents.get(i).song == key) {
                    played = true;
                    chosen |= plays.get(i).mode == MusicJournalTable.WAVE_NONE || plays.get(i).byHand;
                }
            }
            final int fate = WaveFiles.fate(item.added, now, key != null && inQueue.contains(key), shown.contains(item), played, chosen, weights);
            if (fate == WaveFiles.GIVE) {
                result.given.add(item);
            } else if (fate == WaveFiles.DELETE) {
                result.deleted.add(item);
            } else {
                count++;
                bytes += item.size;
                if (!item.ready && item.track != null) {
                    result.unfinished.add(item);
                }
            }
        }
        if (count >= weights.reserveTracks) {
            return result;
        }

        // what the wave would play next of what is not on the phone
        final MusicStorage.Phone phone = new MusicStorage.Phone();
        final HashSet<Object> reserved = new HashSet<>(songOf.values());
        final HashMap<Object, MessageObject> loadable = new HashMap<>();
        for (WaveModel.Song song : library.songs) {
            final Copies copy = copies.get(song.key);
            MessageObject track = null;
            if (!copy.similar && !inQueue.contains(song.key) && !reserved.contains(song.key) && trackOf(song.key, signal.hidden, phone) == null) {
                for (int i = 0; i < copy.tracks.size() && track == null; i++) {
                    final MessageObject other = copy.tracks.get(i);
                    if (!isHidden(copy, i, signal.hidden) && other.getDocument().access_hash != 0 && !failed.contains(other.getDocument().id) && WaveFiles.isSmall(other.getSize(), weights)) {
                        track = other;
                    }
                }
            }
            if (track == null) {
                excluded.songs.add(song.key);
            } else {
                loadable.put(song.key, track);
            }
        }
        final WavePicker picker = new WavePicker(new WaveModel(library, events, excluded, null, signal.shaken, now, TimeZone.getDefault(), weights), signal.mode, new Random());
        for (MusicSong song : signal.played) {
            picker.skip(keyOf(song));
        }
        for (MusicSong song : signal.kept) {
            picker.keep(keyOf(song));
        }
        final ArrayList<WaveModel.Song> chosen = picker.next(weights.reserveTracks - count);
        final long[] sizes = new long[chosen.size()];
        for (int i = 0; i < sizes.length; i++) {
            sizes[i] = loadable.get(chosen.get(i).key).getSize();
        }
        for (int i : WaveFiles.take(sizes, count, bytes, weights)) {
            result.fresh.add(loadable.get(chosen.get(i).key));
        }
        return result;
    }

    /** There is something that is this to the seed. */
    private static boolean hasSide(WaveModel model, ArrayList<WaveModel.Song> songs, int sides) {
        for (WaveModel.Song song : songs) {
            if ((model.side(model.indexOf(song.key)) & sides) != 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean isHidden(Copies copy, int index, HashSet<Long> hidden) {
        // what a music bot has found is in no chat
        return hidden.contains(index < copy.ofChats && copy.tracks.get(index).getId() > 0 ? copy.tracks.get(index).getDialogId() : 0L);
    }

    /**
     * A copy that may be played, better one that is on the phone; null when all are in hidden places.
     *
     * @param phone null when the network is there; otherwise only what is on the phone is returned
     */
    private MessageObject trackOf(Object key, HashSet<Long> hidden, MusicStorage.Phone phone) {
        final Copies copy = copies.get(key);
        final int index = WaveFiles.copyOf(copy.tracks.size(), i -> isHidden(copy, i, hidden),
            i -> phone == null ? copy.tracks.get(i).mediaExists : phone.has(copy.tracks.get(i)), phone != null);
        return index < 0 ? null : copy.tracks.get(index);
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
            final boolean ofOther = i >= own && known.forwarded.contains(other.getDialogId()) != known.forwarded.contains(track.getDialogId());
            if (!ofOther && MusicSong.isSame(other, track) && !isHidden(other.getDialogId())) {
                copy = other;
                similar = i >= own;
            }
        }
        if (copy != null && pick != null) {
            final int origin = similar || pick.origin == 0 ? pick.origin : MusicJournalTable.NEW_OWN;
            picks.put(copy, new Pick(pick.mode, pick.expected, similar, origin, pick.fresh, pick.special, pick.reason, pick.formula, pick.session, pick.energy));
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
        } else {
            renewContinuation();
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
            MusicReserve.give(track);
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
        generation++;
        dropContinuation();
        starting = waiting = false;
        ownSongs = -1;
        onNothing = onGenres = null;
        seed = null;
        seedKnown = true; // the saved one is of the account that leaves
        firstTrack = null;
        marksOf = 0;
        marks.clear();
        failed.clear();
        similarTracks = new ArrayList<>();
        forwardedChannels = new HashSet<>();
        aroundTracks = new ArrayList<>();
        aroundPlaces = new HashSet<>();
        around.stop();
        libraryChanged = true;
        forgetPlays();
        notifyChanged();
    }
}
