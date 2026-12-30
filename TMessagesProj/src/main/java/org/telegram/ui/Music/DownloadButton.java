package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.widget.ImageView;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;

/** Musigram: takes a whole playlist, artist or album to the phone. A cross while it is loading, a tick when all of it is there. */
@SuppressLint("ViewConstructor")
final class DownloadButton extends ImageView implements NotificationCenter.NotificationCenterDelegate {

    private final int account;
    private final long dialogId;
    private final int albumId;
    private final Runnable onChanged = this::update;

    DownloadButton(MusicFragment fragment, long dialogId, int albumId) {
        super(fragment.getParentActivity());
        this.account = fragment.getCurrentAccount();
        this.dialogId = dialogId;
        this.albumId = albumId;
        setScaleType(ScaleType.CENTER);
        setOnClickListener(v -> {
            if (PlaylistDownload.of(account, dialogId, albumId) == null && PlaylistDownload.isReady(account, dialogId, albumId)) {
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, getString(R.string.MusigramOnPhone)).show();
            } else {
                PlaylistDownload.toggle(account, dialogId, albumId);
            }
        });
        updateColors();
        update();
    }

    void updateColors() {
        MusicUi.tint(this, MusicUi.accent());
        setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(25), MusicUi.soft(), Theme.blendOver(MusicUi.soft(), 0x26FFFFFF)));
    }

    private void update() {
        final boolean downloading = PlaylistDownload.of(account, dialogId, albumId) != null;
        final boolean ready = !downloading && PlaylistDownload.isReady(account, dialogId, albumId);
        setImageResource(downloading ? R.drawable.musigram_close : ready ? R.drawable.musigram_check : R.drawable.musigram_download);
        setContentDescription(getString(downloading ? R.string.MusigramDownloadStop : ready ? R.string.MusigramOnPhone : R.string.MusigramDownloadAll));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        PlaylistDownload.addListener(onChanged);
        NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.fileLoaded);
        NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.musicLibraryUpdated);
        PlaylistDownload.look(account, dialogId, albumId, true);
        update();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        PlaylistDownload.removeListener(onChanged);
        NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.fileLoaded);
        NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.musicLibraryUpdated);
    }

    /** A track was loaded on its own, or tracks came and went. */
    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (PlaylistDownload.of(account, dialogId, albumId) == null) {
            PlaylistDownload.look(account, dialogId, albumId, true);
        }
    }
}
