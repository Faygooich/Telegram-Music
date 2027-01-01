package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.NonNull;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;

/** Musigram: a small sign of a track: an arrow while it is only on the server, a ring while it loads, a check on the phone. */
@SuppressLint("ViewConstructor")
class DownloadBadge extends View {

    private final TrackDownload download;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Runnable onReady;
    private int shownState = -1;
    /** Of its own, on a page that does not follow the theme. */
    private boolean colored;
    private int color, signColor, lineColor;

    /** @param onReady runs when the file turns out to be on the phone, may be null */
    DownloadBadge(Context context, Runnable onReady) {
        super(context);
        this.onReady = onReady;
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        download = new TrackDownload(this::onChange);
    }

    /** @param color of everything, @param signColor of the check on it, @param lineColor of the ring that is not full yet */
    void setColors(int color, int signColor, int lineColor) {
        colored = true;
        this.color = color;
        this.signColor = signColor;
        this.lineColor = lineColor;
    }

    void set(MessageObject track) {
        shownState = -1;
        download.set(track);
    }

    void refresh() {
        download.refresh();
    }

    int state() {
        return download.state();
    }

    float progress() {
        return download.progress();
    }

    private void onChange() {
        final int state = download.state();
        if (state != shownState) {
            shownState = state;
            setContentDescription(describe());
            if (state == TrackDownload.READY && onReady != null) {
                onReady.run();
            }
        }
        invalidate();
    }

    private CharSequence describe() {
        switch (download.state()) {
            case TrackDownload.READY:
                return getString(R.string.MusigramOnPhone);
            case TrackDownload.LOADING:
                return getString(R.string.MusigramDownloading);
            case TrackDownload.MISSING:
                return getString(R.string.MusigramNotOnPhone);
            default:
                return null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        download.attach();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        download.detach();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final int state = download.state();
        if (state == TrackDownload.NONE) {
            return;
        }
        // drawn on a field of 24 x 24, like the icons
        final float unit = Math.min(getWidth() - getPaddingLeft() - getPaddingRight(), getHeight() - getPaddingTop() - getPaddingBottom()) / 24f;
        canvas.save();
        canvas.translate((getWidth() - 24 * unit) / 2f, (getHeight() - 24 * unit) / 2f);
        canvas.scale(unit, unit);
        // the thinner the smaller, but never thinner than what is easy to see
        final float stroke = Math.max(2f, dpf2(1.4f) / unit);
        paint.setStrokeWidth(stroke);
        rect.set(2 + stroke / 2, 2 + stroke / 2, 22 - stroke / 2, 22 - stroke / 2);
        if (state == TrackDownload.READY) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(colored ? color : MusicUi.accent());
            canvas.drawCircle(12, 12, 10, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(colored ? signColor : MusicUi.onAccent());
            canvas.drawLine(7.6f, 12.4f, 10.7f, 15.4f, paint);
            canvas.drawLine(10.7f, 15.4f, 16.4f, 9.2f, paint);
        } else {
            paint.setStyle(Paint.Style.STROKE);
            final boolean loading = state == TrackDownload.LOADING;
            paint.setColor(colored ? loading ? lineColor : color : loading ? MusicUi.line() : MusicUi.gray());
            canvas.drawOval(rect, paint);
            if (loading) {
                paint.setColor(colored ? color : MusicUi.accent());
                final float turn = SystemClock.uptimeMillis() % 1600 * 360f / 1600f;
                canvas.drawArc(rect, turn - 90, Math.max(20, 360 * download.progress()), false, paint);
                postInvalidateOnAnimation();
            } else {
                canvas.drawLine(12, 7.4f, 12, 16, paint);
                canvas.drawLine(8.6f, 12.8f, 12, 16.2f, paint);
                canvas.drawLine(15.4f, 12.8f, 12, 16.2f, paint);
            }
        }
        canvas.restore();
    }
}
