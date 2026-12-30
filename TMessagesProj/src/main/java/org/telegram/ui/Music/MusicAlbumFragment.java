package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicAlbums;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/** Musigram: an album: its cover and the tracks in the order they were added. */
public class MusicAlbumFragment extends MusicFragment {

    private final long dialogId;
    private final int id;
    private MusicAlbums.Album album;
    private ArrayList<MessageObject> tracks = new ArrayList<>();

    private TextView title;
    private ImageView backButton, addButton, menuButton;
    /** The first row of the list; it is made once, for the cover not to blink. */
    private LinearLayout top;
    private BackupImageView cover;
    private TextView name, info, listenButton, shuffleButton;
    private DownloadButton downloadButton;
    private final Runnable onDownloadChanged = this::updateInfo;

    public MusicAlbumFragment(long dialogId, int id) {
        this.dialogId = dialogId;
        this.id = id;
    }

    @Override
    public boolean onFragmentCreate() {
        album = music().albums().getAlbum(dialogId, id);
        if (album == null) {
            return false;
        }
        PlaylistDownload.addListener(onDownloadChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        PlaylistDownload.removeListener(onDownloadChanged);
        super.onFragmentDestroy();
    }

    private void updateInfo() {
        if (info != null) {
            final PlaylistDownload download = PlaylistDownload.of(currentAccount, dialogId, id);
            info.setText(download != null ? download.status() : MusicUi.peerName(currentAccount, dialogId) + ", " + formatPluralString("MusigramTracks", tracks.size()));
        }
    }

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(4), 0);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        bar.addView(backButton, LayoutHelper.createLinear(48, 48));
        title = MusicUi.label(context, 17, true);
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 8, 0, 8, 0));
        addButton = MusicUi.button(context, R.drawable.musigram_add, R.string.MusigramAddTracks, this::addTracks);
        bar.addView(addButton, LayoutHelper.createLinear(48, 48));
        menuButton = MusicUi.button(context, R.drawable.musigram_more, R.string.MusigramAlbumMenu, () -> AlbumMenu.showUnder(this, album, menuButton, this::finishFragment));
        bar.addView(menuButton, LayoutHelper.createLinear(48, 48));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        top = new LinearLayout(context);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setGravity(Gravity.CENTER_HORIZONTAL);
        cover = new BackupImageView(context);
        top.addView(cover, LayoutHelper.createLinear(220, 220, Gravity.CENTER_HORIZONTAL, 0, 8, 0, 0));
        name = MusicUi.label(context, 22, true);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(false);
        name.setMaxLines(3);
        top.addView(name, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 18, 24, 0));
        info = MusicUi.label(context, 15, false);
        info.setGravity(Gravity.CENTER);
        top.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 7, 24, 0));
        final LinearLayout buttons = new LinearLayout(context);
        listenButton = MusicUi.pill(context, R.drawable.musigram_play, getString(R.string.MusigramListen), true, () -> playAll(false));
        shuffleButton = MusicUi.pill(context, R.drawable.musigram_shuffle, getString(R.string.MusigramShuffle), false, () -> playAll(true));
        buttons.addView(listenButton, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f, 0, 0, 4, 0));
        buttons.addView(shuffleButton, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f, 4, 0, 0, 0));
        downloadButton = new DownloadButton(this, dialogId, id);
        buttons.addView(downloadButton, LayoutHelper.createLinear(46, LayoutHelper.MATCH_PARENT, 0f, 8, 0, 0, 0));
        top.addView(buttons, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 12, 18, 12, 14));
        update();
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        name.setTextColor(MusicUi.text());
        info.setTextColor(MusicUi.gray());
        MusicUi.tint(backButton, MusicUi.text());
        MusicUi.tint(addButton, MusicUi.text());
        MusicUi.tint(menuButton, MusicUi.text());
        MusicUi.stylePill(listenButton, true);
        MusicUi.stylePill(shuffleButton, false);
        downloadButton.updateColors();
    }

    private org.telegram.tgnet.TLRPC.Photo shownPhoto;
    private boolean coverShown;

    private void update() {
        final MusicAlbums.Album fresh = music().albums().getAlbum(dialogId, id);
        if (fresh != null) {
            album = fresh; // otherwise it has just been deleted, and the screen is about to close
        }
        tracks = music().albums().getTracks(dialogId, id);
        title.setText(album.title);
        name.setText(album.title);
        updateInfo();
        if (!coverShown || shownPhoto != album.photo()) {
            coverShown = true;
            shownPhoto = album.photo();
            MusicUi.setAlbumCover(cover, album, true, 220);
        }
    }

    @Override
    public void clearViews() {
        super.clearViews();
        coverShown = false;
    }

    @Override
    protected void onLibraryUpdated() {
        update();
        updateList();
    }

    private String key() {
        return MusicAlbums.key(currentAccount, dialogId, id);
    }

    private void playAll(boolean shuffle) {
        if (tracks.isEmpty()) {
            addTracks();
        } else {
            MusicController.play(tracks, null, shuffle, key(), album.title);
        }
    }

    private void addTracks() {
        presentFragment(new MusicPickFragment(dialogId, id));
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        items.add(MusicListView.Item.custom(0, top));
        for (MessageObject track : tracks) {
            items.add(trackItem(1, track, tracks, key(), album.title));
        }
        if (tracks.isEmpty()) {
            final LinearLayout layout = new LinearLayout(getContext());
            layout.setPadding(dp(12), dp(10), dp(12), dp(24));
            layout.addView(MusicUi.pill(getContext(), R.drawable.musigram_add, getString(R.string.MusigramAddTracks), false, this::addTracks), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));
            items.add(MusicListView.Item.custom(0, layout));
        }
        return items;
    }
}
