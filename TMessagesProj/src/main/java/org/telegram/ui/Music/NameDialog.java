package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.text.InputFilter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.io.File;

/** Musigram: asks for the name of a playlist, an artist or an album, and for the cover of a new one. */
final class NameDialog {

    /** No place for a cover, a round one of a chat, or the one of an album. */
    static final int NO_COVER = 0, ROUND = 1, ALBUM = 2;

    private static final int COVER = 104;

    private NameDialog() {}

    /** @param done gets the name and the picture, null when none was chosen */
    static void show(BaseFragment fragment, int title, int button, String name, int cover, Utilities.Callback2<String, File> done) {
        final Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        final File[] picture = new File[1];
        if (cover != NO_COVER) {
            final BackupImageView image = new BackupImageView(context);
            final float radius = cover == ROUND ? dp(COVER) / 2f : MusicUi.coverRadius(COVER);
            image.setRoundRadius((int) radius);
            image.setImage(null, null, new MusicUi.PlaceholderDrawable(context, new int[]{MusicUi.soft(), MusicUi.soft()}, MusicUi.accent(), R.drawable.filled_premium_camera, radius), null);
            image.setContentDescription(getString(R.string.MusigramChooseCover));
            final ImageView badge = MusicUi.cameraBadge(context, 34);
            badge.setVisibility(View.GONE); // until there is a picture the camera is in the middle
            image.setOnClickListener(v -> CoverPicker.pick(fragment, file -> {
                picture[0] = file;
                image.setImage(ImageLocation.getForPath(file.getAbsolutePath()), null, null, null, null);
                badge.setVisibility(View.VISIBLE);
            }));
            final FrameLayout frame = new FrameLayout(context);
            frame.addView(image, LayoutHelper.createFrame(COVER, COVER));
            frame.addView(badge, LayoutHelper.createFrame(34, 34, Gravity.RIGHT | Gravity.BOTTOM));
            layout.addView(frame, LayoutHelper.createLinear(COVER, COVER, Gravity.CENTER_HORIZONTAL, 0, 6, 0, 14));
        }
        final EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setHintTextColor(MusicUi.gray());
        edit.setHint(getString(R.string.MusigramPlaylistName));
        edit.setSingleLine(true);
        edit.setBackground(null);
        edit.setLineColors(MusicUi.line(), MusicUi.accent(), MusicUi.danger());
        edit.setCursorColor(MusicUi.accent());
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(cover == ALBUM ? 128 : 64)});
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
        edit.setText(name);
        edit.setSelection(edit.length());
        layout.addView(edit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 24, 0, 24, 8));

        final AlertDialog[] dialog = new AlertDialog[1];
        final Runnable make = () -> {
            final String text = edit.getText().toString().trim();
            if (text.isEmpty()) {
                AndroidUtilities.shakeView(edit);
                return;
            }
            AndroidUtilities.hideKeyboard(edit);
            dialog[0].dismiss();
            done.run(text, picture[0]);
        };
        edit.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE) {
                make.run();
                return true;
            }
            return false;
        });
        dialog[0] = new AlertDialog.Builder(context)
            .setTitle(getString(title))
            .setView(layout)
            .setPositiveButton(getString(button), (d, which) -> make.run())
            .setNegativeButton(getString(R.string.Cancel), (d, which) -> d.dismiss())
            .create();
        dialog[0].setDismissDialogByButtons(false); // an empty name keeps it open
        dialog[0].setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            edit.requestFocus();
            AndroidUtilities.showKeyboard(edit);
        }, 100));
        dialog[0].show();
    }

    /** A spinner for what takes a while. @return takes it away */
    static Runnable wait(BaseFragment fragment) {
        final Activity activity = fragment.getParentActivity();
        if (activity == null) {
            return () -> {};
        }
        final AlertDialog progress = new AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER);
        progress.showDelayed(300);
        return progress::dismiss;
    }

    static void sayFailed(BaseFragment fragment, int text) {
        if (fragment.getContext() != null) {
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, getString(text)).show();
        }
    }
}
