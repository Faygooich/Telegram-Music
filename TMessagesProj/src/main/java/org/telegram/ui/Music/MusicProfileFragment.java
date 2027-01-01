package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicCrossfade;
import org.telegram.messenger.MusicMeasure;
import org.telegram.messenger.MusicReserve;
import org.telegram.messenger.MusicWave;
import org.telegram.messenger.MusicHoldSpeed;
import org.telegram.messenger.MusicUpdate;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.DataSettingsActivity;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.LoginActivity;
import org.telegram.ui.PrivacyControlActivity;

import java.util.ArrayList;

/** Musigram: the third tab, the user and the few settings a player needs. */
public class MusicProfileFragment extends MusicFragment {

    private static final String SUPPORT = "https://boosty.to/fagooich/donate";

    /** The user, their photo, status or colors changed, here or on another device. */
    private static final int[] USER_EVENTS = {
        NotificationCenter.updateInterfaces, NotificationCenter.userInfoDidLoad, NotificationCenter.mainUserInfoChanged,
        NotificationCenter.currentUserPremiumStatusChanged
    };
    private static final int[] SLEEP = {0, 15, 30, 45, 60, 90};
    private static final int[] CROSSFADE = {0, 1, 2, 3, 4, 5, 6, 8, 10, 12};
    private static final float[] HOLD_SPEEDS = {1.5f, 2f, 3f};

    private ProfileHeader card;
    private LikedCard likedCard;
    private UpdateCard updateCard;
    private boolean lightStatusBar;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.musicSleepTimerChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.musicUpdateChecked);
        for (int event : USER_EVENTS) {
            getNotificationCenter().addObserver(this, event);
        }
        // the video of the photo is known only from the full profile
        getMessagesController().loadFullUser(getUserConfig().getCurrentUser(), classGuid, true);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.musicSleepTimerChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.musicUpdateChecked);
        for (int event : USER_EVENTS) {
            getNotificationCenter().removeObserver(this, event);
        }
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.musicSleepTimerChanged || id == NotificationCenter.musicUpdateChecked) {
            updateList();
            return;
        }
        for (int event : USER_EVENTS) {
            if (id == event) {
                updateCard();
                return;
            }
        }
        super.didReceivedNotification(id, account, args);
    }

    @Override
    protected int headerHeight() {
        return 0;
    }

    @Override
    protected void createContent(Context context) {
        card = new ProfileHeader(context, currentAccount);
        card.update();
        likedCard = new LikedCard(context, currentAccount, () -> openSource(0));
        updateCard = new UpdateCard(context, () -> Browser.openUrlInSystemBrowser(getParentActivity(), MusicUpdate.getUrl()));
    }

    private void updateCard() {
        if (card != null) {
            card.update();
            updateTop();
        }
    }

    /** The color of the profile goes up to the edge of the screen; the bar over the list shows once the list is under it. */
    @Override
    protected void updateInsets() {
        super.updateInsets();
        if (root != null) {
            listView.setPadding(0, 0, 0, listView.getPaddingBottom());
            card.setTopInset(insetTop);
            updateTop();
        }
    }

    @Override
    protected void onListScrolled() {
        updateTop();
    }

    private void updateTop() {
        if (root == null) {
            return;
        }
        final View first = listView.layoutManager.findViewByPosition(0);
        final int left = listView.getChildCount() == 0 ? insetTop : first == null ? 0 : first.getBottom();
        header.setAlpha(left >= insetTop + dp(40) || insetTop == 0 ? 0f : 1f - Math.max(0, left - insetTop) / (float) dp(40));
        header.setVisibility(header.getAlpha() == 0f ? View.INVISIBLE : View.VISIBLE);
        final boolean light = !MusicUi.isDark() && !(card.isColored() && header.getAlpha() < 0.5f);
        if (lightStatusBar != light) {
            lightStatusBar = light;
            checkSystemBarColors();
        }
    }

    @Override
    public boolean isLightStatusBar() {
        return card == null ? super.isLightStatusBar() : lightStatusBar;
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        card.updateColors();
        likedCard.updateColors();
        updateCard.updateColors();
        updateTop();
    }

    @Override
    public void clearViews() {
        super.clearViews();
        card = null;
        likedCard = null;
        updateCard = null;
    }

    @Override
    protected void onLibraryUpdated() {
        updateCard();
    }

    @Override
    public void onResume() {
        super.onResume();
        updateCard();
        updateList();
    }

    @Override
    public boolean canParentTabsSlide(MotionEvent ev, boolean forward) {
        return true;
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        items.add(MusicListView.Item.custom(0, card));
        items.add(MusicListView.Item.space(12));
        final String update = MusicUpdate.getVersion();
        if (update != null) {
            updateCard.setVersion(update);
            items.add(MusicListView.Item.custom(5, updateCard));
            items.add(MusicListView.Item.space(12));
        }
        items.add(MusicListView.Item.custom(4, likedCard));
        items.add(MusicListView.Item.space(12));
        final int sleep = MusicController.getSleepMinutes();
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_add, getString(R.string.MusigramLikeTarget), MusicUi.peerName(currentAccount, music().getLikeTarget()), this::showLikeTarget));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_phone, getString(R.string.MusigramLocal), "", () -> navigation().presentFragment(MusicSourceFragment.ofLocal())));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_journal, getString(R.string.MusigramJournal), "", () -> navigation().presentFragment(new MusicJournalFragment())));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_dislike, getString(R.string.MusigramWaveHidden), "", () -> navigation().presentFragment(new MusicWaveHiddenFragment())));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_wave, getString(R.string.MusigramWaveAfter), getString(MusicWave.isAfterPlaylists() ? R.string.MusigramOn : R.string.MusigramOff), () -> {
            MusicWave.setAfterPlaylists(!MusicWave.isAfterPlaylists());
            updateList();
        }));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_wave, getString(R.string.MusigramReserve), getString(MusicReserve.isOn() ? R.string.MusigramOn : R.string.MusigramOff), this::toggleReserve));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_wave, getString(R.string.MusigramMeasure), getString(MusicMeasure.isOn() ? R.string.MusigramOn : R.string.MusigramOff), this::toggleMeasure));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_download, getString(R.string.MusigramDownloads), "", () -> navigation().presentFragment(new MusicStorageFragment())));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_equalizer, getString(R.string.MusigramSound), "", () -> navigation().presentFragment(new MusicSoundFragment())));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_timer, getString(R.string.MusigramSleep), sleep == 0 ? getString(R.string.MusigramOff) : formatString(R.string.MusigramMinutes, sleep), () -> showSleepTimer(getContext())));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_crossfade, getString(R.string.MusigramCrossfade), crossfadeName(MusicCrossfade.getSeconds()), this::showCrossfade));
        items.add(MusicListView.Item.setting(1, R.drawable.msg_speed, getString(R.string.MusigramHoldSpeed), holdSpeedName(MusicHoldSpeed.get()), this::showHoldSpeed));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_tune, getString(R.string.MusigramTraffic), "", () -> navigation().presentFragment(new DataSettingsActivity())));
        items.add(MusicListView.Item.space(12));
        items.add(MusicListView.Item.setting(2, R.drawable.musigram_palette, getString(R.string.MusigramAppearance), "", () -> navigation().presentFragment(new MusicAppearanceFragment())));
        items.add(MusicListView.Item.setting(2, R.drawable.musigram_moon, getString(R.string.MusigramDark), getString(MusicUi.isDark() ? R.string.MusigramOn : R.string.MusigramOff), this::toggleTheme));
        items.add(MusicListView.Item.setting(2, R.drawable.musigram_user, getString(R.string.MusigramPrivacy), "", () -> navigation().presentFragment(new PrivacyControlActivity(PrivacyControlActivity.PRIVACY_RULES_TYPE_MUSIC, true))));
        items.add(MusicListView.Item.space(12));
        items.add(MusicListView.Item.setting(3, R.drawable.musigram_user, getString(R.string.MusigramAccounts), "", () -> showAccounts(navigation())));
        final MusicListView.Item exit = MusicListView.Item.setting(3, R.drawable.musigram_exit, getString(R.string.MusigramLogout), "", this::askLogout);
        exit.red = true;
        items.add(exit);
        items.add(MusicListView.Item.space(12));
        items.add(MusicListView.Item.setting(4, R.drawable.musigram_heart, getString(R.string.MusigramSupport), "Boosty", () -> Browser.openUrl(getParentActivity(), SUPPORT)));
        items.add(MusicListView.Item.text(getString(R.string.MusigramAbout)));
        return items;
    }

    private void toggleMeasure() {
        MusicMeasure.setOn(!MusicMeasure.isOn());
        BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(MusicMeasure.isOn() ? R.string.MusigramMeasureOn : R.string.MusigramMeasureOff)).show();
        updateList();
    }

    private void toggleReserve() {
        MusicReserve.setOn(!MusicReserve.isOn());
        BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(MusicReserve.isOn() ? R.string.MusigramReserveOn : R.string.MusigramReserveOff)).show();
        updateList();
    }

    static void showSleepTimer(Context context) {
        final CharSequence[] names = new CharSequence[SLEEP.length];
        for (int i = 0; i < SLEEP.length; i++) {
            names[i] = SLEEP[i] == 0 ? getString(R.string.MusigramOff) : formatString(R.string.MusigramMinutes, SLEEP[i]);
        }
        new AlertDialog.Builder(context)
            .setTitle(getString(R.string.MusigramSleep))
            .setItems(names, (dialog, which) -> MusicController.setSleepTimer(SLEEP[which]))
            .show();
    }

    private void showLikeTarget() {
        PlaylistSheet.pick(navigation(), R.string.MusigramLikeTarget, false, dialogId -> dialogId == music().getLikeTarget(), (dialogId, albumId) -> {
            music().setLikeTarget(dialogId);
            updateList();
        });
    }

    private static String crossfadeName(int seconds) {
        return seconds == 0 ? getString(R.string.MusigramOff) : formatString(R.string.MusigramSeconds, seconds);
    }

    private void showCrossfade() {
        final Context context = getContext();
        if (context == null) {
            return;
        }
        final CharSequence[] names = new CharSequence[CROSSFADE.length];
        for (int i = 0; i < CROSSFADE.length; i++) {
            names[i] = crossfadeName(CROSSFADE[i]);
        }
        new AlertDialog.Builder(context)
            .setTitle(getString(R.string.MusigramCrossfade))
            .setItems(names, (dialog, which) -> {
                MusicCrossfade.setSeconds(CROSSFADE[which]);
                updateList();
            })
            .show();
    }

    private static String holdSpeedName(float speed) {
        return speed == (int) speed ? "x" + (int) speed : "x" + speed;
    }

    private void showHoldSpeed() {
        final Context context = getContext();
        if (context == null) {
            return;
        }
        final CharSequence[] names = new CharSequence[HOLD_SPEEDS.length];
        for (int i = 0; i < HOLD_SPEEDS.length; i++) {
            names[i] = holdSpeedName(HOLD_SPEEDS[i]);
        }
        new AlertDialog.Builder(context)
            .setTitle(getString(R.string.MusigramHoldSpeed))
            .setItems(names, (dialog, which) -> {
                MusicHoldSpeed.set(HOLD_SPEEDS[which]);
                updateList();
            })
            .show();
    }

    private void toggleTheme() {
        final boolean toDark = !MusicUi.isDark();
        final Theme.ThemeInfo theme = Theme.getTheme(toDark ? "Night" : "Day");
        if (theme == null) {
            return;
        }
        Theme.turnOffAutoNight(navigation());
        final int[] position = {AndroidUtilities.displaySize.x / 2, AndroidUtilities.displaySize.y / 2};
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.needSetDayNightTheme, theme, false, position, -1, toDark, null);
    }

    /** Switches the account, or adds one more. */
    public static void showAccounts(BaseFragment fragment) {
        final Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final ArrayList<Integer> accounts = new ArrayList<>();
        final ArrayList<CharSequence> names = new ArrayList<>();
        int free = -1;
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            final UserConfig config = UserConfig.getInstance(account);
            if (!config.isClientActivated()) {
                if (free < 0) {
                    free = account;
                }
            } else if (account != fragment.getCurrentAccount()) {
                accounts.add(account);
                names.add(UserObject.getUserName(config.getCurrentUser()));
            }
        }
        final int freeAccount = free;
        if (free >= 0) {
            names.add(getString(R.string.MusigramAddAccount));
        }
        if (names.isEmpty()) {
            return;
        }
        new AlertDialog.Builder(context)
            .setTitle(getString(R.string.MusigramAccounts))
            .setItems(names.toArray(new CharSequence[0]), (dialog, which) -> {
                if (which < accounts.size()) {
                    if (LaunchActivity.instance != null) {
                        LaunchActivity.instance.switchToAccount(accounts.get(which), true);
                    }
                } else {
                    fragment.presentFragment(new LoginActivity(freeAccount));
                }
            })
            .show();
    }

    private void askLogout() {
        final Context context = getContext();
        if (context == null) {
            return;
        }
        final AlertDialog dialog = new AlertDialog.Builder(context)
            .setTitle(getString(R.string.MusigramLogout))
            .setMessage(getString(R.string.MusigramLogoutConfirm))
            .setPositiveButton(getString(R.string.MusigramLogout), (d, which) -> getMessagesController().performLogout(1))
            .setNegativeButton(getString(R.string.Cancel), null)
            .create();
        dialog.show();
        final View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button instanceof TextView) {
            ((TextView) button).setTextColor(MusicUi.danger());
        }
    }
}
