package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicAlbums;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.LinkedHashMap;

/** Musigram: ticks the tracks for an album. They are added in the order they were ticked in. */
public class MusicPickFragment extends MusicFragment {

    private final long dialogId;
    private final int albumId;
    /** By the id of the file. */
    private final LinkedHashMap<Long, MessageObject> picked = new LinkedHashMap<>();
    private final ArrayList<MessageObject> found = new ArrayList<>();
    private String query = "";
    private int token, running;
    private boolean adding;

    private TextView title, doneButton;
    private ImageView backButton, searchIcon, clearButton;
    private FrameLayout field;
    private EditTextBoldCursor edit;

    public MusicPickFragment(long dialogId, int albumId) {
        this.dialogId = dialogId;
        this.albumId = albumId;
    }

    @Override
    public boolean onFragmentCreate() {
        // most likely the tracks are of this very artist; the field is cleared by one tap
        query = MusicUi.peerName(currentAccount, dialogId).trim();
        return super.onFragmentCreate();
    }

    @Override
    protected int headerHeight() {
        return dp(56 + 62);
    }

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(12), 0);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        bar.addView(backButton, LayoutHelper.createLinear(48, 48));
        title = MusicUi.label(context, 17, true);
        final MusicAlbums.Album album = music().albums().getAlbum(dialogId, albumId);
        title.setText(album == null ? getString(R.string.MusigramAddTracks) : album.title);
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 8, 0, 8, 0));
        doneButton = MusicUi.pill(context, 0, "", true, this::add);
        bar.addView(doneButton, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 38));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        field = new FrameLayout(context);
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
        edit.setHint(getString(R.string.MusigramPickHint));
        edit.setText(query);
        edit.setSelection(edit.length());
        edit.setOnEditorActionListener((v, action, event) -> {
            AndroidUtilities.hideKeyboard(edit);
            return true;
        });
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                clearButton.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
                final String text = s.toString().trim();
                if (!text.equals(query)) {
                    query = text;
                    search(350);
                    updateList();
                    listView.scrollToPosition(0);
                }
            }
        });
        field.addView(edit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP, 50, 0, 50, 0));
        clearButton = MusicUi.button(context, R.drawable.musigram_close, R.string.ClearButton, () -> edit.setText(""));
        clearButton.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
        field.addView(clearButton, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.CENTER_VERTICAL));
        header.addView(field, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 12, 2, 12, 12));

        updateDone();
        search(0);
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        field.setBackground(Theme.createRoundRectDrawable(dp(24), MusicUi.card()));
        edit.setTextColor(MusicUi.text());
        edit.setHintTextColor(MusicUi.gray());
        edit.setCursorColor(MusicUi.accent());
        MusicUi.tint(searchIcon, MusicUi.gray());
        MusicUi.tint(clearButton, MusicUi.gray());
        MusicUi.tint(backButton, MusicUi.text());
        MusicUi.stylePill(doneButton, true);
    }

    @Override
    public void onResume() {
        super.onResume();
        AndroidUtilities.requestAdjustResize(getParentActivity(), classGuid);
    }

    @Override
    public void onPause() {
        super.onPause();
        AndroidUtilities.hideKeyboard(edit);
        AndroidUtilities.removeAdjustResize(getParentActivity(), classGuid);
    }

    @Override
    protected void onListDragged() {
        AndroidUtilities.hideKeyboard(edit);
    }

    /** The tracks on screen stay in their places while they are ticked. */
    @Override
    protected void onLibraryUpdated() {}

    private void updateDone() {
        doneButton.setText(picked.isEmpty() ? getString(R.string.MusigramPickDone) : formatString(R.string.MusigramPickDoneCount, picked.size()));
        doneButton.setAlpha(picked.isEmpty() ? 0.5f : 1f);
        doneButton.setEnabled(!picked.isEmpty());
    }

    private void search(int delay) {
        final int current = ++token;
        found.clear();
        running = 0;
        final String text = query;
        addFound(text.isEmpty() ? music().getAlphabetical() : music().searchKnown(text));
        if (text.isEmpty()) {
            return;
        }
        running = 2;
        AndroidUtilities.runOnUIThread(() -> {
            if (current == token) {
                music().searchChats(text, tracks -> onAnswer(current, tracks));
                music().searchEverywhere(text, tracks -> onAnswer(current, tracks));
            }
        }, delay);
    }

    private void onAnswer(int current, ArrayList<MessageObject> tracks) {
        if (current != token) {
            return;
        }
        running--;
        addFound(tracks);
        updateList();
    }

    private void addFound(ArrayList<MessageObject> tracks) {
        final java.util.HashSet<Long> known = new java.util.HashSet<>();
        for (MessageObject track : found) {
            known.add(track.getDocument().id);
        }
        for (MessageObject track : tracks) {
            if (TrackActions.isOnServer(track) && known.add(track.getDocument().id)) {
                found.add(track);
            }
        }
    }

    private void toggle(MessageObject track) {
        final long id = track.getDocument().id;
        if (picked.remove(id) == null) {
            picked.put(id, track);
        }
        updateDone();
        updateList();
    }

    private void add() {
        if (adding || picked.isEmpty()) {
            return;
        }
        adding = true;
        AndroidUtilities.hideKeyboard(edit);
        final Runnable ready = NameDialog.wait(this);
        music().albums().addTracks(new ArrayList<>(picked.values()), dialogId, albumId, failed -> {
            adding = false;
            ready.run();
            if (failed.isEmpty()) {
                finishFragment();
                return;
            }
            // what did not go stays ticked
            picked.clear();
            for (MessageObject track : failed) {
                picked.put(track.getDocument().id, track);
            }
            if (root != null) {
                updateDone();
                updateList();
                NameDialog.sayFailed(this, R.string.MusigramPickFailed);
            }
        });
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        for (MessageObject track : found) {
            final MusicListView.Item item = MusicListView.Item.track(1, track, () -> toggle(track), () -> toggle(track));
            item.checked = picked.containsKey(track.getDocument().id);
            items.add(item);
        }
        if (running > 0) {
            items.add(MusicListView.Item.loading());
        } else if (items.isEmpty()) {
            items.add(MusicListView.Item.text(getString(query.isEmpty() ? R.string.MusigramFilterEmpty : R.string.MusigramNothing)));
        }
        return items;
    }
}
