package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.Utilities;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.List;

/** Musigram: folders, scopes or modes side by side on one glass, a pill slides to the chosen one. Scrolls when there are many. */
@SuppressLint("ViewConstructor")
class GlassTabs extends FrameLayout {

    static final int HEIGHT = 42;

    private final HorizontalScrollView scroll;
    private final Row row;
    private final ArrayList<TextView> tabs = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int text, selectedText;
    private int from = -1, to = -1;
    private float progress = 1;
    private ValueAnimator animator;

    GlassTabs(Context context) {
        super(context);
        scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        scroll.setFillViewport(true);
        scroll.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
            }
        });
        scroll.setClipToOutline(true);
        row = new Row(context);
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        scroll.addView(row, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
    }

    /** @param tail stands after the last one, null for nothing */
    void setTabs(List<String> names, @Nullable View tail, Utilities.Callback<Integer> onSelected) {
        if (animator != null) {
            animator.cancel();
        }
        from = to = -1;
        progress = 1;
        tabs.clear();
        row.removeAllViews();
        for (int i = 0; i < names.size(); i++) {
            final int index = i;
            final TextView tab = MusicUi.label(getContext(), 14, true);
            tab.setText(names.get(i));
            tab.setTextColor(text);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(dp(9), 0, dp(9), 0);
            tab.setOnClickListener(v -> onSelected.run(index));
            tabs.add(tab);
            row.addView(tab, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, 1f));
        }
        if (tail != null) {
            row.addView(tail, LayoutHelper.createLinear(HEIGHT - 8, LayoutHelper.MATCH_PARENT));
        }
    }

    TextView getTab(int index) {
        return tabs.get(index);
    }

    void setColors(int text, int selectedText, int pill) {
        this.text = text;
        this.selectedText = selectedText;
        paint.setColor(pill);
        setProgress(progress);
    }

    /** @param index -1 for none */
    void select(int index) {
        if (to == index) {
            return;
        }
        if (animator != null) {
            animator.cancel();
        }
        from = to;
        to = index;
        for (int i = 0; i < tabs.size(); i++) {
            tabs.get(i).setSelected(i == index);
        }
        final TextView shown = tabs.get(Math.max(from, to));
        if (shown.getWidth() == 0) { // just made
            setProgress(1);
        } else {
            animator = ValueAnimator.ofFloat(0, 1);
            animator.addUpdateListener(animation -> setProgress((float) animation.getAnimatedValue()));
            animator.setDuration(320);
            animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            animator.start();
        }
        reveal(index);
    }

    /** Scrolls to a tab that does not fit. */
    void reveal(int index) {
        if (index < 0 || index >= tabs.size()) {
            return;
        }
        final View tab = tabs.get(index);
        // a tab that was just made has no place yet
        scroll.post(() -> scroll.smoothScrollTo(tab.getLeft() - (scroll.getWidth() - tab.getWidth()) / 2, 0));
    }

    private void setProgress(float progress) {
        this.progress = progress;
        for (int i = 0; i < tabs.size(); i++) {
            final float selected = i == to ? progress : i == from ? 1 - progress : 0;
            tabs.get(i).setTextColor(ColorUtils.blendARGB(text, selectedText, selected));
        }
        row.invalidate();
    }

    private class Row extends LinearLayout {
        Row(Context context) {
            super(context);
        }

        @Override
        protected void dispatchDraw(@NonNull Canvas canvas) {
            final float shown = to < 0 ? 1 - progress : from < 0 ? progress : 1;
            if ((from >= 0 || to >= 0) && shown > 0) {
                final View start = tabs.get(from >= 0 ? from : to), end = tabs.get(to >= 0 ? to : from);
                final float left = start.getLeft() + (end.getLeft() - start.getLeft()) * progress;
                final float right = start.getRight() + (end.getRight() - start.getRight()) * progress;
                final float radius = start.getHeight() / 2f;
                final int alpha = paint.getAlpha();
                paint.setAlpha((int) (alpha * shown));
                canvas.drawRoundRect(left, start.getTop(), right, start.getBottom(), radius, radius, paint);
                paint.setAlpha(alpha);
            }
            super.dispatchDraw(canvas);
        }
    }
}
