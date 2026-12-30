package org.telegram.ui.Music;

import android.graphics.Bitmap;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.audioinfo.AudioInfo;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;

/**
 * Musigram: the covers that lie inside the audio files. They are the best ones there are: Telegram keeps a small copy, and
 * a search by the name may find another release or nothing. A cover is taken out once, when its file is on the phone.
 */
final class MusicCovers {

    private static final int LARGE = 1000, SMALL = 180;
    private static final long LIMIT = 80L * 1024 * 1024;

    private static final DispatchQueue queue = new DispatchQueue("musicCovers");
    /** Files with no picture inside. */
    private static final HashSet<String> empty = new HashSet<>();
    private static final HashMap<String, ArrayList<Runnable>> waiting = new HashMap<>();
    private static boolean trimmed;

    private MusicCovers() {}

    private static File directory() {
        return new File(ApplicationLoader.applicationContext.getCacheDir(), "musigram_covers");
    }

    private static String key(MessageObject track) {
        final TLRPC.Document document = track.getDocument();
        if (document == null) {
            return null;
        }
        if (document.access_hash != 0) {
            return Long.toString(document.id);
        }
        return "local" + (track.messageOwner.attachPath + document.size).hashCode();
    }

    private static File file(String key, boolean large) {
        return new File(directory(), key + (large ? "_l.jpg" : "_s.jpg"));
    }

    /** The cover taken out of the file before, or null. */
    static File find(MessageObject track, boolean large) {
        final String key = key(track);
        if (key == null || empty.contains(key)) {
            return null;
        }
        final File file = file(key, large);
        return file.exists() ? file : null;
    }

    /** Looks into the file of the track if it is on the phone; {@code found} runs on the UI thread when there is a cover. */
    static void request(MessageObject track, Runnable found) {
        final String key = key(track);
        if (key == null || empty.contains(key)) {
            return;
        }
        ArrayList<Runnable> list = waiting.get(key);
        if (list != null) {
            list.add(found);
            return;
        }
        waiting.put(key, list = new ArrayList<>());
        list.add(found);
        queue.postRunnable(() -> {
            final boolean ready = TrackDownload.isReady(track);
            final boolean has = ready && (file(key, true).exists() || extract(TrackDownload.fileOf(track), key));
            AndroidUtilities.runOnUIThread(() -> {
                final ArrayList<Runnable> callbacks = waiting.remove(key);
                if (has) {
                    for (Runnable callback : callbacks) {
                        callback.run();
                    }
                } else if (ready) {
                    empty.add(key);
                }
            });
        });
    }

    static File[] files() {
        final File[] files = directory().listFiles();
        return files == null ? new File[0] : files;
    }

    /** They come back by themselves when the tracks are shown again. */
    static void clear(Runnable done) {
        queue.postRunnable(() -> {
            for (File file : files()) {
                file.delete();
            }
            AndroidUtilities.runOnUIThread(done);
        });
    }

    private static boolean extract(File audio, String key) {
        trim();
        try {
            final AudioInfo info = AudioInfo.getAudioInfo(audio);
            final Bitmap cover = info == null ? null : info.getCover();
            if (cover == null || cover.getWidth() < 16 || cover.getHeight() < 16) {
                return false;
            }
            directory().mkdirs();
            save(cover, SMALL, file(key, false));
            save(cover, LARGE, file(key, true));
            return true;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    private static void save(Bitmap cover, int side, File to) throws Exception {
        final float scale = side / (float) Math.min(cover.getWidth(), cover.getHeight());
        final Bitmap bitmap = scale >= 1 ? cover : Bitmap.createScaledBitmap(cover, Math.round(cover.getWidth() * scale), Math.round(cover.getHeight() * scale), true);
        final File temp = new File(to.getPath() + ".tmp");
        try (FileOutputStream stream = new FileOutputStream(temp)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream);
        }
        if (!temp.renameTo(to)) {
            temp.delete();
            throw new java.io.IOException("cover not saved");
        }
    }

    /** Once per launch: the oldest covers go when there are too many. */
    private static void trim() {
        if (trimmed) {
            return;
        }
        trimmed = true;
        final File[] files = directory().listFiles();
        if (files == null) {
            return;
        }
        long total = 0;
        for (File file : files) {
            total += file.length();
        }
        if (total <= LIMIT) {
            return;
        }
        final HashMap<File, Long> dates = new HashMap<>();
        for (File file : files) {
            dates.put(file, file.lastModified());
        }
        Arrays.sort(files, (a, b) -> Long.compare(dates.get(a), dates.get(b)));
        for (int i = 0; i < files.length && total > LIMIT * 3 / 4; i++) {
            total -= files[i].length();
            files[i].delete();
        }
    }
}
