package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;

/**
 * Musigram: a new version is out. Drawn like the covers of profiles and gifts in Telegram: a gradient with a glow behind
 * the logo and small notes scattered around it. A light runs over the button from time to time.
 */
@SuppressLint("ViewConstructor")
class UpdateCard extends LinearLayout {

    private static final int LOGO = 56, PADDING = 16;
    /** Notes around the center of the logo: x, y, size in dp, tilt in degrees, opacity. */
    private static final float[][] NOTES = {
        {-24, -37, 12, -14, 0.22f}, {12, -38, 10, 12, 0.20f}, {48, -38, 11, 18, 0.20f}, {-37, 33, 12, 10, 0.18f},
        {4, 37, 11, -12, 0.18f}, {37, 37, 11, -16, 0.16f}, {86, -37, 10, -10, 0.16f}, {76, 38, 10, 14, 0.14f},
        {126, -38, 11, 16, 0.13f}, {122, 37, 11, -14, 0.11f}, {168, -37, 10, -12, 0.10f}, {208, -38, 11, 12, 0.09f},
        {172, 38, 10, -10, 0.08f}, {250, -37, 10, 14, 0.07f}
    };

    private final View logo;
    private final Drawable mark, note;
    private final TextView title, info;
    private final ShineButton button;
    private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG), tile = new Paint(Paint.ANTI_ALIAS_FLAG);

    UpdateCard(Context context, Runnable onClick) {
        super(context);
        setOrientation(VERTICAL);
        setWillNotDraw(false);
        setPadding(dp(PADDING), dp(PADDING), dp(PADDING), dp(PADDING));
        setOnClickListener(v -> onClick.run());
        mark = ContextCompat.getDrawable(context, R.drawable.musigram_icon_mark).mutate();
        note = ContextCompat.getDrawable(context, R.drawable.musigram_note).mutate();

        final LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        logo = new View(context) {
            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                canvas.drawRoundRect(0, 0, getWidth(), getHeight(), dp(16), dp(16), tile);
                // the mark takes less than a half of its picture: the rest is the margin of an app icon
                final int out = (int) (getWidth() * 0.22f);
                mark.setBounds(-out, -out, getWidth() + out, getHeight() + out);
                mark.draw(canvas);
            }
        };
        row.addView(logo, LayoutHelper.createLinear(LOGO, LOGO));
        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(VERTICAL);
        title = MusicUi.label(context, 18, true);
        texts.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        info = MusicUi.label(context, 14, false);
        info.setSingleLine(false);
        info.setLineSpacing(dp(2), 1f);
        info.setText(getString(R.string.MusigramUpdateAbout));
        texts.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 5, 0, 0));
        row.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 14, 0, 0, 0));
        addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        button = new ShineButton(context);
        button.setOnClickListener(v -> onClick.run());
        addView(button, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 0, PADDING, 0, 0));
        updateColors();
    }

    void setVersion(String version) {
        title.setText(formatString(R.string.MusigramUpdate, version));
    }

    void updateColors() {
        final int on = MusicUi.onButton();
        title.setTextColor(on);
        info.setTextColor(ColorUtils.setAlphaComponent(on, 0xE0));
        tile.setColor(on);
        mark.setColorFilter(new PorterDuffColorFilter(MusicUi.button(), PorterDuff.Mode.SRC_IN));
        note.setColorFilter(new PorterDuffColorFilter(on, PorterDuff.Mode.SRC_IN));
        button.updateColors();
        setForeground(Theme.createSelectorDrawable(0x1FFFFFFF, Theme.RIPPLE_MASK_ALL));
        updateShaders();
        logo.invalidate();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateShaders();
    }

    private void updateShaders() {
        if (getWidth() == 0 || getHeight() == 0) {
            return;
        }
        background.setShader(new LinearGradient(0, 0, getWidth(), getHeight(), MusicUi.button(), MusicUi.deepButton(), Shader.TileMode.CLAMP));
        final int light = MusicUi.onButton();
        glow.setShader(new RadialGradient(0, 0, dp(110), ColorUtils.setAlphaComponent(light, 0x38), ColorUtils.setAlphaComponent(light, 0), Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        canvas.drawRect(0, 0, getWidth(), getHeight(), background);
        final View row = getChildAt(0);
        canvas.save();
        canvas.translate(row.getLeft() + logo.getLeft() + logo.getWidth() / 2f, row.getTop() + logo.getTop() + logo.getHeight() / 2f);
        canvas.drawCircle(0, 0, dp(110), glow);
        for (float[] spot : NOTES) {
            final int half = dp(spot[2] / 2f);
            canvas.save();
            canvas.translate(dpf2(spot[0]), dpf2(spot[1]));
            canvas.rotate(spot[3]);
            note.setBounds(-half, -half, half, half);
            note.setAlpha((int) (255 * spot[4]));
            note.draw(canvas);
            canvas.restore();
        }
        canvas.restore();
    }

    /** A pill in the color of the texts of the card, with a light that runs over it. */
    private static class ShineButton extends FrameLayout {

        private static final int RUN = 900, PAUSE = 2600;

        private final TextView text;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Matrix matrix = new Matrix();
        private LinearGradient gradient;
        private ValueAnimator animator;
        private float progress;

        ShineButton(Context context) {
            super(context);
            setWillNotDraw(false);
            ScaleStateListAnimator.apply(this, 0.03f, 1.2f);
            text = MusicUi.label(context, 16, true);
            text.setText(getString(R.string.MusigramUpdateGet));
            text.setGravity(Gravity.CENTER);
            addView(text, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }

        void updateColors() {
            fill.setColor(MusicUi.onButton());
            text.setTextColor(MusicUi.button());
            final int light = ColorUtils.setAlphaComponent(MusicUi.button(), 0x40);
            gradient = new LinearGradient(0, 0, dp(90), dp(24), new int[]{light & 0xFFFFFF, light, light & 0xFFFFFF}, null, Shader.TileMode.CLAMP);
            shine.setShader(gradient);
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            rect.set(0, 0, getWidth(), getHeight());
            canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, fill);
            if (progress > 0f && progress < 1f) {
                matrix.setTranslate(AndroidUtilities.lerp(-dp(120), getWidth() + dp(30), progress), 0);
                gradient.setLocalMatrix(matrix);
                canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, shine);
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (SharedConfig.animationsEnabled()) {
                run();
            }
        }

        /** Nothing is drawn again between the runs. */
        private void run() {
            final ValueAnimator run = ValueAnimator.ofFloat(0f, 1f);
            animator = run;
            run.setStartDelay(PAUSE);
            run.setDuration(RUN);
            run.setInterpolator(CubicBezierInterpolator.EASE_BOTH);
            run.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            run.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (animator == run) {
                        // not from inside the end: with the animations of the system off it would never return
                        post(() -> {
                            if (animator == run) {
                                ShineButton.this.run();
                            }
                        });
                    }
                }
            });
            run.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            final ValueAnimator run = animator;
            animator = null;
            progress = 0f;
            if (run != null) {
                run.cancel();
            }
        }
    }
}
