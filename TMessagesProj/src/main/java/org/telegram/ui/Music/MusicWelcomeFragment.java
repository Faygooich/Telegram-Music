package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.WindowInsetsCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.LoginActivity;

/** Musigram: the first screen, before signing in. */
public class MusicWelcomeFragment extends BaseFragment {

    private LinearLayout layout;

    @Override
    public ActionBar createActionBar(Context context) {
        return null;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    public boolean isLightStatusBar() {
        return !MusicUi.isDark();
    }

    @Override
    public int getNavigationBarColor() {
        return MusicUi.background();
    }

    @Override
    public View createView(Context context) {
        hasOwnBackground = true;
        layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setBackgroundColor(MusicUi.background());

        final ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.musigram_logo);
        layout.addView(new View(context), LayoutHelper.createLinear(1, 0, 1f));
        layout.addView(icon, LayoutHelper.createLinear(128, 128));

        final TextView title = MusicUi.label(context, 30, true);
        title.setText(getString(R.string.MusigramName));
        title.setTextColor(MusicUi.text());
        layout.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 28, 0, 0));

        final TextView text = MusicUi.label(context, 16, false);
        text.setSingleLine(false);
        text.setMaxLines(12);
        text.setGravity(Gravity.CENTER);
        text.setLineSpacing(dp(4), 1f);
        text.setText(getString(R.string.MusigramWelcome));
        text.setTextColor(MusicUi.gray());
        layout.addView(text, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 40, 12, 40, 0));
        layout.addView(new View(context), LayoutHelper.createLinear(1, 0, 1.4f));

        final TextView button = MusicUi.label(context, 17, true);
        button.setText(getString(R.string.MusigramSignIn));
        button.setTextColor(0xFFFFFFFF);
        button.setGravity(Gravity.CENTER);
        button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(26), MusicUi.button(), Theme.blendOver(MusicUi.button(), 0x26FFFFFF)));
        button.setOnClickListener(v -> signIn());
        layout.addView(button, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52, 24, 0, 24, 24));
        return fragmentView = layout;
    }

    @Override
    public WindowInsetsCompat onInsetsInternal(@NonNull View view, @NonNull WindowInsetsCompat insets) {
        final WindowInsetsCompat result = super.onInsetsInternal(view, insets);
        if (layout != null) {
            layout.setPadding(0, mSystemInsets.top, 0, mSystemInsets.bottom);
        }
        return result;
    }

    private void signIn() {
        if (BuildVars.APP_ID == 0 || BuildVars.APP_HASH.isEmpty()) {
            askKeys();
        } else {
            presentFragment(new LoginActivity(), true);
        }
    }

    /* A build made without the keys of the app asks for them once: Telegram gives them to every developer for free. */

    private EditTextBoldCursor field(Context context, int hint, int inputType) {
        final EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setHintTextColor(MusicUi.gray());
        edit.setHint(getString(hint));
        edit.setInputType(inputType);
        edit.setBackground(null);
        edit.setSingleLine(true);
        edit.setLineColors(MusicUi.line(), MusicUi.accent(), MusicUi.danger());
        edit.setCursorColor(MusicUi.accent());
        return edit;
    }

    private void askKeys() {
        final Activity context = getParentActivity();
        if (context == null) {
            return;
        }
        final EditTextBoldCursor id = field(context, R.string.MusigramApiId, InputType.TYPE_CLASS_NUMBER);
        final EditTextBoldCursor hash = field(context, R.string.MusigramApiHash, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        final LinearLayout fields = new LinearLayout(context);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.addView(id, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 24, 0, 24, 6));
        fields.addView(hash, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 24, 0, 24, 8));
        final FrameLayout frame = new FrameLayout(context);
        frame.addView(fields);

        final AlertDialog dialog = new AlertDialog.Builder(context)
            .setTitle(getString(R.string.MusigramKeysTitle))
            .setMessage(getString(R.string.MusigramKeysText))
            .setView(frame)
            .setPositiveButton(getString(R.string.MusigramKeysSave), null)
            .setNeutralButton(getString(R.string.MusigramKeysGet), null)
            .create();
        dialog.setDismissDialogByButtons(false);
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                int apiId = 0;
                try {
                    apiId = Integer.parseInt(id.getText().toString().trim());
                } catch (NumberFormatException ignore) {
                }
                final String apiHash = hash.getText().toString().trim().toLowerCase();
                if (apiId <= 0) {
                    AndroidUtilities.shakeView(id);
                } else if (!apiHash.matches("[0-9a-f]{32}")) {
                    AndroidUtilities.shakeView(hash);
                } else {
                    saveKeys(context, apiId, apiHash);
                }
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                try {
                    context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps")));
                } catch (Exception ignore) {
                }
            });
        });
        dialog.show();
    }

    /** The connection takes the keys when the app starts, so the app starts again. */
    @android.annotation.SuppressLint("ApplySharedPref")
    private static void saveKeys(Activity activity, int id, String hash) {
        ApplicationLoader.applicationContext.getSharedPreferences("systemConfig", Context.MODE_PRIVATE).edit()
            .putInt("musigramApiId", id)
            .putString("musigramApiHash", hash)
            .commit();
        final Intent launch = activity.getPackageManager().getLaunchIntentForPackage(activity.getPackageName());
        if (launch != null) {
            activity.startActivity(Intent.makeRestartActivityTask(launch.getComponent()));
        }
        Runtime.getRuntime().exit(0);
    }
}
