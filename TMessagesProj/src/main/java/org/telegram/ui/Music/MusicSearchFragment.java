package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicSong;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/**
 * Musigram: search. Before a query it shows recent searches and all tracks by title; with one it looks in the music on
 * the phone at once, and on the server a moment later. The field is at the bottom, under the thumb.
 */
public class MusicSearchFragment extends MusicFragment {

    private String query = "";
    private long dialogId;
    private boolean inSource;

    /** Where to look: everywhere, in the tracks, or in the names of the channels, friends and playlists. */
    private static final int SCOPE_ALL = 0, SCOPE_TRACKS = 1, SCOPE_SOURCES = 2;
    private static final int[] SCOPES = {R.string.MusigramFilterAll, R.string.MusigramScopeTracks, R.string.MusigramSources};
    /** Pages of the history asked for on one screen while a source with the name typed is not found. */
    private static final int SOURCE_PAGES = 10;

    private int scope = SCOPE_ALL;
    private int sourcePages;
    private HorizontalScrollView scopesScroll;
    private final TextView[] scopes = new TextView[SCOPES.length];

    private TextView title;
    private ImageView backButton, clearButton, searchIcon;
    private FrameLayout field;
    private EditTextBoldCursor edit;

    private int token;
    private int running;
    private final ArrayList<MessageObject> mine = new ArrayList<>();
    private final ArrayList<MessageObject> global = new ArrayList<>();
    private ArrayList<MessageObject> alphabet;

    /** A screen of its own with results for an artist. */
    public static MusicSearchFragment ofQuery(String query) {
        final MusicSearchFragment fragment = new MusicSearchFragment();
        fragment.query = query;
        return fragment;
    }

    public static MusicSearchFragment inSource(long dialogId) {
        final MusicSearchFragment fragment = new MusicSearchFragment();
        fragment.dialogId = dialogId;
        fragment.inSource = true;
        return fragment;
    }

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(host == null ? 4 : 18), 0, dp(18), 0);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        if (host == null) {
            bar.addView(backButton, LayoutHelper.createLinear(48, 48));
        }
        title = MusicUi.label(context, 22, true);
        title.setText(inSource ? MusicUi.peerName(currentAccount, dialogId) : getString(R.string.MusigramTabSearch));
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, host == null ? 6 : 0, 0, 0, 0));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        if (hasScopes()) {
            scopesScroll = new HorizontalScrollView(context);
            scopesScroll.setHorizontalScrollBarEnabled(false);
            scopesScroll.setClipToPadding(false);
            scopesScroll.setPadding(dp(12), dp(2), dp(12), 0);
            final LinearLayout row = new LinearLayout(context);
            for (int i = 0; i < SCOPES.length; i++) {
                final int index = i;
                scopes[i] = MusicUi.chip(context, getString(SCOPES[i]), () -> setScope(index));
                row.addView(scopes[i], LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, 0, 0, 6, 0));
            }
            scopesScroll.addView(row);
            header.addView(scopesScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        }

        field = new FrameLayout(context);
        field.setElevation(dp(3));
        searchIcon = MusicUi.icon(context, R.drawable.musigram_search, MusicUi.gray());
        field.addView(searchIcon, LayoutHelper.createFrame(24, 24, Gravity.LEFT | Gravity.CENTER_VERTICAL, 15, 0, 0, 0));
        edit = new EditTextBoldCursor(context);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        edit.setBackground(null);
        edit.setSingleLine(true);
        edit.setPadding(0, 0, 0, 0);
        edit.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        edit.setCursorSize(dp(20));
        edit.setCursorWidth(1.5f);
        edit.setText(query);
        edit.setSelection(query.length());
        edit.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                music().addRecentSearch(query);
                AndroidUtilities.hideKeyboard(edit);
                return true;
            }
            return false;
        });
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                setQuery(s.toString());
            }
        });
        field.addView(edit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP, 50, 0, 50, 0));
        clearButton = MusicUi.button(context, R.drawable.musigram_close, R.string.ClearButton, () -> edit.setText(""));
        clearButton.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
        field.addView(clearButton, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.CENTER_VERTICAL));
        root.addView(field, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 50, Gravity.BOTTOM, 12, 0, 12, 0));

        if (!query.isEmpty() && mine.isEmpty() && global.isEmpty()) {
            search(0);
        }
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        field.setBackground(Theme.createRoundRectDrawable(dp(25), MusicUi.dock()));
        edit.setTextColor(MusicUi.text());
        edit.setHintTextColor(MusicUi.gray());
        edit.setCursorColor(MusicUi.accent());
        MusicUi.tint(searchIcon, MusicUi.gray());
        MusicUi.tint(clearButton, MusicUi.gray());
        MusicUi.tint(backButton, MusicUi.text());
        updateScopes();
    }

    /** A search inside of one place has nothing to choose from. */
    private boolean hasScopes() {
        return !inSource;
    }

    @Override
    protected int headerHeight() {
        return dp(hasScopes() ? 56 + 48 : 56);
    }

    private void updateScopes() {
        if (edit != null) {
            edit.setHint(getString(isSourcesOnly() ? R.string.MusigramSearchSourcesHint : R.string.MusigramSearchHint));
        }
        if (hasScopes()) {
            for (int i = 0; i < scopes.length; i++) {
                MusicUi.styleChip(scopes[i], i == scope);
            }
        }
    }

    private boolean isSourcesOnly() {
        return scope == SCOPE_SOURCES;
    }

    private void setScope(int index) {
        if (index == scope) {
            return;
        }
        final boolean hadTracks = !isSourcesOnly();
        scope = index;
        updateScopes();
        final TextView chip = scopes[index];
        scopesScroll.smoothScrollTo(chip.getLeft() - (scopesScroll.getWidth() - chip.getWidth()) / 2, 0);
        if (!hadTracks && !isSourcesOnly() && !query.isEmpty()) {
            search(0); // it was not asked for while only names were looked through
        }
        updateList();
        listView.scrollToPosition(0);
        findMoreSources();
    }

    /** The name may belong to a chat whose music is older than what is loaded: goes on until there is a match. */
    private void findMoreSources() {
        if (isSourcesOnly() && sourcePages < SOURCE_PAGES && music().canLoadMore() && !music().isLoading()
            && music().searchSources(query).size() < (query.isEmpty() ? 15 : 1)) {
            sourcePages++;
            music().loadMore();
        }
    }

    @Override
    protected void onListEnd() {
        if (isSourcesOnly() && query.isEmpty()) {
            music().loadMore();
        }
    }

    @Override
    protected int bottomExtra() {
        return dp(58);
    }

    @Override
    protected void updateInsets() {
        super.updateInsets();
        if (field == null || root == null) {
            return;
        }
        final int bottom = keyboard > insetBottom ? keyboard + dp(8) : insetBottom + MusicUi.dockHeight(host != null, host != null && host.isTabsCollapsed()) + dp(8);
        final FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) field.getLayoutParams();
        if (params.bottomMargin != bottom) {
            params.bottomMargin = bottom;
            field.requestLayout();
        }
    }

    /** The panel got lower or higher. */
    public void onDockChanged() {
        updateInsets();
    }

    /** Opens the tab to look for a channel, a friend or a playlist. */
    public void openSources() {
        if (edit == null) {
            scope = SCOPE_SOURCES;
            return;
        }
        setScope(SCOPE_SOURCES);
        open("");
    }

    /** Opens the tab with a query, or ready to type one. */
    public void open(String text) {
        if (edit == null) {
            query = text;
            return;
        }
        edit.setText(text);
        edit.setSelection(edit.length());
        if (text.isEmpty()) {
            focus();
        }
    }

    private void focus() {
        AndroidUtilities.runOnUIThread(() -> {
            if (edit != null) {
                edit.requestFocus();
                AndroidUtilities.showKeyboard(edit);
            }
        }, 250);
    }

    @Override
    public void onResume() {
        super.onResume();
        AndroidUtilities.requestAdjustResize(getParentActivity(), classGuid);
        if (inSource && query.isEmpty()) {
            focus();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        AndroidUtilities.hideKeyboard(edit);
        music().addRecentSearch(mine.isEmpty() && global.isEmpty() ? "" : query);
        AndroidUtilities.removeAdjustResize(getParentActivity(), classGuid);
    }

    @Override
    protected void onListDragged() {
        AndroidUtilities.hideKeyboard(edit);
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (host != null && !query.isEmpty()) {
            if (invoked) {
                edit.setText("");
            }
            return false;
        }
        return super.onBackPressed(invoked);
    }

    @Override
    public boolean canParentTabsSlide(MotionEvent ev, boolean forward) {
        return true;
    }

    private void setQuery(String text) {
        final String trimmed = text.trim();
        clearButton.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        if (trimmed.equals(query)) {
            return;
        }
        query = trimmed;
        sourcePages = 0;
        search(350);
        updateList();
        listView.scrollToPosition(0);
        findMoreSources();
    }

    private void search(int delay) {
        final int current = ++token;
        mine.clear();
        global.clear();
        running = 0;
        if (query.isEmpty() || isSourcesOnly()) {
            return;
        }
        final String text = query;
        if (!inSource) {
            mine.addAll(music().searchKnown(text));
        }
        running = 1;
        AndroidUtilities.runOnUIThread(() -> {
            if (current != token) {
                return;
            }
            if (inSource) {
                music().loadTracks(dialogId, text, 0, (tracks, hasMore, total) -> addResults(current, tracks));
                return;
            }
            running = 3;
            music().searchChats(text, tracks -> addResults(current, tracks));
            music().searchEverywhere(text, tracks -> addResults(current, tracks));
            music().searchCatalogue(text, tracks -> addResults(current, tracks));
        }, delay);
    }

    private void addResults(int current, ArrayList<MessageObject> tracks) {
        if (current != token) {
            return;
        }
        running--;
        if (tracks != null) {
            for (MessageObject track : tracks) {
                if (!contains(mine, track) && !contains(global, track)) {
                    global.add(track);
                }
            }
        }
        updateList();
    }

    private static boolean contains(ArrayList<MessageObject> list, MessageObject track) {
        for (MessageObject other : list) {
            if (MusicSong.isSame(other, track)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onLibraryUpdated() {
        alphabet = null;
        // the results on screen stay as they are
        if (query.isEmpty() || isSourcesOnly()) {
            updateList();
        }
        findMoreSources();
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        if (isSourcesOnly()) {
            for (MusicController.Source source : music().searchSources(query)) {
                items.add(sourceItem(1, source));
            }
            if (music().isLoading()) {
                items.add(MusicListView.Item.loading());
            } else if (items.isEmpty()) {
                items.add(MusicListView.Item.text(getString(query.isEmpty() ? R.string.MusigramFilterEmpty : R.string.MusigramNoSources)));
            }
            return items;
        }
        if (query.isEmpty()) {
            if (inSource) {
                return items;
            }
            final ArrayList<String> recent = music().getRecentSearches();
            if (!recent.isEmpty()) {
                items.add(MusicListView.Item.header(0, getString(R.string.MusigramRecent)));
                items.add(MusicListView.Item.chips(recent, this::open));
            }
            if (alphabet == null) {
                alphabet = music().getAlphabetical();
            }
            if (!alphabet.isEmpty()) {
                final String name = getString(R.string.MusigramAllTracks);
                items.add(MusicListView.Item.header(1, name));
                for (MessageObject track : alphabet) {
                    items.add(trackItem(1, track, alphabet, "alphabet" + currentAccount, name));
                }
            }
            return items;
        }
        final String name = "«" + query + "»";
        final String key = "search" + currentAccount + query;
        if (!inSource && scope == SCOPE_ALL) {
            final ArrayList<MusicController.Source> sources = music().searchSources(query);
            if (!sources.isEmpty()) {
                items.add(MusicListView.Item.header(1, getString(R.string.MusigramSources)));
                for (int i = 0; i < Math.min(5, sources.size()); i++) {
                    final MusicController.Source source = sources.get(i);
                    items.add(sourceItem(1, source));
                }
                items.add(MusicListView.Item.space(12));
            }
        }
        final ArrayList<MessageObject> all = new ArrayList<>(mine);
        all.addAll(global);
        if (!mine.isEmpty()) {
            items.add(MusicListView.Item.header(2, getString(R.string.MusigramInMine)));
            for (MessageObject track : mine) {
                items.add(trackItem(2, track, all, key, name));
            }
            items.add(MusicListView.Item.space(12));
        }
        if (!global.isEmpty()) {
            if (!inSource) {
                items.add(MusicListView.Item.header(3, getString(R.string.MusigramInTelegram)));
            }
            for (MessageObject track : global) {
                items.add(trackItem(3, track, all, key, name));
            }
        }
        if (running > 0) {
            items.add(MusicListView.Item.loading());
        } else if (items.isEmpty()) {
            items.add(MusicListView.Item.text(getString(R.string.MusigramNothing)));
        }
        return items;
    }
}
