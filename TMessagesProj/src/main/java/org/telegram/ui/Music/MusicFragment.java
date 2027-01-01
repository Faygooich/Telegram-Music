package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.ui.MainTabsActivity;
import org.telegram.utils.glass.source.GlassSourceRenderNode;

import java.util.ArrayList;

/**
 * Musigram: the base of the music screens. A header on top, a list under it, and the panel with the mini player over the
 * bottom: the one of {@link MainTabsActivity} for its pages, an own one for the screens opened over it.
 */
public abstract class MusicFragment extends BaseFragment implements NotificationCenter.NotificationCenterDelegate, MainTabsActivity.TabFragmentDelegate {

    private static final int[] PLAYER_EVENTS = {
        NotificationCenter.messagePlayingDidStart, NotificationCenter.messagePlayingDidReset,
        NotificationCenter.messagePlayingPlayStateChanged, NotificationCenter.messagePlayingProgressDidChanged
    };

    /** A page of the main screen: the panel over it belongs to the main screen. */
    protected MainTabsActivity host;

    protected FrameLayout root;
    protected LinearLayout header;
    protected MusicListView listView;
    /** Only on the screens that are not under the panel of the main screen. */
    private MusicDock dock;
    protected int insetTop, insetBottom, keyboard;

    /** Height of a strip of glass in the header with the space around it. */
    protected static final int STRIP = GlassTabs.HEIGHT + 10;

    private final MusicDock.Colors colors = new MusicDock.Colors();
    private final ArrayList<BlurredBackgroundDrawable> glasses = new ArrayList<>();
    /** The header has glass in it: the list goes on under it and fades out. */
    private boolean glassHeader;

    public void setHost(MainTabsActivity host) {
        this.host = host;
    }

    protected final MusicController music() {
        return MusicController.getInstance(currentAccount);
    }

    /** Fills the header and adds what else the screen has. */
    protected abstract void createContent(Context context);

    /** The rows of the list for the state now. */
    protected abstract ArrayList<MusicListView.Item> buildItems();

    protected int headerHeight() {
        return dp(56);
    }

    @Override
    public ActionBar createActionBar(Context context) {
        return null;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    public boolean drawEdgeNavigationBar() {
        return false;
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
    public boolean onFragmentCreate() {
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            for (int event : PLAYER_EVENTS) {
                NotificationCenter.getInstance(account).addObserver(this, event);
            }
        }
        getNotificationCenter().addObserver(this, NotificationCenter.musicLibraryUpdated);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            for (int event : PLAYER_EVENTS) {
                NotificationCenter.getInstance(account).removeObserver(this, event);
            }
        }
        getNotificationCenter().removeObserver(this, NotificationCenter.musicLibraryUpdated);
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        hasOwnBackground = true;
        root = new FrameLayout(context);
        fragmentView = root;

        listView = new MusicListView(context, currentAccount);
        root.addView(listView, MusicUi.fill());
        listView.setOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (host != null && dy != 0) {
                    host.onPageScrolled(dy, recyclerView.canScrollVertically(1));
                }
                onListScrolled();
                if (listView.isNearEnd()) {
                    onListEnd();
                }
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    onListDragged();
                }
            }
        });

        header = new LinearLayout(context);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setClickable(true);
        root.addView(header, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        createContent(context);

        setupGlass();
        if (host == null) {
            dock = new MusicDock(context, this, () -> new MusicPlayerSheet(this).show(), new MusicDock.Colors(), null);
            dock.setGlass(getBaseSimpleGlass().factory);
            root.addView(dock, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM));
            Bulletin.addDelegate(this, new Bulletin.Delegate() {
                @Override
                public int getBottomOffset(int tag) {
                    return insetBottom + MusicUi.dockHeight(false, true);
                }
            });
        }
        ViewCompat.setOnApplyWindowInsetsListener(root, this::onInsetsInternal);

        updateColors();
        updateInsets();
        updatePlayer();
        updateList();
        return root;
    }

    @Override
    public WindowInsetsCompat onInsetsInternal(@NonNull View view, @NonNull WindowInsetsCompat windowInsets) {
        final WindowInsetsCompat result = super.onInsetsInternal(view, windowInsets);
        insetTop = mSystemInsets.top;
        insetBottom = mSystemInsets.bottom;
        keyboard = windowInsets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
        updateInsets();
        return result;
    }

    protected MusicDock.Colors glassColors() {
        return colors;
    }

    /** Puts a view of this screen on the same glass as the bar with the tabs. */
    protected final BlurredBackgroundDrawable glass(View view, float radius) {
        final BlurredBackgroundDrawable drawable = getBaseSimpleGlass().factory.create(view, BlurredBackgroundProviderImpl.mainTabs(glassColors()));
        drawable.setHasPadding(false);
        drawable.setRadius(dp(radius));
        view.setBackground(drawable);
        glasses.add(drawable);
        return drawable;
    }

    /** The folders or scopes over the list, the last row of the header. */
    protected final GlassTabs addHeaderTabs(Context context) {
        final GlassTabs tabs = new GlassTabs(context);
        glass(tabs, GlassTabs.HEIGHT / 2f);
        header.addView(tabs, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, GlassTabs.HEIGHT, 12, 2, 12, 8));
        glassHeader = true;
        return tabs;
    }

    /** "Listen", "Shuffle" and the download on one glass under the title, 62 high. */
    protected final void addHeaderButtons(Context context, TextView listen, TextView shuffle, @Nullable View download) {
        final LinearLayout buttons = glassButtons(context, listen, shuffle, download);
        glass(buttons, 23);
        header.addView(buttons, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 12, 4, 12, 12));
        glassHeader = true;
    }

    protected static LinearLayout glassButtons(Context context, TextView listen, TextView shuffle, @Nullable View download) {
        final LinearLayout buttons = new LinearLayout(context);
        buttons.addView(listen, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));
        buttons.addView(shuffle, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));
        if (download != null) {
            buttons.addView(download, LayoutHelper.createLinear(54, LayoutHelper.MATCH_PARENT));
        }
        return buttons;
    }

    /** The list is what is seen through the glass of the panel, here or on the main screen. */
    protected void setupGlass() {
        getBaseSimpleGlass().setViews(root, listView, null, getResourceProvider());
    }

    protected void updateInsets() {
        if (root == null) {
            return;
        }
        header.setPadding(0, insetTop, 0, 0);
        final boolean typing = keyboard > insetBottom;
        final int bottom = typing ? keyboard + dp(8) : insetBottom + MusicUi.dockHeight(host != null, false) + dp(8);
        listView.setPadding(0, insetTop + headerHeight(), 0, bottom + bottomExtra());
        if (dock != null) {
            dock.setInset(insetBottom);
            dock.setVisibility(typing ? View.GONE : View.VISIBLE);
        }
    }

    /** Room for what a screen keeps over the bottom of its list. */
    protected int bottomExtra() {
        return 0;
    }

    protected void onListEnd() {}

    protected void onListScrolled() {}

    protected void onListDragged() {}

    protected void updateColors() {
        root.setBackgroundColor(MusicUi.background());
        if (glassHeader) {
            final int color = MusicUi.background();
            header.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{color, color, ColorUtils.setAlphaComponent(color, 0)}));
        } else {
            header.setBackgroundColor(MusicUi.background());
        }
        for (BlurredBackgroundDrawable glass : glasses) {
            glass.updateColors();
            glass.invalidateSelf();
        }
        if (dock != null) {
            dock.updateColors();
        }
    }

    protected final void updateList() {
        if (listView != null) {
            listView.setItems(buildItems());
        }
    }

    private boolean hadTrack;

    protected void updatePlayer() {
        if (root == null) {
            return;
        }
        if (dock != null) {
            dock.update();
        }
        listView.updatePlaying();
        final boolean hasTrack = MusicUi.playing() != null;
        if (hadTrack != hasTrack) {
            hadTrack = hasTrack;
            updateInsets();
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (root == null) {
            return;
        }
        if (id == NotificationCenter.messagePlayingProgressDidChanged) {
            if (dock != null) {
                dock.updateProgress();
            }
        } else if (id == NotificationCenter.musicLibraryUpdated) {
            onLibraryUpdated();
            listView.updateDownloads();
        } else {
            updatePlayer();
        }
    }

    protected void onLibraryUpdated() {
        updateList();
    }

    @Override
    public void onResume() {
        super.onResume();
        updatePlayer();
        if (listView != null) {
            listView.updateDownloads();
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        CoverPicker.onResult(requestCode, resultCode, data);
    }

    @Override
    public void onThemeColorsChanged() {
        super.onThemeColorsChanged();
        if (root != null) {
            updateColors();
            listView.getRecycledViewPool().clear();
            updateList();
            updatePlayer();
        }
    }

    @Override
    public void clearViews() {
        super.clearViews();
        for (BlurredBackgroundDrawable glass : glasses) {
            glassEngine.unregisterDrawable(glass);
        }
        glasses.clear();
        glassHeader = false;
        root = null;
        header = null;
        listView = null;
        dock = null;
    }

    /** What the glass over this screen stands on. */
    @Override
    public int getThemedColor(int key) {
        return key == Theme.key_windowBackgroundGray ? MusicUi.background() : super.getThemedColor(key);
    }

    @Override
    public GlassSourceRenderNode getGlassSource() {
        return getBaseSimpleGlass().getGlassSource();
    }

    @Override
    public GlassSourceRenderNode getFrostedGlassSource() {
        return getBaseSimpleGlass().getFrostedGlassSource();
    }

    @Override
    public void onParentScrollToTop() {
        if (listView != null) {
            listView.toTop(true);
        }
    }

    /* what the rows do */

    /** The screen a page lives in: menus and new screens are opened from it. */
    public final BaseFragment navigation() {
        return host != null ? host : this;
    }

    protected final void openSource(long dialogId) {
        final MusicController.Source source = music().getOrCreateSource(dialogId);
        final boolean artist = source != null && source.type == MusicController.TYPE_ARTIST;
        navigation().presentFragment(artist ? new MusicArtistFragment(dialogId) : MusicSourceFragment.ofSource(dialogId));
    }

    protected final MusicListView.Item sourceItem(int group, MusicController.Source source) {
        return MusicListView.Item.source(group, source, () -> openSource(source.dialogId), (row, x, y) -> SourceMenu.showAt(navigation(), source, row, x, y));
    }

    protected final void openTrackMenu(MessageObject track) {
        new TrackMenuSheet(navigation(), track).show();
    }

    /** A tap on a track: plays the list from it, or pauses it when it already plays. */
    protected final void playFrom(ArrayList<MessageObject> tracks, MessageObject track, String key, CharSequence title) {
        if (MusicUi.isCurrent(track)) {
            MusicController.togglePlayback();
        } else {
            MusicController.play(tracks, track, false, key, title);
        }
    }

    protected final MusicListView.Item trackItem(int group, MessageObject track, ArrayList<MessageObject> tracks, String key, CharSequence title) {
        return MusicListView.Item.track(group, track, () -> playFrom(tracks, track, key, title), () -> openTrackMenu(track));
    }
}
