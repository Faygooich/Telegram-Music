package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

/** Musigram: what else can be done with the track that plays: the sleep timer, the words, the download and sharing. */
@SuppressLint("ViewConstructor")
class TrackExtras extends LinearLayout {

    private int color, activeColor;
    private final ImageView timer, words, share;
    private final DownloadBadge download;

    /** @param onReady the whole file of the track is on the phone */
    TrackExtras(Context context, TrackActions actions, int color, int activeColor, int ripple, Runnable onWords, Runnable onReady) {
        super(context);
        timer = MusicUi.button(context, R.drawable.musigram_timer, R.string.MusigramSleep, () -> MusicProfileFragment.showSleepTimer(context));
        words = MusicUi.button(context, R.drawable.musigram_lyrics, R.string.MusigramLyrics, onWords);
        // the sign itself is the button: an arrow, then a ring, then a check
        download = new DownloadBadge(context, onReady);
        download.setPadding(dp(11), dp(11), dp(11), dp(11));
        download.setOnClickListener(v -> {
            final MessageObject track = MusicUi.playing();
            if (track != null && TrackActions.isOnServer(track)) {
                actions.downloadOrTell(track);
            }
        });
        share = MusicUi.button(context, R.drawable.musigram_share, R.string.MusigramShare, () -> {
            final MessageObject track = MusicUi.playing();
            if (track != null) {
                actions.share(track);
            }
        });
        for (View view : new View[]{timer, words, download, share}) {
            final FrameLayout cell = new FrameLayout(context);
            cell.addView(view, LayoutHelper.createFrame(48, 48, Gravity.CENTER));
            addView(cell, LayoutHelper.createLinear(0, 48, 1f));
        }
        setColors(color, activeColor, ripple);
    }

    /** @param activeColor of the signs that are on */
    void setColors(int color, int activeColor, int ripple) {
        this.color = color;
        this.activeColor = activeColor;
        MusicUi.tint(share, color);
        setWords(words.isSelected());
        updateTimer();
        for (View view : new View[]{timer, words, download, share}) {
            view.setBackground(Theme.createSelectorDrawable(ripple, 1));
        }
    }

    DownloadBadge getDownload() {
        return download;
    }

    void set(MessageObject track) {
        download.set(track);
    }

    void setWords(boolean shown) {
        words.setSelected(shown);
        MusicUi.tint(words, shown ? activeColor : color);
    }

    void updateTimer() {
        MusicUi.tint(timer, MusicController.getSleepMinutes() > 0 ? activeColor : color);
    }
}
