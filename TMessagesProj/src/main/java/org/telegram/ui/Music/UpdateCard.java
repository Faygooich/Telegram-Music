package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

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
 * Musigram: a new version is out. A card like the others, with a glow behind the logo. A light runs over the button from
 * time to time.
 */
@SuppressLint("ViewConstructor")
class UpdateCard extends LinearLayout {

    private static final int LOGO = 56, PADDING = 16, GLOW = 80;

    private final View logo;
    private final Drawable mark;
    private final TextView title, info;
    private final ShineButton button;
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG), tile = new Paint(Paint.ANTI_ALIAS_FLAG);

    UpdateCard(Context context, Runnable onClick) {
        super(context);
        setOrientation(VERTICAL);
        setWillNotDraw(false);
        setPadding(dp(PADDING), dp(PADDING), dp(PADDING), dp(PADDING));
        setOnClickListener(v -> onClick.run());
        mark = ContextCompat.getDrawable(context, R.drawable.musigram_icon_mark).mutate();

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
        title.setTextColor(MusicUi.text());
        info.setTextColor(MusicUi.gray());
        tile.setShader(new LinearGradient(0, 0, dp(LOGO), dp(LOGO), MusicUi.bright(), MusicUi.button(), Shader.TileMode.CLAMP));
        mark.setColorFilter(new PorterDuffColorFilter(MusicUi.onButton(), PorterDuff.Mode.SRC_IN));
        glow.setShader(new RadialGradient(0, 0, dp(GLOW), ColorUtils.setAlphaComponent(MusicUi.bright(), MusicUi.isDark() ? 0x48 : 0x2A), ColorUtils.setAlphaComponent(MusicUi.bright(), 0), Shader.TileMode.CLAMP));
        button.updateColors();
        setForeground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
        logo.invalidate();
        invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final View row = getChildAt(0);
        final float x = row.getLeft() + logo.getLeft() + logo.getWidth() / 2f, y = row.getTop() + logo.getTop() + logo.getHeight() / 2f;
        canvas.translate(x, y);
        canvas.drawCircle(0, 0, dp(GLOW), glow);
        canvas.translate(-x, -y);
    }

    /** A main button with a light that runs over it. */
    private static class ShineButton extends FrameLayout {

        private static final int RUN = 900, PAUSE = 2600;

        private final TextView text;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Matrix matrix = new Matrix();
        private LinearGradient gradient;
        private ValueAnimator animator;
        private float progress;
        private final Runnable run = this::run;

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
            fill.setColor(MusicUi.button());
            text.setTextColor(MusicUi.onButton());
            final int light = ColorUtils.setAlphaComponent(MusicUi.onButton(), 0x4D);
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
                postDelayed(run, PAUSE);
            }
        }

        /** Nothing is drawn again between the runs. The pause does not depend on the speed of animations in the system. */
        private void run() {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(RUN);
            animator.setInterpolator(CubicBezierInterpolator.EASE_BOTH);
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
            postDelayed(run, RUN + PAUSE);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            removeCallbacks(run);
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            progress = 0f;
        }
    }
}
