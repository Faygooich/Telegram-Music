package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

/** Musigram: the track that plays, one line at the bottom of every screen. */
public class MiniPlayerView extends FrameLayout implements NotificationCenter.NotificationCenterDelegate {

    private final int account;
    private final TrackActions actions;
    private final PillCover cover;
    private final TextView title, artist;
    private final ImageView play, like;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private MessageObject shown;
    private float progress;
    /** From 0 to 1: how much of the page of the wave is under it. */
    private float wave;

    public MiniPlayerView(Context context, BaseFragment fragment, Runnable openPlayer) {
        super(context);
        account = fragment.getCurrentAccount();
        actions = new TrackActions(fragment, BulletinFactory.of(fragment));
        setWillNotDraw(false);
        setContentDescription(getString(R.string.MusigramOpenPlayer));
        setOnClickListener(v -> openPlayer.run());

        cover = new PillCover(context, 38);
        addView(cover, LayoutHelper.createFrame(38, 38, Gravity.LEFT | Gravity.TOP, 8, 7, 0, 0));

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.CENTER_VERTICAL);
        title = MusicUi.label(context, 15, true);
        artist = MusicUi.label(context, 13, false);
        texts.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        texts.addView(artist, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 0));
        addView(texts, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 52, Gravity.LEFT | Gravity.TOP, 57, 0, 98, 0));

        play = MusicUi.button(context, R.drawable.musigram_pause, R.string.MusigramPause, MusicController::togglePlayback);
        like = MusicUi.button(context, R.drawable.musigram_heart, R.string.MusigramAddToProfile, () -> {
            final MessageObject track = MusicUi.playing();
            if (track != null) {
                actions.tapHeart(track);
                updateLike();
            }
        });
        addView(like, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.TOP, 0, 2, 2, 0));
        addView(play, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.TOP, 0, 2, 50, 0));
        updateColors();
    }

    private int mix(int color, int overWave) {
        return ColorUtils.blendARGB(color, overWave, wave);
    }

    void setWave(float visible) {
        wave = visible;
        updateTexts();
        invalidate();
    }

    private void updateTexts() {
        title.setTextColor(mix(MusicUi.text(), WaveColors.get().text));
        artist.setTextColor(mix(MusicUi.gray(), WaveColors.get().pale));
        MusicUi.tint(play, mix(MusicUi.text(), WaveColors.get().text));
        updateLike();
    }

    public void updateColors() {
        updateTexts();
        setBackground(Theme.createRadSelectorDrawable(MusicUi.ripple(), 27, 27));
        invalidate();
    }

    public void update() {
        final MessageObject track = MusicUi.playing();
        if (track == null) {
            shown = null;
            return;
        }
        if (shown != track) {
            shown = track;
            title.setText(MusicUi.title(track));
            artist.setText(MusicUi.artist(track));
            cover.set(track);
        }
        final boolean running = MusicUi.isRunning();
        play.setImageResource(running ? R.drawable.musigram_pause : R.drawable.musigram_play);
        play.setContentDescription(getString(running ? R.string.MusigramPause : R.string.MusigramPlay));
        updateLike();
        updateProgress();
    }

    private void updateLike() {
        final MessageObject track = MusicUi.playing();
        if (track != null) {
            actions.showHeart(like, track, mix(MusicUi.text(), WaveColors.get().text));
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.musicLibraryUpdated);
        updateLike();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.musicLibraryUpdated);
    }

    /** Liked or taken back, here or somewhere else. */
    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        updateLike();
    }

    public void updateProgress() {
        final MessageObject track = MusicUi.playing();
        progress = track == null ? 0 : Math.max(0, Math.min(1, track.audioProgress));
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(54), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        // over the lower edge and past the round ends, so that all of it is on the pill
        final float left = dp(24), right = getWidth() - dp(24), top = dp(48.5f), bottom = top + dp(2);
        paint.setColor(mix(MusicUi.line(), 0x40FFFFFF));
        canvas.drawRoundRect(left, top, right, bottom, dp(1), dp(1), paint);
        paint.setColor(mix(MusicUi.bright(), 0xFFFFFFFF));
        canvas.drawRoundRect(left, top, left + (right - left) * progress, bottom, dp(1), dp(1), paint);
    }
}
