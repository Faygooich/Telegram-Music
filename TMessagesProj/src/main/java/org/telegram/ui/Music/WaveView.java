package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.AndroidUtilities.lerp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

/**
 * Musigram: the sea behind the wave. Under the player it is the same for all modes and moves while the music plays. Before
 * the music the chosen mode is its weather: how high the water is, how large the waves are and what color they have.
 */
class WaveView extends View {

    static final int TOP = 0xFFE04A2E, BOTTOM = 0xFFA82440;

    /** Under the player: length, height, distance of the middle from the bottom, all in dp, seconds for one length (less than 0 to the left) and color. */
    private static final float[][] LINES = {{183, 17, 580, -7}, {130, 12, 490, 5}, {183, 14, 390, -7}, {98, 7, 270, 6}, {183, 10, -20, -9}};
    private static final int[] COLORS = {0x0DFFFFFF, 0x0DFFFFFF, 0x475A0A23, 0x525A0A23, 0x005A0A23};

    /** Before the music: height and distance from the surface. The line of the surface has the color of the weather. */
    private static final float[][] START_LINES = {{16, -90}, {12, -50}, {14, 0}, {12, 78}, {10, 168}};
    private static final int[] START_COLORS = {0x12FFFFFF, 0x14FFFFFF, 0, 0x4D320218, 0x57320218};
    private static final int SURFACE = 2;
    /** How much of the growth of the waves goes to the distances behind the surface. */
    private static final float FAR_SPREAD = 0.7f;

    /** Of the modes in the order of their tabs: share of the height of the waves, rise of the water in dp, speed, color. */
    private static final float[][] WEATHER = {{1f, 0, 1.6f}, {1.35f, 36, 2.2f}, {0.35f, -44, 0.8f}, {1.8f, -14, 3.2f}};
    private static final int[] WATER = {0xD18A2038, 0xD1BA1E34, 0xDB581434, 0xD64A0A3A};
    /** While the first track is being chosen the sea hurries. */
    private static final float HURRY = 1.8f;
    /** Milliseconds in which the weather comes most of the way to the new one. */
    private static final float WEATHER_TIME = 240;

    /** Milliseconds from rest to the whole speed. */
    private static final float EASE = 800;
    /** The sea is slow: its reflection in the glass does not need every frame. */
    private static final int GLASS_EVERY = 32;

    private final Paint background = new Paint(), paint = new Paint(Paint.ANTI_ALIAS_FLAG), over = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] paths = new Path[LINES.length];
    /** Heights the paths were made for. */
    private final float[] pathHeights = new float[LINES.length];
    private boolean running;
    private float speed, time;
    private long lastFrame, lastMove;
    private final Runnable onMoved;

    /** From 0, the sea under the player, to 1, the sea before the music. */
    private float start;
    private float surge;
    private int weather = -1;
    private boolean hurry;
    private float heights = 1, rise, rate = 1, surface = -1, surfaceTo;
    /** The color of the water in parts, so that it can come closer to the new one little by little. */
    private final float[] water = new float[4];

    /** @param onMoved the glass over the sea has to be drawn again */
    WaveView(Context context, Runnable onMoved) {
        super(context);
        this.onMoved = onMoved;
        over.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
    }

    void setRunning(boolean running) {
        if (this.running != running) {
            this.running = running;
            lastFrame = 0;
            invalidate();
        }
    }

    boolean isMoving() {
        return running || speed > 0;
    }

    /** @param index of the tab of the mode */
    void setWeather(int index, boolean hurry) {
        if (weather == index && this.hurry == hurry) {
            return;
        }
        final boolean first = weather < 0;
        weather = index;
        this.hurry = hurry;
        if (first || !running) {
            changeWeather(1);
        }
        invalidate();
    }

    /** Where the surface of the calm water is before the music, from the top of the view. */
    void setSurface(float y) {
        surfaceTo = y;
        if (surface < 0 || !running) {
            surface = y;
        }
        invalidate();
    }

    /**
     * @param start from 0, the sea under the player, to 1, the sea before the music
     * @param surge how much higher than usual all the water is now, in pixels
     */
    void setStart(float start, float surge) {
        if (this.start != start || this.surge != surge) {
            this.start = start;
            this.surge = surge;
            invalidate();
        }
    }

    private void changeWeather(float part) {
        final float[] to = WEATHER[weather];
        heights += (to[0] - heights) * part;
        rise += (dpf2(to[1]) - rise) * part;
        rate += (to[2] * (hurry ? HURRY : 1) - rate) * part;
        surface += (surfaceTo - surface) * part;
        final int color = WATER[weather];
        water[0] += (Color.alpha(color) - water[0]) * part;
        water[1] += (Color.red(color) - water[1]) * part;
        water[2] += (Color.green(color) - water[2]) * part;
        water[3] += (Color.blue(color) - water[3]) * part;
    }

    /* the lines now */

    private float heightOf(int line) {
        return dpf2(lerp(LINES[line][1], START_LINES[line][0] * heights, start));
    }

    private float middleOf(int line) {
        float distance = START_LINES[line][1];
        if (distance < 0) {
            distance *= 1 + FAR_SPREAD * Math.max(0, heights - 1); // the lines behind are close to each other: large waves would cross
        }
        return lerp(getHeight() - dpf2(LINES[line][2]), surface - rise + dpf2(distance), start) - surge;
    }

    private int colorOf(int line) {
        if (start == 0) {
            return COLORS[line];
        }
        final int color = line == SURFACE ? Color.argb((int) water[0], (int) water[1], (int) water[2], (int) water[3]) : START_COLORS[line];
        return ColorUtils.blendARGB(COLORS[line], color, start);
    }

    /** From 0 to 1: how far the line has gone along its length. */
    private float shiftOf(int line) {
        final float shift = time / LINES[line][3];
        return shift - (float) Math.floor(shift);
    }

    private double phaseAt(float x) {
        return 2 * Math.PI * (x / dpf2(LINES[SURFACE][0]) - shiftOf(SURFACE));
    }

    /** The middle of the line of the surface, from the top of the view. */
    float getSurface() {
        return middleOf(SURFACE);
    }

    /** How much lower than the middle the surface is here now. */
    float getSwell(float x) {
        return (float) (-heightOf(SURFACE) * Math.sin(phaseAt(x)));
    }

    /** The slope of the surface here now, in degrees clockwise. */
    float getSlope(float x) {
        final double slope = -heightOf(SURFACE) * 2 * Math.PI / dpf2(LINES[SURFACE][0]) * Math.cos(phaseAt(x));
        return (float) Math.toDegrees(Math.atan(slope));
    }

    private void updatePath(int line) {
        final float height = heightOf(line);
        if (paths[line] != null && Math.abs(pathHeights[line] - height) < 0.1f) {
            return;
        }
        pathHeights[line] = height;
        final Path path = paths[line] == null ? paths[line] = new Path() : paths[line];
        path.rewind();
        final float length = dp(LINES[line][0]), up = height * 2;
        float x = -length;
        path.moveTo(x, 0);
        for (; x < getWidth() + length; x += length) {
            path.rQuadTo(length / 4, -up, length / 2, 0);
            path.rQuadTo(length / 4, up, length / 2, 0);
        }
        // deep enough to reach the bottom from any height
        path.lineTo(x, getHeight() * 1.5f);
        path.lineTo(-length, getHeight() * 1.5f);
        path.close();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        background.setShader(new LinearGradient(0, 0, 0, height, TOP, BOTTOM, Shader.TileMode.CLAMP));
        for (int i = 0; i < paths.length; i++) {
            paths[i] = null;
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final long now = SystemClock.elapsedRealtime();
        final float passed = lastFrame == 0 ? 0 : Math.min(50, now - lastFrame);
        lastFrame = now;
        speed = running ? Math.min(1, speed + passed / EASE) : Math.max(0, speed - passed / EASE);
        if (weather >= 0) {
            changeWeather(1 - (float) Math.exp(-passed / WEATHER_TIME));
        }
        time += passed / 1000 * speed * lerp(1, rate, start);
        drawSea(canvas);
        final boolean moving = isMoving();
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
            drawLine(canvas, i, paint, 1);
        }
    }

    /** The water in front of a thing that is drawn in its own layer, in the coordinates of the sea: only the thing itself gets wet. */
    void drawWaterOver(Canvas canvas, float alpha) {
        for (int i = SURFACE; i < LINES.length; i++) {
            drawLine(canvas, i, over, alpha);
        }
    }

    private void drawLine(Canvas canvas, int line, Paint paint, float alpha) {
        final int color = colorOf(line), shown = Math.round(Color.alpha(color) * alpha);
        if (shown == 0 || getHeight() == 0) {
            return;
        }
        updatePath(line);
        paint.setColor(ColorUtils.setAlphaComponent(color, shown));
        canvas.save();
        canvas.translate(shiftOf(line) * dp(LINES[line][0]), middleOf(line));
        canvas.drawPath(paths[line], paint);
        canvas.restore();
    }
}
