package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicJournal;
import org.telegram.messenger.MusicWave;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/** Musigram: songs, artists and channels the user keeps out of the wave. */
public class MusicWaveHiddenFragment extends MusicFragment {

    private ImageView backButton;
    private TextView title;

    private MusicWave wave() {
        return MusicWave.getInstance(currentAccount);
    }

    @Override
    public boolean onFragmentCreate() {
        getNotificationCenter().addObserver(this, NotificationCenter.musicWaveChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        getNotificationCenter().removeObserver(this, NotificationCenter.musicWaveChanged);
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.musicWaveChanged) {
            updateList();
        } else {
            super.didReceivedNotification(id, account, args);
        }
    }

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(18), 0);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        bar.addView(backButton, LayoutHelper.createLinear(48, 48));
        title = MusicUi.label(context, 20, true);
        title.setText(getString(R.string.MusigramWaveHidden));
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 8, 0, 0, 0));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));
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
        final ArrayList<MusicListView.Item> songs = new ArrayList<>(), artists = new ArrayList<>(), places = new ArrayList<>();
        for (MusicJournal.Mark mark : wave().getMarks()) {
            final Runnable back = () -> bringBack(mark);
            if (mark.isSong()) {
                final MessageObject track = music().findPlayed(mark.entry());
                songs.add(MusicListView.Item.track(1, track, back, back));
            } else if (mark.isArtist()) {
                artists.add(MusicListView.Item.setting(2, R.drawable.musigram_user, mark.artist, "", back));
            } else {
                final MusicController.Source source = music().getSource(mark.dialogId);
                final String known = MusicUi.peerName(currentAccount, mark.dialogId), name = known.isEmpty() && mark.title != null ? mark.title : known;
                places.add(source != null ? MusicListView.Item.source(3, source, back) : MusicListView.Item.setting(3, R.drawable.musigram_note, name, "", back));
            }
        }
        add(items, songs, 1, R.string.MusigramWaveSongs);
        add(items, artists, 2, R.string.MusigramWaveArtists);
        add(items, places, 3, R.string.MusigramWaveChannels);
        items.add(MusicListView.Item.text(getString(items.isEmpty() ? R.string.MusigramWaveHiddenEmpty : R.string.MusigramWaveHiddenInfo)));
        return items;
    }

    private static void add(ArrayList<MusicListView.Item> to, ArrayList<MusicListView.Item> rows, int group, int name) {
        if (rows.isEmpty()) {
            return;
        }
        to.add(MusicListView.Item.header(group, getString(name)));
        to.addAll(rows);
        to.add(MusicListView.Item.space(12));
    }

    private void bringBack(MusicJournal.Mark mark) {
        wave().remove(mark);
        BulletinFactory.of(this).createUndoBulletin(getString(R.string.MusigramWaveReturned), () -> wave().restore(mark), () -> {}).show();
    }
}
