package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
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

/** Musigram: an artist made by the user: the albums, then the tracks that are in none of them. */
public class MusicArtistFragment extends MusicFragment {

    private final long dialogId;
    private MusicController.Source source;
    private boolean albumsLoaded, tracksLoaded, failed;

    private TextView title, subtitle;
    private BackupImageView avatar;
    private ImageView backButton, addButton, menuButton;
    private TextView listenButton, shuffleButton;
    private DownloadButton downloadButton;
    private final Runnable onDownloadChanged = this::updateSubtitle;

    public MusicArtistFragment(long dialogId) {
        this.dialogId = dialogId;
    }

    @Override
    public boolean onFragmentCreate() {
        source = music().getOrCreateSource(dialogId);
        if (source == null) {
            return false;
        }
        music().markSeen(dialogId);
        music().albums().load(dialogId, success -> {
            albumsLoaded = true;
            failed |= !success;
            update();
        });
        music().albums().loadTracks(dialogId, success -> {
            tracksLoaded = true;
            failed |= !success;
            update();
        });
        PlaylistDownload.addListener(onDownloadChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        PlaylistDownload.removeListener(onDownloadChanged);
        super.onFragmentDestroy();
    }

    @Override
    protected int headerHeight() {
        return dp(60 + 62);
    }

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(4), 0);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        bar.addView(backButton, LayoutHelper.createLinear(48, 48));
        avatar = new BackupImageView(context);
        bar.addView(avatar, LayoutHelper.createLinear(42, 42, 4, 0, 12, 0));
        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        title = MusicUi.label(context, 17, true);
        subtitle = MusicUi.label(context, 14, false);
        texts.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        texts.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 0));
        bar.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        addButton = MusicUi.button(context, R.drawable.musigram_add, R.string.MusigramNewAlbum, this::createAlbum);
        bar.addView(addButton, LayoutHelper.createLinear(48, 48));
        menuButton = MusicUi.button(context, R.drawable.musigram_more, R.string.MusigramArtistMenu, () -> {
            final MusicController.Source shown = music().getSource(dialogId);
            if (shown != null) {
                SourceMenu.showUnder(this, shown, menuButton, this::finishFragment);
            }
        });
        bar.addView(menuButton, LayoutHelper.createLinear(48, 48));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 60));

        final LinearLayout buttons = new LinearLayout(context);
        buttons.setPadding(dp(12), dp(4), dp(12), dp(12));
        listenButton = MusicUi.pill(context, R.drawable.musigram_play, getString(R.string.MusigramListen), true, () -> playAll(false));
        shuffleButton = MusicUi.pill(context, R.drawable.musigram_shuffle, getString(R.string.MusigramShuffle), false, () -> playAll(true));
        buttons.addView(listenButton, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f, 0, 0, 4, 0));
        buttons.addView(shuffleButton, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f, 4, 0, 0, 0));
        downloadButton = new DownloadButton(this, dialogId, PlaylistDownload.WHOLE);
        buttons.addView(downloadButton, LayoutHelper.createLinear(46, LayoutHelper.MATCH_PARENT, 0f, 8, 0, 0, 0));
        header.addView(buttons, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 62));
        updateTitle();
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        subtitle.setTextColor(MusicUi.gray());
        MusicUi.tint(backButton, MusicUi.text());
        MusicUi.tint(addButton, MusicUi.text());
        MusicUi.tint(menuButton, MusicUi.text());
        MusicUi.stylePill(listenButton, true);
        MusicUi.stylePill(shuffleButton, false);
        downloadButton.updateColors();
    }

    private String name() {
        return MusicUi.peerName(currentAccount, dialogId);
    }

    private void updateTitle() {
        title.setText(name());
        MusicUi.setSourceAvatar(avatar, currentAccount, dialogId, 42);
        updateSubtitle();
    }

    private void updateSubtitle() {
        if (subtitle == null) {
            return;
        }
        final PlaylistDownload download = PlaylistDownload.of(currentAccount, dialogId, PlaylistDownload.WHOLE);
        if (download != null) {
            subtitle.setText(download.status());
            return;
        }
        final String tracks = formatPluralString("MusigramTracks", source.tracks.size());
        final int count = music().albums().getAlbums(dialogId).size();
        subtitle.setText(count == 0 ? tracks : formatPluralString("MusigramAlbums", count) + ", " + tracks);
    }

    private void update() {
        if (root != null) {
            updateTitle();
            updateList();
        }
    }

    @Override
    protected void onLibraryUpdated() {
        update();
    }

    private void createAlbum() {
        AlbumMenu.create(this, dialogId, album -> presentFragment(new MusicAlbumFragment(dialogId, album.id)));
    }

    private void playAll(boolean shuffle) {
        final ArrayList<MessageObject> tracks = music().albums().getAllTracks(dialogId);
        if (!tracks.isEmpty()) {
            MusicController.play(tracks, null, shuffle, MusicController.sourceKey(currentAccount, dialogId), name());
        }
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        final MusicAlbums known = music().albums();
        if (!albumsLoaded && !known.isKnown(dialogId)) {
            items.add(MusicListView.Item.loading()); // the tracks can not be told apart yet
            return items;
        }
        final ArrayList<MusicAlbums.Album> albums = known.getAlbums(dialogId);
        for (MusicAlbums.Album album : albums) {
            items.add(MusicListView.Item.album(1, album, () -> presentFragment(new MusicAlbumFragment(dialogId, album.id)), (row, x, y) -> AlbumMenu.showAt(this, album, row, x, y)));
        }
        if (albums.isEmpty() && albumsLoaded) {
            items.add(MusicListView.Item.custom(0, createEmptyView()));
        }
        final ArrayList<MessageObject> loose = known.getTracks(dialogId, MusicAlbums.NO_ALBUM);
        if (!loose.isEmpty()) {
            if (!albums.isEmpty()) {
                items.add(MusicListView.Item.space(12));
                items.add(MusicListView.Item.header(2, getString(R.string.MusigramNoAlbum)));
            }
            final ArrayList<MessageObject> all = known.getAllTracks(dialogId);
            for (MessageObject track : loose) {
                items.add(trackItem(2, track, all, MusicController.sourceKey(currentAccount, dialogId), name()));
            }
        }
        if (!tracksLoaded) {
            items.add(MusicListView.Item.loading());
        }
        return items;
    }

    private View createEmptyView() {
        final Context context = getContext();
        final LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(36), dp(48), dp(36), dp(24));
        final TextView text = MusicUi.label(context, 16, false);
        text.setSingleLine(false);
        text.setEllipsize(null);
        text.setGravity(Gravity.CENTER);
        text.setLineSpacing(dp(3), 1f);
        text.setText(getString(failed ? R.string.MusigramFailed : R.string.MusigramArtistEmpty));
        text.setTextColor(MusicUi.gray());
        layout.addView(text, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 22));
        layout.addView(MusicUi.pill(context, R.drawable.musigram_add, getString(R.string.MusigramNewAlbum), true, this::createAlbum), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));
        return layout;
    }
}
