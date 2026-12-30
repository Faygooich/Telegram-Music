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
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.LinkedHashSet;

/** Musigram: ticks the places that go to a folder of the user. */
public class MusicFolderPickFragment extends MusicFragment {

    private final LinkedHashSet<Long> picked;
    private final Utilities.Callback<ArrayList<Long>> onPicked;
    private String query = "";

    private ImageView backButton, searchIcon, clearButton;
    private TextView title, doneButton;
    private FrameLayout field;
    private EditTextBoldCursor edit;

    MusicFolderPickFragment(ArrayList<Long> places, Utilities.Callback<ArrayList<Long>> onPicked) {
        picked = new LinkedHashSet<>(places);
        this.onPicked = onPicked;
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
        title.setText(getString(R.string.MusigramFolderAddTitle));
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 8, 0, 8, 0));
        doneButton = MusicUi.pill(context, 0, "", true, () -> {
            onPicked.run(new ArrayList<>(picked));
            finishFragment();
        });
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
        edit.setHint(getString(R.string.MusigramFolderSearch));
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
                query = s.toString().trim();
                updateList();
                listView.toTop(false);
            }
        });
        field.addView(edit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP, 50, 0, 50, 0));
        clearButton = MusicUi.button(context, R.drawable.musigram_close, R.string.ClearButton, () -> edit.setText(""));
        clearButton.setVisibility(View.GONE);
        field.addView(clearButton, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.CENTER_VERTICAL));
        header.addView(field, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 12, 2, 12, 12));
        updateDone();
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

    private void updateDone() {
        doneButton.setText(picked.isEmpty() ? getString(R.string.MusigramPickDone) : formatString(R.string.MusigramPickDoneCount, picked.size()));
    }

    /** Everything that is not in the archive; the music of the phone is offered even while it is empty. */
    private ArrayList<MusicController.Source> find() {
        final ArrayList<MusicController.Source> found = query.isEmpty() ? music().getSources(MusicController.FILTER_ALL) : music().searchSources(query);
        for (int i = found.size() - 1; i >= 0; i--) {
            if (music().isArchived(found.get(i).dialogId)) {
                found.remove(i);
            }
        }
        final MusicController.Source local = music().getSource(MusicController.LOCAL_ID);
        if (!found.contains(local) && !music().isArchived(MusicController.LOCAL_ID) && getString(R.string.MusigramLocal).toLowerCase().contains(query.toLowerCase())) {
            found.add(local);
        }
        return found;
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        for (MusicController.Source source : find()) {
            final MusicListView.Item item = MusicListView.Item.source(1, source, () -> {
                if (!picked.remove(source.dialogId)) {
                    picked.add(source.dialogId);
                }
                updateDone();
                updateList();
            });
            item.checked = picked.contains(source.dialogId);
            items.add(item);
        }
        if (items.isEmpty()) {
            items.add(MusicListView.Item.text(getString(query.isEmpty() ? R.string.MusigramFilterEmpty : R.string.MusigramNothing)));
        }
        return items;
    }
}
