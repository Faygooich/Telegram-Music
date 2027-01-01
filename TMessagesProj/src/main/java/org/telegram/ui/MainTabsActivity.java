package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Bundle;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.Build;
import androidx.annotation.RequiresApi;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.RenderNodeWithHash;
import org.telegram.ui.Components.blur3.capture.IBlur3Hash;
import org.telegram.ui.Components.chat.ViewPositionWatcher;
import org.telegram.ui.Components.glass.GlassTabView;
import org.telegram.ui.Music.MusicDock;
import org.telegram.utils.glass.GlassEngine;
import org.telegram.utils.glass.GlassSettings;
import org.telegram.utils.glass.source.GlassSourceColor;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.WindowInsetsCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicUpdate;
import org.telegram.messenger.MusicWave;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.utils.glass.source.GlassSourceRenderNode;
import org.telegram.ui.Music.MusicFragment;
import org.telegram.ui.Music.MusicHomeFragment;
import org.telegram.ui.Music.MusicPlayerSheet;
import org.telegram.ui.Music.MusicProfileFragment;
import org.telegram.ui.Music.MusicSearchFragment;
import org.telegram.ui.Music.MusicUi;
import org.telegram.ui.Music.MusicWaveFragment;

/**
 * Musigram: the main screen. Four pages (wave, music, search, profile) and one panel over them: the mini player with the tabs
 * under it. The tabs leave when a list is scrolled down, the mini player stays.
 */
public class MainTabsActivity extends ViewPagerActivity implements NotificationCenter.NotificationCenterDelegate {

    public static final int TABS_COUNT = 4;
    public static final int POSITION_WAVE = 0;
    public static final int POSITION_MUSIC = 1;
    public static final int POSITION_SEARCH = 2;
    public static final int POSITION_PROFILE = 3;

    private static final int[] PLAYER_EVENTS = {
        NotificationCenter.messagePlayingDidStart, NotificationCenter.messagePlayingDidReset,
        NotificationCenter.messagePlayingPlayStateChanged, NotificationCenter.messagePlayingProgressDidChanged
    };

    private MusicDock dock;
    private final MusicDock.Colors colors = new MusicDock.Colors();
    private final GlassTabView[] tabs = new GlassTabView[TABS_COUNT];
    private int insetBottom;
    private boolean keyboardShown;
    private boolean tabsCollapsed;
    private float tabsVisibility = 1f;
    private ValueAnimator tabsAnimator;
    private String pendingQuery;
    private boolean pendingSources;

    /* the glass of the panel shows the pages under it, like the tabs of Telegram do */
    private final GlassSourceColor glassColor = new GlassSourceColor();
    private final GlassSourceRenderNode glassSource, frostedSource;
    private final RectF pagePosition = new RectF(), capturePosition = new RectF();
    private final Runnable onPageCaptured = this::onPageCaptured;

    public MainTabsActivity() {
        super();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            glassSource = createGlassSource(false);
            frostedSource = createGlassSource(true);
        } else {
            glassSource = frostedSource = null;
        }
        Bulletin.addDelegate(this, new Bulletin.Delegate() {
            @Override
            public int getBottomOffset(int tag) {
                // the page of the wave has no small player while the wave plays
                return insetBottom + (getCurrentVisibleFragment() instanceof MusicWaveFragment ? MusicDock.waveHeight(currentAccount) : MusicUi.dockHeight(true, tabsCollapsed));
            }

            @Override
            public int getTopOffset(int tag) {
                return AndroidUtilities.statusBarHeight;
            }
        });
    }

    @Override
    protected int getStartPosition() {
        return POSITION_MUSIC;
    }

    @Override
    protected int getFragmentsCount() {
        return TABS_COUNT;
    }

    @Override
    protected BaseFragment createBaseFragmentAt(int position) {
        final MusicFragment fragment;
        if (position == POSITION_WAVE) {
            fragment = new MusicWaveFragment();
        } else if (position == POSITION_SEARCH) {
            fragment = new MusicSearchFragment();
        } else if (position == POSITION_PROFILE) {
            fragment = new MusicProfileFragment();
        } else {
            fragment = new MusicHomeFragment();
        }
        fragment.setHost(this);
        fragment.setCurrentAccount(currentAccount);
        return fragment;
    }

    @Override
    public boolean onFragmentCreate() {
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            for (int event : PLAYER_EVENTS) {
                NotificationCenter.getInstance(account).addObserver(this, event);
            }
        }
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.musicUpdateChecked);
        MusicController.getInstance(currentAccount).start();
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.musicUpdateChecked);
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            for (int event : PLAYER_EVENTS) {
                NotificationCenter.getInstance(account).removeObserver(this, event);
            }
        }
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        super.createView(context);

        tabs[POSITION_WAVE] = GlassTabView.createMainTab(context, colors, GlassTabView.TabAnimation.MUSIC_WAVE, R.string.MusigramTabWave);
        tabs[POSITION_MUSIC] = GlassTabView.createMainTab(context, colors, GlassTabView.TabAnimation.MUSIC, R.string.MusigramTabMusic);
        tabs[POSITION_SEARCH] = GlassTabView.createMainTab(context, colors, GlassTabView.TabAnimation.MUSIC_SEARCH, R.string.MusigramTabSearch);
        tabs[POSITION_PROFILE] = GlassTabView.createMainTab(context, colors, GlassTabView.TabAnimation.SETTINGS, R.string.MusigramTabSettings);
        for (int i = 0; i < TABS_COUNT; i++) {
            final int position = i;
            tabs[i].setOnClickListener(v -> openTab(position));
        }
        tabs[POSITION_PROFILE].setOnLongClickListener(v -> {
            MusicProfileFragment.showAccounts(this);
            return true;
        });
        dock = new MusicDock(context, this, this::openPlayer, colors, tabs);
        dock.getTabsLayout().addTabToIgnoreClick(tabs[POSITION_PROFILE]);

        glassColor.setColor(MusicUi.background());
        final BlurredBackgroundDrawableViewFactory factory = new BlurredBackgroundDrawableViewFactory(
            glassSource != null ? glassSource : glassColor, frostedSource != null ? frostedSource : glassColor, glassColor);
        factory.setSourceRootView(new ViewPositionWatcher(contentView), contentView);
        factory.setLiquidGlassEffectAllowed(true);
        dock.setGlass(factory);
        contentView.addView(dock, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM));

        contentView.setBackgroundColor(MusicUi.background());
        selectTab(viewPager.getCurrentPosition(), false);
        updateWave();
        updatePlayer();
        return contentView;
    }

    @Override
    protected FrameLayout createContentView(Context context) {
        return new FrameLayout(context) {
            @Override
            protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                super.onLayout(changed, left, top, right, bottom);
                updatePagesGlass();
            }

            @Override
            protected void dispatchDraw(@NonNull Canvas canvas) {
                super.dispatchDraw(canvas);
                updateGlass();
            }
        };
    }

    /** The pages as they stand now, one or two of them, each through its own capture. */
    @RequiresApi(api = Build.VERSION_CODES.S)
    private GlassSourceRenderNode createGlassSource(boolean frosted) {
        final GlassSourceRenderNode source = new GlassSourceRenderNode(null);
        source.setupRenderer(new RenderNodeWithHash.Renderer() {
            @Override
            public void renderNodeCalculateHash(IBlur3Hash hash) {
                hash.add(MusicUi.background());
                hash.add(SharedConfig.chatBlurEnabled());
                forEachPage(frosted, (fragment, page) -> {
                    hash.addF(pagePosition.left);
                    hash.addF(pagePosition.top);
                    hash.add(fragment.getClassGuid());
                });
            }

            @Override
            public void renderNodeUpdateDisplayList(Canvas canvas) {
                canvas.drawColor(MusicUi.background());
                forEachPage(frosted, (fragment, page) -> {
                    canvas.save();
                    canvas.translate(pagePosition.left, pagePosition.top);
                    page.draw(canvas, 0, 0, fragmentView.getMeasuredWidth(), fragmentView.getMeasuredHeight());
                    canvas.restore();
                });
            }
        });
        return source;
    }

    private void forEachPage(boolean frosted, Utilities.Callback2<BaseFragment, GlassSourceRenderNode> callback) {
        for (int i = 0; i < fragmentsArr.size(); i++) {
            final BaseFragment fragment = fragmentsArr.valueAt(i).fragment;
            if (fragment.getFragmentView() == null || contentView == null || !(fragment instanceof TabFragmentDelegate)
                || !ViewPositionWatcher.computeRectInParent(fragment.getFragmentView(), contentView, pagePosition)
                || pagePosition.right <= 0 || pagePosition.left >= contentView.getMeasuredWidth()) {
                continue;
            }
            final TabFragmentDelegate delegate = (TabFragmentDelegate) fragment;
            final GlassSourceRenderNode page = frosted ? delegate.getFrostedGlassSource() : delegate.getGlassSource();
            if (page != null) {
                callback.run(fragment, page);
            }
        }
    }

    private void onPageCaptured() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && glassSource != null) {
            glassSource.invalidateRenderer();
            frostedSource.invalidateRenderer();
            updateGlass();
        }
    }

    /** Tells the pages which part of them is under the panel. */
    private void updatePagesGlass() {
        if (glassSource == null || contentView == null) {
            return;
        }
        final int bottom = contentView.getHeight() - insetBottom;
        final int top = bottom - MusicUi.dockHeight(true, false) - dp(1);
        for (int i = 0; i < fragmentsArr.size(); i++) {
            final BaseFragment fragment = fragmentsArr.valueAt(i).fragment;
            final View view = fragment.getFragmentView();
            if (view == null || view.getWidth() <= 0) {
                continue;
            }
            capturePosition.set(0, top, view.getWidth(), bottom);
            fragment.setParentGlass(capturePosition, onPageCaptured);
        }
    }

    private void updateGlass() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || glassSource == null || contentView == null) {
            return;
        }
        updatePagesGlass();
        final GlassSettings settings = GlassEngine.getCurrentGlassSettings();
        if (settings.isBlurEnabled) {
            final GlassSourceRenderNode source = settings.isLiquidGlassEnabled && Build.VERSION.SDK_INT >= 33 ? glassSource : frostedSource;
            source.setSize(contentView.getMeasuredWidth(), contentView.getMeasuredHeight());
            source.updateDisplayListIfNeeded();
        }
    }

    private void openTab(int position) {
        if (viewPager.isManualScrolling() || viewPager.isTouch()) {
            return;
        }
        if (viewPager.getCurrentPosition() == position) {
            final BaseFragment fragment = getCurrentVisibleFragment();
            if (fragment instanceof TabFragmentDelegate) {
                ((TabFragmentDelegate) fragment).onParentScrollToTop();
            }
            return;
        }
        selectTab(position, true);
        viewPager.scrollToPosition(position);
    }

    /** Shows the search over the names of channels, friends and playlists. */
    public void openSourceSearch() {
        pendingSources = true;
        openSearch("");
    }

    /** Shows the search with a text, or ready for typing when the text is empty. */
    public void openSearch(String query) {
        pendingQuery = query;
        if (viewPager == null || viewPager.getCurrentPosition() == POSITION_SEARCH) {
            applyPendingQuery();
        } else {
            openTab(POSITION_SEARCH);
        }
    }

    private void applyPendingQuery() {
        final BaseFragment fragment = getCurrentVisibleFragment();
        if (pendingQuery != null && fragment instanceof MusicSearchFragment) {
            if (pendingSources) {
                ((MusicSearchFragment) fragment).openSources();
            } else {
                ((MusicSearchFragment) fragment).open(pendingQuery);
            }
            pendingSources = false;
            pendingQuery = null;
        }
    }

    public void selectTab(int position, boolean animated) {
        if (dock != null) {
            dock.getTabsLayout().setTabSelected(tabs[position], animated);
            updateBadge(position, animated);
        }
        setTabsCollapsed(false);
    }

    /** A mark on the settings while a new version is out there; it goes away once they are opened. */
    private void updateBadge(int position, boolean animated) {
        if (position == POSITION_PROFILE) {
            MusicUpdate.markSeen();
        }
        tabs[POSITION_PROFILE].setCounter(MusicUpdate.isUnseen() ? "1" : null, true, animated);
    }

    /** The wave has its page, everything else plays in the large player. */
    private void openPlayer() {
        if (MusicWave.getInstance(currentAccount).isPlaying()) {
            openTab(POSITION_WAVE);
        } else if (MusicUi.playing() != null) {
            new MusicPlayerSheet(this).show();
        }
    }

    /** The panel takes the colors of the wave as its page comes. */
    private void updateWave() {
        if (dock != null) {
            dock.setWave(viewPager.getPositionVisibility(POSITION_WAVE));
        }
    }

    @Override
    protected void onViewPagerTabAnimationUpdate(boolean manual) {
        updateWave();
    }

    @Override
    protected void onViewPagerScrollEnd() {
        updateWave();
        selectTab(viewPager.getCurrentPosition(), true);
        applyPendingQuery();
    }

    @Override
    protected boolean canScrollForward(MotionEvent ev) {
        return canScroll(ev, true);
    }

    @Override
    protected boolean canScrollBackward(MotionEvent ev) {
        return canScroll(ev, false);
    }

    private boolean canScroll(MotionEvent ev, boolean forward) {
        final BaseFragment fragment = getCurrentVisibleFragment();
        return fragment instanceof TabFragmentDelegate && ((TabFragmentDelegate) fragment).canParentTabsSlide(ev, forward);
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (!super.onBackPressed(invoked)) {
            return false;
        }
        if (viewPager != null && viewPager.getCurrentPosition() != POSITION_MUSIC) {
            if (invoked) {
                openTab(POSITION_MUSIC);
            }
            return false;
        }
        return true;
    }

    /* the panel */

    /** A page was scrolled: down hides the tabs, up brings them back. Without a track there is nothing to leave there. */
    public void onPageScrolled(int dy, boolean canScrollFurther) {
        if (Math.abs(dy) < dp(3)) {
            return;
        }
        setTabsCollapsed(dy > 0 && canScrollFurther && MusicUi.playing() != null);
    }

    public boolean isTabsCollapsed() {
        return tabsCollapsed;
    }

    private void setTabsCollapsed(boolean collapsed) {
        if (tabsCollapsed == collapsed || dock == null) {
            return;
        }
        tabsCollapsed = collapsed;
        if (tabsAnimator != null) {
            tabsAnimator.cancel();
        }
        tabsAnimator = ValueAnimator.ofFloat(tabsVisibility, collapsed ? 0f : 1f);
        tabsAnimator.setDuration(220);
        tabsAnimator.setInterpolator(CubicBezierInterpolator.DEFAULT);
        tabsAnimator.addUpdateListener(animation -> {
            tabsVisibility = (float) animation.getAnimatedValue();
            if (dock != null) {
                dock.setTabsVisibility(tabsVisibility);
            }
        });
        tabsAnimator.start();
        for (int i = 0; i < fragmentsArr.size(); i++) {
            final BaseFragment fragment = fragmentsArr.valueAt(i).fragment;
            if (fragment instanceof MusicSearchFragment) {
                ((MusicSearchFragment) fragment).onDockChanged();
            }
        }
    }

    private void updatePlayer() {
        if (dock == null) {
            return;
        }
        dock.update();
        if (MusicUi.playing() == null) {
            setTabsCollapsed(false);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (dock == null) {
            return;
        }
        if (id == NotificationCenter.musicUpdateChecked) {
            updateBadge(viewPager.getCurrentPosition(), true);
        } else if (id == NotificationCenter.messagePlayingProgressDidChanged) {
            dock.updateProgress();
        } else {
            updatePlayer();
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, android.content.Intent data) {
        org.telegram.ui.Music.CoverPicker.onResult(requestCode, resultCode, data);
    }

    @Override
    public void onResume() {
        super.onResume();
        updatePlayer();
        MusicUpdate.check();
    }

    @NonNull
    @Override
    protected WindowInsetsCompat onApplyWindowInsets(@NonNull View v, @NonNull WindowInsetsCompat insets) {
        final Insets system = AndroidUtilities.getDefaultWindowInsets(insets, false);
        insetBottom = system.bottom;
        keyboardShown = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom > system.bottom;
        if (dock != null) {
            dock.setInset(system.bottom);
            dock.setVisibility(keyboardShown ? View.GONE : View.VISIBLE);
        }
        return super.onApplyWindowInsets(v, insets);
    }

    @Override
    public void onThemeColorsChanged() {
        super.onThemeColorsChanged();
        if (dock == null) {
            return;
        }
        contentView.setBackgroundColor(MusicUi.background());
        glassColor.setColor(MusicUi.background());
        dock.updateColors();
        updateGlass();
    }

    @Override
    public int getNavigationBarColor() {
        final BaseFragment fragment = getCurrentVisibleFragment();
        return fragment instanceof MusicWaveFragment ? fragment.getNavigationBarColor() : MusicUi.background();
    }

    @Override
    public void clearViews() {
        super.clearViews();
        if (tabsAnimator != null) {
            tabsAnimator.cancel();
        }
        tabsCollapsed = false;
        tabsVisibility = 1f;
        dock = null;
    }

    /* what the rest of the app asks the main screen for */

    /** There is no list of chats to prepare; the callers only want the main screen. */
    public void prepareDialogsActivity(Bundle bundle) {}

    public DialogsActivity getDialogsActivity() {
        return null;
    }

    public void setTabsVisibleByTab(boolean visible) {}

    public interface TabFragmentDelegate {
        default boolean canParentTabsSlide(MotionEvent ev, boolean forward) {
            return false;
        }

        default void onParentScrollToTop() {

        }

        default void onParentTabAppear() {

        }

        default GlassSourceRenderNode getGlassSource() {
            return null;
        }

        default GlassSourceRenderNode getFrostedGlassSource() {
            return null;
        }
    }
}
