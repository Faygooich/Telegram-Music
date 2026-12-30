package org.telegram.ui.Music;

import android.net.Uri;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicSong;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.audioinfo.AudioInfo;
import org.telegram.tgnet.TLRPC;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Musigram: the words of a song. Words with the time of every line come from LRCLIB (lrclib.net), which is asked for the
 * artist and the title only when the words are opened. Without them the words are taken from the tags of the file.
 */
final class MusicLyrics {

    static final class Result {
        /** Lines with their times, or null. */
        List<LyricsText.Line> lines;
        /** Words without times, or null. */
        String plain;
        boolean fromFile, instrumental, failed, loading;

        boolean isEmpty() {
            return lines == null && plain == null;
        }
    }

    /** What LRCLIB knows about a song; all empty when it knows nothing. */
    private static final class Found {
        String synced, plain;
        boolean instrumental;

        boolean isEmpty() {
            return synced == null && plain == null && !instrumental;
        }
    }

    private static final String API = "https://lrclib.net/api/search";
    /** Seconds by which the release on LRCLIB may differ for its times to fit this file. */
    private static final int TOLERANCE = 3;

    private static final DispatchQueue files = new DispatchQueue("musicLyricsFile");
    private static final DispatchQueue network = new DispatchQueue("musicLyrics");
    private static final LruCache<String, Found> known = new LruCache<>(100);

    private MusicLyrics() {}

    /**
     * {@code callback} runs on the UI thread, maybe twice: with the words of the file while LRCLIB is still asked (the
     * result is {@link Result#loading}), then with the final answer.
     */
    static void load(MessageObject track, Utilities.Callback<Result> callback) {
        final TLRPC.Document document = track.getDocument();
        final String id = document == null ? null : document.access_hash != 0 ? Long.toString(document.id) : "local" + (track.messageOwner.attachPath + document.size).hashCode();
        final MusicSong song = MusicSong.of(track);
        final String artist = track.getMusicAuthor(false), title = track.getMusicTitle(false);
        final double duration = track.getDuration();
        files.postRunnable(() -> {
            final String tag = readTag(track);
            final List<LyricsText.Line> tagLines = LyricsText.parse(tag);
            if (tagLines != null) {
                final Result result = new Result();
                result.lines = tagLines;
                result.fromFile = true;
                AndroidUtilities.runOnUIThread(() -> callback.run(result));
                return;
            }
            if (tag != null) {
                final Result early = new Result();
                early.plain = tag;
                early.fromFile = true;
                early.loading = true;
                AndroidUtilities.runOnUIThread(() -> callback.run(early));
            }
            network.postRunnable(() -> {
                Found found = null;
                boolean failed = false;
                try {
                    found = find(id, song, artist, title, duration);
                } catch (Exception e) {
                    failed = true;
                    FileLog.e(e, false);
                }
                final Result result = new Result();
                result.failed = failed;
                if (found != null) {
                    result.lines = LyricsText.parse(found.synced);
                }
                if (result.lines == null) {
                    if (tag != null) {
                        result.plain = tag;
                        result.fromFile = true;
                    } else if (found != null) {
                        result.plain = found.plain;
                        result.instrumental = found.instrumental;
                    }
                }
                AndroidUtilities.runOnUIThread(() -> callback.run(result));
            });
        });
    }

    /** The words inside the file, if it is on the phone. */
    private static String readTag(MessageObject track) {
        try {
            if (!TrackDownload.isReady(track)) {
                return null;
            }
            final AudioInfo info = AudioInfo.getAudioInfo(TrackDownload.fileOf(track));
            final String words = info == null ? null : info.getLyrics();
            if (words == null) {
                return null;
            }
            // tags may end with a zero and have old line ends
            final String clean = words.replace("\u0000", "").replace("\r\n", "\n").replace('\r', '\n').trim();
            return clean.isEmpty() ? null : clean;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    private static Found find(String id, MusicSong song, String artist, String title, double duration) throws Exception {
        Found found = id == null ? null : known.get(id);
        if (found != null) {
            return found;
        }
        final File file = id == null ? null : new File(new File(ApplicationLoader.applicationContext.getCacheDir(), "musigram_lyrics"), id + ".json");
        if (file != null && file.isFile()) {
            try (InputStream stream = new FileInputStream(file)) {
                final JSONObject json = new JSONObject(read(stream));
                found = new Found();
                found.synced = string(json, "syncedLyrics");
                found.plain = string(json, "plainLyrics");
                found.instrumental = json.optBoolean("instrumental");
                known.put(id, found);
                return found;
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        found = new Found();
        // first without what people add to the names, then as they are written
        if (song.key != null) {
            final String[] parts = song.key.split("\n", 2);
            found = search(parts[0], parts[1], duration);
        }
        if (found.isEmpty() && artist != null && !artist.isEmpty() && title != null && !title.isEmpty()) {
            found = search(artist, title, duration);
        }
        if (id != null) {
            known.put(id, found);
            // nothing is not kept on the disk: the words may be added later
            if (!found.isEmpty()) {
                try {
                    file.getParentFile().mkdirs();
                    final JSONObject json = new JSONObject();
                    json.put("syncedLyrics", found.synced);
                    json.put("plainLyrics", found.plain);
                    json.put("instrumental", found.instrumental);
                    try (FileOutputStream stream = new FileOutputStream(file)) {
                        stream.write(json.toString().getBytes(StandardCharsets.UTF_8));
                    }
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
        }
        return found;
    }

    private static Found search(String artist, String title, double duration) throws Exception {
        final String url = API + "?track_name=" + Uri.encode(title) + "&artist_name=" + Uri.encode(artist);
        final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        final JSONArray list;
        try {
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(15_000);
            connection.setRequestProperty("User-Agent", "Musigram");
            if (connection.getResponseCode() != 200) {
                throw new IOException("LRCLIB answered " + connection.getResponseCode());
            }
            try (InputStream stream = connection.getInputStream()) {
                list = new JSONArray(read(stream));
            }
        } finally {
            connection.disconnect();
        }
        final Found found = new Found();
        String otherPlain = null;
        for (int i = 0; i < list.length(); i++) {
            final JSONObject item = list.getJSONObject(i);
            final boolean fits = duration <= 0 || Math.abs(item.optDouble("duration", 0) - duration) <= TOLERANCE;
            final String plain = string(item, "plainLyrics");
            if (!fits) {
                // words of another release are still the words, its times are not
                if (otherPlain == null) {
                    otherPlain = plain;
                }
                continue;
            }
            if (found.synced == null) {
                found.synced = string(item, "syncedLyrics");
            }
            if (found.plain == null) {
                found.plain = plain;
            }
            found.instrumental |= item.optBoolean("instrumental");
        }
        if (found.plain == null && !found.instrumental) {
            found.plain = otherPlain;
        }
        return found;
    }

    private static String string(JSONObject json, String name) {
        final String value = json.isNull(name) ? null : json.optString(name).trim();
        return value == null || value.isEmpty() ? null : value;
    }

    private static String read(InputStream stream) throws IOException {
        final ByteArrayOutputStream result = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int count;
        while ((count = stream.read(buffer)) != -1) {
            result.write(buffer, 0, count);
            if (result.size() > 4 * 1024 * 1024) {
                throw new IOException("too long");
            }
        }
        return new String(result.toByteArray(), StandardCharsets.UTF_8);
    }
}
