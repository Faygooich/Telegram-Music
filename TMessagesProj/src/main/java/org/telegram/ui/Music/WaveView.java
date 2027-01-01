package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.NonNull;

/** Musigram: the sea behind the wave. It moves while the music plays. */
class WaveView extends View {

    static final int TOP = 0xFFE04A2E, BOTTOM = 0xFFA82440;

    /** Length, height, distance of the middle from the bottom, all in dp, seconds for one length (less than 0 to the left) and color. */
    private static final float[][] LINES = {{183, 17, 580, -7}, {130, 12, 490, 5}, {183, 14, 390, -7}, {98, 7, 270, 6}};
    private static final int[] COLORS = {0x0DFFFFFF, 0x0DFFFFFF, 0x475A0A23, 0x525A0A23};
    /** Milliseconds from rest to the whole speed. */
    private static final float EASE = 800;
    /** The sea is slow: its reflection in the glass does not need every frame. */
    private static final int GLASS_EVERY = 32;

    private final Paint background = new Paint(), paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] paths = new Path[LINES.length];
    private boolean running;
    private float speed, time;
    private long lastFrame, lastMove;
    private final Runnable onMoved;

    /** @param onMoved the glass over the sea has to be drawn again */
    WaveView(Context context, Runnable onMoved) {
        super(context);
        this.onMoved = onMoved;
    }

    void setRunning(boolean running) {
        if (this.running != running) {
            this.running = running;
            lastFrame = 0;
            invalidate();
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        background.setShader(new LinearGradient(0, 0, 0, height, TOP, BOTTOM, Shader.TileMode.CLAMP));
        for (int i = 0; i < LINES.length; i++) {
            final float length = dp(LINES[i][0]), up = dp(LINES[i][1]) * 2, y = height - dp(LINES[i][2]);
            final Path path = paths[i] = new Path();
            path.moveTo(-length, y);
            float x = -length;
            for (; x < width + length; x += length) {
                path.rQuadTo(length / 4, -up, length / 2, 0);
                path.rQuadTo(length / 4, up, length / 2, 0);
            }
            path.lineTo(x, height);
            path.lineTo(-length, height);
            path.close();
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final long now = SystemClock.elapsedRealtime();
        final float passed = lastFrame == 0 ? 0 : Math.min(50, now - lastFrame);
        lastFrame = now;
        speed = running ? Math.min(1, speed + passed / EASE) : Math.max(0, speed - passed / EASE);
        time += passed / 1000 * speed;
        drawSea(canvas);
        final boolean moving = running || speed > 0;
        // a still sea is drawn only when it is new or lost its display list, as on the way back from another tab: the glass lost its picture too
        if (!moving || now - lastMove >= GLASS_EVERY) {
            lastMove = now;
            onMoved.run();
        }
        if (moving) {
            postInvalidateOnAnimation();
        } else {
            lastFrame = 0;
        }
    }

    /** The sea as it is now, here and under the glass. */
    void drawSea(Canvas canvas) {
        canvas.drawRect(0, 0, getWidth(), getHeight(), background);
        for (int i = 0; i < LINES.length; i++) {
            if (paths[i] == null) {
                continue;
            }
            final float shift = time / LINES[i][3];
            paint.setColor(COLORS[i]);
            canvas.save();
            canvas.translate((shift - (float) Math.floor(shift)) * dp(LINES[i][0]), 0);
            canvas.drawPath(paths[i], paint);
            canvas.restore();
        }
    }
}
