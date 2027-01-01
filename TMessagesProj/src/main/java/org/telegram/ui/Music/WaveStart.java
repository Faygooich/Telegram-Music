package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.AndroidUtilities.lerp;
import static org.telegram.messenger.LocaleController.getString;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.Collection;

/**
 * Musigram: the page of the wave before the music: the name of the mode and the play button that floats in the sea. When the
 * music begins, the button comes out of the water and becomes the one of the player.
 */
@SuppressLint("ViewConstructor")
class WaveStart extends FrameLayout {

    private static final int RADIUS = 90, MIN_RADIUS = 44, HALO = 14, NAMES_TOP = 22, NAMES = 62;
    /** Share of the radius between the middle of the button and the water. */
    private static final float ABOVE = 0.42f;
    private static final CubicBezierInterpolator MOVE = new CubicBezierInterpolator(.45, 0, .15, 1);

    private final WaveView sea;
    private final LinearLayout names;
    private final TextView name, about;
    private final View button;
    private final Drawable play, pause;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float radius = dp(RADIUS);
    private float endX, endY, endRadius;
    /** From 0, before the music, to 1, the player. */
    private float time;
    /** From 0 to 1: the finger holds the button under the water. */
    private float pressed;
    private boolean down;
    private ValueAnimator pressing;
    private boolean waiting;

    /* the choice of genres */

    /** With the genres the water is lower and the button smaller: they need the place. */
    private static final float PICK_SURFACE = 0.78f;
    private static final int PICK_RADIUS = 58, PICK_MIN_RADIUS = 36, SKIP = 44;
    private final ScrollView scroll;
    private final GenreChips genres;
    private final TextView skip;
    /** From 0, the usual page, to 1, the genres. */
    private float pick;
    /** From 0 to 1: how much of the button is seen, a dim one has nothing to start with. */
    private float ready = 1;
    private ValueAnimator readying;
    private boolean needsGenre;

    WaveStart(Context context, WaveView sea, Runnable onPlay) {
        super(context);
        this.sea = sea;
        play = icon(R.drawable.musigram_play);
        pause = icon(R.drawable.musigram_pause);

        names = new LinearLayout(context);
        names.setOrientation(LinearLayout.VERTICAL);
        name = MusicUi.label(context, 32, true);
        about = MusicUi.label(context, 16, false);
        for (TextView view : new TextView[]{name, about}) {
            view.setGravity(Gravity.CENTER);
        }
        names.addView(name, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38, 20, 0, 20, 0));
        names.addView(about, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 22, 16, 2, 16, 0));
        addView(names, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        // the button is drawn with the water over it, this is only the place to tap
        button = new View(context) {
            @Override
            protected void drawableStateChanged() {
                super.drawableStateChanged();
                press(isPressed());
            }
        };
        button.setOnClickListener(v -> onPlay.run());
        addView(button, LayoutHelper.createFrame(RADIUS * 2, RADIUS * 2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        genres = new GenreChips(context, this::updateReady);
        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(28));
        scroll.addView(genres, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        scroll.setVisibility(GONE);
        addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 0, Gravity.TOP, 12, 0, 12, 0));
        skip = MusicUi.label(context, 15, true);
        skip.setGravity(Gravity.CENTER);
        skip.setPadding(dp(22), 0, dp(22), 0);
        skip.setVisibility(GONE);
        addView(skip, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, SKIP, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
    }

    /**
     * @param chosen genres that are on
     * @param needed the button does nothing until there is a genre
     * @param skipText what the small button under the large one says
     */
    void setGenres(Collection<String> chosen, boolean needed, String skipText, Runnable onSkip) {
        genres.setGenres(chosen);
        scroll.scrollTo(0, 0);
        needsGenre = needed;
        skip.setText(skipText);
        skip.setOnClickListener(v -> onSkip.run());
        updateReady();
    }

    /** The genres are not asked for any more. */
    void endGenres() {
        needsGenre = false;
        updateReady();
    }

    ArrayList<String> getGenres() {
        return genres.getGenres();
    }

    private void updateReady() {
        final float end = needsGenre && genres.getGenres().isEmpty() ? 0 : 1;
        if (readying != null) {
            readying.cancel();
        }
        readying = ValueAnimator.ofFloat(ready, end);
        readying.addUpdateListener(animation -> {
            ready = (float) animation.getAnimatedValue();
            invalidate();
        });
        readying.setDuration(220);
        readying.start();
    }

    /** @param pick from 0, the usual page, to 1, the genres */
    void setPick(float pick) {
        this.pick = pick;
        showPick();
    }

    private void showPick() {
        final float shown = pick * (1 - part(time, 0, 0.22f));
        for (View view : new View[]{scroll, skip}) {
            view.setVisibility(shown > 0 ? VISIBLE : GONE);
            view.setAlpha(shown);
        }
    }

    private Drawable icon(int res) {
        return getContext().getDrawable(res).mutate();
    }

    void setColors(WaveColors colors) {
        name.setTextColor(colors.text);
        about.setTextColor(colors.text);
        fill.setColor(colors.button);
        play.setColorFilter(new PorterDuffColorFilter(colors.play, PorterDuff.Mode.SRC_IN));
        pause.setColorFilter(new PorterDuffColorFilter(colors.play, PorterDuff.Mode.SRC_IN));
        genres.setColors(colors);
        skip.setTextColor(colors.pale);
        skip.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(SKIP / 2f), 0, colors.ripple));
        invalidate();
    }

    /**
     * @param top, bottom of the space between the header and the modes
     * @param pickBottom of the space for the genres: there are no modes under them
     * @param picking the page goes to the genres or is there
     */
    void setSpace(int width, int top, int bottom, int pickBottom, boolean picking) {
        final float surface = top + (bottom - top) * 0.56f;
        final float names = top + dp(NAMES_TOP + NAMES);
        // the highest water still leaves the button under the name
        final float usual = Math.max(dp(MIN_RADIUS), Math.min(dp(RADIUS), (surface - names - dp(64)) / (1 + ABOVE)));
        final float pickSurface = top + (pickBottom - top) * PICK_SURFACE;
        final float small = Math.max(dp(PICK_MIN_RADIUS), Math.min(dp(PICK_RADIUS), (pickBottom - top) * 0.1f));
        radius = lerp(usual, small, pick);
        sea.setSurface(picking ? pickSurface : surface);
        this.names.setTranslationY(top + dp(NAMES_TOP));
        setGenresSpace(width - dp(24), Math.round(names) + dp(14), Math.round(pickSurface - small * (1 + ABOVE)) - dp(HALO + 12));
        skip.setTranslationY(Math.min(pickBottom - dp(SKIP), pickSurface + small * (1 - ABOVE) + dp(HALO + 12)));
        final int side = Math.round((picking ? small : usual) * 2);
        final LayoutParams params = (LayoutParams) button.getLayoutParams();
        if (params.width != side) {
            params.width = params.height = side;
            button.post(button::requestLayout);
        }
        invalidate();
    }

    private void setGenresSpace(int width, int top, int bottom) {
        final int space = Math.max(0, bottom - top);
        genres.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        final int height = Math.min(space, genres.getMeasuredHeight());
        scroll.setTranslationY(top + (space - height) * 0.35f);
        final LayoutParams params = (LayoutParams) scroll.getLayoutParams();
        if (params.height != height) {
            params.height = height;
            scroll.post(scroll::requestLayout);
        }
    }

    /** The place of the button in the player. */
    void setEnd(float x, float y, float radius) {
        endX = x;
        endY = y;
        endRadius = radius;
    }

    void setMode(String name, String about, boolean waiting) {
        this.waiting = waiting;
        button.setContentDescription(getString(R.string.MusigramPlay) + ", " + name);
        final boolean shown = isShown() && this.name.length() > 0;
        setText(this.name, name, shown);
        setText(this.about, about, shown);
        invalidate();
    }

    private static void setText(TextView view, String text, boolean animated) {
        if (text.equals(view.getTag())) {
            return;
        }
        view.setTag(text);
        view.animate().cancel();
        if (!animated) {
            view.setText(text);
            view.setAlpha(1);
            view.setTranslationY(0);
            return;
        }
        view.animate().alpha(0).translationY(-dp(6)).setDuration(110).withEndAction(() -> {
            view.setText(text);
            view.setTranslationY(dp(8));
            view.animate().alpha(1).translationY(0).setDuration(260).setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
        }).start();
    }

    private void press(boolean down) {
        if (this.down == down) {
            return;
        }
        this.down = down;
        if (pressing != null) {
            pressing.cancel();
        }
        pressing = ValueAnimator.ofFloat(pressed, down ? 1 : 0);
        pressing.addUpdateListener(animation -> {
            pressed = (float) animation.getAnimatedValue();
            invalidate();
        });
        pressing.setDuration(down ? 140 : 420);
        pressing.setInterpolator(down ? CubicBezierInterpolator.EASE_OUT : CubicBezierInterpolator.EASE_OUT_BACK);
        pressing.start();
    }

    /** @param time from 0, before the music, to 1, the player */
    void setTime(float time) {
        this.time = time;
        setVisibility(time < 1 ? VISIBLE : INVISIBLE);
        button.setVisibility(time == 0 ? VISIBLE : INVISIBLE);
        final float gone = part(time, 0, 0.22f);
        names.setAlpha(1 - gone);
        names.setScaleX(1 - 0.04f * gone);
        names.setScaleY(1 - 0.04f * gone);
        showPick();

        final float flow = smooth(part(time, 0.06f, 0.84f));
        // the wave comes up, takes the button along and goes down: the player is what it leaves
        sea.setStart(1 - flow, (float) Math.sin(Math.PI * flow) * dp(84));
        invalidate();
    }

    /** From 0 to 1 while the time goes from one moment to another. */
    static float part(float time, float from, float to) {
        return Math.max(0, Math.min(1, (time - from) / (to - from)));
    }

    static float smooth(float value) {
        return value * value * (3 - 2 * value);
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        super.dispatchDraw(canvas);
        final float move = MOVE.getInterpolation(part(time, 0.14f, 0.74f));
        final float middle = getWidth() / 2f;
        final float dip = (float) Math.sin(Math.PI * part(time, 0, 0.24f));
        final float floating = sea.getSurface() - radius * ABOVE + sea.getSwell(middle) * 0.5f + dpf2(9) * pressed + dpf2(16) * dip;
        final float x = lerp(middle, endX, move), y = lerp(floating, endY, move);
        final float r = lerp(radius * (1 - 0.04f * pressed), endRadius, move);
        final float wet = 1 - smooth(part(time, 0.2f, 0.52f));
        button.setTranslationY(y - button.getHeight() / 2f);

        final float pulse = waiting && sea.isMoving() ? 0.5f + 0.5f * (float) Math.sin(SystemClock.elapsedRealtime() / 180f) : 0;
        final float ring = r + dpf2(HALO) * (1 - move) * (1 + 0.5f * pulse);
        // in its own layer: the water is drawn only over the button, and its edge stays smooth
        final int layer = canvas.saveLayerAlpha(x - ring - 1, y - ring - 1, x + ring + 1, y + ring + 1, Math.round(255 * lerp(0.4f, 1, ready)));
        halo.setColor(fill.getColor());
        halo.setAlpha((int) (0x29 * (1 - move)));
        canvas.drawCircle(x, y, ring, halo);
        canvas.drawCircle(x, y, r, fill);
        // one icon is gone before the other comes
        final float out = smooth(part(time, 0.28f, 0.46f)), in = smooth(part(time, 0.44f, 0.64f));
        canvas.save();
        canvas.rotate(sea.getSlope(middle) * 0.2f * (1 - move), x, y);
        drawIcon(canvas, play, x, y, r, 1 - out, out * 60);
        drawIcon(canvas, pause, x, y, r, in, (in - 1) * 60);
        canvas.restore();
        if (wet > 0) {
            sea.drawWaterOver(canvas, wet);
        }
        canvas.restoreToCount(layer);

        if (sea.isMoving() && getVisibility() == VISIBLE) {
            postInvalidateOnAnimation();
        }
    }

    private static void drawIcon(Canvas canvas, Drawable icon, float x, float y, float radius, float shown, float angle) {
        if (shown <= 0) {
            return;
        }
        // the icon is half as wide as the button, as in the player
        final int half = Math.round(radius / 2);
        canvas.save();
        canvas.translate(x, y);
        canvas.rotate(angle);
        canvas.scale(0.5f + 0.5f * shown, 0.5f + 0.5f * shown);
        icon.setBounds(-half, -half, half, half);
        icon.setAlpha(Math.round(255 * shown));
        icon.draw(canvas);
        canvas.restore();
    }
}
