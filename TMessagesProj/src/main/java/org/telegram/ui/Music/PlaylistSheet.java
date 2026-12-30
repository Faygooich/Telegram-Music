package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.MusicAlbums;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/** Musigram: chooses an own playlist or an album, or makes a new one. A playlist is a private channel of the user, an artist is a group with topics. */
final class PlaylistSheet {

    private final BottomSheet sheet;
    private final LinearLayout layout;

    private PlaylistSheet(Context context, CharSequence name) {
        sheet = new BottomSheet(context, false);
        sheet.fixNavigationBar(MusicUi.card());
        sheet.setBackgroundColor(MusicUi.card());
        layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(0, dp(18), 0, dp(8));
        final TextView title = MusicUi.label(context, 20, true);
        title.setText(name);
        title.setTextColor(MusicUi.text());
        layout.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 20, 0, 20, 10));
    }

    private void show() {
        final ScrollView scroll = new ScrollView(layout.getContext());
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(layout);
        sheet.setCustomView(scroll);
        sheet.show();
    }

    private void action(int icon, int text, Runnable click) {
        final MusicListView.SettingCell cell = new MusicListView.SettingCell(layout.getContext());
        cell.set(MusicListView.Item.setting(0, icon, getString(text), null, () -> {
            sheet.dismiss();
            click.run();
        }));
        layout.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void header(int text) {
        final TextView header = MusicUi.label(layout.getContext(), 15, true);
        header.setText(getString(text));
        header.setTextColor(MusicUi.accent());
        layout.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 20, 14, 20, 6));
    }

    /** @return where the picture of the row goes */
    private BackupImageView row(CharSequence text, boolean marked, Runnable click) {
        final Context context = layout.getContext();
        final LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), 0, dp(16), 0);
        row.setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
        final BackupImageView picture = new BackupImageView(context);
        row.addView(picture, LayoutHelper.createLinear(40, 40));
        final TextView name = MusicUi.label(context, 16, false);
        name.setText(text);
        name.setTextColor(MusicUi.text());
        row.addView(name, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 14, 0, 8, 0));
        if (marked) {
            row.addView(MusicUi.icon(context, R.drawable.musigram_check, MusicUi.accent()), LayoutHelper.createLinear(24, 24));
        }
        row.setOnClickListener(v -> {
            sheet.dismiss();
            click.run();
        });
        layout.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 58));
        return picture;
    }

    /**
     * The liked tracks, as the dialog 0, and the saved messages go before the own playlists.
     * @param withArtists whether an album of an own artist can be chosen too
     * @param marked the playlists with a check
     * @param done gets the chat and the album in it, {@link MusicAlbums#NO_ALBUM} for a playlist
     */
    static void pick(BaseFragment fragment, int title, boolean withArtists, Utilities.CallbackReturn<Long, Boolean> marked, Utilities.Callback2<Long, Integer> done) {
        final Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        final MusicController music = MusicController.getInstance(account);
        final PlaylistSheet sheet = new PlaylistSheet(context, getString(title));
        sheet.action(R.drawable.musigram_add, R.string.MusigramNewPlaylist, () -> createPlaylist(fragment, dialogId -> done.run(dialogId, MusicAlbums.NO_ALBUM)));
        if (withArtists) {
            sheet.action(R.drawable.musigram_user, R.string.MusigramNewArtist, () -> createArtist(fragment, dialogId -> pickAlbum(fragment, dialogId, done)));
            final ArrayList<MusicController.Source> artists = music.getArtists();
            if (!artists.isEmpty()) {
                sheet.header(R.string.MusigramArtists);
                for (MusicController.Source artist : artists) {
                    MusicUi.setSourceAvatar(sheet.row(MusicUi.peerName(account, artist.dialogId), false, () -> pickAlbum(fragment, artist.dialogId, done)), account, artist.dialogId, 40);
                }
                sheet.header(R.string.MusigramPlaylists);
            }
        }
        final ArrayList<MusicController.Source> playlists = music.getEditablePlaylists();
        playlists.add(0, music.getSource(0));
        final MusicController.Source saved = music.getOrCreateSource(UserConfig.getInstance(account).getClientUserId());
        if (saved != null) {
            playlists.add(1, saved);
        }
        for (MusicController.Source source : playlists) {
            MusicUi.setSourceAvatar(sheet.row(MusicUi.peerName(account, source.dialogId), marked.run(source.dialogId), () -> done.run(source.dialogId, MusicAlbums.NO_ALBUM)), account, source.dialogId, 40);
        }
        sheet.show();
    }

    private static void pickAlbum(BaseFragment fragment, long artistId, Utilities.Callback2<Long, Integer> done) {
        final int account = fragment.getCurrentAccount();
        final MusicAlbums albums = MusicController.getInstance(account).albums();
        if (!albums.isKnown(artistId)) {
            final Runnable ready = NameDialog.wait(fragment);
            albums.load(artistId, success -> {
                ready.run();
                if (success) {
                    pickAlbum(fragment, artistId, done);
                } else {
                    NameDialog.sayFailed(fragment, R.string.MusigramFailed);
                }
            });
            return;
        }
        final Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final PlaylistSheet sheet = new PlaylistSheet(context, MusicUi.peerName(account, artistId));
        sheet.action(R.drawable.musigram_add, R.string.MusigramNewAlbum, () -> AlbumMenu.create(fragment, artistId, album -> done.run(artistId, album.id)));
        for (MusicAlbums.Album album : albums.getAlbums(artistId)) {
            MusicUi.setAlbumCover(sheet.row(album.title, false, () -> done.run(artistId, album.id)), album, false, 40);
        }
        sheet.action(R.drawable.musigram_note, R.string.MusigramNoAlbum, () -> done.run(artistId, MusicAlbums.NO_ALBUM));
        sheet.show();
    }

    /** Asks for a name and a cover and makes a playlist. */
    static void createPlaylist(BaseFragment fragment, Utilities.Callback<Long> done) {
        create(fragment, false, done);
    }

    static void createArtist(BaseFragment fragment, Utilities.Callback<Long> done) {
        create(fragment, true, done);
    }

    private static void create(BaseFragment fragment, boolean artist, Utilities.Callback<Long> done) {
        NameDialog.show(fragment, artist ? R.string.MusigramNewArtist : R.string.MusigramNewPlaylist, R.string.MusigramCreate, "", NameDialog.ROUND, (name, cover) -> {
            final Runnable ready = NameDialog.wait(fragment);
            final Utilities.Callback2<Long, Boolean> made = (dialogId, covered) -> {
                ready.run();
                if (dialogId == 0) {
                    NameDialog.sayFailed(fragment, R.string.MusigramFailed);
                    return;
                }
                done.run(dialogId);
                if (!covered) {
                    CoverPicker.sayFailed(); // over whatever screen is open by now
                }
            };
            final MusicController music = MusicController.getInstance(fragment.getCurrentAccount());
            if (artist) {
                music.createArtist(name, cover, made);
            } else {
                music.createPlaylist(name, cover, made);
            }
        });
    }
}
