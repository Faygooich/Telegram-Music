package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SeekBarView;

import java.util.ArrayList;

/** Musigram: the full player. The line "Next: ..." opens the queue, the sign of lines shows the words. */
@SuppressLint("ViewConstructor")
public class MusicPlayerSheet extends BottomSheet implements NotificationCenter.NotificationCenterDelegate {

    private static final int[] EVENTS = {
        NotificationCenter.messagePlayingDidStart, NotificationCenter.messagePlayingDidReset,
        NotificationCenter.messagePlayingPlayStateChanged, NotificationCenter.messagePlayingProgressDidChanged,
        NotificationCenter.moreMusicDidLoad, NotificationCenter.musicLibraryUpdated
    };

    private final BaseFragment fragment;
    private final TrackActions actions;
    private final TextView from, title, artist, position, duration, next;
    private final BackupImageView cover;
    private final PillCover nextCover;
    private final CoverFrame coverFrame;
    private final LyricsView lyrics;
    private final ImageView words;
    private boolean wordsShown;
    private Runnable swipeViews;
    private final DownloadBadge download;
    private final GradientDrawable backdrop;
    private int backdropColor = MusicUi.card(), backdropTarget = MusicUi.card();
    private ValueAnimator backdropAnimator;
    private final ImageView like, shuffle, repeat, play, timer;
    private final SeekBarView seek;
    private MessageObject shown;
    private boolean seeking;

    public MusicPlayerSheet(BaseFragment fragment) {
        super(fragment.getParentActivity(), false);
        this.fragment = fragment;
        final Context context = getContext();
        fixNavigationBar(MusicUi.card());
        setBackgroundColor(MusicUi.card());

        final LinearLayout layout = new LinearLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                final int available = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED ? AndroidUtilities.displaySize.y : MeasureSpec.getSize(heightMeasureSpec);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(Math.min(available, AndroidUtilities.displaySize.y), MeasureSpec.EXACTLY));
            }
        };
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(24), dp(4), dp(24), dp(12));
        layout.setClipToPadding(false);
        layout.setClipChildren(false); // a swiped cover goes up to the edges of the sheet
        final TrackSwipe frame = new TrackSwipe(context);
        frame.addView(layout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        backdrop = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{MusicUi.card(), MusicUi.card(), MusicUi.card()});
        backdrop.setCornerRadii(new float[]{dp(12), dp(12), dp(12), dp(12), 0, 0, 0, 0});
        frame.setBackground(backdrop);
        actions = new TrackActions(fragment, BulletinFactory.of(frame, null));

        // the top line
        final LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(MusicUi.button(context, R.drawable.musigram_collapse, R.string.MusigramCollapse, this::dismiss), LayoutHelper.createLinear(48, 48));
        final LinearLayout place = new LinearLayout(context);
        place.setOrientation(LinearLayout.VERTICAL);
        final TextView fromTitle = MusicUi.label(context, 13, false);
        fromTitle.setText(getString(R.string.MusigramPlayingFrom));
        fromTitle.setTextColor(MusicUi.gray());
        fromTitle.setGravity(Gravity.CENTER);
        from = MusicUi.label(context, 15, true);
        from.setTextColor(MusicUi.text());
        from.setGravity(Gravity.CENTER);
        place.addView(fromTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        place.addView(from, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));
        top.addView(place, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        top.addView(MusicUi.button(context, R.drawable.musigram_more, R.string.MusigramTrackMenu, () -> {
            final MessageObject track = MusicUi.playing();
            if (track != null) {
                new TrackMenuSheet(fragment, track, this::dismiss).show();
            }
        }), LayoutHelper.createLinear(48, 48));
        layout.addView(top, margins(LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52), -14, -14));

        coverFrame = new CoverFrame(context);
        coverFrame.setClipChildren(false);
        cover = new BackupImageView(context);
        coverFrame.addView(cover);
        cover.getImageReceiver().setDelegate((receiver, set, thumb, memCache) -> updateBackdrop());
        // the words take the place of the cover
        final FrameLayout stage = new FrameLayout(context);
        stage.setClipChildren(false);
        stage.addView(coverFrame, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        lyrics = new LyricsView(context);
        lyrics.setVisibility(View.GONE);
        // the stage lets the cover out of its bounds, this frame keeps the scrolled words inside
        final FrameLayout lyricsFrame = new FrameLayout(context);
        lyricsFrame.addView(lyrics, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        stage.addView(lyricsFrame, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        layout.addView(stage, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f, 0, 8, 0, 14));

        // the name
        final LinearLayout names = new LinearLayout(context);
        // the spot under the pressed heart is wider than the line and goes over its edge
        names.setClipChildren(false);
        layout.setClipChildren(false);
        names.setGravity(Gravity.CENTER_VERTICAL);
        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        title = MusicUi.label(context, 24, true);
        title.setTextColor(MusicUi.text());
        artist = MusicUi.label(context, 17, false);
        artist.setTextColor(MusicUi.accent());
        artist.setBackground(Theme.createRadSelectorDrawable(MusicUi.ripple(), 8, 8));
        artist.setOnClickListener(v -> {
            final MessageObject track = MusicUi.playing();
            if (track != null) {
                dismiss();
                actions.openArtist(track);
            }
        });
        texts.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        texts.addView(artist, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34));
        names.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        like = MusicUi.button(context, R.drawable.musigram_heart, R.string.MusigramAddToProfile, () -> {
            final MessageObject track = MusicUi.playing();
            if (track != null) {
                actions.tapHeart(track);
                updateLike();
            }
        });
        like.setOnLongClickListener(v -> {
            final MessageObject track = MusicUi.playing();
            if (track == null) {
                return false;
            }
            actions.addToPlaylist(track);
            return true;
        });
        like.setScaleX(1.25f);
        like.setScaleY(1.25f);
        names.addView(like, margins(LayoutHelper.createLinear(48, 48), 0, -9));
        layout.addView(names, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // the progress
        seek = new SeekBarView(context, null);
        seek.setReportChanges(true);
        seek.setColors(MusicUi.line(), MusicUi.bright());
        position = MusicUi.label(context, 13, false);
        duration = MusicUi.label(context, 13, false);
        seek.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                final MessageObject track = MusicUi.playing();
                if (track == null) {
                    return;
                }
                if (stop) {
                    MediaController.getInstance().seekToProgress(track, progress);
                }
                position.setText(MusicUi.time(track.getDuration() * progress));
            }

            @Override
            public void onSeekBarPressed(boolean pressed) {
                seeking = pressed;
            }
        });
        layout.addView(seek, margins(LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38), -16, -16));
        final FrameLayout times = new FrameLayout(context);
        position.setTextColor(MusicUi.gray());
        duration.setTextColor(MusicUi.gray());
        times.addView(position, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT));
        times.addView(duration, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.RIGHT));
        layout.addView(times, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // the buttons
        final LinearLayout controls = new LinearLayout(context);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        shuffle = MusicUi.button(context, R.drawable.musigram_shuffle, R.string.MusigramShuffle, () -> {
            MediaController.getInstance().setPlaybackOrderType(SharedConfig.shuffleMusic ? 0 : 2);
            update();
        });
        repeat = MusicUi.button(context, R.drawable.musigram_repeat, R.string.MusigramRepeat, () -> {
            SharedConfig.setRepeatMode(SharedConfig.repeatMode == 2 ? 0 : 2);
            update();
        });
        final ImageView previous = MusicUi.button(context, R.drawable.musigram_prev, R.string.MusigramPrevTrack, () -> MediaController.getInstance().playPreviousMessage());
        final ImageView following = MusicUi.button(context, R.drawable.musigram_next, R.string.MusigramNextTrack, () -> MediaController.getInstance().playNextMessage());
        MusicUi.holdForSpeed(previous, false);
        MusicUi.holdForSpeed(following, true);
        play = MusicUi.icon(context, R.drawable.musigram_play, MusicUi.onBright());
        play.setScaleType(ImageView.ScaleType.FIT_CENTER);
        play.setPadding(dp(19), dp(19), dp(19), dp(19));
        play.setBackground(Theme.createSimpleSelectorCircleDrawable(dp(76), MusicUi.bright(), Theme.blendOver(MusicUi.bright(), 0x26FFFFFF)));
        play.setOnClickListener(v -> MusicController.togglePlayback());
        for (ImageView view : new ImageView[]{previous, following}) {
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            view.setPadding(dp(11), dp(11), dp(11), dp(11));
        }
        controls.addView(shuffle, LayoutHelper.createLinear(48, 48));
        controls.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
        controls.addView(previous, LayoutHelper.createLinear(58, 58));
        controls.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
        controls.addView(play, LayoutHelper.createLinear(76, 76));
        controls.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
        controls.addView(following, LayoutHelper.createLinear(58, 58));
        controls.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
        controls.addView(repeat, LayoutHelper.createLinear(48, 48));
        layout.addView(controls, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 12, 0, 16));

        // what is next
        final LinearLayout nextRow = new LinearLayout(context);
        nextRow.setGravity(Gravity.CENTER_VERTICAL);
        nextRow.setPadding(dp(7), 0, dp(14), 0);
        nextRow.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(26), MusicUi.background(), Theme.blendOver(MusicUi.background(), MusicUi.ripple())));
        nextRow.setContentDescription(getString(R.string.MusigramQueueSource));
        nextRow.setOnClickListener(v -> new QueueSheet(fragment, this::dismiss).show());
        nextCover = new PillCover(context, 38);
        nextRow.addView(nextCover, LayoutHelper.createLinear(38, 38));
        next = MusicUi.label(context, 15, false);
        next.setTextColor(MusicUi.text());
        nextRow.addView(next, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 11, 0, 11, 0));
        nextRow.addView(MusicUi.icon(context, R.drawable.musigram_queue, MusicUi.gray()), LayoutHelper.createLinear(24, 24));
        layout.addView(nextRow, margins(LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52), -8, -8));

        final LinearLayout extras = new LinearLayout(context);
        timer = MusicUi.button(context, R.drawable.musigram_timer, R.string.MusigramSleep, () -> MusicProfileFragment.showSleepTimer(context));
        // the sign itself is the button: an arrow, then a ring, then a check
        download = new DownloadBadge(context, this::updateCover);
        download.setPadding(dp(11), dp(11), dp(11), dp(11));
        download.setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), 1));
        download.setOnClickListener(v -> {
            final MessageObject track = MusicUi.playing();
            if (track != null && TrackActions.isOnServer(track)) {
                actions.downloadOrTell(track);
            }
        });
        final ImageView share = MusicUi.button(context, R.drawable.musigram_share, R.string.MusigramShare, () -> {
            final MessageObject track = MusicUi.playing();
            if (track != null) {
                actions.share(track);
            }
        });
        MusicUi.tint(share, MusicUi.gray());
        words = MusicUi.button(context, R.drawable.musigram_lyrics, R.string.MusigramLyrics, this::toggleWords);
        MusicUi.tint(words, MusicUi.gray());
        for (View view : new View[]{timer, words, download, share}) {
            final FrameLayout cell = new FrameLayout(context);
            cell.addView(view, LayoutHelper.createFrame(48, 48, Gravity.CENTER));
            extras.addView(cell, LayoutHelper.createLinear(0, 48, 1f));
        }
        layout.addView(extras, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 0));

        // what goes with the finger to the side is what is seen: the cover or the words
        swipeViews = () -> frame.setViews(wordsShown ? lyricsFrame : cover, seek, controls);
        swipeViews.run();
        setCustomView(frame);
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            for (int event : EVENTS) {
                NotificationCenter.getInstance(a).addObserver(this, event);
            }
        }
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.musicSleepTimerChanged);
        update();
    }

    private static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams params, int left, int right) {
        params.leftMargin = dp(left);
        params.rightMargin = dp(right);
        return params;
    }

    /** Keeps the cover square and in the middle. */
    private static class CoverFrame extends FrameLayout {
        CoverFrame(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            final int side = MeasureSpec.makeMeasureSpec(Math.min(getMeasuredWidth(), getMeasuredHeight()), MeasureSpec.EXACTLY);
            getChildAt(0).measure(side, side);
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            final View cover = getChildAt(0);
            final int x = (getWidth() - cover.getMeasuredWidth()) / 2, y = (getHeight() - cover.getMeasuredHeight()) / 2;
            cover.layout(x, y, x + cover.getMeasuredWidth(), y + cover.getMeasuredHeight());
        }
    }

    /** The top of the sheet takes the color of the cover, the bottom with the buttons stays as it is. */
    private void updateBackdrop() {
        if (!MusicUi.colorfulPlayer()) {
            return;
        }
        final Bitmap bitmap = cover.getImageReceiver().getBitmap();
        final int color;
        if (bitmap == null || bitmap.isRecycled()) {
            color = MusicUi.card();
        } else {
            final float[] hsv = new float[3];
            Color.colorToHSV(AndroidUtilities.getDominantColor(bitmap), hsv);
            if (MusicUi.isDark()) {
                hsv[1] = Math.min(hsv[1] * 1.2f, 0.75f);
                hsv[2] = Math.max(0.22f, Math.min(hsv[2], 0.42f));
            } else {
                hsv[1] = Math.min(hsv[1], 0.28f);
                hsv[2] = 0.94f;
            }
            color = Color.HSVToColor(hsv);
        }
        if (color == backdropTarget) {
            return;
        }
        backdropTarget = color;
        final int start = backdropColor;
        if (backdropAnimator != null) {
            backdropAnimator.cancel();
        }
        backdropAnimator = ValueAnimator.ofFloat(0f, 1f);
        backdropAnimator.setDuration(350);
        backdropAnimator.addUpdateListener(animation -> {
            backdropColor = ColorUtils.blendARGB(start, color, (float) animation.getAnimatedValue());
            backdrop.setColors(new int[]{backdropColor, ColorUtils.blendARGB(backdropColor, MusicUi.card(), 0.55f), MusicUi.card()});
        });
        backdropAnimator.start();
    }

    private void update() {
        final MessageObject track = MusicUi.playing();
        if (track == null) {
            return;
        }
        if (shown != track) {
            shown = track;
            title.setText(MusicUi.title(track));
            artist.setText(MusicUi.artist(track));
            MusicUi.setCover(cover, track, true, 400f);
            download.set(track);
            if (wordsShown) {
                lyrics.set(track);
            }
        }
        final CharSequence place = MusicController.getPlayingTitle();
        from.setText(place != null ? place : MusicUi.peerName(track.currentAccount, track.getDialogId()));
        final boolean running = MusicUi.isRunning();
        play.setImageResource(running ? R.drawable.musigram_pause : R.drawable.musigram_play);
        play.setContentDescription(getString(running ? R.string.MusigramPause : R.string.MusigramPlay));
        MusicUi.tint(shuffle, SharedConfig.shuffleMusic ? MusicUi.accent() : MusicUi.gray());
        MusicUi.tint(repeat, SharedConfig.repeatMode == 2 ? MusicUi.accent() : MusicUi.gray());
        MusicUi.tint(timer, MusicController.getSleepMinutes() > 0 ? MusicUi.accent() : MusicUi.gray());
        updateLike();
        updateProgress();

        final ArrayList<MessageObject> upNext = MediaController.getInstance().getUpNext();
        if (upNext.isEmpty()) {
            next.setText(getString(R.string.MusigramQueueEnd));
            nextCover.setVisibility(View.GONE);
        } else {
            final MessageObject following = upNext.get(0);
            final SpannableStringBuilder text = new SpannableStringBuilder(getString(R.string.MusigramNext));
            text.setSpan(new ForegroundColorSpan(MusicUi.gray()), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.append(MusicUi.title(following));
            next.setText(text);
            nextCover.setVisibility(View.VISIBLE);
            nextCover.set(following);
        }
    }

    private void toggleWords() {
        wordsShown = !wordsShown;
        fade(coverFrame, !wordsShown, 0.88f, 0);
        fade(lyrics, wordsShown, 1f, dp(28));
        MusicUi.tint(words, wordsShown ? MusicUi.accent() : MusicUi.gray());
        swipeViews.run();
        if (wordsShown && shown != null) {
            lyrics.set(shown);
            lyrics.reopen();
        }
    }

    /** The cover steps back while the words come up over it, and the other way round. */
    private static void fade(View view, boolean show, float scale, float shift) {
        view.animate().cancel();
        if (show && view.getVisibility() != View.VISIBLE) {
            view.setAlpha(0f);
            view.setScaleX(scale);
            view.setScaleY(scale);
            view.setTranslationY(shift);
            view.setVisibility(View.VISIBLE);
        }
        view.animate()
            .alpha(show ? 1f : 0f)
            .scaleX(show ? 1f : scale)
            .scaleY(show ? 1f : scale)
            .translationY(show ? 0f : shift)
            .setDuration(show ? 340 : 200)
            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
            .withEndAction(show ? null : () -> view.setVisibility(View.INVISIBLE))
            .start();
    }

    /** The words are scrolled by the same move that would close the player. */
    @Override
    protected boolean canDismissWithSwipe() {
        return !wordsShown && super.canDismissWithSwipe();
    }

    /** The whole file is here: the cover inside it is better than what is shown until then. */
    private void updateCover() {
        final MessageObject track = shown;
        if (wordsShown) {
            lyrics.fileReady();
        }
        if (track != null && MusicCovers.find(track, true) == null) {
            MusicCovers.request(track, () -> {
                if (shown == track) {
                    MusicUi.setCover(cover, track, true, 400f);
                }
            });
        }
    }

    private void updateLike() {
        final MessageObject track = MusicUi.playing();
        if (track == null) {
            return;
        }
        actions.showHeart(like, track, MusicUi.gray());
    }

    private void updateProgress() {
        final MessageObject track = MusicUi.playing();
        if (track == null || seeking) {
            return;
        }
        seek.setProgress(track.audioProgress);
        seek.setBufferedProgress(track.bufferedProgress);
        position.setText(MusicUi.time(track.audioProgressSec));
        duration.setText(MusicUi.time(track.getDuration()));
    }

    @Override
    public void didReceivedNotification(int id, int account, @NonNull Object... args) {
        if (id == NotificationCenter.messagePlayingProgressDidChanged) {
            updateProgress();
            if (wordsShown) {
                lyrics.progress();
            }
        } else if (id == NotificationCenter.messagePlayingDidReset && MusicUi.playing() == null) {
            dismiss();
        } else {
            update();
        }
    }

    @Override
    public void dismissInternal() {
        super.dismissInternal();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            for (int event : EVENTS) {
                NotificationCenter.getInstance(a).removeObserver(this, event);
            }
        }
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.musicSleepTimerChanged);
    }
}
