package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/** Musigram: what is put away. It plays from here as usual, but never gets into the shuffled folders. */
public class MusicArchiveFragment extends MusicFragment {

    private ImageView backButton;
    private TextView title;

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(18), 0);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        bar.addView(backButton, LayoutHelper.createLinear(48, 48));
        title = MusicUi.label(context, 20, true);
        title.setText(getString(R.string.MusigramArchive));
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 8, 0, 0, 0));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));
        listView.setSwipe(new MusicListView.Swipe() {
            @Override
            public int actionOf(MusicListView.Item item) {
                return item.type == MusicListView.SOURCE ? SwipeReveal.UNARCHIVE : -1;
            }

            @Override
            public void onSwiped(MusicListView.Item item, int action) {
                SourceMenu.archive(MusicArchiveFragment.this, (MusicController.Source) item.object, false);
            }
        });
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        MusicUi.tint(backButton, MusicUi.text());
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        for (MusicController.Source source : music().getArchivedSources()) {
            items.add(sourceItem(1, source));
        }
        items.add(MusicListView.Item.text(getString(items.isEmpty() ? R.string.MusigramFilterEmpty : R.string.MusigramArchiveInfo)));
        return items;
    }
}
