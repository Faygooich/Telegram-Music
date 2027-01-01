package org.telegram.ui.Music;

import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MusicAlbums;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicReserve;
import org.telegram.messenger.MusicWave;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.BulletinFactory;

import java.io.File;

/** Musigram: what can be done with a track, from its menu and from the player. */
final class TrackActions {

    private final BaseFragment fragment;
    private final int account;
    private final BulletinFactory bulletins;

    /** @param bulletins where the short answers are shown */
    TrackActions(BaseFragment fragment, BulletinFactory bulletins) {
        this.fragment = fragment;
        this.account = fragment.getCurrentAccount();
        this.bulletins = bulletins;
    }

    private MusicController music() {
        return MusicController.getInstance(account);
    }

    void say(int icon, CharSequence text) {
        bulletins.createSimpleBulletin(icon, text).show();
    }

    /** A track that lives on Telegram and not only on this phone. */
    static boolean isOnServer(MessageObject track) {
        return track.getDocument() != null && track.getDocument().access_hash != 0;
    }

    void queue(MessageObject track, boolean next) {
        MediaController.getInstance().addToQueue(track, next);
        say(R.raw.contact_check, getString(R.string.MusigramQueued));
    }

    void toggleLike(MessageObject track) {
        final boolean like = !music().isLiked(track);
        music().toggleLike(track, () -> say(R.raw.error, getString(R.string.MusigramFailed)));
        say(like ? R.raw.ic_save_to_music : R.raw.contact_check, getString(like ? R.string.MusigramAddedProfile : R.string.MusigramRemovedProfile));
    }

    /** The heart of the player: puts the track where the settings say, or takes it back from there. */
    void tapHeart(MessageObject track) {
        final long target = music().getLikeTarget();
        if (target == 0) {
            toggleLike(track);
        } else if (music().isPlaylistChanging(track, target)) {
            return; // the server has not answered to the previous tap
        } else if (music().isInPlaylist(track, target)) {
            askRemove(track, target);
        } else {
            addTo(track, target, MusicAlbums.NO_ALBUM);
        }
    }

    /** @param color of the heart of a track that is not there */
    void showHeart(ImageView view, MessageObject track, int color) {
        final boolean liked = music().isInLikeTarget(track);
        final long target = music().getLikeTarget();
        view.setVisibility(isOnServer(track) ? View.VISIBLE : View.INVISIBLE);
        view.setImageResource(liked ? R.drawable.musigram_heart_filled : R.drawable.musigram_heart);
        if (target == 0) {
            view.setContentDescription(getString(liked ? R.string.MusigramRemoveFromProfile : R.string.MusigramAddToProfile));
        } else {
            view.setContentDescription(formatString(liked ? R.string.MusigramRemoveFrom : R.string.MusigramAddTo, MusicUi.peerName(account, target)));
        }
        MusicUi.tint(view, liked ? MusicUi.bright() : color);
    }

    /** It deletes a post of a channel, and that can not be undone. */
    private void askRemove(MessageObject track, long dialogId) {
        final Activity activity = fragment.getParentActivity();
        if (activity == null) {
            return;
        }
        final String name = MusicUi.peerName(account, dialogId);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle(formatString(R.string.MusigramRemoveTitle, name))
            .setMessage(getString(dialogId > 0 ? R.string.MusigramRemoveSavedText : R.string.MusigramRemoveText))
            .setPositiveButton(getString(R.string.MusigramRemoveButton), (d, which) -> music().removeFromPlaylist(track, dialogId, done ->
                say(done ? R.raw.contact_check : R.raw.error, done ? formatString(R.string.MusigramRemovedFrom, name) : getString(R.string.MusigramFailed))))
            .setNegativeButton(getString(R.string.Cancel), null)
            .create();
        dialog.show();
        final View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button instanceof TextView) {
            ((TextView) button).setTextColor(MusicUi.danger());
        }
    }

    /** The song never plays in the wave again. After the third one of an artist asks about the artist. */
    void dislike(MessageObject track) {
        final MusicWave wave = MusicWave.getInstance(account);
        final Runnable undo = wave.dislike(track);
        bulletins.createUndoBulletin(getString(R.string.MusigramWaveDisliked), undo, () -> askArtist(track)).show();
    }

    private void askArtist(MessageObject track) {
        final MusicWave wave = MusicWave.getInstance(account);
        final String artist = wave.getUnwantedArtist(track);
        if (artist == null || fragment.getContext() == null) {
            return;
        }
        if (Bulletin.getVisibleBulletin() != null) {
            // the next dislike can still be undone there
            AndroidUtilities.runOnUIThread(() -> askArtist(track), 1000);
            return;
        }
        final boolean again = wave.countDisliked(track) > MusicWave.DISLIKES;
        bulletins.createSimpleBulletin(R.raw.ic_ban, formatString(again ? R.string.MusigramWaveAskArtistAgain : R.string.MusigramWaveAskArtist, artist), getString(R.string.MusigramWaveArtistButton), () -> {
            final Runnable undo = wave.excludeArtist(artist);
            bulletins.createUndoBulletin(formatString(R.string.MusigramWaveArtistOff, artist), undo, () -> {}).show();
        }).show();
    }

    /** For a similar channel: it is not among the sources, and has no menu of its own. */
    void excludeChannel(MessageObject track) {
        final MusicWave wave = MusicWave.getInstance(account);
        final long channel = track.getDialogId();
        wave.setExcluded(channel, true);
        bulletins.createUndoBulletin(getString(R.string.MusigramWaveDisliked), () -> wave.setExcluded(channel, false), () -> {}).show();
    }

    void allowInWave(MessageObject track) {
        MusicWave.getInstance(account).allow(track);
        say(R.raw.contact_check, getString(R.string.MusigramWaveReturned));
    }

    void pin(MessageObject track) {
        music().pinToProfile(track, done -> say(done ? R.raw.ic_save_to_music : R.raw.error, getString(done ? R.string.MusigramPinnedDone : R.string.MusigramFailed)));
    }

    void addToPlaylist(MessageObject track) {
        PlaylistSheet.pick(fragment, R.string.MusigramWhereToAdd, true, dialogId -> isIn(track, dialogId), (dialogId, albumId) -> {
            // an artist may have the same song in several albums
            if (!isArtist(dialogId) && isIn(track, dialogId)) {
                say(R.raw.contact_check, formatString(R.string.MusigramAlreadyIn, MusicUi.peerName(account, dialogId)));
            } else if (dialogId == 0) {
                toggleLike(track);
            } else {
                addTo(track, dialogId, albumId);
            }
        });
    }

    private boolean isIn(MessageObject track, long dialogId) {
        return dialogId == 0 ? music().isLiked(track) : music().isInPlaylist(track, dialogId);
    }

    private boolean isArtist(long dialogId) {
        final MusicController.Source source = music().getSource(dialogId);
        return source != null && source.type == MusicController.TYPE_ARTIST;
    }

    private void addTo(MessageObject track, long dialogId, int albumId) {
        music().addToPlaylist(track, dialogId, albumId, done -> {
            final MusicAlbums.Album album = music().albums().getAlbum(dialogId, albumId);
            final String name = album != null ? album.title : MusicUi.peerName(account, dialogId);
            say(done ? R.raw.contact_check : R.raw.error, done ? formatString(R.string.MusigramAdded, name) : getString(R.string.MusigramFailed));
        });
    }

    /** Takes a track out of an own artist: the post with it is deleted. */
    void removeFromArtist(MessageObject track) {
        AlbumMenu.ask(fragment, getString(R.string.MusigramRemoveTrackTitle), formatString(R.string.MusigramRemoveTrackText, MusicUi.title(track)), getString(R.string.MusigramRemove), () ->
            music().albums().removeTrack(track, done -> say(done ? R.raw.ic_delete : R.raw.error, getString(done ? R.string.MusigramTrackRemoved : R.string.MusigramFailed))));
    }

    /* the wave from something */

    void startWaveFrom(MessageObject track, boolean artist) {
        final MusicWave wave = MusicWave.getInstance(account);
        final Runnable nothing = () -> say(R.raw.error, getString(R.string.MusigramWaveFromNothing));
        if (artist) {
            wave.startFromArtist(track, nothing);
        } else {
            wave.startFromTrack(track, nothing);
        }
    }

    void openArtist(MessageObject track) {
        fragment.presentFragment(MusicSearchFragment.ofQuery(MusicUi.artist(track)));
    }

    /* files */

    void download(MessageObject track) {
        MusicReserve.give(track);
        FileLoader.getInstance(track.currentAccount).loadFile(track.getDocument(), track, FileLoader.PRIORITY_HIGH, 0);
        say(R.raw.contact_check, getString(R.string.MusigramDownloading));
    }

    /** The button of the player: starts the download, or tells how it stands. */
    void downloadOrTell(MessageObject track) {
        MusicReserve.give(track);
        TrackDownload.check(track, ready -> {
            if (ready) {
                say(R.raw.contact_check, getString(R.string.MusigramOnPhone));
                return;
            }
            final String name = FileLoader.getAttachFileName(track.getDocument());
            final Float progress = FileLoader.getInstance(track.currentAccount).isLoadingFile(name) ? ImageLoader.getInstance().getFileProgress(name) : null;
            download(track, progress);
        });
    }

    private void download(MessageObject track, Float progress) {
        if (progress == null) {
            download(track);
            return;
        }
        // it may be loading only as fast as it is listened to: from now on it hurries
        FileLoader.getInstance(track.currentAccount).loadFile(track.getDocument(), track, FileLoader.PRIORITY_HIGH, 0);
        say(R.raw.contact_check, formatString(R.string.MusigramDownloadingPercent, Math.round(progress * 100)));
    }

    void cancelDownload(MessageObject track) {
        FileLoader.getInstance(track.currentAccount).cancelLoadFile(track.getDocument());
    }

    void removeDownload(MessageObject track) {
        Utilities.globalQueue.postRunnable(() -> {
            final File file = TrackDownload.fileOf(track);
            if (file != null && isOnServer(track)) {
                file.delete();
            }
            AndroidUtilities.runOnUIThread(() -> {
                PlaylistDownload.forgetReady();
                track.checkMediaExistance();
                // the rows of the lists look at their files again
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.musicLibraryUpdated);
                say(R.raw.contact_check, getString(R.string.MusigramRemovedDownload));
            });
        });
    }

    /** Shares the audio file with the system sheet: there are no chats here to choose from. */
    void share(MessageObject track) {
        TrackDownload.check(track, downloaded -> {
            if (downloaded) {
                shareFile(track);
                return;
            }
            say(R.raw.contact_check, getString(R.string.MusigramShareWait));
            final String name = FileLoader.getAttachFileName(track.getDocument());
            final NotificationCenter center = NotificationCenter.getInstance(track.currentAccount);
            final NotificationCenter.NotificationCenterDelegate observer = new NotificationCenter.NotificationCenterDelegate() {
                @Override
                public void didReceivedNotification(int id, int account, Object... args) {
                    if (!name.equals(args[0])) {
                        return;
                    }
                    center.removeObserver(this, NotificationCenter.fileLoaded);
                    center.removeObserver(this, NotificationCenter.fileLoadFailed);
                    if (id == NotificationCenter.fileLoaded && !ApplicationLoader.mainInterfacePaused) {
                        shareFile(track);
                    }
                }
            };
            center.addObserver(observer, NotificationCenter.fileLoaded);
            center.addObserver(observer, NotificationCenter.fileLoadFailed);
            FileLoader.getInstance(track.currentAccount).loadFile(track.getDocument(), track, FileLoader.PRIORITY_HIGH, 0);
        });
    }

    private void shareFile(MessageObject track) {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                // a copy with a readable name: the files of the cache are named by numbers
                final File source = TrackDownload.fileOf(track);
                final File directory = AndroidUtilities.getSharingDirectory();
                directory.mkdirs();
                final String extension = source.getName().lastIndexOf('.') > 0 ? source.getName().substring(source.getName().lastIndexOf('.')) : ".mp3";
                final String name = (MusicUi.artist(track) + " - " + MusicUi.title(track)).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
                final File copy = new File(directory, (name.length() > 80 ? name.substring(0, 80) : name) + extension);
                AndroidUtilities.copyFile(source, copy);
                AndroidUtilities.runOnUIThread(() -> {
                    final Activity activity = fragment.getParentActivity();
                    if (activity == null) {
                        return;
                    }
                    final Uri uri = FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", copy);
                    final Intent intent = new Intent(Intent.ACTION_SEND);
                    intent.setType("audio/*");
                    intent.putExtra(Intent.EXTRA_STREAM, uri);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    intent.setClipData(android.content.ClipData.newRawUri(null, uri));
                    activity.startActivity(Intent.createChooser(intent, getString(R.string.MusigramShare)));
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> say(R.raw.error, getString(R.string.MusigramFailed)));
            }
        });
    }

    /* the post in the regular Telegram app */

    private static Uri linkTo(MessageObject track) {
        final long dialogId = track.getDialogId();
        if (dialogId >= 0 || track.getId() <= 0) {
            return null;
        }
        final TLRPC.Chat chat = MessagesController.getInstance(track.currentAccount).getChat(-dialogId);
        if (!ChatObject.isChannel(chat)) {
            return null;
        }
        final String username = ChatObject.getPublicUsername(chat);
        if (username != null && !username.isEmpty()) {
            return Uri.parse("tg://resolve?domain=" + username + "&post=" + track.getId());
        }
        return Uri.parse("tg://privatepost?channel=" + chat.id + "&post=" + track.getId());
    }

    static boolean canOpenInTelegram(MessageObject track) {
        return linkTo(track) != null;
    }

    void openInTelegram(MessageObject track) {
        final Activity activity = fragment.getParentActivity();
        final Uri link = linkTo(track);
        if (activity == null || link == null) {
            return;
        }
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, link));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, getString(R.string.MusigramNoTelegram), Toast.LENGTH_SHORT).show();
        }
    }
}
