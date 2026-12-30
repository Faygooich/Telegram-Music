package org.telegram.ui.Music;

import static org.telegram.messenger.LocaleController.getString;

import android.widget.Toast;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.CountrySelectActivity;
import org.telegram.ui.DataSettingsActivity;
import org.telegram.ui.DataUsage2Activity;
import org.telegram.ui.LanguageSelectActivity;
import org.telegram.ui.LoginActivity;
import org.telegram.ui.MainTabsActivity;
import org.telegram.ui.PrivacyControlActivity;
import org.telegram.ui.PrivacyUsersActivity;
import org.telegram.ui.ProxyListActivity;
import org.telegram.ui.ProxySettingsActivity;
import org.telegram.ui.TwoStepVerificationActivity;
import org.telegram.ui.TwoStepVerificationSetupActivity;

/**
 * Musigram: the only screens that may open. Whatever is not in the list belongs to the messenger and does not open, no
 * matter which link, notification or old code asks for it.
 */
public final class MusicGate {

    private static final Class<?>[] SCREENS = {
        MusicFragment.class, MusicWelcomeFragment.class, MainTabsActivity.class,
        // signing in
        LoginActivity.class, CountrySelectActivity.class, TwoStepVerificationActivity.class, TwoStepVerificationSetupActivity.class,
        // settings
        DataSettingsActivity.class, DataUsage2Activity.class,
        ProxyListActivity.class, ProxySettingsActivity.class, LanguageSelectActivity.class,
        PrivacyControlActivity.class, PrivacyUsersActivity.class
    };

    private MusicGate() {}

    public static boolean allows(BaseFragment fragment) {
        for (Class<?> screen : SCREENS) {
            if (screen.isInstance(fragment)) {
                return true;
            }
        }
        return false;
    }

    /** Says why nothing opened. */
    public static void explain() {
        Toast.makeText(ApplicationLoader.applicationContext, getString(R.string.MusigramNoChats), Toast.LENGTH_SHORT).show();
    }
}
