package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;

/** Musigram: a place with music, looks like a chat. A tap on the avatar plays it, a tap on the row opens it. */
class SourceCell extends FrameLayout {

    private final int account;
    private final BackupImageView avatar;
    private final View avatarButton;
    private final ImageView state;
    private final TextView name, time, last, badge;
    private final LinearLayout top, bottom;
    private ImageView mark;
    private MusicController.Source source;

    SourceCell(Context context, int account) {
        super(context);
        this.account = account;
        avatar = new BackupImageView(context);
        addView(avatar, LayoutHelper.createFrame(54, 54, Gravity.LEFT | Gravity.CENTER_VERTICAL, 11, 0, 0, 0));
        state = MusicUi.icon(context, R.drawable.musigram_play, MusicUi.onButton());
        state.setScaleType(ImageView.ScaleType.FIT_CENTER);
        state.setPadding(dp(5), dp(5), dp(5), dp(5));
        addView(state, LayoutHelper.createFrame(22, 22, Gravity.LEFT | Gravity.TOP, 46, 42, 0, 0));
        avatarButton = new View(context);
        addView(avatarButton, LayoutHelper.createFrame(74, 70, Gravity.LEFT | Gravity.TOP));

        top = new LinearLayout(context);
        name = MusicUi.label(context, 16, true);
        time = MusicUi.label(context, 13, false);
        top.addView(name, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));
        top.addView(time, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, 8, 0, 0, 0));
        addView(top, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 22, Gravity.LEFT | Gravity.TOP, 76, 11, 14, 0));

        bottom = new LinearLayout(context);
        last = MusicUi.label(context, 15, false);
        badge = MusicUi.label(context, 13, true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(7), 0, dp(7), 0);
        badge.setMinWidth(dp(22));
        bottom.addView(last, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));
        bottom.addView(badge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, 8, 0, 0, 0));
        addView(bottom, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 22, Gravity.LEFT | Gravity.TOP, 76, 37, 14, 0));
    }

    /** @param menu opens on a long press, null when there is none */
    void set(MusicController.Source source, Runnable open, MusicListView.Hold menu) {
        this.source = source;
        PlaylistDownload.look(account, source.dialogId, PlaylistDownload.WHOLE, false);
        final String title = MusicUi.peerName(account, source.dialogId);
        name.setText(title);
        name.setTextColor(MusicUi.text());
        time.setTextColor(MusicUi.gray());
        last.setTextColor(MusicUi.gray());
        final MessageObject track = source.last();
        if (source.type == MusicController.TYPE_LIKED) {
            time.setText("");
            last.setText(MusicUi.describe(account, source));
        } else if (source.type == MusicController.TYPE_LOCAL || source.type == MusicController.TYPE_ARTIST) {
            time.setText("");
            last.setText(MusicUi.describe(account, source));
        } else {
            time.setText(track == null ? "" : LocaleController.stringForMessageListDate(track.messageOwner.date));
            last.setText(track == null ? MusicUi.describe(account, source) : MusicUi.artist(track) + " — " + MusicUi.title(track));
        }
        updatePin();
        badge.setVisibility(source.unseen > 0 ? VISIBLE : GONE);
        badge.setText(String.valueOf(source.unseen));
        badge.setTextColor(MusicUi.onButton());
        badge.setBackground(Theme.createRoundRectDrawable(dp(11), MusicUi.button()));
        MusicUi.tint(state, MusicUi.onButton());
        MusicUi.setSourceAvatar(avatar, account, source.dialogId, 54);

        final GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(MusicUi.button());
        circle.setStroke(dp(2), MusicUi.card());
        state.setBackground(circle);
        setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
        setOnClickListener(v -> open.run());
        final OnLongClickListener hold = menu == null ? null : v -> {
            menu.run(this, touchX, touchY);
            return true;
        };
        setOnLongClickListener(hold);
        setLongClickable(hold != null);
        avatarButton.setOnLongClickListener(hold);
        avatarButton.setLongClickable(hold != null);
        avatarButton.setContentDescription(formatString(R.string.MusigramPlaySource, title));
        avatarButton.setOnClickListener(v -> {
            if (source.type == MusicController.TYPE_LOCAL && source.tracks.isEmpty()) {
                open.run(); // nothing to play: the screen asks for the access to the files
            } else {
                MusicController.getInstance(account).toggleSource(source, title);
            }
        });
        updatePlaying();
    }

    /**
     * For the lists where places are chosen: only the name, what is inside, and a sign at the end.
     * @param checked whether the place has a tick, null when it is not to be ticked
     * @param remove takes the place out of the list, null when it stays
     */
    void setMark(Boolean checked, Runnable remove) {
        final boolean marked = checked != null || remove != null;
        if (!marked && mark == null) {
            return;
        }
        if (mark == null) {
            mark = MusicUi.icon(getContext(), R.drawable.musigram_unchecked, MusicUi.gray());
            mark.setScaleType(ImageView.ScaleType.CENTER);
            addView(mark, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 4, 0));
        }
        mark.setVisibility(marked ? VISIBLE : GONE);
        state.setVisibility(marked ? GONE : VISIBLE);
        avatarButton.setVisibility(marked ? GONE : VISIBLE);
        time.setVisibility(marked ? GONE : VISIBLE);
        ((LayoutParams) top.getLayoutParams()).rightMargin = ((LayoutParams) bottom.getLayoutParams()).rightMargin = dp(marked ? 56 : 14);
        if (!marked) {
            return;
        }
        badge.setVisibility(GONE);
        name.setTextColor(MusicUi.text());
        last.setText(MusicUi.describe(account, source));
        final boolean on = checked != null && checked;
        mark.setImageResource(checked == null ? R.drawable.musigram_close : on ? R.drawable.musigram_checked : R.drawable.musigram_unchecked);
        MusicUi.tint(mark, on ? MusicUi.accent() : MusicUi.gray());
        mark.setContentDescription(getString(checked == null ? R.string.MusigramFolderRemove : on ? R.string.MusigramPicked : R.string.MusigramPick));
        mark.setClickable(remove != null);
        if (remove != null) {
            mark.setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), 1));
            mark.setOnClickListener(v -> remove.run());
        }
    }

    /** As in the list of chats: a pinned one has a pin next to its date, both on a rounded plate. */
    private void updatePin() {
        if (!MusicController.getInstance(account).isPinned(source.dialogId)) {
            time.setCompoundDrawables(null, null, null, null);
            time.setBackground(null);
            time.setPadding(0, 0, 0, 0);
            time.setContentDescription(null);
            return;
        }
        final Drawable pin = getContext().getResources().getDrawable(R.drawable.msg_pin_mini).mutate();
        pin.setBounds(0, 0, pin.getIntrinsicWidth(), pin.getIntrinsicHeight());
        pin.setColorFilter(new PorterDuffColorFilter(source.unseen > 0 ? MusicUi.accent() : MusicUi.gray(), PorterDuff.Mode.SRC_IN));
        time.setCompoundDrawables(pin, null, null, null);
        time.setCompoundDrawablePadding(time.length() == 0 ? 0 : dp(2));
        time.setBackground(new InsetDrawable(Theme.createRoundRectDrawable(dp(9), ColorUtils.setAlphaComponent(MusicUi.gray(), 27)), 0, dp(2), 0, dp(2)));
        time.setPadding(dp(4), 0, dp(time.length() == 0 ? 4 : 6), 0);
        time.setContentDescription(getString(R.string.MusigramPinned) + (time.length() == 0 ? "" : ", " + time.getText()));
    }

    private float touchX, touchY;

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        touchX = event.getX();
        touchY = event.getY();
        return super.dispatchTouchEvent(event);
    }

    void updatePlaying() {
        if (source == null) {
            return;
        }
        final boolean playing = MusicController.isPlayingFrom(MusicController.sourceKey(account, source.dialogId));
        state.setImageResource(playing && MusicUi.isRunning() ? R.drawable.musigram_pause : R.drawable.musigram_play);
        name.setTextColor(playing ? MusicUi.playingText() : MusicUi.text());
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(70), MeasureSpec.EXACTLY));
    }
}
