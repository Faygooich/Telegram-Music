package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

import org.telegram.messenger.MusicSound;

/** Musigram: the bands of the equalizer, each one is dragged up or down. */
@SuppressLint("ViewConstructor")
class EqualizerView extends View {

    private static final int BANDS = MusicSound.BANDS.length;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Runnable onChanged;
    private int dragged = -1;

    /** @param onChanged called when a finger lets a band go */
    EqualizerView(Context context, Runnable onChanged) {
        super(context);
        this.onChanged = onChanged;
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeWidth(dp(4));
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(dp(12));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(232), MeasureSpec.EXACTLY));
    }

    private float top() {
        return dp(44);
    }

    private float bottom() {
        return getHeight() - dp(44);
    }

    private float columnWidth() {
        return (getWidth() - dp(16)) / (float) BANDS;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final boolean on = MusicSound.isEqualizerOn();
        final float[] gains = MusicSound.getGains();
        final float top = top(), bottom = bottom(), middle = (top + bottom) / 2;
        for (int band = 0; band < BANDS; band++) {
            final float x = dp(8) + columnWidth() * (band + 0.5f);
            final float y = middle - gains[band] / MusicSound.MAX_GAIN * (bottom - top) / 2;
            line.setColor(MusicUi.line());
            canvas.drawLine(x, top, x, bottom, line);
            final int color = on ? MusicUi.accent() : MusicUi.gray();
            line.setColor(color);
            canvas.drawLine(x, middle, x, y, line);
            fill.setColor(color);
            canvas.drawCircle(x, y, dpf2(band == dragged ? 11 : 8), fill);

            text.setColor(on ? MusicUi.text() : MusicUi.gray());
            canvas.drawText(gainName(gains[band]), x, dp(24), text);
            text.setColor(MusicUi.gray());
            canvas.drawText(bandName(MusicSound.BANDS[band]), x, getHeight() - dp(14), text);
        }
    }

    private static String gainName(float gain) {
        final String number = gain == (int) gain ? Integer.toString((int) gain) : Float.toString(gain);
        return gain > 0 ? "+" + number : number;
    }

    private static String bandName(int hz) {
        if (hz < 1000) {
            return Integer.toString(hz);
        }
        return (hz % 1000 == 0 ? Integer.toString(hz / 1000) : Float.toString(hz / 1000f)) + "k";
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                final ViewParent parent = getParent();
                if (parent != null) {
                    parent.requestDisallowInterceptTouchEvent(true); // neither the list nor the way back moves
                }
                dragged = Math.max(0, Math.min(BANDS - 1, (int) ((event.getX() - dp(8)) / columnWidth())));
                if (!MusicSound.isEqualizerOn()) {
                    MusicSound.setEqualizerOn(true);
                }
                move(event.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                move(event.getY());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragged >= 0) {
                    dragged = -1;
                    MusicSound.saveGains();
                    invalidate();
                    onChanged.run();
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    private void move(float y) {
        if (dragged < 0) {
            return;
        }
        final float middle = (top() + bottom()) / 2, half = (bottom() - top()) / 2;
        float gain = Math.round((middle - y) / half * MusicSound.MAX_GAIN * 2) / 2f; // steps of 0.5 dB
        if (Math.abs(gain) < 1) {
            gain = 0; // easy to get back to
        }
        gain = Math.max(-MusicSound.MAX_GAIN, Math.min(MusicSound.MAX_GAIN, gain));
        final float before = MusicSound.getGains()[dragged];
        if (gain != before) {
            MusicSound.setGain(dragged, gain);
            if (gain == 0) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
        }
        invalidate();
    }
}
