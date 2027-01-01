package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Musigram: the words in the player, in the place of the cover. Lines with times follow the song, and a tap on one goes
 * there.
 */
@SuppressLint("ViewConstructor")
class LyricsView extends ScrollView {

    /** After a finger the list stays where it was left for this long. */
    private static final long HOLD = 4000;

    private final LinearLayout column;
    private final ArrayList<Row> views = new ArrayList<>();
    private List<LyricsText.Line> lines;
    private MessageObject track;
    private MusicLyrics.Result result;
    private int current = -1, token;
    private long touched;
    /** The place in the song is not shown yet: it is taken at once, without a move. */
    private boolean follow;
    private ValueAnimator scroll;
    private int textColor, grayColor;

    LyricsView(Context context, int textColor, int grayColor) {
        super(context);
        this.textColor = textColor;
        this.grayColor = grayColor;
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(0, dp(20), 0, dp(20));
        addView(column, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        setVerticalScrollBarEnabled(false);
        setVerticalFadingEdgeEnabled(true);
        setFadingEdgeLength(dp(48));
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    void setColors(int textColor, int grayColor) {
        if (this.textColor == textColor && this.grayColor == grayColor) {
            return;
        }
        this.textColor = textColor;
        this.grayColor = grayColor;
        final boolean plain = lines == null && result != null && !result.isEmpty();
        for (int i = 0; i < column.getChildCount(); i++) {
            final TextView view = (TextView) column.getChildAt(i);
            if (view instanceof Row) {
                ((Row) view).setColors(textColor, grayColor);
            } else {
                view.setTextColor(plain && i == 0 ? textColor : grayColor);
            }
        }
    }

    void set(MessageObject track) {
        if (this.track == track) {
            return;
        }
        this.track = track;
        load();
    }

    /** The words are opened again, the song may have gone on without them. */
    void reopen() {
        touched = 0;
        follow = true;
        requestLayout();
    }

    /** The whole file came: its tags may have the words that were missing. */
    void fileReady() {
        if (track != null && result != null && !result.loading && (result.isEmpty() || result.lines == null && !result.fromFile)) {
            load();
        }
    }

    private void load() {
        final int asked = ++token;
        result = null;
        message(getString(R.string.MusigramLyricsLoading));
        MusicLyrics.load(track, answer -> {
            if (asked == token) {
                show(answer);
            }
        });
    }

    private void message(String text) {
        lines = null;
        views.clear();
        column.removeAllViews();
        add(text, 17, grayColor).setGravity(Gravity.CENTER);
        toStart();
        // words that are found at once come without a flash of this text
        appear(150);
    }

    private void toStart() {
        stopScroll();
        scrollTo(0, 0);
    }

    private void appear(long delay) {
        column.animate().cancel();
        column.setAlpha(0f);
        column.animate().alpha(1f).setStartDelay(delay).setDuration(260).start();
    }

    private TextView add(String text, int size, int color) {
        return add(new TextView(getContext()), text, size, color);
    }

    private <T extends TextView> T add(T view, String text, int size, int color) {
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        view.setTextColor(color);
        view.setLineSpacing(dp(4), 1f);
        column.addView(view, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return view;
    }

    private void show(MusicLyrics.Result answer) {
        final boolean same = result != null && answer.plain != null && answer.plain.equals(result.plain);
        result = answer;
        if (same) {
            return;
        }
        if (answer.isEmpty()) {
            if (answer.failed) {
                message(getString(R.string.MusigramLyricsFailed));
                column.getChildAt(0).setOnClickListener(v -> load());
            } else {
                message(getString(answer.instrumental ? R.string.MusigramLyricsInstrumental : R.string.MusigramLyricsNone));
            }
            return;
        }
        views.clear();
        column.removeAllViews();
        lines = answer.lines;
        current = -1;
        touched = 0;
        if (lines == null) {
            add(answer.plain, 18, textColor);
        } else {
            for (LyricsText.Line line : lines) {
                final Row view = add(new Row(getContext(), textColor, grayColor), line.text.isEmpty() ? "♪" : line.text, 22, grayColor);
                view.setTypeface(AndroidUtilities.bold());
                view.setPadding(0, dp(7), 0, dp(7));
                view.setLit(0f);
                view.setOnClickListener(v -> seek(line.time));
                views.add(view);
            }
        }
        final TextView source = add(getString(answer.fromFile ? R.string.MusigramLyricsFromFile : R.string.MusigramLyricsFromLrclib), 13, grayColor);
        source.setPadding(0, dp(18), 0, 0);
        toStart();
        appear(0);
        follow = true;
    }

    private void seek(long time) {
        final MessageObject playing = MusicUi.playing();
        if (playing != track || playing == null) {
            return;
        }
        final long duration = playing.audioDurationMs > 0 ? playing.audioDurationMs : (long) (playing.getDuration() * 1000);
        if (duration <= 0 || time >= duration) {
            return;
        }
        touched = 0;
        MediaController.getInstance().seekToProgress(playing, time / (float) duration);
    }

    /** Marks the line that is sung now and keeps it in sight. */
    void progress() {
        final MessageObject playing = MusicUi.playing();
        if (lines == null || playing == null || playing != track || getHeight() == 0 || isLayoutRequested()) {
            return;
        }
        // the position may not be known yet right after the start
        final long position = playing.audioPositionMs > 0 ? playing.audioPositionMs : (long) (playing.audioProgress * playing.getDuration() * 1000);
        final int line = LyricsText.lineAt(lines, position);
        if (line == current && !follow) {
            return;
        }
        if (line != current) {
            if (current >= 0) {
                views.get(current).light(false, !follow);
            }
            if (line >= 0) {
                views.get(line).light(true, !follow);
            }
            current = line;
        }
        if (SystemClock.elapsedRealtime() - touched > HOLD) {
            final View view = views.get(Math.max(0, line));
            final int end = Math.max(0, Math.min(view.getTop() + view.getHeight() / 2 - getHeight() / 3, column.getHeight() - getHeight()));
            stopScroll();
            if (follow) {
                scrollTo(0, end);
            } else {
                glide(end);
            }
            follow = false;
        }
    }

    private void glide(int end) {
        if (end == getScrollY()) {
            return;
        }
        scroll = ValueAnimator.ofInt(getScrollY(), end);
        scroll.setDuration(600);
        scroll.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        scroll.addUpdateListener(animation -> scrollTo(0, (int) animation.getAnimatedValue()));
        scroll.start();
    }

    private void stopScroll() {
        if (scroll != null) {
            scroll.cancel();
            scroll = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopScroll();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (follow) {
            post(this::progress);
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        touched = SystemClock.elapsedRealtime();
        stopScroll();
        return super.dispatchTouchEvent(event);
    }

    /** A line of the song: the one that is sung grows a little and takes the bright color. */
    private static class Row extends TextView {

        private int textColor, grayColor;
        private float lit;
        private ValueAnimator animator;

        Row(Context context, int textColor, int grayColor) {
            super(context);
            this.textColor = textColor;
            this.grayColor = grayColor;
        }

        void setColors(int textColor, int grayColor) {
            this.textColor = textColor;
            this.grayColor = grayColor;
            setLit(lit);
        }

        void light(boolean on, boolean animated) {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            final float end = on ? 1f : 0f;
            if (!animated) {
                setLit(end);
                return;
            }
            animator = ValueAnimator.ofFloat(lit, end);
            animator.setDuration(on ? 300 : 450);
            animator.setInterpolator(CubicBezierInterpolator.EASE_OUT);
            animator.addUpdateListener(animation -> setLit((float) animation.getAnimatedValue()));
            animator.start();
        }

        void setLit(float value) {
            lit = value;
            setTextColor(ColorUtils.blendARGB(grayColor, textColor, value));
            final float scale = 0.94f + 0.06f * value;
            setScaleX(scale);
            setScaleY(scale);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            setPivotX(0);
            setPivotY(h / 2f);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (animator != null) {
                animator.end();
            }
        }
    }
}
