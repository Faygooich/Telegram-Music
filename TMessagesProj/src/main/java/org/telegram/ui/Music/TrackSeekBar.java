package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.Components.AnimatedFloat;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.FloatSeekBarAccessibilityDelegate;

/** Musigram: the progress of the track in the players: a line without a knob that gets thicker under the finger. */
@SuppressLint("ViewConstructor")
class TrackSeekBar extends View {

    private static final int LINE = 7, PRESSED_LINE = 13;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint timePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final AnimatedFloat pressed = new AnimatedFloat(this, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
    private int color;
    private final RectF line = new RectF();
    private final Path clip = new Path();
    private MessageObject track;
    /** Moved by the finger, null when it is not. */
    private MessageObject dragged;
    private float dragProgress;

    /** @param color of the line, it is seen through where the track has not come yet */
    TrackSeekBar(Context context, int color, int timeColor) {
        super(context);
        timePaint.setTextSize(dp(13));
        setColors(color, timeColor);
        setContentDescription(getString(R.string.MusigramWaveSeek));
        setFocusable(true);
        setAccessibilityDelegate(new FloatSeekBarAccessibilityDelegate(true) {
            @Override
            protected float getProgress() {
                return TrackSeekBar.this.getProgress();
            }

            @Override
            protected void setProgress(float progress) {
                if (track != null) {
                    MediaController.getInstance().seekToProgress(track, progress);
                    invalidate();
                }
            }
        });
    }

    void setColors(int color, int timeColor) {
        this.color = color;
        timePaint.setColor(timeColor);
        invalidate();
    }

    /** Shows the track as it plays now; called with every step of it. */
    void update(MessageObject track) {
        this.track = track;
        if (dragged != null && dragged != track) {
            dragged = null; // the next one has started under the finger
        }
        invalidate();
    }

    private float getProgress() {
        return dragged != null ? dragProgress : track == null ? 0 : Math.max(0, Math.min(1, track.audioProgress));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (track == null || track.getDuration() <= 0) {
                return false;
            }
            dragged = track;
            getParent().requestDisallowInterceptTouchEvent(true); // else the pages are swiped
        }
        if (dragged == null) {
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            dragged = null;
        } else {
            final float width = getWidth() - getPaddingLeft() - getPaddingRight();
            dragProgress = width <= 0 ? 0 : Math.max(0, Math.min(1, (event.getX() - getPaddingLeft()) / width));
            if (action == MotionEvent.ACTION_UP) {
                MediaController.getInstance().seekToProgress(dragged, dragProgress);
                dragged = null;
            }
        }
        invalidate();
        return true;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (track == null) {
            return;
        }
        final float thick = pressed.set(dragged != null ? 1 : 0);
        final float height = dp(LINE) + (dp(PRESSED_LINE) - dp(LINE)) * thick, middle = dp(14);
        final float progress = getProgress();
        line.set(getPaddingLeft() - dp(4) * thick, middle - height / 2, getWidth() - getPaddingRight() + dp(4) * thick, middle + height / 2);
        final float width = line.width();
        clip.rewind();
        clip.addRoundRect(line, height / 2, height / 2, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        paint.setColor(ColorUtils.setAlphaComponent(color, 0x40));
        canvas.drawRect(line, paint);
        canvas.drawRect(line.left, line.top, line.left + width * Math.max(0, Math.min(1, track.bufferedProgress)), line.bottom, paint);
        paint.setColor(color);
        canvas.drawRect(line.left, line.top, line.left + width * progress, line.bottom, paint);
        canvas.restore();

        final double duration = track.getDuration();
        final String passed = MusicUi.time(dragged != null ? duration * progress : track.audioProgressSec), all = MusicUi.time(duration);
        final float base = middle + dp(24) + dp(2) * thick;
        canvas.drawText(passed, getPaddingLeft(), base, timePaint);
        canvas.drawText(all, getWidth() - getPaddingRight() - timePaint.measureText(all), base, timePaint);
    }
}
