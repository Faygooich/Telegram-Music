package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.AndroidUtilities.lerp;

import android.animation.ValueAnimator;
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

import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;

/**
 * Musigram: the sea behind the wave. Under the player it is the same for all modes and moves while the music plays. Before
 * the music the chosen mode is its weather: how high the water is, how large the waves are and what color they have.
 */
class WaveView extends View {

    /** Under the player: length, height, distance of the middle from the bottom, all in dp, seconds for one length (less than 0 to the left). */
    private static final float[][] LINES = {{183, 17, 580, -7}, {130, 12, 490, 5}, {183, 14, 390, -7}, {98, 7, 270, 6}, {183, 10, -20, -9}};

    /** Before the music: height and distance from the surface. The line of the surface has the color of the weather, the others are in {@link WaveColors}. */
    private static final float[][] START_LINES = {{16, -90}, {12, -50}, {14, 0}, {12, 78}, {10, 168}};
    private static final int SURFACE = 2;
    /** How much of the growth of the waves goes to the distances behind the surface. */
    private static final float FAR_SPREAD = 0.7f;

    /** Of the modes in the order of their tabs: share of the height of the waves, rise of the water in dp, speed. */
    private static final float[][] WEATHER = {{1f, 0, 1.6f}, {1.35f, 36, 2.2f}, {0.35f, -44, 0.8f}, {1.8f, -14, 3.2f}};
    /** While the first track is being chosen the sea hurries. */
    private static final float HURRY = 1.8f;
    /** Milliseconds in which the weather comes most of the way to the new one. */
    private static final float WEATHER_TIME = 240;

    /** Milliseconds from rest to the whole speed. */
    private static final float EASE = 800;
    /** The sea is slow: its reflection in the glass does not need every frame. */
    private static final int GLASS_EVERY = 32;

    /** A splash, all in dp: height, width of its wave, how far it goes in a second; and the milliseconds it lasts. */
    private static final float SPLASH_HEIGHT = 30, SPLASH_WIDTH = 46, SPLASH_SPEED = 260;
    private static final long SPLASH_TIME = 1400;
    private static final int SPLASH_STEP = 4;
    /** Milliseconds in which the waves come most of the way to their new places. */
    private static final float STIR_TIME = 320;

    private final Paint background = new Paint(), paint = new Paint(Paint.ANTI_ALIAS_FLAG), over = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] paths = new Path[LINES.length];
    /** Heights the paths were made for. */
    private final float[] pathHeights = new float[LINES.length];
    private boolean running;
    private float speed, time;
    private long lastFrame, lastMove;
    private final Runnable onMoved;
    private WaveColors colors = WaveColors.get();
    /** Without the sea: the color of the cover at the top, now and at the end of its change. */
    private int backdrop = colors.bottom, backdropTarget = colors.bottom;
    private ValueAnimator backdropAnimator;

    /** From 0, the sea under the player, to 1, the sea before the music. */
    private float start;
    private float surge;
    private int weather = -1;
    private boolean hurry;
    private float heights = 1, rise, rate = 1, surface = -1, surfaceTo;
    /** The color of the water in parts, so that it can come closer to the new one little by little. */
    private final float[] water = new float[4];

    private final Path splashPath = new Path();
    private float splashX;
    private long splashAt;
    /** By line: how much higher it is and how far it has moved since the waves were stirred, now and in the end. */
    private final float[] stirHeight = new float[LINES.length], stirHeightTo = new float[LINES.length];
    private final float[] stirShift = new float[LINES.length], stirShiftTo = new float[LINES.length];
    private boolean stirring;

    /** @param onMoved the glass over the sea has to be drawn again */
    WaveView(Context context, Runnable onMoved) {
        super(context);
        this.onMoved = onMoved;
        over.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
    }

    /** The theme has changed: the sea takes its color at once. */
    void setColors(WaveColors colors) {
        if (this.colors == colors) {
            return;
        }
        this.colors = colors;
        if (backdropAnimator != null) {
            backdropAnimator.cancel();
        }
        backdrop = backdropTarget = colors.bottom;
        if (weather >= 0) {
            changeWater(1);
        }
        updateBackground();
        invalidate();
    }

    private void updateBackground() {
        final int[] parts = isOff() ? MusicUi.backdropColors(backdrop) : new int[]{colors.top, colors.bottom};
        background.setShader(new LinearGradient(0, 0, 0, getHeight(), parts, null, Shader.TileMode.CLAMP));
    }

    /** There is no sea: nothing moves, and the page is as the usual player. */
    private boolean isOff() {
        return colors.look == MusicUi.WAVE_OFF;
    }

    /** Only without the sea, see {@link MusicUi#backdropOf}. */
    void setBackdrop(int color) {
        if (!isOff() || backdropTarget == color) {
            return;
        }
        backdropTarget = color;
        if (backdropAnimator != null) {
            backdropAnimator.cancel();
        }
        final int from = backdrop;
        backdropAnimator = ValueAnimator.ofFloat(0, 1);
        backdropAnimator.setDuration(350);
        backdropAnimator.addUpdateListener(animation -> {
            backdrop = ColorUtils.blendARGB(from, color, (float) animation.getAnimatedValue());
            updateBackground();
            invalidate();
        });
        backdropAnimator.start();
    }

    void setRunning(boolean running) {
        running &= !isOff();
        if (this.running != running) {
            this.running = running;
            lastFrame = 0;
            invalidate();
        }
    }

    /** The answer to a like: two waves go away from the heart. @param x of the heart */
    void splash(float x) {
        if (!isOff() && SharedConfig.animationsEnabled()) {
            splashX = x;
            splashAt = SystemClock.elapsedRealtime();
            invalidate();
        }
    }

    /** The answer to a skip: the waves go to other places and get other heights. */
    void stir() {
        if (isOff() || !SharedConfig.animationsEnabled()) {
            return;
        }
        for (int i = 0; i < LINES.length; i++) {
            stirHeightTo[i] = -0.3f + 0.6f * Utilities.random.nextFloat();
            stirShiftTo[i] += (0.25f + 0.25f * Utilities.random.nextFloat()) * (Utilities.random.nextBoolean() ? 1 : -1);
        }
        stirring = true;
        invalidate();
    }

    private void stir(float passed) {
        final float part = 1 - (float) Math.exp(-passed / STIR_TIME);
        float left = 0;
        for (int i = 0; i < LINES.length; i++) {
            stirHeight[i] += (stirHeightTo[i] - stirHeight[i]) * part;
            stirShift[i] += (stirShiftTo[i] - stirShift[i]) * part;
            left = Math.max(left, Math.max(Math.abs(stirHeightTo[i] - stirHeight[i]), Math.abs(stirShiftTo[i] - stirShift[i])));
        }
        stirring = left > 0.002f;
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
        if (isOff()) {
            surge = 0;
        }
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
        changeWater(part);
    }

    private void changeWater(float part) {
        final int color = colors.water[weather];
        water[0] += (Color.alpha(color) - water[0]) * part;
        water[1] += (Color.red(color) - water[1]) * part;
        water[2] += (Color.green(color) - water[2]) * part;
        water[3] += (Color.blue(color) - water[3]) * part;
    }

    /* the lines now */

    private float heightOf(int line) {
        return isOff() ? 0 : dpf2(lerp(LINES[line][1] * (1 + stirHeight[line]), START_LINES[line][0] * heights, start));
    }

    private float middleOf(int line) {
        float distance = START_LINES[line][1];
        if (distance < 0) {
            distance *= 1 + FAR_SPREAD * Math.max(0, heights - 1); // the lines behind are close to each other: large waves would cross
        }
        return lerp(getHeight() - dpf2(LINES[line][2]), surface - (isOff() ? 0 : rise) + dpf2(distance), start) - surge;
    }

    private int colorOf(int line) {
        if (start == 0) {
            return colors.lines[line];
        }
        final int color = line == SURFACE ? Color.argb((int) water[0], (int) water[1], (int) water[2], (int) water[3]) : colors.startLines[line];
        return ColorUtils.blendARGB(colors.lines[line], color, start);
    }

    /** From 0 to 1: how far the line has gone along its length. */
    private float shiftOf(int line) {
        final float shift = time / LINES[line][3] + stirShift[line];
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
        updateBackground();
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
        if (stirring) {
            stir(passed);
        }
        time += passed / 1000 * speed * lerp(1, rate, start);
        drawSea(canvas);
        final boolean moving = isMoving() || stirring || splashAt != 0;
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

    /** The line as {@link #updatePath} makes it, with the splash on it, in the coordinates of the view. */
    private Path splashPath(int line, long passed) {
        final float height = heightOf(line), middle = middleOf(line), length = dp(LINES[line][0]), shift = shiftOf(line);
        final float part = passed / (float) SPLASH_TIME, far = dpf2(SPLASH_SPEED) * passed / 1000, width = dpf2(SPLASH_WIDTH);
        final float high = dpf2(SPLASH_HEIGHT) * Math.min(1, part * 8) * (1 - part) * (1 - part);
        splashPath.rewind();
        final int step = dp(SPLASH_STEP), end = getWidth() + step;
        splashPath.moveTo(0, getHeight() * 1.5f);
        for (int x = 0; x <= end; x += step) {
            final float at = x / length - shift, along = (at - (float) Math.floor(at)) * 2;
            final float half = along < 1 ? along : along - 1, wave = 4 * height * half * (1 - half);
            final float from = (Math.abs(x - splashX) - far) / width;
            splashPath.lineTo(x, middle + (along < 1 ? -wave : wave) - high * (float) (Math.exp(-from * from) * Math.cos(from * 2)));
        }
        splashPath.lineTo(end, getHeight() * 1.5f);
        splashPath.close();
        return splashPath;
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
        paint.setColor(ColorUtils.setAlphaComponent(color, shown));
        final long splash = splashAt == 0 ? SPLASH_TIME : SystemClock.elapsedRealtime() - splashAt;
        if (splash < SPLASH_TIME) {
            canvas.drawPath(splashPath(line, splash), paint);
            return;
        }
        splashAt = 0;
        updatePath(line);
        canvas.save();
        canvas.translate(shiftOf(line) * dp(LINES[line][0]), middleOf(line));
        canvas.drawPath(paths[line], paint);
        canvas.restore();
    }
}
