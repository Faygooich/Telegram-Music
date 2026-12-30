package org.telegram.ui.Music;

import android.util.LongSparseArray;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.DownloadController;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;

import java.io.File;

/** Musigram: whether the file of a track is on the phone, followed while something on screen shows it. */
final class TrackDownload implements DownloadController.FileDownloadProgressListener {

    /** Nothing to tell: not known yet, or a track that lives only on this phone. */
    static final int NONE = 0;
    static final int MISSING = 1, LOADING = 2, READY = 3;

    private static final DispatchQueue queue = new DispatchQueue("musicFiles");
    /** The latest answers by document, so that a row that comes back on screen does not blink. */
    private static final LongSparseArray<Boolean> known = new LongSparseArray<>();

    private final Runnable onChange;
    private MessageObject track;
    private int state;
    private float progress;
    private boolean attached;
    private int token;

    private String observed;
    private int observedAccount, tag;

    TrackDownload(Runnable onChange) {
        this.onChange = onChange;
    }

    /* the file */

    static File fileOf(MessageObject track) {
        if (track.messageOwner.attachPath != null && !track.messageOwner.attachPath.isEmpty()) {
            final File local = new File(track.messageOwner.attachPath);
            if (local.exists()) {
                return local;
            }
        }
        return FileLoader.getInstance(track.currentAccount).getPathToMessage(track.messageOwner);
    }

    /** Reads the disk: not for the UI thread. */
    static boolean isReady(MessageObject track) {
        final File file = fileOf(track);
        return file != null && file.isFile() && (!TrackActions.isOnServer(track) || file.length() >= track.getSize());
    }

    /** Work with the files of the tracks, off the UI thread. */
    static void onFiles(Runnable work) {
        queue.postRunnable(work);
    }

    /** Tells on the UI thread whether the whole file is on the phone. */
    static void check(MessageObject track, Utilities.Callback<Boolean> callback) {
        queue.postRunnable(() -> {
            final boolean ready = isReady(track);
            AndroidUtilities.runOnUIThread(() -> {
                if (track.getDocument() != null) {
                    known.put(track.getDocument().id, ready);
                }
                callback.run(ready);
            });
        });
    }

    /* following it */

    void set(MessageObject track) {
        this.track = track;
        token++;
        final Boolean ready = isShown() ? known.get(track.getDocument().id) : null;
        state = NONE;
        progress = 0;
        if (ready != null) {
            state = ready ? READY : MISSING;
        }
        onChange.run();
        if (attached) {
            observe();
            refresh();
        }
    }

    void attach() {
        if (!attached) {
            attached = true;
            observe();
            refresh();
        }
    }

    void detach() {
        attached = false;
        token++;
        stopObserving();
    }

    int state() {
        return state;
    }

    float progress() {
        return progress;
    }

    private boolean isShown() {
        return track != null && TrackActions.isOnServer(track);
    }

    private String name() {
        return FileLoader.getAttachFileName(track.getDocument());
    }

    void refresh() {
        if (!isShown()) {
            return;
        }
        final int current = ++token;
        check(track, ready -> {
            if (current != token) {
                return;
            }
            if (ready) {
                change(READY, 1);
            } else if (FileLoader.getInstance(track.currentAccount).isLoadingFile(name())) {
                final Float loaded = ImageLoader.getInstance().getFileProgress(name());
                change(LOADING, loaded == null ? 0 : loaded);
            } else {
                change(MISSING, 0);
            }
        });
    }

    private void change(int state, float progress) {
        if (this.state != state || this.progress != progress) {
            this.state = state;
            this.progress = progress;
            onChange.run();
        }
    }

    private void observe() {
        final String name = isShown() ? name() : null;
        if (name != null && name.equals(observed) && observedAccount == track.currentAccount) {
            return;
        }
        stopObserving();
        if (name != null) {
            observed = name;
            observedAccount = track.currentAccount;
            final DownloadController controller = DownloadController.getInstance(observedAccount);
            tag = controller.generateObserverTag();
            controller.addLoadingFileObserver(name, this);
        }
    }

    private void stopObserving() {
        if (observed != null) {
            DownloadController.getInstance(observedAccount).removeLoadingFileObserver(this);
            observed = null;
        }
    }

    @Override
    public void onSuccessDownload(String fileName) {
        if (fileName.equals(observed) && isShown()) {
            token++;
            known.put(track.getDocument().id, true);
            change(READY, 1);
        }
    }

    @Override
    public void onFailedDownload(String fileName, boolean canceled) {
        if (fileName.equals(observed)) {
            refresh();
        }
    }

    @Override
    public void onProgressDownload(String fileName, long downloadSize, long totalSize) {
        if (fileName.equals(observed) && state != READY) {
            token++; // a check that began earlier knows less
            change(LOADING, totalSize <= 0 ? 0 : Math.min(1f, downloadSize / (float) totalSize));
        }
    }

    @Override
    public void onProgressUpload(String fileName, long downloadSize, long totalSize, boolean isEncrypted) {}

    @Override
    public int getObserverTag() {
        return tag;
    }
}
