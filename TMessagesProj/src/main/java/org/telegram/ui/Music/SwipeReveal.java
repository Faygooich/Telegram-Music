package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.view.HapticFeedbackConstants;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.RLottieDrawable;

/** Musigram: what is seen under a row that is swiped away, drawn as under a chat in Telegram (see DialogCell). */
class SwipeReveal {

    static final int ARCHIVE = 0, UNARCHIVE = 1, HIDE = 2;
    /** The part of the width after which the row does not come back. */
    static final float THRESHOLD = 0.45f;

    private final View list;
    private final int action;
    private final RLottieDrawable icon;
    private final StaticLayout text;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float progress;
    private boolean passed, started;
    private long lastFrame;

    SwipeReveal(View list, int action, String title) {
        this.list = list;
        this.action = action;
        Theme.createDialogsResources(list.getContext());
        icon = action == ARCHIVE ? Theme.dialogs_archiveDrawable : action == UNARCHIVE ? Theme.dialogs_unarchiveDrawable : Theme.dialogs_pinArchiveDrawable;
        icon.setMasterParent(list);
        icon.setProgress(0f);
        final int width = (int) Math.ceil(Theme.dialogs_archiveTextPaint.measureText(title));
        text = new StaticLayout(title, Theme.dialogs_archiveTextPaint, Math.min(dp(80), width), Layout.Alignment.ALIGN_CENTER, 1f, 0f, false);
    }

    void draw(Canvas canvas, RectF row, float shift) {
        final boolean far = -shift >= row.width() * THRESHOLD;
        if (far != passed) {
            passed = far;
            try {
                list.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            } catch (Exception ignored) {}
        }
        final long now = System.currentTimeMillis();
        final float step = lastFrame == 0 ? 0 : Math.min(40, now - lastFrame) / 300f;
        lastFrame = now;
        progress = passed ? Math.min(1f, progress + step) : Math.max(0f, progress - step);
        if (progress != (passed ? 1f : 0f)) {
            list.invalidate();
        }
        if (!started && -shift > dp(43)) {
            started = true;
            icon.setProgress(0f);
            icon.start();
        }
        final int usual = Theme.getColor(action == UNARCHIVE ? Theme.key_chats_archivePinBackground : Theme.key_chats_archiveBackground);
        final int strong = Theme.getColor(action == UNARCHIVE ? Theme.key_chats_archiveBackground : Theme.key_chats_archivePinBackground);
        final float cx = row.right - dp(43), iconTop = row.centerY() - dp(26);
        final int iw = icon.getIntrinsicWidth(), ih = icon.getIntrinsicHeight();
        final float cy = iconTop + ih / 2f;

        canvas.save();
        canvas.clipRect(row.right + shift - dp(12), row.top, row.right, row.bottom);
        paint.setColor(usual);
        canvas.drawRect(row, paint);
        if (progress > 0f) {
            paint.setColor(strong);
            canvas.drawCircle(cx, cy, (float) Math.hypot(row.width(), row.height()) * AndroidUtilities.accelerateInterpolator.getInterpolation(progress), paint);
        }
        if (action == ARCHIVE && Theme.dialogs_archiveDrawableRecolored != progress > 0f) {
            Theme.dialogs_archiveDrawableRecolored = progress > 0f;
            icon.setLayerColor("Arrow", Theme.getNonAnimatedColor(progress > 0f ? Theme.key_chats_archivePinBackground : Theme.key_chats_archiveBackground));
        }
        icon.setBounds((int) cx - iw / 2, (int) iconTop, (int) cx - iw / 2 + iw, (int) iconTop + ih);
        icon.draw(canvas);
        canvas.translate(cx - text.getWidth() / 2f, iconTop + dp(36));
        text.draw(canvas);
        canvas.restore();
    }

    void stop() {
        icon.stop();
        icon.setProgress(0f);
        icon.setMasterParent(null);
    }
}
