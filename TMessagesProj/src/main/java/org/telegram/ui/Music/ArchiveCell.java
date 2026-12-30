package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.PullForegroundDrawable;

import java.util.ArrayList;

/** Musigram: the row of the archive over the list, as in Telegram: while it is pulled out, the hint is drawn over it. */
@SuppressLint("ViewConstructor")
class ArchiveCell extends FrameLayout {

    static final int HEIGHT = 70;

    private final int account;
    private final PullForegroundDrawable pull;
    private final BackupImageView avatar;
    private final TextView name, names, badge;

    ArchiveCell(Context context, int account, PullForegroundDrawable pull) {
        super(context);
        this.account = account;
        this.pull = pull;
        setWillNotDraw(false);
        avatar = new BackupImageView(context);
        avatar.setRoundRadius(dp(27));
        addView(avatar, LayoutHelper.createFrame(54, 54, Gravity.LEFT | Gravity.CENTER_VERTICAL, 23, 0, 0, 0));
        name = MusicUi.label(context, 16, true);
        name.setText(getString(R.string.MusigramArchive));
        addView(name, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 22, Gravity.LEFT | Gravity.TOP, 88, 11, 26, 0));
        final LinearLayout bottom = new LinearLayout(context);
        names = MusicUi.label(context, 15, false);
        badge = MusicUi.label(context, 13, true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(7), 0, dp(7), 0);
        badge.setMinWidth(dp(22));
        bottom.addView(names, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));
        bottom.addView(badge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, 8, 0, 0, 0));
        addView(bottom, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 22, Gravity.LEFT | Gravity.TOP, 88, 37, 26, 0));
    }

    void set(ArrayList<MusicController.Source> sources, Runnable open) {
        final AvatarDrawable picture = new AvatarDrawable();
        picture.setAvatarType(AvatarDrawable.AVATAR_TYPE_ARCHIVED);
        avatar.setImageDrawable(picture);
        final StringBuilder text = new StringBuilder();
        int unseen = 0;
        for (MusicController.Source source : sources) {
            text.append(text.length() == 0 ? "" : ", ").append(MusicUi.peerName(account, source.dialogId));
            unseen += source.unseen;
        }
        name.setTextColor(MusicUi.text());
        names.setText(text);
        names.setTextColor(MusicUi.gray());
        badge.setVisibility(unseen > 0 ? VISIBLE : GONE);
        badge.setText(String.valueOf(unseen));
        badge.setTextColor(Theme.getColor(Theme.key_chats_unreadCounterText));
        badge.setBackground(Theme.createRoundRectDrawable(dp(11), Theme.getColor(Theme.key_chats_unreadCounterMuted)));
        setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
        setOnClickListener(v -> open.run());
        pull.setCell(this);
    }

    /** The hint shrinks to the avatar. */
    void startOutAnimation() {
        pull.outCx = dp(23 + 27);
        pull.outCy = dp(HEIGHT) / 2f;
        pull.outRadius = dp(27);
        pull.outImageSize = dp(54);
        pull.startOutAnimation();
    }

    @Override
    public void draw(Canvas canvas) {
        if (getTranslationX() != 0 || !pull.isDraw()) {
            super.draw(canvas);
            return;
        }
        canvas.save();
        canvas.clipRect(0, getHeight() * (1f - pull.getPullProgress()), getWidth(), getHeight());
        if (pull.outProgress != 0f) {
            super.draw(canvas);
        }
        pull.draw(canvas);
        canvas.restore();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(HEIGHT), MeasureSpec.EXACTLY));
    }
}
