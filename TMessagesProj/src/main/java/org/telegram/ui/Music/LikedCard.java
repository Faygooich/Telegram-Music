package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;

/** Musigram: the liked tracks on the settings tab, with the words that they are the music of the profile in Telegram. */
@SuppressLint("ViewConstructor")
class LikedCard extends LinearLayout {

    private final int account;
    private final BackupImageView avatar;
    private final TextView title, info;

    LikedCard(Context context, int account, Runnable onClick) {
        super(context);
        this.account = account;
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(16), dp(14), dp(16), dp(14));
        setOnClickListener(v -> onClick.run());
        avatar = new BackupImageView(context);
        addView(avatar, LayoutHelper.createLinear(48, 48));
        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(VERTICAL);
        title = MusicUi.label(context, 17, true);
        title.setText(getString(R.string.MusigramLiked));
        texts.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        info = MusicUi.label(context, 14, false);
        info.setSingleLine(false);
        info.setLineSpacing(dp(2), 1f);
        info.setText(getString(R.string.MusigramLikedAbout));
        texts.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));
        addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 14, 0, 0, 0));
        updateColors();
    }

    void updateColors() {
        MusicUi.setSourceAvatar(avatar, account, 0, 48);
        title.setTextColor(MusicUi.text());
        info.setTextColor(MusicUi.gray());
        setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
    }
}
