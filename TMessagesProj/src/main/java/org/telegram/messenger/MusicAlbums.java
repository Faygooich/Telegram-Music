package org.telegram.messenger;

import android.util.LongSparseArray;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_forum;
import org.telegram.tgnet.tl.TL_update;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;

/**
 * Musigram: artists the user makes. An artist is a group with topics, an album is a topic of it, and the cover of the album is
 * the first picture in the topic. The tracks are the usual ones of {@link MusicController}: a message knows its topic.
 */
public class MusicAlbums extends BaseController {

    /** The topic every group has: tracks in it belong to no album. */
    public static final int NO_ALBUM = 1;

    private static final int PAGE = 100;
    private static final int MAX_PAGES = 50;

    public static class Album {
        public final long dialogId;
        public final int id;
        public String title;
        /** The message with the first picture of the topic, null when there is none. */
        MessageObject cover;

        Album(long dialogId, int id, String title, MessageObject cover) {
            this.dialogId = dialogId;
            this.id = id;
            this.title = title == null ? "" : title;
            this.cover = cover;
        }

        public TLRPC.Photo photo() {
            return cover == null ? null : photoOf(cover.messageOwner);
        }

        /** What a picture is loaded for: its reference is refreshed by the message. */
        public MessageObject coverMessage() {
            return cover;
        }
    }

    private final MusicController music;
    private final MusicDatabase database;
    /** Albums of the artists that have been asked for, the latest first. */
    private final LongSparseArray<ArrayList<Album>> albums = new LongSparseArray<>();
    private final LongSparseArray<ArrayList<Utilities.Callback<Boolean>>> loading = new LongSparseArray<>();
    /** Counts the changes made here: an answer that was asked for before one of them may be older than it. */
    private int version;
    /** Changes when the account logs out. */
    private int generation;

    MusicAlbums(int account, MusicController music, MusicDatabase database) {
        super(account);
        this.music = music;
        this.database = database;
    }

    void restore() {
        final int current = generation;
        database.loadAlbums(saved -> {
            if (current != generation) {
                return;
            }
            for (Album album : saved) {
                if (loaded.contains(album.dialogId) || getAlbum(album.dialogId, album.id) != null) {
                    continue; // the server was faster
                }
                ArrayList<Album> list = albums.get(album.dialogId);
                if (list == null) {
                    albums.put(album.dialogId, list = new ArrayList<>());
                }
                list.add(album);
            }
            for (int i = 0; i < albums.size(); i++) {
                sort(albums.valueAt(i));
            }
            if (!saved.isEmpty()) {
                music.notifyChanged();
            }
        });
    }

    /** Artists whose albums came from the server since the start. */
    private final HashSet<Long> loaded = new HashSet<>();

    void cleanup() {
        generation++;
        albums.clear();
        loading.clear();
        loaded.clear();
    }

    /** The artist is gone. */
    void forget(long dialogId) {
        version++;
        albums.remove(dialogId);
        loaded.remove(dialogId);
        database.saveAlbums(dialogId, new ArrayList<>());
    }

    private void changed(long dialogId) {
        version++;
        store(dialogId);
    }

    private void store(long dialogId) {
        final ArrayList<Album> list = albums.get(dialogId);
        if (list != null) {
            sort(list);
        }
        database.saveAlbums(dialogId, getAlbums(dialogId));
        music.notifyChanged();
    }

    private static void sort(ArrayList<Album> list) {
        Collections.sort(list, (a, b) -> Integer.compare(b.id, a.id));
    }

    /* what is known */

    /** Whether the albums of the artist have ever been loaded: before that an empty list means nothing. */
    public boolean isKnown(long dialogId) {
        return albums.get(dialogId) != null;
    }

    public ArrayList<Album> getAlbums(long dialogId) {
        final ArrayList<Album> list = albums.get(dialogId);
        return list == null ? new ArrayList<>() : new ArrayList<>(list);
    }

    public Album getAlbum(long dialogId, int id) {
        final ArrayList<Album> list = id == NO_ALBUM ? null : albums.get(dialogId);
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).id == id) {
                    return list.get(i);
                }
            }
        }
        return null;
    }

    private int topicOf(MessageObject track) {
        return (int) MessageObject.getTopicId(currentAccount, track.messageOwner, true);
    }

    /** The album of a track, null when it is in none. */
    public Album albumOf(MessageObject track) {
        if (track == null || track.getId() <= 0 || albums.get(track.getDialogId()) == null) {
            return null;
        }
        return getAlbum(track.getDialogId(), topicOf(track));
    }

    /** Tracks of an album in the order they were added; those of no album for {@link #NO_ALBUM}. */
    public ArrayList<MessageObject> getTracks(long dialogId, int id) {
        final ArrayList<MessageObject> result = new ArrayList<>();
        final MusicController.Source source = music.getSource(dialogId);
        if (source == null) {
            return result;
        }
        for (int i = source.tracks.size() - 1; i >= 0; i--) {
            final MessageObject track = source.tracks.get(i);
            final Album album = albumOf(track);
            if ((album == null ? NO_ALBUM : album.id) == id) {
                result.add(track);
            }
        }
        // by the number of the post: tracks sent at once have the same date
        Collections.sort(result, (a, b) -> Integer.compare(a.getId(), b.getId()));
        return result;
    }

    /** Everything of an artist, album by album, then what is in no album. */
    public ArrayList<MessageObject> getAllTracks(long dialogId) {
        final ArrayList<MessageObject> result = new ArrayList<>();
        for (Album album : getAlbums(dialogId)) {
            result.addAll(getTracks(dialogId, album.id));
        }
        result.addAll(getTracks(dialogId, NO_ALBUM));
        return result;
    }

    public static String key(int account, long dialogId, int id) {
        return "album" + account + "_" + dialogId + "_" + id;
    }

    /* loading */

    /** Asks for the albums and their covers. */
    public void load(long dialogId, Utilities.Callback<Boolean> done) {
        ArrayList<Utilities.Callback<Boolean>> waiting = loading.get(dialogId);
        if (waiting != null) {
            waiting.add(done);
            return;
        }
        loading.put(dialogId, waiting = new ArrayList<>());
        waiting.add(done);
        loadNow(dialogId);
    }

    private void loadNow(long dialogId) {
        final int before = version, current = generation;
        loadTopics(dialogId, new TL_forum.TL_messages_getForumTopics(), new HashMap<>(), 0, topics -> {
            if (current != generation) {
                return;
            }
            if (topics == null) {
                finishLoading(dialogId, false);
                return;
            }
            loadCovers(dialogId, 0, new HashMap<>(), 0, covers -> {
                if (current != generation) {
                    return;
                }
                if (before != version) {
                    loadNow(dialogId); // changed meanwhile
                    return;
                }
                if (covers == null) {
                    finishLoading(dialogId, false);
                    return;
                }
                final ArrayList<Album> list = new ArrayList<>();
                for (int id : topics.keySet()) {
                    final TLRPC.Message cover = covers.get(id);
                    final Album old = getAlbum(dialogId, id);
                    final MessageObject message = cover == null ? null
                        : old != null && old.photo() != null && old.cover.getId() == cover.id && old.photo().id == photoOf(cover).id ? old.cover : wrap(cover);
                    list.add(new Album(dialogId, id, topics.get(id), message));
                }
                albums.put(dialogId, list);
                loaded.add(dialogId);
                store(dialogId);
                finishLoading(dialogId, true);
            });
        });
    }

    private void finishLoading(long dialogId, boolean success) {
        final ArrayList<Utilities.Callback<Boolean>> waiting = loading.get(dialogId);
        loading.remove(dialogId);
        if (waiting != null) {
            for (Utilities.Callback<Boolean> done : waiting) {
                done.run(success);
            }
        }
    }

    private void loadTopics(long dialogId, TL_forum.TL_messages_getForumTopics req, HashMap<Integer, String> result, int page, Utilities.Callback<HashMap<Integer, String>> done) {
        req.peer = getMessagesController().getInputPeer(dialogId);
        req.limit = PAGE;
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (!(response instanceof TLRPC.TL_messages_forumTopics)) {
                done.run(null);
                return;
            }
            final TLRPC.TL_messages_forumTopics res = (TLRPC.TL_messages_forumTopics) response;
            music.putPeers(res.users, res.chats);
            boolean news = false;
            for (TLRPC.TL_forumTopic topic : res.topics) {
                if (topic.id != NO_ALBUM && !(topic instanceof TLRPC.TL_forumTopicDeleted)) {
                    news |= result.put(topic.id, topic.title) == null;
                }
            }
            if (!news || res.topics.size() >= res.count || page + 1 >= MAX_PAGES) {
                done.run(result);
                return;
            }
            final TLRPC.TL_forumTopic last = res.topics.get(res.topics.size() - 1);
            final TL_forum.TL_messages_getForumTopics next = new TL_forum.TL_messages_getForumTopics();
            next.offset_topic = last.id;
            next.offset_id = last.top_message;
            next.offset_date = last.date;
            if (!res.order_by_create_date) {
                for (TLRPC.Message message : res.messages) {
                    if (message.id == last.top_message) {
                        next.offset_date = message.date;
                    }
                }
            }
            loadTopics(dialogId, next, result, page + 1, done);
        }));
    }

    /** All pictures of the group are looked through at once, not topic by topic: the first one of each is its cover. */
    private void loadCovers(long dialogId, int offsetId, HashMap<Integer, TLRPC.Message> result, int page, Utilities.Callback<HashMap<Integer, TLRPC.Message>> done) {
        final TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
        req.peer = getMessagesController().getInputPeer(dialogId);
        req.q = "";
        req.filter = new TLRPC.TL_inputMessagesFilterPhotos();
        req.offset_id = offsetId;
        req.saved_reaction = null;
        req.limit = PAGE;
        getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (!(response instanceof TLRPC.messages_Messages)) {
                done.run(null);
                return;
            }
            final TLRPC.messages_Messages res = (TLRPC.messages_Messages) response;
            music.putPeers(res.users, res.chats);
            for (TLRPC.Message message : res.messages) {
                if (photoOf(message) == null) {
                    continue;
                }
                final int topic = (int) MessageObject.getTopicId(currentAccount, message, true);
                final TLRPC.Message known = result.get(topic);
                if (known == null || message.id < known.id) {
                    result.put(topic, message);
                }
            }
            if (res.messages.size() < PAGE || page + 1 >= MAX_PAGES) {
                done.run(result);
            } else {
                loadCovers(dialogId, res.messages.get(res.messages.size() - 1).id, result, page + 1, done);
            }
        }));
    }

    /** All tracks of an artist: an album is shown whole or not at all. */
    public void loadTracks(long dialogId, Utilities.Callback<Boolean> done) {
        loadTracks(dialogId, 0, 0, done);
    }

    private void loadTracks(long dialogId, int offsetId, int page, Utilities.Callback<Boolean> done) {
        final int current = generation;
        music.loadTracks(dialogId, offsetId, (tracks, hasMore, total) -> {
            if (current != generation) {
                return;
            }
            if (tracks == null) {
                done.run(false);
            } else if (!hasMore || tracks.isEmpty() || page + 1 >= MAX_PAGES) {
                done.run(true);
            } else {
                loadTracks(dialogId, tracks.get(tracks.size() - 1).getId(), page + 1, done);
            }
        });
    }

    /* messages */

    static TLRPC.Photo photoOf(TLRPC.Message message) {
        return message != null && message.media instanceof TLRPC.TL_messageMediaPhoto && message.media.photo instanceof TLRPC.TL_photo ? message.media.photo : null;
    }

    private MessageObject wrap(TLRPC.Message message) {
        message.dialog_id = MessageObject.getPeerId(message.peer_id);
        return new MessageObject(currentAccount, message, false, false);
    }

    /** What the answer to a request brings. To be called before the updates are processed: they are taken out of the list then. */
    static ArrayList<TLRPC.Message> messagesOf(TLObject response) {
        final ArrayList<TLRPC.Message> result = new ArrayList<>();
        if (response instanceof TLRPC.Updates) {
            for (TLRPC.Update update : ((TLRPC.Updates) response).updates) {
                if (update instanceof TL_update.TL_updateNewMessage) {
                    result.add(((TL_update.TL_updateNewMessage) update).message); // the saved messages
                } else if (update instanceof TL_update.TL_updateNewChannelMessage) {
                    result.add(((TL_update.TL_updateNewChannelMessage) update).message);
                } else if (update instanceof TL_update.TL_updateEditChannelMessage) {
                    result.add(((TL_update.TL_updateEditChannelMessage) update).message);
                }
            }
        }
        return result;
    }

    static TLRPC.InputReplyTo inTopic(int id) {
        final TLRPC.TL_inputReplyToMessage reply = new TLRPC.TL_inputReplyToMessage();
        reply.reply_to_msg_id = id;
        reply.top_msg_id = id;
        reply.flags |= 1;
        return reply;
    }

    /** Sends a request that changes the group; the callback gets the messages of the answer, or null and the error. */
    private void change(TLObject req, Utilities.Callback2<ArrayList<TLRPC.Message>, String> done) {
        final int current = generation;
        getConnectionsManager().sendRequest(req, (response, error) -> {
            final ArrayList<TLRPC.Message> messages = messagesOf(response);
            if (response instanceof TLRPC.Updates) {
                getMessagesController().processUpdates((TLRPC.Updates) response, false);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (current == generation) {
                    done.run(error == null ? messages : null, error == null ? null : error.text);
                }
            });
        }, ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    /* albums made by hand */

    /** @param done gets the album, null when it was not made, and whether the cover is in its place */
    public void create(long dialogId, String title, File cover, Utilities.Callback2<Album, Boolean> done) {
        final TL_forum.TL_messages_createForumTopic req = new TL_forum.TL_messages_createForumTopic();
        req.peer = getMessagesController().getInputPeer(dialogId);
        req.title = title;
        req.icon_color = 0xFB6F5F; // one of the few colors the server takes, the closest to the one of the app
        req.flags |= 1;
        req.random_id = Utilities.random.nextLong();
        change(req, (messages, error) -> {
            int id = 0;
            if (messages != null) {
                for (TLRPC.Message message : messages) {
                    if (message.action instanceof TLRPC.TL_messageActionTopicCreate) {
                        id = message.id;
                    }
                }
            }
            if (id == 0) {
                done.run(null, false);
                return;
            }
            final Album album = new Album(dialogId, id, title, null);
            ArrayList<Album> list = albums.get(dialogId);
            if (list == null) {
                albums.put(dialogId, list = new ArrayList<>());
            }
            if (getAlbum(dialogId, id) == null) {
                list.add(album);
            }
            changed(dialogId);
            if (cover == null) {
                done.run(album, true);
            } else {
                setCover(album, cover, success -> done.run(album, success));
            }
        });
    }

    /** The album itself may have been replaced by a newer copy since the caller took it. */
    private Album fresh(Album album) {
        final Album known = getAlbum(album.dialogId, album.id);
        return known == null ? album : known;
    }

    public void rename(Album album, String title, Utilities.Callback<Boolean> done) {
        final TL_forum.TL_messages_editForumTopic req = new TL_forum.TL_messages_editForumTopic();
        req.peer = getMessagesController().getInputPeer(album.dialogId);
        req.topic_id = album.id;
        req.title = title;
        change(req, (messages, error) -> {
            final boolean success = messages != null || "TOPIC_NOT_MODIFIED".equals(error);
            if (success) {
                fresh(album).title = title;
                changed(album.dialogId);
            }
            done.run(success);
        });
    }

    /**
     * Puts a picture to the album. The one that is there already is changed inside its own message: a new message would come
     * after it and would not be the first picture.
     */
    public void setCover(Album album, File file, Utilities.Callback<Boolean> done) {
        final int current = generation;
        getFileLoader().uploadFile(file.getAbsolutePath(), uploaded -> {
            if (current != generation) {
                return;
            }
            if (uploaded == null) {
                done.run(false);
                return;
            }
            final TLRPC.TL_inputMediaUploadedPhoto media = new TLRPC.TL_inputMediaUploadedPhoto();
            media.file = uploaded;
            sendCover(album, media, success -> {
                if (success) {
                    file.delete();
                }
                done.run(success);
            });
        });
    }

    private void sendCover(Album album, TLRPC.InputMedia media, Utilities.Callback<Boolean> done) {
        final MessageObject old = fresh(album).cover;
        final TLObject request;
        if (old == null) {
            final TLRPC.TL_messages_sendMedia req = new TLRPC.TL_messages_sendMedia();
            req.peer = getMessagesController().getInputPeer(album.dialogId);
            req.silent = true;
            req.random_id = Utilities.random.nextLong();
            req.message = "";
            req.media = media;
            req.reply_to = inTopic(album.id);
            req.flags |= 1;
            request = req;
        } else {
            final TLRPC.TL_messages_editMessage req = new TLRPC.TL_messages_editMessage();
            req.peer = getMessagesController().getInputPeer(album.dialogId);
            req.id = old.getId();
            req.media = media;
            req.flags |= 1 << 14;
            request = req;
        }
        change(request, (messages, error) -> {
            if (messages == null) {
                if (old != null && "MESSAGE_ID_INVALID".equals(error)) {
                    // deleted in another app
                    fresh(album).cover = null;
                    sendCover(album, media, done);
                } else {
                    done.run("MESSAGE_NOT_MODIFIED".equals(error));
                }
                return;
            }
            for (TLRPC.Message message : messages) {
                if (photoOf(message) != null) {
                    fresh(album).cover = wrap(message);
                }
            }
            changed(album.dialogId);
            done.run(true);
        });
    }

    /** Takes the picture out of the topic; when there are others, the next one is the cover. */
    public void removeCover(Album album, Utilities.Callback<Boolean> done) {
        final MessageObject cover = fresh(album).cover;
        if (cover == null) {
            done.run(true);
            return;
        }
        deleteMessage(album.dialogId, cover.getId(), success -> {
            if (success) {
                fresh(album).cover = null;
                changed(album.dialogId);
                load(album.dialogId, ok -> {});
            }
            done.run(success);
        });
    }

    private void deleteMessage(long dialogId, int id, Utilities.Callback<Boolean> done) {
        final int current = generation;
        final TLRPC.TL_channels_deleteMessages req = new TLRPC.TL_channels_deleteMessages();
        req.channel = getMessagesController().getInputChannel(-dialogId);
        req.id.add(id);
        getConnectionsManager().sendRequest(req, (response, error) -> {
            if (response instanceof TLRPC.TL_messages_affectedMessages) {
                final TLRPC.TL_messages_affectedMessages res = (TLRPC.TL_messages_affectedMessages) response;
                getMessagesController().processNewChannelDifferenceParams(res.pts, res.pts_count, -dialogId);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (current == generation) {
                    done.run(error == null);
                }
            });
        });
    }

    /** Takes a track out of the group of its artist. */
    public void removeTrack(MessageObject track, Utilities.Callback<Boolean> done) {
        deleteMessage(track.getDialogId(), track.getId(), success -> {
            if (success) {
                music.forgetTracks(other -> other.getDialogId() == track.getDialogId() && other.getId() == track.getId());
            }
            done.run(success);
        });
    }

    /** Deletes the topic with all its tracks. */
    public void delete(Album album, Utilities.Callback<Boolean> done) {
        final int current = generation;
        final TL_forum.TL_messages_deleteTopicHistory req = new TL_forum.TL_messages_deleteTopicHistory();
        req.peer = getMessagesController().getInputPeer(album.dialogId);
        req.top_msg_id = album.id;
        getConnectionsManager().sendRequest(req, (response, error) -> {
            final TLRPC.TL_messages_affectedHistory res = response instanceof TLRPC.TL_messages_affectedHistory ? (TLRPC.TL_messages_affectedHistory) response : null;
            if (res != null) {
                getMessagesController().processNewChannelDifferenceParams(res.pts, res.pts_count, -album.dialogId);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (current != generation) {
                    return;
                }
                if (error != null) {
                    done.run(false);
                } else if (res != null && res.offset > 0) {
                    delete(album, done); // a long one goes by parts
                } else {
                    // while the album is known: that is how its tracks are told
                    music.forgetTracks(track -> track.getDialogId() == album.dialogId && topicOf(track) == album.id);
                    final ArrayList<Album> list = albums.get(album.dialogId);
                    if (list != null) {
                        list.remove(fresh(album));
                    }
                    changed(album.dialogId);
                    done.run(true);
                }
            });
        }, ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    /**
     * Adds tracks one after another, for them to stand in this order.
     *
     * @param id the album, {@link #NO_ALBUM} for none or for a playlist
     * @param done gets the ones that were not taken
     */
    public void addTracks(ArrayList<MessageObject> tracks, long dialogId, int id, Utilities.Callback<ArrayList<MessageObject>> done) {
        addTracks(new ArrayList<>(tracks), 0, dialogId, id, new ArrayList<>(), done);
    }

    private void addTracks(ArrayList<MessageObject> tracks, int index, long dialogId, int id, ArrayList<MessageObject> failed, Utilities.Callback<ArrayList<MessageObject>> done) {
        if (index >= tracks.size()) {
            done.run(failed);
            return;
        }
        music.addToPlaylist(tracks.get(index), dialogId, id, success -> AndroidUtilities.runOnUIThread(() -> {
            if (!success) {
                failed.add(tracks.get(index));
            }
            addTracks(tracks, index + 1, dialogId, id, failed, done);
        }));
    }
}
