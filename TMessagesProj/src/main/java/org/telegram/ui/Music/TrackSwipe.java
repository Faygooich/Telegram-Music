package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import org.telegram.messenger.MediaController;
import org.telegram.ui.Components.CubicBezierInterpolator;

/** Musigram: swipes to the sides over the player switch the tracks, the cover goes with the finger. */
class TrackSwipe extends FrameLayout {

    private final int slop;
    private final Rect rect = new Rect();
    private View cover;
    private View[] excluded = {};
    private VelocityTracker velocity;
    private float startX, startY, base;
    private boolean allowed, swiping, leaving;

    TrackSwipe(Context context) {
        super(context);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    /** @param excluded where a finger that moves to the side means something else */
    void setViews(View cover, View... excluded) {
        this.cover = cover;
        this.excluded = excluded;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        return handle(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        handle(event);
        return true;
    }

    private boolean handle(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            startX = event.getX();
            startY = event.getY();
            swiping = false;
            allowed = cover != null && !leaving && !isExcluded((int) startX, (int) startY);
            if (velocity != null) {
                velocity.clear();
            }
        }
        if (!allowed) {
            return false;
        }
        if (velocity == null) {
            velocity = VelocityTracker.obtain();
        }
        velocity.addMovement(event);
        if (action == MotionEvent.ACTION_MOVE) {
            final float dx = event.getX() - startX, dy = event.getY() - startY;
            if (!swiping) {
                if (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx)) {
                    allowed = false;
                } else if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    swiping = true;
                    startX = event.getX();
                    cover.animate().cancel();
                    base = cover.getTranslationX();
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
            } else {
                cover.setTranslationX(base + dx);
            }
        } else if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) {
            if (swiping) {
                settle();
            }
            allowed = false;
        } else if (action == MotionEvent.ACTION_UP) {
            if (swiping) {
                velocity.computeCurrentVelocity(1000);
                final float dx = event.getX() - startX, speed = velocity.getXVelocity();
                final boolean fling = Math.abs(speed) > dp(500);
                if (fling ? speed * dx > 0 : Math.abs(dx) > getWidth() / 4f) {
                    leave(dx < 0);
                } else {
                    settle();
                }
            }
            allowed = false;
        }
        return swiping;
    }

    private boolean isExcluded(int x, int y) {
        for (View view : excluded) {
            rect.set(0, 0, view.getWidth(), view.getHeight());
            offsetDescendantRectToMyCoords(view, rect);
            if (rect.contains(x, y)) {
                return true;
            }
        }
        return false;
    }

    private void settle() {
        cover.animate().translationX(0).setDuration(220).setInterpolator(CubicBezierInterpolator.DEFAULT).start();
    }

    /** The cover goes away, the track is switched, the new cover comes from the other side. */
    private void leave(boolean forward) {
        leaving = true;
        final float side = forward ? -getWidth() : getWidth();
        cover.animate().translationX(side).setDuration(130).setInterpolator(CubicBezierInterpolator.EASE_IN).withEndAction(() -> {
            leaving = false;
            if (forward) {
                MediaController.getInstance().playNextMessage();
            } else {
                MediaController.getInstance().playPreviousMessage(true);
            }
            cover.setTranslationX(-side);
            settle();
        }).start();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }
}
