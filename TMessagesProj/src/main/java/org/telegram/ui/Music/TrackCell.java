package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;

/** Musigram: a track in a list. */
class TrackCell extends FrameLayout {

    private final BackupImageView cover;
    private final ImageView state, menu;
    private final TextView title, subtitle;
    private MessageObject track;
    private MusicUi.PlaceholderDrawable placeholder;
    private final DownloadBadge badge;
    private boolean coverInside;

    TrackCell(Context context) {
        super(context);
        cover = new BackupImageView(context);
        addView(cover, LayoutHelper.createFrame(44, 44, Gravity.LEFT | Gravity.CENTER_VERTICAL, 14, 0, 0, 0));
        state = MusicUi.icon(context, R.drawable.musigram_pause, 0xFFFFFFFF);
        state.setBackground(Theme.createRoundRectDrawable(dp(10), 0x73000000));
        addView(state, LayoutHelper.createFrame(44, 44, Gravity.LEFT | Gravity.CENTER_VERTICAL, 14, 0, 0, 0));

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        title = MusicUi.label(context, 16, true);
        subtitle = MusicUi.label(context, 14, false);
        texts.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        final LinearLayout line = new LinearLayout(context);
        line.setGravity(Gravity.CENTER_VERTICAL);
        badge = new DownloadBadge(context, this::onDownloaded);
        line.addView(badge, LayoutHelper.createLinear(14, 14, 0, 0, 5, 0));
        line.addView(subtitle, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        texts.addView(line, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));
        addView(texts, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.CENTER_VERTICAL, 70, 0, 50, 0));

        menu = MusicUi.button(context, R.drawable.musigram_more, R.string.MusigramTrackMenu, () -> {});
        addView(menu, LayoutHelper.createFrame(48, 56, Gravity.RIGHT | Gravity.CENTER_VERTICAL));
    }

    /**
     * @param note what stands under the title, null for the artist and the length
     * @param onHold what a long press does, null for the menu
     */
    void set(MessageObject track, CharSequence note, Runnable onPlay, Runnable onMenu, Runnable onHold) {
        this.track = track;
        title.setText(MusicUi.title(track));
        final String artist = MusicUi.artist(track);
        final double duration = track.getDuration();
        subtitle.setText(note != null ? note : duration > 0 ? artist + ", " + MusicUi.time(duration) : artist);
        subtitle.setTextColor(MusicUi.gray());
        MusicUi.tint(menu, MusicUi.gray());
        placeholder = MusicUi.setCover(cover, track, false, 44f);
        state.setBackground(Theme.createRoundRectDrawable((int) MusicUi.coverRadius(44), 0x73000000));
        coverInside = MusicCovers.find(track, false) != null;
        badge.setVisibility(TrackActions.isOnServer(track) ? VISIBLE : GONE);
        badge.set(track);
        setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
        setOnClickListener(v -> onPlay.run());
        setOnLongClickListener(v -> {
            (onHold != null ? onHold : onMenu).run();
            return true;
        });
        menu.setOnClickListener(v -> onMenu.run());
        updatePlaying();
    }

    /** @param checked whether the track has a tick, null for the usual button of the menu */
    void setChecked(Boolean checked) {
        menu.setImageResource(checked == null ? R.drawable.musigram_more : checked ? R.drawable.musigram_checked : R.drawable.musigram_unchecked);
        MusicUi.tint(menu, checked != null && checked ? MusicUi.accent() : MusicUi.gray());
        menu.setContentDescription(getString(checked == null ? R.string.MusigramTrackMenu : checked ? R.string.MusigramPicked : R.string.MusigramPick));
    }

    /** The file is on the phone: the cover inside it may be the first one the track has. */
    private void onDownloaded() {
        if (track == null || coverInside) {
            return;
        }
        final MessageObject shown = track;
        coverInside = true;
        MusicCovers.request(shown, () -> {
            if (track == shown) {
                placeholder = MusicUi.setCover(cover, shown, false, 44f);
                updatePlaying();
            }
        });
    }

    void updateDownload() {
        badge.refresh();
    }

    void updatePlaying() {
        if (track == null) {
            return;
        }
        final boolean current = MusicUi.isCurrent(track);
        title.setTextColor(current ? MusicUi.playingText() : MusicUi.text());
        state.setVisibility(current ? VISIBLE : GONE);
        placeholder.showIcon = !current;
        cover.invalidate();
        if (current) {
            state.setImageResource(MusicUi.isRunning() ? R.drawable.musigram_pause : R.drawable.musigram_play);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(56), MeasureSpec.EXACTLY));
    }
}
