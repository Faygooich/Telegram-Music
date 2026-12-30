package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import org.telegram.messenger.MusicAlbums;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.ItemOptions;

/** Musigram: what can be done with an album of an own artist. */
final class AlbumMenu {

    private AlbumMenu() {}

    private static MusicAlbums albums(BaseFragment fragment) {
        return MusicController.getInstance(fragment.getCurrentAccount()).albums();
    }

    /** Opens with a corner at the finger. */
    static void showAt(BaseFragment fragment, MusicAlbums.Album album, View row, float x, float y) {
        SourceMenu.placeAt(options(fragment, album, row, null), row, x, y, dp(340)).show();
    }

    /** Opens under a button. */
    static void showUnder(BaseFragment fragment, MusicAlbums.Album album, View button, Runnable onDeleted) {
        options(fragment, album, button, onDeleted).setGravity(Gravity.RIGHT).show();
    }

    private static ItemOptions options(BaseFragment fragment, MusicAlbums.Album album, View anchor, Runnable onDeleted) {
        return PlaylistDownload.addTo(ItemOptions.makeOptions(fragment, anchor).setDrawScrim(false), fragment, album.dialogId, album.id)
            .add(R.drawable.musigram_add, getString(R.string.MusigramAddTracks), () -> fragment.presentFragment(new MusicPickFragment(album.dialogId, album.id)))
            .add(R.drawable.msg_edit, getString(R.string.MusigramRename), () -> rename(fragment, album))
            .add(R.drawable.filled_premium_camera, getString(album.photo() == null ? R.string.MusigramAddCover : R.string.MusigramChangeCover), () -> pickCover(fragment, album))
            .addIf(album.photo() != null, R.drawable.msg_clear, getString(R.string.MusigramRemoveCover), () -> removeCover(fragment, album))
            .add(R.drawable.msg_delete, getString(R.string.MusigramDeleteAlbum), true, () -> askDelete(fragment, album, onDeleted));
    }

    /** Asks for a name and a cover and makes an album. */
    static void create(BaseFragment fragment, long artistId, Utilities.Callback<MusicAlbums.Album> done) {
        NameDialog.show(fragment, R.string.MusigramNewAlbum, R.string.MusigramCreate, "", NameDialog.ALBUM, (name, cover) -> {
            final Runnable ready = NameDialog.wait(fragment);
            albums(fragment).create(artistId, name, cover, (album, covered) -> {
                ready.run();
                if (album == null) {
                    NameDialog.sayFailed(fragment, R.string.MusigramFailed);
                    return;
                }
                done.run(album);
                if (!covered) {
                    CoverPicker.sayFailed(); // over whatever screen is open by now
                }
            });
        });
    }

    private static void rename(BaseFragment fragment, MusicAlbums.Album album) {
        NameDialog.show(fragment, R.string.MusigramRename, R.string.MusigramKeysSave, album.title, NameDialog.NO_COVER, (name, cover) ->
            albums(fragment).rename(album, name, success -> {
                if (!success) {
                    NameDialog.sayFailed(fragment, R.string.MusigramFailed);
                }
            }));
    }

    private static void pickCover(BaseFragment fragment, MusicAlbums.Album album) {
        CoverPicker.pick(fragment, file -> {
            final Runnable ready = NameDialog.wait(fragment);
            albums(fragment).setCover(album, file, success -> {
                ready.run();
                if (!success) {
                    NameDialog.sayFailed(fragment, R.string.MusigramCoverFailed);
                }
            });
        });
    }

    private static void removeCover(BaseFragment fragment, MusicAlbums.Album album) {
        albums(fragment).removeCover(album, success -> {
            if (!success) {
                NameDialog.sayFailed(fragment, R.string.MusigramFailed);
            }
        });
    }

    private static void askDelete(BaseFragment fragment, MusicAlbums.Album album, Runnable onDeleted) {
        ask(fragment, formatString(R.string.MusigramDeleteTitle, album.title), getString(R.string.MusigramDeleteAlbumText), getString(R.string.MusigramDeleteAlbum), () -> {
            final Runnable ready = NameDialog.wait(fragment);
            albums(fragment).delete(album, success -> {
                ready.run();
                if (!success) {
                    NameDialog.sayFailed(fragment, R.string.MusigramFailed);
                } else if (onDeleted != null) {
                    onDeleted.run();
                }
            });
        });
    }

    /** A question before something is gone for good. */
    static void ask(BaseFragment fragment, CharSequence title, CharSequence text, CharSequence button, Runnable action) {
        final Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final AlertDialog dialog = new AlertDialog.Builder(context)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton(button, (d, which) -> action.run())
            .setNegativeButton(getString(R.string.Cancel), null)
            .create();
        dialog.show();
        final View positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive instanceof TextView) {
            ((TextView) positive).setTextColor(MusicUi.danger());
        }
    }
}
