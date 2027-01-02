package org.telegram.messenger;

import android.text.TextUtils;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;

/**
 * Musigram: music for the wave from a track or an artist that the user does not have: songs of the artist from the search
 * of Telegram, and what channels post next to them. It is kept only while the wave is from that very thing.
 * <p>
 * Called on the main thread.
 */
final class MusicAround {

    /** The wave does not wait for the songs of the artist longer, milliseconds. */
    private static final int START_WAIT = 7_000;
    /** Between two requests to channels, and before the wave is told about several answers at once. */
    private static final int DELAY = 700, TELL_DELAY = 1_500;
    /** So few channels with the artist were found that they are looked for by the name too. */
    private static final int FEW = 3;

    private final int account;
    /** What is looked for, null when nothing is. */
    private MusicWave.Seed seed;
    /** Answers to an earlier search are of no use. */
    private int token;
    /** Searches for songs of the artist without an answer. */
    private int running;
    private boolean starting;
    private ArrayList<MessageObject> tracks = new ArrayList<>();
    private HashSet<Long> places = new HashSet<>();
    private final ArrayList<WaveAround.Post> posts = new ArrayList<>();
    /** Of the artist, to take every one once. */
    private MusicSong.Index<MessageObject> songs = new MusicSong.Index<>();

    private final Runnable tell = this::tellNow;
    private final Runnable onLate = this::endStart;

    MusicAround(int account) {
        this.account = account;
    }

    /* what there is */

    ArrayList<MessageObject> getTracks() {
        return new ArrayList<>(tracks);
    }

    /** Channels whose posts around a song are here: only these tell which artists are alike. */
    HashSet<Long> getPlaces() {
        return new HashSet<>(places);
    }

    /** Songs of the artist may come soon. */
    boolean isStarting() {
        return starting;
    }

    /* looking */

    void stop() {
        token++;
        seed = null;
        starting = false;
        running = 0;
        tracks = new ArrayList<>();
        places = new HashSet<>();
        songs = new MusicSong.Index<>();
        posts.clear();
        AndroidUtilities.cancelRunOnUIThread(tell);
        AndroidUtilities.cancelRunOnUIThread(onLate);
    }

    /** Looks for the music of this seed, when it was not looked for yet. */
    void look(MusicWave.Seed from) {
        if (seed == from) {
            return;
        }
        stop();
        seed = from;
        if (from.kind == MusicJournalTable.FROM_PLACE) {
            return;
        }
        final int current = token;
        if (from.artist == null) {
            lookAround(current);
            return;
        }
        starting = true;
        running = 3;
        AndroidUtilities.runOnUIThread(onLate, START_WAIT);
        final MusicController music = MusicController.getInstance(account);
        final Utilities.Callback<ArrayList<MessageObject>> found = result -> onSongs(current, result);
        music.searchChats(from.artist, found);
        music.searchEverywhere(from.artist, found);
        music.searchCatalogue(from.artist, found);
    }

    private void onSongs(int current, ArrayList<MessageObject> found) {
        if (current != token) {
            return;
        }
        final boolean fresh = addSongs(found);
        running--;
        if (running == 0) {
            endStart();
            lookAround(current);
        } else if (fresh) {
            tell();
        }
    }

    private void endStart() {
        AndroidUtilities.cancelRunOnUIThread(onLate);
        if (starting) {
            starting = false;
            tell();
        }
    }

    /** The search also finds songs that only have the name in the title. @return whether there is a new one */
    private boolean addSongs(ArrayList<MessageObject> found) {
        boolean result = false;
        for (MessageObject track : found) {
            if (!isPlayable(track) || !seed.artist.equals(MusicSong.of(track).artist())) {
                continue;
            }
            if (track.getId() > 0 && isChannel(track.getDialogId())) {
                posts.add(new WaveAround.Post(track.getDialogId(), track.getId()));
            }
            if (songs.add(MusicSong.of(track), track)) {
                tracks.add(track);
                result = true;
            }
        }
        return result;
    }

    private static boolean isPlayable(MessageObject track) {
        return track.getDocument() != null && track.getDocument().access_hash != 0;
    }

    private TLRPC.Chat chatOf(long channel) {
        return channel < 0 ? MessagesController.getInstance(account).getChat(-channel) : null;
    }

    private boolean isChannel(long dialogId) {
        final TLRPC.Chat chat = chatOf(dialogId);
        return ChatObject.isChannelAndNotMegaGroup(chat) && !ChatObject.isKickedFromChat(chat)
            && MessagesController.getInstance(account).getRestrictionReason(chat.restriction_reason) == null
            && !MusicController.getInstance(account).isArchived(dialogId) && !MusicWave.getInstance(account).isExcluded(dialogId);
    }

    /** At once when the wave waits for the first song. */
    private void tell() {
        AndroidUtilities.cancelRunOnUIThread(tell);
        AndroidUtilities.runOnUIThread(tell, MusicWave.getInstance(account).isStarting() ? 0 : TELL_DELAY);
    }

    private void tellNow() {
        MusicWave.getInstance(account).onAroundChanged();
    }

    private void lookAround(int current) {
        final WaveAround.Post own = seed.place != 0 && seed.post > 0 && isChannel(seed.place) ? new WaveAround.Post(seed.place, seed.post) : null;
        final ArrayDeque<WaveAround.Post> left = new ArrayDeque<>(WaveAround.choose(own, posts, WaveWeights.CURRENT.aroundChannels));
        if (left.size() >= FEW || seed.artist == null) {
            askPosts(current, left);
            return;
        }
        final TLRPC.TL_contacts_search req = new TLRPC.TL_contacts_search();
        req.q = seed.artist;
        req.limit = 20;
        send(current, req, response -> {
            final ArrayDeque<Long> named = new ArrayDeque<>();
            if (response instanceof TLRPC.TL_contacts_found) {
                final TLRPC.TL_contacts_found res = (TLRPC.TL_contacts_found) response;
                MusicController.getInstance(account).putPeers(res.users, res.chats);
                for (TLRPC.Chat chat : res.chats) {
                    if (named.size() < FEW && isChannel(-chat.id) && !TextUtils.isEmpty(ChatObject.getPublicUsername(chat))) {
                        named.add(-chat.id);
                    }
                }
            }
            askNamed(current, named, left);
        });
    }

    /** Songs of the artist in the channels that are called like the artist. */
    private void askNamed(int current, ArrayDeque<Long> named, ArrayDeque<WaveAround.Post> left) {
        final Long channel = named.poll();
        if (channel == null) {
            final WaveAround.Post own = left.isEmpty() || left.peek().channel != seed.place ? null : left.peek();
            askPosts(current, new ArrayDeque<>(WaveAround.choose(own, posts, WaveWeights.CURRENT.aroundChannels)));
            return;
        }
        send(current, search(channel, seed.artist, 0), response -> {
            if (addSongs(tracksOf(response))) {
                tell();
            }
            askNamed(current, named, left);
        });
    }

    private void askPosts(int current, ArrayDeque<WaveAround.Post> left) {
        final WaveAround.Post post = left.poll();
        if (post == null) {
            return;
        }
        send(current, search(post.channel, "", post.id), response -> {
            boolean fresh = false;
            for (MessageObject track : tracksOf(response)) {
                if (isPlayable(track)) {
                    tracks.add(track); // a song that is here already is told from another place now
                    fresh = true;
                }
            }
            if (fresh) {
                places.add(post.channel);
                tell();
            }
            askPosts(current, left);
        });
    }

    /** @param around the post to take music on both sides of, 0 for the latest */
    private TLRPC.TL_messages_search search(long channel, String query, int around) {
        final TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
        req.peer = MessagesController.getInputPeer(chatOf(channel));
        req.q = query;
        req.filter = new TLRPC.TL_inputMessagesFilterMusic();
        req.saved_reaction = null; // not a search by tags of the saved messages
        req.limit = WaveWeights.CURRENT.aroundPosts * 2 + 1;
        if (around != 0) {
            req.offset_id = around;
            req.add_offset = -WaveWeights.CURRENT.aroundPosts - 1;
        }
        return req;
    }

    private ArrayList<MessageObject> tracksOf(TLObject response) {
        if (!(response instanceof TLRPC.messages_Messages)) {
            return new ArrayList<>();
        }
        final TLRPC.messages_Messages res = (TLRPC.messages_Messages) response;
        MusicController.getInstance(account).putPeers(res.users, res.chats);
        return MusicController.getInstance(account).toTracks(res.messages);
    }

    /** One request at a time. After a refusal to answer so often nothing more is asked for. */
    private void send(int current, TLObject request, Utilities.Callback<TLObject> answer) {
        AndroidUtilities.runOnUIThread(() -> {
            if (current != token) {
                return;
            }
            ConnectionsManager.getInstance(account).sendRequest(request, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (current == token && (error == null || error.code != 420)) {
                    answer.run(response);
                }
            }), ConnectionsManager.RequestFlagDoNotWaitFloodWait);
        }, DELAY);
    }
}
