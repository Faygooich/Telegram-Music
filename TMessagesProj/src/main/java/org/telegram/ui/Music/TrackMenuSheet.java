package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicReserve;
import org.telegram.messenger.MusicSimilar;
import org.telegram.messenger.MusicWave;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

/** Musigram: the menu of a track, the same one everywhere. */
class TrackMenuSheet extends BottomSheet {

    private final LinearLayout layout;
    private MusicListView.SettingCell downloadCell;
    private TrackDownload download;

    TrackMenuSheet(BaseFragment fragment, MessageObject track) {
        this(fragment, track, null);
    }

    /** @param beforeLeave closes what is over the screen when a row opens another one */
    TrackMenuSheet(BaseFragment fragment, MessageObject track, Runnable beforeLeave) {
        super(fragment.getParentActivity(), false);
        fixNavigationBar(MusicUi.card());
        setBackgroundColor(MusicUi.card());
        final Context context = getContext();
        final TrackActions actions = new TrackActions(fragment, BulletinFactory.of(fragment));
        final MusicController music = MusicController.getInstance(fragment.getCurrentAccount());

        layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(0, dp(14), 0, dp(8));

        final LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(20), dp(2), dp(20), dp(12));
        final BackupImageView cover = new BackupImageView(context);
        MusicUi.setCover(cover, track, false, 48f);
        top.addView(cover, LayoutHelper.createLinear(48, 48));
        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView title = MusicUi.label(context, 17, true);
        title.setText(MusicUi.title(track));
        title.setTextColor(MusicUi.text());
        final TextView artist = MusicUi.label(context, 14, false);
        artist.setText(track.getDuration() > 0 ? MusicUi.artist(track) + ", " + MusicUi.time(track.getDuration()) : MusicUi.artist(track));
        artist.setTextColor(MusicUi.gray());
        texts.addView(title);
        texts.addView(artist, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));
        top.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 12, 0, 0, 0));
        layout.addView(top);
        final View line = new View(context);
        line.setBackgroundColor(MusicUi.line());
        layout.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));
        ((LinearLayout.LayoutParams) line.getLayoutParams()).bottomMargin = dp(6);

        final Runnable leave = () -> {
            if (beforeLeave != null) {
                beforeLeave.run();
            }
        };
        if (!MusicUi.isCurrent(track)) {
            row(R.drawable.musigram_next, R.string.MusigramPlayNext, () -> actions.queue(track, true));
            row(R.drawable.musigram_queue, R.string.MusigramPlayLast, () -> actions.queue(track, false));
        }
        if (TrackActions.isOnServer(track)) {
            final boolean liked = music.isLiked(track);
            row(liked ? R.drawable.musigram_heart_filled : R.drawable.musigram_heart, liked ? R.string.MusigramRemoveFromProfile : R.string.MusigramAddToProfile, () -> actions.toggleLike(track));
            if (!music.isFirstInProfile(track)) {
                row(R.drawable.musigram_pin, R.string.MusigramPin, () -> actions.pin(track));
            }
            row(R.drawable.musigram_add, R.string.MusigramToPlaylist, () -> actions.addToPlaylist(track));
            if (music.isOfOwnArtist(track)) {
                row(R.drawable.msg_delete, R.string.MusigramRemoveTrack, () -> actions.removeFromArtist(track));
            }
        }
        final MusicWave wave = MusicWave.getInstance(track.currentAccount);
        if (wave.canStartFromTrack(track)) {
            row(R.drawable.musigram_wave, R.string.MusigramWaveFromTrack, () -> actions.startWaveFrom(track, false));
        }
        if (wave.canStartFromArtist(track)) {
            row(R.drawable.musigram_wave, R.string.MusigramWaveFromArtist, () -> actions.startWaveFrom(track, true));
        }
        if (MusicWave.getInstance(track.currentAccount).isDisliked(track)) {
            row(R.drawable.musigram_wave, R.string.MusigramWaveOn, () -> actions.allowInWave(track));
        } else {
            row(R.drawable.musigram_dislike, R.string.MusigramWaveOff, () -> actions.dislike(track));
        }
        if (MusicSimilar.isSimilar(track) && !MusicWave.getInstance(track.currentAccount).isExcluded(track.getDialogId())) {
            row(R.drawable.musigram_close, R.string.MusigramWaveChannelOff, () -> actions.excludeChannel(track));
        }
        row(R.drawable.musigram_note, R.string.MusigramArtist, () -> {
            leave.run();
            actions.openArtist(track);
        });
        if (TrackActions.isOnServer(track)) {
            // the track that plays is loaded for playing: that is not to be cancelled here
            final boolean canCancel = !MusicUi.isCurrent(track);
            downloadCell = row(R.drawable.musigram_download, R.string.MusigramDownload, () -> {
                if (download.state() == TrackDownload.READY && !MusicReserve.has(track)) {
                    actions.removeDownload(track);
                } else if (download.state() == TrackDownload.LOADING && canCancel) {
                    actions.cancelDownload(track);
                } else {
                    actions.downloadOrTell(track);
                }
            });
            download = new TrackDownload(() -> updateDownload(track, canCancel));
            download.set(track);
            download.attach();
        }
        row(R.drawable.musigram_share, R.string.MusigramShare, () -> actions.share(track));
        if (TrackActions.canOpenInTelegram(track)) {
            row(R.drawable.musigram_external, R.string.MusigramOpenTelegram, () -> actions.openInTelegram(track));
        }

        final ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(layout);
        setCustomView(scroll);
    }

    private void updateDownload(MessageObject track, boolean canCancel) {
        if (download == null) {
            return;
        }
        if (MusicReserve.has(track)) {
            // the wave has loaded it for itself: the user may want to have it
            downloadCell.setText(getString(R.string.MusigramDownload));
        } else if (download.state() == TrackDownload.READY) {
            downloadCell.setText(getString(R.string.MusigramDownloaded));
        } else if (download.state() == TrackDownload.LOADING) {
            final int percent = Math.round(download.progress() * 100);
            downloadCell.setText(canCancel ? formatString(R.string.MusigramDownloadCancel, percent) : formatString(R.string.MusigramDownloadingPercent, percent));
        } else {
            downloadCell.setText(getString(R.string.MusigramDownload));
        }
    }

    @Override
    public void dismissInternal() {
        super.dismissInternal();
        if (download != null) {
            download.detach();
        }
    }

    private MusicListView.SettingCell row(int icon, int text, Runnable action) {
        final MusicListView.SettingCell cell = new MusicListView.SettingCell(getContext());
        cell.set(MusicListView.Item.setting(0, icon, getString(text), null, () -> {
            dismiss();
            action.run();
        }));
        cell.setIconColor(MusicUi.gray());
        cell.setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
        layout.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return cell;
    }
}
