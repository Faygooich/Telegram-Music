package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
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
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.FilterCreateActivity;

import java.util.ArrayList;

/** Musigram: makes a folder of the user or changes it, laid out as the folders of the chats in Telegram. */
public class MusicFolderFragment extends MusicFragment {

    private static final int MAX_NAME = 24;

    private final int id;
    private final Utilities.Callback<Integer> onSaved;
    private final ArrayList<Long> places = new ArrayList<>(), placesBefore = new ArrayList<>();
    private String name = "", nameBefore = "";

    private ImageView backButton;
    private TextView title, doneButton;
    private EditTextBoldCursor edit;
    private View hint;
    private FrameLayout nameRow;

    /**
     * @param id 0 for a new folder
     * @param onSaved gets the number of the folder
     */
    public MusicFolderFragment(int id, Utilities.Callback<Integer> onSaved) {
        this.id = id;
        this.onSaved = onSaved;
    }

    @Override
    public boolean onFragmentCreate() {
        final MusicController.Folder folder = music().getFolder(id);
        if (folder != null) {
            name = nameBefore = folder.name;
            places.addAll(folder.places);
            placesBefore.addAll(folder.places);
        }
        return super.onFragmentCreate();
    }

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(12), 0);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, () -> {
            if (onBackPressed(true)) {
                finishFragment();
            }
        });
        bar.addView(backButton, LayoutHelper.createLinear(48, 48));
        title = MusicUi.label(context, 20, true);
        title.setText(getString(id == 0 ? R.string.MusigramNewFolder : R.string.MusigramEditFolder));
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 8, 0, 8, 0));
        doneButton = MusicUi.pill(context, 0, getString(R.string.MusigramKeysSave), true, this::save);
        bar.addView(doneButton, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 38));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        hint = new FilterCreateActivity.HintInnerCell(context);
        edit = new EditTextBoldCursor(context);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        edit.setBackground(null);
        edit.setSingleLine(true);
        edit.setPadding(0, 0, 0, 0);
        edit.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_NAME)});
        edit.setCursorSize(dp(20));
        edit.setCursorWidth(1.5f);
        edit.setHint(getString(R.string.MusigramFolderNameHint));
        edit.setText(name);
        edit.setSelection(edit.length());
        edit.setOnEditorActionListener((v, action, event) -> {
            AndroidUtilities.hideKeyboard(edit);
            return true;
        });
        nameRow = new FrameLayout(context);
        nameRow.addView(edit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 50, Gravity.TOP, 16, 0, 16, 4));
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        MusicUi.tint(backButton, MusicUi.text());
        MusicUi.stylePill(doneButton, true);
        edit.setTextColor(MusicUi.text());
        edit.setHintTextColor(MusicUi.gray());
        edit.setCursorColor(MusicUi.accent());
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

    /** The name stays under the cursor while it is typed. */
    @Override
    protected void onLibraryUpdated() {}

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        items.add(MusicListView.Item.custom(0, hint));
        items.add(MusicListView.Item.header(1, getString(R.string.MusigramFolderName)));
        items.add(MusicListView.Item.custom(1, nameRow));
        items.add(MusicListView.Item.space(12));
        items.add(MusicListView.Item.header(2, getString(R.string.MusigramFolderInside)));
        items.add(MusicListView.Item.setting(2, R.drawable.musigram_add, getString(R.string.MusigramFolderAdd), null, this::pick));
        for (long dialogId : places) {
            final MusicController.Source source = music().getOrCreateSource(dialogId);
            if (source == null) {
                continue; // the chat is not known now, but may come back
            }
            final MusicListView.Item item = MusicListView.Item.source(2, source, () -> {});
            item.second = () -> {
                places.remove((Long) dialogId);
                updateList();
            };
            items.add(item);
        }
        if (id != 0) {
            items.add(MusicListView.Item.space(12));
            final MusicListView.Item delete = MusicListView.Item.setting(3, R.drawable.msg_delete, getString(R.string.MusigramDeleteFolder), null, () -> askDelete(this, id, this::finishFragment));
            delete.red = true;
            items.add(delete);
        }
        items.add(MusicListView.Item.text(getString(R.string.MusigramFolderInfo)));
        return items;
    }

    private void pick() {
        AndroidUtilities.hideKeyboard(edit);
        presentFragment(new MusicFolderPickFragment(places, chosen -> {
            places.clear();
            places.addAll(chosen);
            updateList();
        }));
    }

    private String typed() {
        return edit == null ? name : edit.getText().toString().trim();
    }

    private boolean isChanged() {
        return !typed().equals(nameBefore) || !places.equals(placesBefore);
    }

    private void save() {
        final String text = typed();
        if (text.isEmpty()) {
            listView.toTop(false);
            AndroidUtilities.shakeView(edit);
            edit.requestFocus();
            AndroidUtilities.showKeyboard(edit);
            return;
        }
        if (places.isEmpty()) {
            AndroidUtilities.hideKeyboard(edit);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.MusigramFolderEmpty)).show();
            return;
        }
        AndroidUtilities.hideKeyboard(edit);
        final int saved = music().saveFolder(id, text, places);
        finishFragment();
        onSaved.run(saved);
    }

    @Override
    public boolean isSwipeBackEnabled(MotionEvent event) {
        return !isChanged();
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (!isChanged()) {
            return super.onBackPressed(invoked);
        }
        if (invoked) {
            new AlertDialog.Builder(getParentActivity())
                .setTitle(getString(R.string.MusigramFolderUnsaved))
                .setMessage(getString(R.string.MusigramFolderUnsavedText))
                .setPositiveButton(getString(R.string.MusigramKeysSave), (d, which) -> save())
                .setNegativeButton(getString(R.string.MusigramFolderDiscard), (d, which) -> finishFragment())
                .show();
        }
        return false;
    }

    /** @param onDeleted may be null */
    static void askDelete(BaseFragment fragment, int id, Runnable onDeleted) {
        final MusicController music = MusicController.getInstance(fragment.getCurrentAccount());
        final MusicController.Folder folder = music.getFolder(id);
        if (folder == null || fragment.getParentActivity() == null) {
            return;
        }
        final AlertDialog dialog = new AlertDialog.Builder(fragment.getParentActivity())
            .setTitle(formatString(R.string.MusigramDeleteTitle, folder.name))
            .setMessage(getString(R.string.MusigramDeleteFolderText))
            .setPositiveButton(getString(R.string.MusigramDeleteFolder), (d, which) -> {
                music.deleteFolder(id);
                if (onDeleted != null) {
                    onDeleted.run();
                }
            })
            .setNegativeButton(getString(R.string.Cancel), null)
            .create();
        dialog.show();
        final View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button instanceof TextView) {
            ((TextView) button).setTextColor(MusicUi.danger());
        }
    }
}
