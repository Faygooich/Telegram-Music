package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/** Musigram: the first tab, a list of everything that has music, like a list of chats. */
public class MusicHomeFragment extends MusicFragment {

    private static final int[] FILTERS = {R.string.MusigramFilterAll, R.string.MusigramFilterNew, R.string.MusigramFilterChannels, R.string.MusigramFilterOwn, R.string.MusigramFilterFriends};
    private static final int[] MIXES = {R.string.MusigramMixAll, R.string.MusigramMixNew, R.string.MusigramMixChannels, R.string.MusigramMixOwn, R.string.MusigramMixFriends};

    /** One of the usual folders, or the number of one the user has made. */
    private int filter;
    private TextView title;
    private ImageView searchButton, addButton;
    private HorizontalScrollView chipsScroll;
    private LinearLayout chipsRow;
    /** The folders on screen from left to right, their names, and the tabs of them. */
    private final ArrayList<Integer> tabs = new ArrayList<>();
    private final ArrayList<String> tabNames = new ArrayList<>();
    private final ArrayList<TextView> chips = new ArrayList<>();
    private ImageView newFolderButton;
    private String overlayText;
    private int overlayTextId;
    private FolderSwipe folderSwipe;

    @Override
    public boolean onFragmentCreate() {
        music().start();
        return super.onFragmentCreate();
    }

    @Override
    public void onResume() {
        super.onResume();
        music().refreshLiked();
        music().refreshLocal();
        music().reload();
    }

    @Override
    protected int headerHeight() {
        return dp(56 + 48);
    }

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(18), 0, dp(4), 0);
        title = MusicUi.label(context, 22, true);
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        searchButton = MusicUi.button(context, R.drawable.musigram_search, R.string.MusigramSearchSourcesHint, () -> host.openSourceSearch());
        addButton = MusicUi.button(context, R.drawable.musigram_add, R.string.MusigramAdd, this::openAddMenu);
        bar.addView(searchButton, LayoutHelper.createLinear(48, 48));
        bar.addView(addButton, LayoutHelper.createLinear(48, 48));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        chipsScroll = new HorizontalScrollView(context);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsScroll.setClipToPadding(false);
        chipsScroll.setPadding(dp(12), dp(2), dp(12), 0);
        chipsRow = new LinearLayout(context);
        newFolderButton = MusicUi.button(context, R.drawable.musigram_add, R.string.MusigramNewFolder, () -> editFolder(0));
        newFolderButton.setPadding(dp(8), dp(8), dp(8), dp(8));
        tabs.clear();
        buildTabs();
        chipsScroll.addView(chipsRow);
        header.addView(chipsScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        updateTitle();
        listView.setSwipe(new MusicListView.Swipe() {
            @Override
            public int actionOf(MusicListView.Item item) {
                return item.type == MusicListView.SOURCE ? SwipeReveal.ARCHIVE : item.type == MusicListView.ARCHIVE ? SwipeReveal.HIDE : -1;
            }

            @Override
            public void onSwiped(MusicListView.Item item, int action) {
                if (action == SwipeReveal.ARCHIVE) {
                    SourceMenu.archive(navigation(), (MusicController.Source) item.object, true);
                } else {
                    BulletinFactory.of(navigation()).createSimpleBulletin(R.raw.chats_archived, getString(R.string.MusigramArchiveHidden)).show();
                }
            }
        });
        listView.setReorder(new MusicListView.Reorder() {
            @Override
            public boolean canMove(MusicListView.Item item) {
                return item.type == MusicListView.SOURCE && music().isPinned(((MusicController.Source) item.object).dialogId);
            }

            @Override
            public void onMoved(int from, int to) {}

            @Override
            public void onDropped() {
                final ArrayList<Long> order = new ArrayList<>();
                for (MusicListView.Item item : listView.getItems()) {
                    if (canMove(item)) {
                        order.add(((MusicController.Source) item.object).dialogId);
                    }
                }
                // not from inside the list; what has changed during the drag is shown then too
                AndroidUtilities.runOnUIThread(() -> music().setPinnedOrder(order));
            }
        });
        folderSwipe = new FolderSwipe();
        listView.addOnItemTouchListener(folderSwipe);
    }

    private void openAddMenu() {
        ItemOptions.makeOptions(navigation(), addButton)
            .setDrawScrim(false)
            .add(R.drawable.musigram_queue, getString(R.string.MusigramNewPlaylist), () -> PlaylistSheet.createPlaylist(navigation(), this::openSource))
            .add(R.drawable.musigram_user, getString(R.string.MusigramNewArtist), () -> PlaylistSheet.createArtist(navigation(), this::openSource))
            .add(R.drawable.msg_folders, getString(R.string.MusigramNewFolder), () -> editFolder(0))
            .setGravity(Gravity.RIGHT)
            .show();
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        MusicUi.tint(searchButton, MusicUi.text());
        MusicUi.tint(addButton, MusicUi.text());
        updateChips();
    }

    private void updateChips() {
        for (int i = 0; i < chips.size(); i++) {
            MusicUi.styleChip(chips.get(i), tabs.get(i) == filter);
        }
        MusicUi.tint(newFolderButton, MusicUi.gray());
    }

    /** Makes the tabs anew when the folders of the user have changed. */
    private void buildTabs() {
        final ArrayList<Integer> freshTabs = new ArrayList<>();
        final ArrayList<String> names = new ArrayList<>();
        for (int i = 0; i < FILTERS.length; i++) {
            freshTabs.add(i);
            names.add(getString(FILTERS[i]));
        }
        for (MusicController.Folder folder : music().getFolders()) {
            freshTabs.add(folder.id);
            names.add(folder.name);
        }
        if (freshTabs.equals(tabs) && names.equals(tabNames)) {
            return;
        }
        tabs.clear();
        tabs.addAll(freshTabs);
        tabNames.clear();
        tabNames.addAll(names);
        if (!tabs.contains(filter)) {
            filter = MusicController.FILTER_ALL;
            chipsScroll.scrollTo(0, 0);
        }
        chips.clear();
        chipsRow.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            final int id = tabs.get(i);
            final TextView chip = MusicUi.chip(getContext(), names.get(i), () -> setFilter(id));
            if (id >= FILTERS.length) {
                chip.setOnLongClickListener(v -> {
                    openFolderMenu(id, v);
                    return true;
                });
            }
            chips.add(chip);
            chipsRow.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, 0, 0, 6, 0));
        }
        chipsRow.addView(newFolderButton, LayoutHelper.createLinear(36, 36));
        updateChips();
    }

    /** As over a folder of the chats: the tab stays bright, the menu opens under it. */
    private void openFolderMenu(int id, View chip) {
        final int place = tabs.indexOf(id);
        ItemOptions.makeOptions(navigation(), chip)
            .setScrimViewBackground(Theme.createRoundRectDrawable(dp(18), id == filter ? MusicUi.soft() : MusicUi.card()))
            .add(R.drawable.msg_edit, getString(R.string.MusigramEditFolder), () -> editFolder(id))
            .addIf(place > FILTERS.length, R.drawable.msg_arrow_back, getString(R.string.MusigramFolderLeft), () -> moveFolder(id, -1))
            .addIf(place < tabs.size() - 1, R.drawable.msg_arrow_forward, getString(R.string.MusigramFolderRight), () -> moveFolder(id, 1))
            .add(R.drawable.msg_delete, getString(R.string.MusigramDeleteFolder), true, () -> MusicFolderFragment.askDelete(navigation(), id, null))
            .show();
    }

    private void moveFolder(int id, int by) {
        music().moveFolder(id, by);
        showTab(id);
    }

    /** @param id 0 makes a new one */
    private void editFolder(int id) {
        navigation().presentFragment(new MusicFolderFragment(id, saved -> {
            setFilter(saved);
            showTab(saved);
        }));
    }

    private void showTab(int id) {
        final int place = tabs.indexOf(id);
        if (place < 0) {
            return;
        }
        final View chip = chips.get(place);
        // a tab that was just made has no place yet
        chipsScroll.post(() -> chipsScroll.smoothScrollTo(chip.getLeft() - (chipsScroll.getWidth() - chip.getWidth()) / 2, 0));
    }

    private void setFilter(int id) {
        final int index = tabs.indexOf(id);
        if (index < 0 || id == filter || listView == null) {
            return;
        }
        final float from = index > tabs.indexOf(filter) ? dp(48) : -dp(48);
        filter = id;
        updateChips();
        updateList();
        listView.toTop(false);
        listView.animate().cancel();
        listView.setTranslationX(from);
        listView.setAlpha(0f);
        listView.animate().translationX(0).alpha(1f).setDuration(180).start();
        showTab(id);
    }

    /** Swipes over the list switch the folders, and the tabs after the last folder. A row that is swiped to the left goes to the archive instead. */
    private class FolderSwipe implements RecyclerView.OnItemTouchListener {
        private final int slop = dp(24);
        private float startX, startY;
        private boolean swiping, ignored, onRow;

        @Override
        public boolean onInterceptTouchEvent(@NonNull RecyclerView view, @NonNull MotionEvent event) {
            if (listView.isDragging()) {
                return false;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                startX = event.getX();
                startY = event.getY();
                swiping = ignored = false;
                onRow = listView.canSwipeAt(startX, startY);
            } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE && !swiping && !ignored) {
                final float dx = Math.abs(event.getX() - startX), dy = Math.abs(event.getY() - startY);
                if (dy > slop / 2f && dy > dx / 2) {
                    ignored = true;
                } else if (onRow && event.getX() < startX) {
                    ignored = dx > slop / 2f;
                } else if (dx > slop) {
                    swiping = true;
                }
            }
            return swiping;
        }

        @Override
        public void onTouchEvent(@NonNull RecyclerView view, @NonNull MotionEvent event) {
            if (swiping && event.getActionMasked() == MotionEvent.ACTION_UP) {
                final float dx = event.getX() - startX;
                if (Math.abs(dx) > dp(48)) {
                    final int next = tabs.indexOf(filter) + (dx < 0 ? 1 : -1);
                    if (next >= 0 && next < tabs.size()) {
                        setFilter(tabs.get(next));
                    }
                }
            }
        }

        @Override
        public void onRequestDisallowInterceptTouchEvent(boolean disallow) {}
    }

    @Override
    public boolean canParentTabsSlide(MotionEvent ev, boolean forward) {
        return forward && tabs.indexOf(filter) == tabs.size() - 1 && (folderSwipe == null || !folderSwipe.onRow);
    }

    @Override
    public void setTitleOverlayText(String title, int titleId, Runnable action) {
        overlayText = title;
        overlayTextId = titleId;
        updateTitle();
    }

    private void updateTitle() {
        if (title != null) {
            title.setText(overlayText == null ? getString(R.string.MusigramName) : overlayTextId != 0 ? getString(overlayTextId) : overlayText);
        }
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicController.Source> archived = filter == MusicController.FILTER_ALL ? music().getArchivedSources() : new ArrayList<>();
        final ArrayList<MusicListView.Item> items = buildRows(!archived.isEmpty());
        if (!archived.isEmpty()) {
            items.add(0, MusicListView.Item.archive(archived, () -> navigation().presentFragment(new MusicArchiveFragment())));
            items.add(MusicListView.Item.filler());
        }
        return items;
    }

    private ArrayList<MusicListView.Item> buildRows(boolean hasArchive) {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        final ArrayList<MusicController.Source> sources = music().getSources(filter);
        if (sources.isEmpty()) {
            if (music().isLoading() && !music().hasLoaded()) {
                items.add(MusicListView.Item.loading());
            } else if (filter != MusicController.FILTER_ALL || hasArchive) {
                items.add(MusicListView.Item.text(getString(R.string.MusigramFilterEmpty)));
            } else {
                items.add(MusicListView.Item.custom(0, createEmptyView()));
            }
            return items;
        }
        final ArrayList<MessageObject> tracks = music().getFolderTracks(filter);
        if (tracks.size() > 1) {
            final String key = MusicController.mixKey(currentAccount, filter);
            final MusicController.Folder folder = music().getFolder(filter);
            final String name = folder != null ? formatString(R.string.MusigramMixFolder, folder.name) : getString(MIXES[filter]);
            int places = sources.size();
            for (MusicController.Source source : sources) {
                if (source.type == MusicController.TYPE_LOCAL && source.tracks.isEmpty()) {
                    places--;
                }
            }
            final String info = formatString(R.string.MusigramMixInfo, formatPluralString("MusigramTracks", tracks.size()), formatPluralString("MusigramPlaces", places));
            items.add(MusicListView.Item.mix(key, name, info, () -> {
                if (MusicController.isPlayingFrom(key)) {
                    MusicController.togglePlayback();
                } else {
                    MusicController.play(tracks, null, true, key, name);
                }
            }));
        }
        for (MusicController.Source source : sources) {
            items.add(music().isPinned(source.dialogId) ? pinnedItem(source) : sourceItem(1, source));
        }
        if (filter == MusicController.FILTER_OWN && sources.size() == 1 && sources.get(0).type == MusicController.TYPE_LOCAL && music().isLoading() && !music().hasLoaded()) {
            items.add(MusicListView.Item.loading()); // the music of the phone is always there, the rest is on its way
        }
        return items;
    }

    /** A long press opens the menu, and when the finger goes on, the row moves among the pinned ones. */
    private MusicListView.Item pinnedItem(MusicController.Source source) {
        return MusicListView.Item.source(1, source, () -> openSource(source.dialogId), (row, x, y) -> {
            final ItemOptions menu = SourceMenu.showAt(navigation(), source, row, x, y);
            listView.liftOnMove(row, menu::dismiss);
        });
    }

    @Override
    protected void onLibraryUpdated() {
        if (listView == null || !listView.isDragging()) {
            if (listView != null) {
                buildTabs();
            }
            super.onLibraryUpdated();
        }
    }

    private View createEmptyView() {
        final Context context = getContext();
        final LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(36), dp(72), dp(36), dp(24));
        final ImageView icon = MusicUi.icon(context, R.drawable.musigram_note, MusicUi.bright());
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setPadding(dp(29), dp(29), dp(29), dp(29));
        icon.setBackground(Theme.createCircleDrawable(dp(112), MusicUi.soft()));
        layout.addView(icon, LayoutHelper.createLinear(112, 112));
        final TextView name = MusicUi.label(context, 22, true);
        name.setText(getString(R.string.MusigramEmptyTitle));
        name.setTextColor(MusicUi.text());
        layout.addView(name, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 0));
        final TextView text = MusicUi.label(context, 16, false);
        text.setSingleLine(false);
        text.setEllipsize(null);
        text.setGravity(Gravity.CENTER);
        text.setLineSpacing(dp(3), 1f);
        text.setText(getString(R.string.MusigramEmptyText));
        text.setTextColor(MusicUi.gray());
        layout.addView(text, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 10, 0, 26));
        layout.addView(MusicUi.pill(context, 0, getString(R.string.MusigramFind), true, () -> host.openSearch("")), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));
        layout.addView(MusicUi.pill(context, 0, getString(R.string.MusigramAddLocal), false, () -> navigation().presentFragment(MusicSourceFragment.ofLocal())), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50, 0, 8, 0, 0));
        return layout;
    }

    @Override
    protected void onListEnd() {
        music().loadMore();
    }
}
