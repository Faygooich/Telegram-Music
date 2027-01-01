package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.WaveStarters;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.ScaleStateListAnimator;

import java.util.ArrayList;
import java.util.Collection;

/** Musigram: the genres to choose from, as pills in rows over the sea. A chosen one looks like the play button. */
@SuppressLint("ViewConstructor")
class GenreChips extends ViewGroup {

    private static final int HEIGHT = 42, GAP = 7, SIDE = 13, MAX_WIDTH = 420;

    private final ArrayList<Chip> chips = new ArrayList<>();
    private final Runnable onChanged;
    private int text, glass, selectedText, selected;

    GenreChips(Context context, Runnable onChanged) {
        super(context);
        this.onChanged = onChanged;
        setClipChildren(false);
        for (String genre : WaveStarters.genres()) {
            final Chip chip = new Chip(context, genre);
            chips.add(chip);
            addView(chip);
        }
    }

    private static String nameOf(String genre) {
        switch (genre) {
            case "pop":
                return getString(R.string.MusigramGenrePop);
            case "rock":
                return getString(R.string.MusigramGenreRock);
            case "metal":
                return getString(R.string.MusigramGenreMetal);
            case "punk":
                return getString(R.string.MusigramGenrePunk);
            case "rap":
                return getString(R.string.MusigramGenreRap);
            case "electronic":
                return getString(R.string.MusigramGenreElectronic);
            case "house":
                return getString(R.string.MusigramGenreHouse);
            case "dnb":
                return getString(R.string.MusigramGenreDnb);
            case "phonk":
                return getString(R.string.MusigramGenrePhonk);
            case "kpop":
                return getString(R.string.MusigramGenreKpop);
            case "jazz":
                return getString(R.string.MusigramGenreJazz);
            case "classical":
                return getString(R.string.MusigramGenreClassical);
            case "medieval":
                return getString(R.string.MusigramGenreMedieval);
            case "chill":
                return getString(R.string.MusigramGenreChill);
            case "ost":
                return getString(R.string.MusigramGenreOst);
            case "retro":
                return getString(R.string.MusigramGenreRetro);
            case "latin":
                return getString(R.string.MusigramGenreLatin);
            default:
                return genre;
        }
    }

    void setColors(WaveColors colors) {
        text = colors.text;
        glass = ColorUtils.setAlphaComponent(colors.glass, 0x80);
        selected = colors.button;
        selectedText = colors.onButton;
        for (Chip chip : chips) {
            chip.setChosen(chip.chosen);
        }
    }

    void setGenres(Collection<String> genres) {
        for (Chip chip : chips) {
            chip.cancel();
            chip.setSelected(genres.contains(chip.genre));
            chip.setChosen(chip.isSelected() ? 1 : 0);
        }
    }

    ArrayList<String> getGenres() {
        final ArrayList<String> result = new ArrayList<>();
        for (Chip chip : chips) {
            if (chip.isSelected()) {
                result.add(chip.genre);
            }
        }
        return result;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        for (Chip chip : chips) {
            chip.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(dp(HEIGHT), MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(width, place(width, false));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        place(right - left, true);
    }

    /**
     * As few rows as there can be, and all nearly of the same length: no chip is left alone in the last one.
     *
     * @return where each row ends
     */
    static int[] rows(int[] widths, int gap, int most) {
        final int count = widths.length;
        // for the chips from each one to the end: the fewest rows, the least sum of squares of what is left empty, the end of the first row
        final int[] rows = new int[count + 1], ends = new int[count];
        final double[] empty = new double[count + 1];
        for (int from = count - 1; from >= 0; from--) {
            int row = -gap;
            rows[from] = Integer.MAX_VALUE;
            for (int to = from + 1; to <= count; to++) {
                row += gap + widths[to - 1];
                if (to > from + 1 && row > most) {
                    break;
                }
                final double left = Math.max(0, most - row), all = left * left + empty[to];
                if (rows[to] + 1 < rows[from] || rows[to] + 1 == rows[from] && all < empty[from]) {
                    rows[from] = rows[to] + 1;
                    empty[from] = all;
                    ends[from] = to;
                }
            }
        }
        final int[] result = new int[rows[0]];
        for (int i = 0, from = 0; i < result.length; i++) {
            result[i] = from = ends[from];
        }
        return result;
    }

    /** Rows in the middle. @return the height of all */
    private int place(int width, boolean layout) {
        final int[] widths = new int[chips.size()];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = chips.get(i).getMeasuredWidth();
        }
        int y = 0, from = 0;
        for (int to : rows(widths, dp(GAP), Math.min(width, dp(MAX_WIDTH)))) {
            int row = -dp(GAP);
            for (int i = from; i < to; i++) {
                row += dp(GAP) + widths[i];
            }
            int x = (width - row) / 2;
            for (; from < to; from++) {
                final View chip = chips.get(from);
                if (layout) {
                    chip.layout(x, y, x + chip.getMeasuredWidth(), y + chip.getMeasuredHeight());
                }
                x += chip.getMeasuredWidth() + dp(GAP);
            }
            y += dp(HEIGHT + GAP);
        }
        return Math.max(0, y - dp(GAP));
    }

    private class Chip extends TextView {
        final String genre;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        /** From 0 to 1. */
        private float chosen;
        private ValueAnimator animator;

        Chip(Context context, String genre) {
            super(context);
            this.genre = genre;
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            setTypeface(AndroidUtilities.bold());
            setSingleLine(true);
            setIncludeFontPadding(false);
            setGravity(Gravity.CENTER);
            setPadding(dp(SIDE), 0, dp(SIDE), 0);
            setText(nameOf(genre));
            setOnClickListener(v -> toggle());
            ScaleStateListAnimator.apply(this, 0.06f, 1.2f);
        }

        private void toggle() {
            setSelected(!isSelected());
            cancel();
            final float end = isSelected() ? 1 : 0;
            if (SharedConfig.animationsEnabled()) {
                animator = ValueAnimator.ofFloat(chosen, end);
                animator.addUpdateListener(animation -> setChosen((float) animation.getAnimatedValue()));
                animator.setDuration(220);
                animator.setInterpolator(CubicBezierInterpolator.EASE_OUT);
                animator.start();
            } else {
                setChosen(end);
            }
            onChanged.run();
        }

        private void cancel() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        private void setChosen(float chosen) {
            this.chosen = chosen;
            paint.setColor(ColorUtils.blendARGB(glass, selected, chosen));
            setTextColor(ColorUtils.blendARGB(text, selectedText, chosen));
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            final float radius = getHeight() / 2f;
            final int left = getScrollX(); // a centered line is scrolled far to the right by the view itself
            canvas.drawRoundRect(left, 0, left + getWidth(), getHeight(), radius, radius, paint);
            super.onDraw(canvas);
        }
    }
}
