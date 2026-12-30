package org.telegram.messenger;

import java.io.File;
import java.util.ArrayList;

/** Musigram: the folders of the app with the files loaded from Telegram. */
public final class MusicStorage {

    private MusicStorage() {}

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
