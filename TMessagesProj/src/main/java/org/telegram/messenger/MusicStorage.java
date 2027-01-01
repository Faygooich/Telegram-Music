package org.telegram.messenger;

import android.text.TextUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;

/** Musigram: the folders of the app with the files loaded from Telegram. */
public final class MusicStorage {

    private MusicStorage() {}

    public static File fileOf(MessageObject track) {
        if (!TextUtils.isEmpty(track.messageOwner.attachPath)) {
            final File local = new File(track.messageOwner.attachPath);
            if (local.exists()) {
                return local;
            }
        }
        return FileLoader.getInstance(track.currentAccount).getPathToMessage(track.messageOwner);
    }

    /** The whole file is on the phone. Reads the disk: not for the UI thread. */
    public static boolean isReady(MessageObject track) {
        final File file = fileOf(track);
        return file != null && file.isFile() && (track.getDocument() == null || track.getDocument().access_hash == 0 || file.length() >= track.getSize());
    }

    /** What is on the phone at this moment, to ask about thousands of tracks: the folder is read only once. */
    static final class Phone {
        /** By document, files named by their numbers. */
        private final HashMap<Long, File> files = new HashMap<>();
        /** Sizes of the files that are named by their songs. */
        private final HashSet<Long> named = new HashSet<>();

        Phone() {
            for (File file : filesOf(FileLoader.MEDIA_DIR_DOCUMENT)) {
                // "2_5301234567890.mp3", the first is the number of the server
                final String name = file.getName();
                final int dot = name.lastIndexOf('.');
                try {
                    files.put(Long.parseLong(name.substring(name.indexOf('_') + 1, dot < 0 ? name.length() : dot)), file);
                } catch (NumberFormatException e) {
                    named.add(file.length());
                }
            }
            for (File file : filesOf(FileLoader.MEDIA_DIR_FILES)) {
                named.add(file.length());
            }
        }

        private static File[] filesOf(int type) {
            final File directory = FileLoader.checkDirectory(type);
            final File[] result = directory == null ? null : directory.listFiles();
            return result == null ? new File[0] : result;
        }

        boolean has(MessageObject track) {
            final File file = track.getDocument() == null ? null : files.get(track.getDocument().id);
            if (file != null && file.length() > 0 && file.length() >= track.getSize()) {
                return true;
            }
            return (named.contains(track.getSize()) || !TextUtils.isEmpty(track.messageOwner.attachPath)) && isReady(track);
        }
    }

    /**
     * Files of a folder, only when it belongs to this app: on old Androids the folders are shared with the regular Telegram,
     * and its files are not ours to count or delete.
     */
    private static void addFiles(ArrayList<File> result, int type) {
        final File directory = FileLoader.checkDirectory(type);
        if (directory == null || !directory.getAbsolutePath().contains("/" + ApplicationLoader.applicationContext.getPackageName() + "/")
            || directory.equals(FileLoader.checkDirectory(FileLoader.MEDIA_DIR_CACHE))) {
            return;
        }
        final File[] files = directory.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isFile() && !file.getName().equals(".nomedia")) {
                result.add(file);
            }
        }
    }

    /** Everything loaded from Telegram, also the photos and videos the first versions loaded by themselves. Reads the disk. */
    public static ArrayList<File> loadedFiles() {
        final ArrayList<File> result = new ArrayList<>();
        addFiles(result, FileLoader.MEDIA_DIR_DOCUMENT);
        addFiles(result, FileLoader.MEDIA_DIR_FILES);
        addFiles(result, FileLoader.MEDIA_DIR_IMAGE);
        addFiles(result, FileLoader.MEDIA_DIR_VIDEO);
        addFiles(result, FileLoader.MEDIA_DIR_AUDIO);
        addFiles(result, FileLoader.MEDIA_DIR_STORIES);
        return result;
    }
}
