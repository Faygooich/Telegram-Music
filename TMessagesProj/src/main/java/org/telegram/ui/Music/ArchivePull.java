package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.view.HapticFeedbackConstants;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.R;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.PullForegroundDrawable;

/**
 * Musigram: the archive over the top of a list, the way the list of chats in Telegram has it (see DialogsActivity). It is
 * out of sight until the list is pulled down hard, and hides again when it is scrolled away.
 */
class ArchivePull {

    private final MusicListView list;
    final PullForegroundDrawable drawable = new PullForegroundDrawable(getString(R.string.MusigramArchivePull), getString(R.string.MusigramArchiveRelease));
    private boolean shown, canShow;
    private long pullingSince;

    ArchivePull(MusicListView list) {
        this.list = list;
        drawable.setListView(list);
        drawable.setWillDraw(true);
        drawable.showHidden();
    }

    boolean isHidden() {
        return !shown;
    }

    void hide() {
        shown = canShow = false;
        pullingSince = 0;
        drawable.resetText();
        drawable.setPullProgress(0f);
        drawable.showHidden();
    }

    /** The row, when some of it is under the header; null when it is all out of sight. */
    private View visibleRow(int atLeast) {
        final View row = list.layoutManager.findViewByPosition(0);
        return row != null && row.getBottom() - list.getPaddingTop() >= atLeast ? row : null;
    }

    private boolean isDragging() {
        return list.getScrollState() == RecyclerView.SCROLL_STATE_DRAGGING;
    }

    /** How far the list goes: the finger pulls the archive with an effort, and nothing else brings it out. */
    int limit(int dy) {
        if (shown || dy >= 0) {
            return dy;
        }
        final int top = list.getPaddingTop();
        final View row = visibleRow(dp(1) + 1);
        if (isDragging()) {
            if (row == null) {
                return dy;
            }
            final float k = Math.min(1f, 1f + (row.getTop() - top) / (float) row.getMeasuredHeight());
            list.setOverScrollMode(View.OVER_SCROLL_NEVER);
            return Math.min(-1, (int) (dy * (PullForegroundDrawable.startPullParallax - PullForegroundDrawable.endPullParallax * k)));
        }
        if (row != null) {
            return dy;
        }
        final int first = Math.max(1, list.layoutManager.findFirstVisibleItemPosition());
        final View view = list.layoutManager.findViewByPosition(first);
        if (view == null) {
            return dy;
        }
        int left = top - view.getTop();
        for (int i = 1; i < first && left < -dy; i++) {
            left += list.heightAt(i);
        }
        return Math.max(dy, -Math.max(0, left));
    }

    void onScrolled(int used) {
        drawable.scrollDy = used;
        final View row = visibleRow(dp(4));
        if (row == null) {
            if (shown || pullingSince != 0) {
                hide();
            }
            return;
        }
        if (pullingSince == 0) {
            pullingSince = System.currentTimeMillis();
        }
        final float k = Math.min(1f, 1f + (row.getTop() - list.getPaddingTop()) / (float) row.getMeasuredHeight());
        if (!shown) {
            drawable.showHidden();
            final boolean enough = k > PullForegroundDrawable.SNAP_HEIGHT && System.currentTimeMillis() - pullingSince > PullForegroundDrawable.minPullingTime + 20;
            if (canShow != enough) {
                canShow = enough;
                haptic();
                drawable.colorize(enough);
            }
        }
        drawable.setPullProgress(k);
        row.invalidate();
    }

    /** The finger let the list go: the archive opens when it was pulled far enough, or goes back. */
    void onReleased() {
        list.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        final View row = shown ? null : visibleRow(1);
        if (!(row instanceof ArchiveCell)) {
            return;
        }
        final int visible = row.getBottom() - list.getPaddingTop();
        if (visible < row.getMeasuredHeight() * PullForegroundDrawable.SNAP_HEIGHT || pullingSince == 0 || System.currentTimeMillis() - pullingSince < PullForegroundDrawable.minPullingTime) {
            list.smoothScrollBy(0, visible, CubicBezierInterpolator.EASE_OUT_QUINT);
            return;
        }
        shown = true;
        list.smoothScrollBy(0, row.getTop() - list.getPaddingTop(), CubicBezierInterpolator.EASE_OUT_QUINT);
        if (!canShow) {
            canShow = true;
            haptic();
            drawable.colorize(true);
        }
        ((ArchiveCell) row).startOutAnimation();
    }

    private void haptic() {
        try {
            list.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
        } catch (Exception ignored) {}
    }
}
