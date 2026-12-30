package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.formatString;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicAlbums;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/** Musigram: an album in the list of its artist. A tap on the cover plays it, a tap on the row opens it. */
class AlbumCell extends FrameLayout {

    private final int account;
    private final BackupImageView cover;
    private final View coverButton;
    private final ImageView state;
    private final TextView name, info;
    private MusicAlbums.Album album;
    private float touchX, touchY;

    AlbumCell(Context context, int account) {
        super(context);
        this.account = account;
        cover = new BackupImageView(context);
        addView(cover, LayoutHelper.createFrame(60, 60, Gravity.LEFT | Gravity.CENTER_VERTICAL, 11, 0, 0, 0));
        state = MusicUi.icon(context, R.drawable.musigram_play, MusicUi.onButton());
        state.setScaleType(ImageView.ScaleType.FIT_CENTER);
        state.setPadding(dp(5), dp(5), dp(5), dp(5));
        addView(state, LayoutHelper.createFrame(22, 22, Gravity.LEFT | Gravity.TOP, 53, 51, 0, 0));
        coverButton = new View(context);
        addView(coverButton, LayoutHelper.createFrame(80, 78, Gravity.LEFT | Gravity.TOP));

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        name = MusicUi.label(context, 16, true);
        info = MusicUi.label(context, 14, false);
        texts.addView(name, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        texts.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 5, 0, 0));
        addView(texts, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.CENTER_VERTICAL, 86, 0, 14, 0));
    }

    void set(MusicAlbums.Album album, Runnable open, MusicListView.Hold menu) {
        this.album = album;
        PlaylistDownload.look(account, album.dialogId, album.id, false);
        name.setText(album.title);
        info.setText(formatPluralString("MusigramTracks", MusicController.getInstance(account).albums().getTracks(album.dialogId, album.id).size()));
        info.setTextColor(MusicUi.gray());
        MusicUi.setAlbumCover(cover, album, false, 60);
        MusicUi.tint(state, MusicUi.onButton());
        final GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(MusicUi.button());
        circle.setStroke(dp(2), MusicUi.card());
        state.setBackground(circle);
        setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
        setOnClickListener(v -> open.run());
        final OnLongClickListener hold = v -> {
            menu.run(this, touchX, touchY);
            return true;
        };
        setOnLongClickListener(hold);
        coverButton.setOnLongClickListener(hold);
        coverButton.setContentDescription(formatString(R.string.MusigramPlaySource, album.title));
        coverButton.setOnClickListener(v -> {
            final String key = MusicAlbums.key(account, album.dialogId, album.id);
            final ArrayList<MessageObject> tracks = MusicController.getInstance(account).albums().getTracks(album.dialogId, album.id);
            if (MusicController.isPlayingFrom(key)) {
                MusicController.togglePlayback();
            } else if (tracks.isEmpty()) {
                open.run();
            } else {
                MusicController.play(tracks, null, false, key, album.title);
            }
        });
        updatePlaying();
    }

    void updatePlaying() {
        if (album == null) {
            return;
        }
        final boolean playing = MusicController.isPlayingFrom(MusicAlbums.key(account, album.dialogId, album.id));
        state.setImageResource(playing && MusicUi.isRunning() ? R.drawable.musigram_pause : R.drawable.musigram_play);
        name.setTextColor(playing ? MusicUi.playingText() : MusicUi.text());
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        touchX = event.getX();
        touchY = event.getY();
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(78), MeasureSpec.EXACTLY));
    }
}
