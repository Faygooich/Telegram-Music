package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicWave;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;

/** Musigram: the menu of a playlist, a channel or a friend: pinning, to the archive and back; an own playlist or artist also gets a name, a cover, and can be deleted. */
final class SourceMenu {

    private SourceMenu() {}

    /** Opens with a corner at the finger. */
    static ItemOptions showAt(BaseFragment fragment, MusicController.Source source, View row, float x, float y) {
        final boolean own = MusicController.getInstance(fragment.getCurrentAccount()).canEdit(source);
        return placeAt(options(fragment, source, row, null), row, x, y, dp(own ? 340 : 200)).show();
    }

    /** @param height of the menu, roughly: whether there is room for it under the finger */
    static ItemOptions placeAt(ItemOptions options, View row, float x, float y, int height) {
        final int[] place = new int[2];
        row.getLocationOnScreen(place);
        final boolean up = place[1] + y + height > AndroidUtilities.displaySize.y;
        final boolean toLeft = x > row.getWidth() / 2f;
        return options
            .setGravity(toLeft ? Gravity.RIGHT : Gravity.LEFT)
            .translate(toLeft ? x - row.getWidth() : x, y)
            .setOnTopOfScrim()
            .forceTop(up)
            .forceBelow(!up);
    }

    /** Opens under a button. */
    static void showUnder(BaseFragment fragment, MusicController.Source source, View button, Runnable onDeleted) {
        options(fragment, source, button, onDeleted).setGravity(Gravity.RIGHT).show();
    }

    private static ItemOptions options(BaseFragment fragment, MusicController.Source source, View anchor, Runnable onDeleted) {
        final MusicController music = MusicController.getInstance(fragment.getCurrentAccount());
        final boolean archived = music.isArchived(source.dialogId);
        final boolean pinned = music.isPinned(source.dialogId);
        final boolean excluded = MusicWave.getInstance(fragment.getCurrentAccount()).isExcluded(source.dialogId);
        final boolean own = music.canEdit(source), covered = music.hasCover(source.dialogId);
        return PlaylistDownload.addTo(ItemOptions.makeOptions(fragment, anchor).setDrawScrim(false), fragment, source.dialogId, PlaylistDownload.WHOLE)
            .addIf(!archived, pinned ? R.drawable.msg_unpin : R.drawable.msg_pin, getString(pinned ? R.string.MusigramSourceUnpin : R.string.MusigramSourcePin), () -> pin(fragment, source, !pinned))
            .add(archived ? R.drawable.msg_unarchive : R.drawable.msg_archive, getString(archived ? R.string.MusigramFromArchive : R.string.MusigramToArchive), () -> archive(fragment, source, !archived))
            .addIf(MusicWave.getInstance(fragment.getCurrentAccount()).canStartFrom(source), R.drawable.musigram_wave, getString(isArtist(source) ? R.string.MusigramWaveFromArtist : source.type == MusicController.TYPE_CHANNEL ? R.string.MusigramWaveFromChannel : R.string.MusigramWaveFromPlaylist), () -> startWave(fragment, source))
            .addIf(!archived && source.dialogId != MusicController.LOCAL_ID && source.dialogId != 0, excluded ? R.drawable.musigram_wave : R.drawable.musigram_dislike, getString(excluded ? R.string.MusigramWaveOn : R.string.MusigramWaveOff), () -> exclude(fragment, source, !excluded))
            .addIf(own, R.drawable.msg_edit, getString(R.string.MusigramRename), () -> rename(fragment, source))
            .addIf(own, R.drawable.filled_premium_camera, getString(covered ? R.string.MusigramChangeCover : R.string.MusigramAddCover), () -> pickCover(fragment, source))
            .addIf(own && covered, R.drawable.msg_clear, getString(R.string.MusigramRemoveCover), () -> removeCover(fragment, source))
            .addIf(own, R.drawable.msg_delete, getString(isArtist(source) ? R.string.MusigramDeleteArtist : R.string.MusigramDeletePlaylist), true, () -> askDelete(fragment, source, !archived, onDeleted));
    }

    private static boolean isArtist(MusicController.Source source) {
        return source.type == MusicController.TYPE_ARTIST;
    }

    private static void startWave(BaseFragment fragment, MusicController.Source source) {
        final int account = fragment.getCurrentAccount();
        MusicWave.getInstance(account).startFrom(source, MusicUi.peerName(account, source.dialogId), () -> {
            if (fragment.getContext() != null) {
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, getString(R.string.MusigramWaveFromNothing)).show();
            }
        });
    }

    /** The songs that are in no other place do not play in the wave, the place itself stays as it is. */
    private static void exclude(BaseFragment fragment, MusicController.Source source, boolean exclude) {
        final MusicWave wave = MusicWave.getInstance(fragment.getCurrentAccount());
        wave.setExcluded(source.dialogId, exclude);
        if (fragment.getContext() != null) {
            BulletinFactory.of(fragment).createUndoBulletin(getString(exclude ? R.string.MusigramWaveDisliked : R.string.MusigramWaveReturned), () -> wave.setExcluded(source.dialogId, !exclude), () -> {}).show();
        }
    }

    private static void rename(BaseFragment fragment, MusicController.Source source) {
        NameDialog.show(fragment, R.string.MusigramRename, R.string.MusigramKeysSave, MusicUi.peerName(fragment.getCurrentAccount(), source.dialogId), NameDialog.NO_COVER, (name, cover) ->
            MusicController.getInstance(fragment.getCurrentAccount()).rename(source.dialogId, name, success -> {
                if (!success) {
                    NameDialog.sayFailed(fragment, R.string.MusigramFailed);
                }
            }));
    }

    private static void pickCover(BaseFragment fragment, MusicController.Source source) {
        CoverPicker.pick(fragment, file -> {
            final Runnable ready = NameDialog.wait(fragment);
            MusicController.getInstance(fragment.getCurrentAccount()).setCover(source.dialogId, file, success -> {
                ready.run();
                if (!success) {
                    NameDialog.sayFailed(fragment, R.string.MusigramCoverFailed);
                }
            });
        });
    }

    private static void removeCover(BaseFragment fragment, MusicController.Source source) {
        MusicController.getInstance(fragment.getCurrentAccount()).removeCover(source.dialogId, success -> {
            if (!success) {
                NameDialog.sayFailed(fragment, R.string.MusigramFailed);
            }
        });
    }

    private static void pin(BaseFragment fragment, MusicController.Source source, boolean pin) {
        MusicController.getInstance(fragment.getCurrentAccount()).setPinned(source.dialogId, pin);
        if (fragment.getContext() != null) {
            final String name = MusicUi.peerName(fragment.getCurrentAccount(), source.dialogId);
            BulletinFactory.of(fragment).createSimpleBulletin(pin ? R.raw.ic_pin : R.raw.ic_unpin, formatString(pin ? R.string.MusigramSourcePinned : R.string.MusigramSourceUnpinned, name)).show();
        }
    }

    static void archive(BaseFragment fragment, MusicController.Source source, boolean archive) {
        final MusicController music = MusicController.getInstance(fragment.getCurrentAccount());
        final String name = MusicUi.peerName(fragment.getCurrentAccount(), source.dialogId);
        music.setArchived(source.dialogId, archive);
        if (fragment.getContext() != null) {
            BulletinFactory.of(fragment).createUndoBulletin(formatString(archive ? R.string.MusigramArchived : R.string.MusigramUnarchived, name), () -> music.setArchived(source.dialogId, !archive), () -> {}).show();
        }
    }

    /** A playlist looks like a list of tracks, but it is a channel: said before it is gone for good. */
    private static void askDelete(BaseFragment fragment, MusicController.Source source, boolean offerArchive, Runnable onDeleted) {
        final Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final String name = MusicUi.peerName(fragment.getCurrentAccount(), source.dialogId);
        final AlertDialog.Builder builder = new AlertDialog.Builder(context)
            .setTitle(formatString(R.string.MusigramDeleteTitle, name))
            .setMessage(getString(isArtist(source) ? R.string.MusigramDeleteArtistText : R.string.MusigramDeleteText))
            .setPositiveButton(getString(isArtist(source) ? R.string.MusigramDeleteArtist : R.string.MusigramDeleteChannel), (d, which) -> delete(fragment, source, name, onDeleted))
            .setNegativeButton(getString(R.string.Cancel), null);
        if (offerArchive) {
            builder.setNeutralButton(getString(R.string.MusigramToArchive), (d, which) -> archive(fragment, source, true));
        }
        final AlertDialog dialog = builder.create();
        dialog.show();
        final View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button instanceof TextView) {
            ((TextView) button).setTextColor(MusicUi.danger());
        }
    }

    private static void delete(BaseFragment fragment, MusicController.Source source, String name, Runnable onDeleted) {
        MusicController.getInstance(fragment.getCurrentAccount()).deletePlaylist(source, done -> {
            if (done && onDeleted != null) {
                onDeleted.run();
            } else if (fragment.getContext() != null) {
                BulletinFactory.of(fragment).createSimpleBulletin(done ? R.raw.ic_delete : R.raw.error, done ? formatString(R.string.MusigramDeleted, name) : getString(R.string.MusigramFailed)).show();
            }
        });
    }
}
