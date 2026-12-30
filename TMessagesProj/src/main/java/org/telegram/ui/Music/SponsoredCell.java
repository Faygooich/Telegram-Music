package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.ReportBottomSheet;

/**
 * Musigram: an official sponsored message of a channel. The terms of the Telegram API (3.3) ask every app that shows
 * channels to show them, to tell Telegram that they were seen and opened, and not to interfere with them.
 */
@SuppressLint("ViewConstructor")
class SponsoredCell extends LinearLayout {

    private final MusicFragment fragment;
    private final MessageObject message;
    private final Runnable onRemoved;

    SponsoredCell(MusicFragment fragment, MessageObject message, Runnable onRemoved) {
        super(fragment.getContext());
        this.fragment = fragment;
        this.message = message;
        this.onRemoved = onRemoved;
        setOrientation(VERTICAL);
        setPadding(dp(16), dp(10), dp(8), dp(12));
        setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
        setOnClickListener(v -> open());

        final LinearLayout top = new LinearLayout(getContext());
        top.setGravity(Gravity.CENTER_VERTICAL);
        final TextView label = MusicUi.label(getContext(), 13, true);
        label.setText(getString(message.sponsoredRecommended ? R.string.SponsoredMessage2Recommended : R.string.SponsoredMessage2));
        label.setTextColor(MusicUi.accent());
        top.addView(label, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        final ImageView more = MusicUi.button(getContext(), R.drawable.musigram_more, R.string.AboutRevenueSharingAds, null);
        more.setOnClickListener(v -> showMenu(more));
        MusicUi.tint(more, MusicUi.gray());
        top.addView(more, LayoutHelper.createLinear(40, 32));
        addView(top, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final LinearLayout body = new LinearLayout(getContext());
        final TLRPC.Photo photo = message.sponsoredPhoto != null ? message.sponsoredPhoto : message.sponsoredMedia != null ? message.sponsoredMedia.photo : null;
        final TLRPC.PhotoSize size = photo == null ? null : FileLoader.getClosestPhotoSizeWithSize(photo.sizes, dp(56));
        if (size != null) {
            final BackupImageView image = new BackupImageView(getContext());
            image.setRoundRadius(dp(8));
            image.setImage(ImageLocation.getForPhoto(size, photo), "56_56", null, null, message);
            body.addView(image, LayoutHelper.createLinear(56, 56, 0, 2, 12, 0));
        }
        final LinearLayout texts = new LinearLayout(getContext());
        texts.setOrientation(VERTICAL);
        addText(texts, message.sponsoredTitle, 16, true, 2, MusicUi.text());
        addText(texts, message.messageOwner.message, 15, false, 12, MusicUi.text());
        body.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));
        addView(body, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

        if (!TextUtils.isEmpty(message.sponsoredButtonText)) {
            final TextView button = MusicUi.pill(getContext(), 0, message.sponsoredButtonText, false, this::open);
            addView(button, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 40, 0, 10, 8, 0));
        }
    }

    private void addText(LinearLayout parent, CharSequence value, float size, boolean bold, int lines, int color) {
        if (TextUtils.isEmpty(value)) {
            return;
        }
        final TextView view = MusicUi.label(getContext(), size, bold);
        view.setSingleLine(false);
        view.setMaxLines(lines);
        view.setLineSpacing(dp(2), 1f);
        view.setText(value);
        view.setTextColor(color);
        parent.addView(view, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 2));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!message.viewsReloaded) {
            message.viewsReloaded = true;
            final TLRPC.TL_messages_viewSponsoredMessage req = new TLRPC.TL_messages_viewSponsoredMessage();
            req.random_id = message.sponsoredId;
            ConnectionsManager.getInstance(message.currentAccount).sendRequest(req, null);
        }
    }

    private void open() {
        if (TextUtils.isEmpty(message.sponsoredUrl)) {
            return;
        }
        final TLRPC.TL_messages_clickSponsoredMessage req = new TLRPC.TL_messages_clickSponsoredMessage();
        req.random_id = message.sponsoredId;
        ConnectionsManager.getInstance(message.currentAccount).sendRequest(req, null);
        try {
            getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(message.sponsoredUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(getContext(), getString(R.string.MusigramNoTelegram), Toast.LENGTH_SHORT).show();
        }
    }

    private void showMenu(ImageView anchor) {
        final ItemOptions options = ItemOptions.makeOptions(fragment, anchor);
        if (!TextUtils.isEmpty(message.sponsoredInfo)) {
            options.addText(message.sponsoredInfo, 13);
        }
        if (!TextUtils.isEmpty(message.sponsoredAdditionalInfo)) {
            options.addText(message.sponsoredAdditionalInfo, 13);
        }
        if (message.sponsoredCanReport) {
            options.add(R.drawable.msg_block2, getString(R.string.ReportAd), () ->
                ReportBottomSheet.openSponsoredPeer(fragment, message.sponsoredId, fragment.getResourceProvider(), onRemoved));
        } else {
            options.add(R.drawable.msg_info, getString(R.string.AboutRevenueSharingAds), () -> {
                try {
                    getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://ads.telegram.org")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException ignore) {
                }
            });
        }
        options.show();
    }
}
