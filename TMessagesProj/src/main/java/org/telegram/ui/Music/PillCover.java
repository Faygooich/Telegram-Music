package org.telegram.ui.Music;

import android.annotation.SuppressLint;
import android.content.Context;

import org.telegram.messenger.MessageObject;
import org.telegram.ui.Components.BackupImageView;

/** Musigram: the cover in a pill. When the file of its track comes to the phone, the cover inside that file is taken. */
@SuppressLint("ViewConstructor")
class PillCover extends BackupImageView {

    private final float size;
    private final TrackDownload download = new TrackDownload(this::onFileChanged);
    private MessageObject track;
    private boolean asked;

    /** @param size the side in dp */
    PillCover(Context context, float size) {
        super(context);
        this.size = size;
    }

    void set(MessageObject track) {
        this.track = track;
        asked = MusicCovers.find(track, false) != null;
        MusicUi.setPillCover(this, track, size);
        download.set(track);
    }

    private void onFileChanged() {
        if (track == null || asked || download.state() != TrackDownload.READY) {
            return;
        }
        asked = true;
        final MessageObject shown = track;
        MusicCovers.request(shown, () -> {
            if (track == shown) {
                MusicUi.setPillCover(this, shown, size);
            }
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        download.attach();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        download.detach();
    }
}
