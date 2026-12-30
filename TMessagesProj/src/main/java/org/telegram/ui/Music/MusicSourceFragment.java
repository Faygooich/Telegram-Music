package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.HashMap;

/** Musigram: the tracks of one place: a channel, a friend, an own playlist, the liked tracks, or the phone. */
public class MusicSourceFragment extends MusicFragment {

    private static final int PERMISSION_REQUEST = 4401;

    private final long dialogId;
    private final boolean local;
    private MusicController.Source source;
    private final ArrayList<MessageObject> tracks = new ArrayList<>();
    private MessagesController.SavedMusicList profileMusic;
    private int seenId;
    private boolean loading, hasMore = true, loaded, failed;

    /** The official ads of the channel, which the terms of the Telegram API ask to show, and how many tracks go between. */
    private final ArrayList<MessageObject> sponsored = new ArrayList<>();
    private final HashMap<MessageObject, SponsoredCell> sponsoredCells = new HashMap<>();
    private int sponsoredEvery;

    private TextView title, subtitle;
    private BackupImageView avatar;
    private ImageView backButton, searchButton, menuButton;
    private DownloadButton downloadButton;
    private final Runnable onDownloadChanged = this::updateSubtitle;
    private TextView listenButton, shuffleButton;

    public static MusicSourceFragment ofSource(long dialogId) {
        return new MusicSourceFragment(dialogId, dialogId == MusicController.LOCAL_ID);
    }

    public static MusicSourceFragment ofLocal() {
        return ofSource(MusicController.LOCAL_ID);
    }

    private MusicSourceFragment(long dialogId, boolean local) {
        this.dialogId = dialogId;
        this.local = local;
    }

    private boolean isLiked() {
        return !local && dialogId == 0;
    }

    private String key() {
        return MusicController.sourceKey(currentAccount, dialogId);
    }

    private String name() {
        return MusicUi.peerName(currentAccount, dialogId);
    }

    @Override
    public boolean onFragmentCreate() {
        if (!local) {
            source = music().getOrCreateSource(dialogId);
            if (source == null) {
                return false;
            }
            seenId = source.unseen > 0 ? music().getSeenId(dialogId) : Integer.MAX_VALUE;
            tracks.addAll(source.tracks);
            music().markSeen(dialogId);
            if (dialogId != 0 && dialogId != getUserConfig().getClientUserId()) {
                getNotificationCenter().addObserver(this, NotificationCenter.didLoadSponsoredMessages);
                takeSponsored();
            }
            if (dialogId > 0 && dialogId != getUserConfig().getClientUserId()) {
                profileMusic = new MessagesController.SavedMusicList(currentAccount, dialogId);
                profileMusic.load();
                getNotificationCenter().addObserver(this, NotificationCenter.musicListLoaded);
            }
        }
        PlaylistDownload.addListener(onDownloadChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        PlaylistDownload.removeListener(onDownloadChanged);
        getNotificationCenter().removeObserver(this, NotificationCenter.musicListLoaded);
        getNotificationCenter().removeObserver(this, NotificationCenter.didLoadSponsoredMessages);
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.musicListLoaded) {
            if (args[0] == profileMusic && root != null) {
                updateList();
            }
            return;
        }
        if (id == NotificationCenter.didLoadSponsoredMessages) {
            if ((Long) args[0] == dialogId) {
                takeSponsored();
                updateList();
            }
            return;
        }
        super.didReceivedNotification(id, account, args);
    }

    private void takeSponsored() {
        final MessagesController.SponsoredMessagesInfo info = getMessagesController().getSponsoredMessages(dialogId);
        if (info == null || info.loading || info.messages == null) {
            return;
        }
        sponsored.clear();
        sponsored.addAll(info.messages);
        sponsoredCells.clear();
        sponsoredEvery = info.posts_between == null ? 0 : info.posts_between;
    }

    /** The first ad stands over the tracks, the others after every {@link #sponsoredEvery} of them. */
    private void addSponsored(ArrayList<MusicListView.Item> items, int index) {
        final int number = index == 0 ? 0 : sponsoredEvery > 0 && index % sponsoredEvery == 0 ? index / sponsoredEvery : -1;
        if (number < 0 || number >= sponsored.size() || getContext() == null) {
            return;
        }
        final MessageObject ad = sponsored.get(number);
        SponsoredCell cell = sponsoredCells.get(ad);
        if (cell == null) {
            sponsoredCells.put(ad, cell = new SponsoredCell(this, ad, () -> {
                sponsored.remove(ad);
                updateList();
            }));
        }
        items.add(MusicListView.Item.custom(100 + number, cell));
        if (index == 0) {
            items.add(MusicListView.Item.space(12));
        }
    }

    @Override
    public void clearViews() {
        super.clearViews();
        sponsoredCells.clear();
    }

    @Override
    public void onThemeColorsChanged() {
        sponsoredCells.clear();
        super.onThemeColorsChanged();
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
        MusicUi.setSourceAvatar(avatar, currentAccount, dialogId, 42);
        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        title = MusicUi.label(context, 17, true);
        subtitle = MusicUi.label(context, 14, false);
        title.setText(name());
        texts.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        texts.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 0));
        bar.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        searchButton = MusicUi.button(context, R.drawable.musigram_search, R.string.MusigramTabSearch, () -> presentFragment(MusicSearchFragment.inSource(dialogId)));
        if (!local && !isLiked()) {
            bar.addView(searchButton, LayoutHelper.createLinear(48, 48));
        }
        menuButton = MusicUi.button(context, R.drawable.musigram_more, R.string.MusigramPlaylistMenu, () -> {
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
        if (!local) {
            downloadButton = new DownloadButton(this, dialogId, PlaylistDownload.WHOLE);
            buttons.addView(downloadButton, LayoutHelper.createLinear(50, LayoutHelper.MATCH_PARENT, 0f, 8, 0, 0, 0));
        }
        header.addView(buttons, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 62));

        if (isLiked()) {
            listView.setReorder(new LikedReorder());
        }
        updateSubtitle();
        if (local) {
            loadLocal(true);
        } else if (!isLiked() && !loaded) {
            load(true);
        }
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        subtitle.setTextColor(MusicUi.gray());
        MusicUi.tint(backButton, MusicUi.text());
        MusicUi.tint(searchButton, MusicUi.text());
        MusicUi.tint(menuButton, MusicUi.text());
        MusicUi.stylePill(listenButton, true);
        MusicUi.stylePill(shuffleButton, false);
        if (downloadButton != null) {
            downloadButton.updateColors();
        }
    }

    private void updateSubtitle() {
        if (subtitle == null) {
            return;
        }
        final PlaylistDownload download = local ? null : PlaylistDownload.of(currentAccount, dialogId, PlaylistDownload.WHOLE);
        if (download != null) {
            subtitle.setText(download.status());
            return;
        }
        subtitle.setText(local ? (loaded ? formatPluralString("MusigramTracks", tracks.size()) : "") : MusicUi.describe(currentAccount, source));
    }

    private void playAll(boolean shuffle) {
        if (tracks.isEmpty()) {
            return;
        }
        if (local) {
            MusicController.play(tracks, null, shuffle, key(), name());
        } else if (shuffle) {
            music().shuffleOrPlaySource(source, name(), true);
        } else {
            play(tracks.get(0), false);
        }
    }

    /** @param chosen the user has tapped this very track */
    private void play(MessageObject track, boolean chosen) {
        if (MusicUi.isCurrent(track)) {
            MusicController.togglePlayback();
            return;
        }
        MusicController.play(tracks, chosen ? track : null, false, key(), name());
        if (!local && !isLiked() && hasMore) {
            music().continueWith(dialogId, tracks.get(tracks.size() - 1).getId());
        }
    }

    private void load(boolean first) {
        if (loading || !first && !hasMore) {
            return;
        }
        loading = true;
        failed = false;
        music().loadTracks(dialogId, first || tracks.isEmpty() ? 0 : tracks.get(tracks.size() - 1).getId(), (page, more, total) -> {
            loading = false;
            loaded = true;
            if (page == null) {
                failed = true;
            } else {
                hasMore = more;
                takeKnown(); // the page is among them, and there may be older ones than it has
                if (tracks.isEmpty()) {
                    tracks.addAll(page); // the library is still being read
                }
            }
            updateSubtitle();
            updateList();
        });
    }

    @Override
    protected void onListEnd() {
        if (local) {
            return;
        }
        if (isLiked()) {
            music().getLikedList().load();
        } else if (loaded && !failed) {
            load(false);
        }
    }

    @Override
    protected void onLibraryUpdated() {
        // when the finger drags a liked track, the list is taken over once it lets go
        if (local || isLiked() && listView != null && listView.isDragging()) {
            return;
        }
        takeKnown();
        if (title != null) {
            title.setText(name()); // the name and the cover may have been changed
            MusicUi.setSourceAvatar(avatar, currentAccount, dialogId, 42);
        }
        updateSubtitle();
        updateList();
    }

    private void takeKnown() {
        tracks.clear();
        tracks.addAll(source.tracks);
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        if (profileMusic != null && !profileMusic.list.isEmpty()) {
            items.add(MusicListView.Item.header(1, getString(R.string.MusigramProfileMusic)));
            final ArrayList<MessageObject> profile = new ArrayList<>(profileMusic.list);
            for (int i = 0; i < Math.min(10, profile.size()); i++) {
                items.add(trackItem(1, profile.get(i), profile, "profile" + dialogId, name()));
            }
            items.add(MusicListView.Item.space(12));
        }
        addSponsored(items, 0);
        int fresh = 0;
        while (fresh < tracks.size() && tracks.get(fresh).getId() > seenId) {
            fresh++;
        }
        if (fresh > 0 && !isLiked() && !local) {
            items.add(MusicListView.Item.header(2, formatString(R.string.MusigramNewCount, fresh)));
            for (int i = 0; i < fresh; i++) {
                if (i > 0) {
                    addSponsored(items, i);
                }
                items.add(item(2, tracks.get(i)));
            }
            items.add(MusicListView.Item.space(12));
        } else {
            fresh = 0;
        }
        for (int i = fresh; i < tracks.size(); i++) {
            if (i > 0) {
                addSponsored(items, i);
            }
            items.add(item(3, tracks.get(i)));
        }
        if (tracks.isEmpty()) {
            if (local && !MusicController.hasLocalPermission()) {
                final TextView button = MusicUi.pill(getContext(), 0, getString(R.string.MusigramAddLocal), true, () -> loadLocal(true));
                final LinearLayout layout = new LinearLayout(getContext());
                layout.setPadding(dp(36), dp(48), dp(36), dp(24));
                layout.addView(button, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));
                items.add(MusicListView.Item.custom(0, layout));
            } else if (loaded || isLiked()) {
                items.add(MusicListView.Item.text(getString(failed ? R.string.MusigramFailed : MusicUi.isOwnChannel(currentAccount, dialogId) ? R.string.MusigramPlaylistEmpty : R.string.MusigramFilterEmpty)));
            } else {
                items.add(MusicListView.Item.loading());
            }
        } else if (loading && loaded) {
            items.add(MusicListView.Item.loading());
        }
        return items;
    }

    /** The liked tracks are moved by hand: their order is the order of the music in the profile, in every Telegram app. */
    private class LikedReorder implements MusicListView.Reorder {
        /** The track that is held and the one it stood after. */
        private MessageObject moved, before;
        private MessageObject first;

        @Override
        public void onMoved(int from, int to) {
            if (moved == null) {
                moved = tracks.get(from);
                before = from == 0 ? null : tracks.get(from - 1);
                first = tracks.get(0);
            }
            tracks.add(to, tracks.remove(from));
        }

        @Override
        public void onDropped() {
            final MessageObject track = moved, back = before, oldFirst = first;
            moved = before = first = null;
            final int index = track == null ? -1 : tracks.indexOf(track);
            if (index < 0) {
                onLibraryUpdated();
                return;
            }
            final MessageObject after = index == 0 ? null : tracks.get(index - 1);
            if (after == back) {
                onLibraryUpdated();
                return;
            }
            place(track, after);
            if (tracks.get(0) != oldFirst && getContext() != null) {
                // the first track is the status in the profile: said aloud, with a way back
                BulletinFactory.of(MusicSourceFragment.this).createUndoBulletin(formatString(R.string.MusigramStatusChanged, MusicUi.title(tracks.get(0))), () -> place(track, back), () -> {}).show();
            }
        }

        private void place(MessageObject track, MessageObject after) {
            music().moveLiked(track, after, done -> {
                if (!done && root != null) {
                    BulletinFactory.of(MusicSourceFragment.this).createSimpleBulletin(R.raw.error, getString(R.string.MusigramMoveFailed)).show();
                }
            });
        }
    }

    private MusicListView.Item item(int group, MessageObject track) {
        return MusicListView.Item.track(group, track, () -> play(track, true), () -> openTrackMenu(track));
    }

    /* the phone */

    private void loadLocal(boolean ask) {
        if (!MusicController.hasLocalPermission()) {
            if (ask && getParentActivity() != null && Build.VERSION.SDK_INT >= 23) {
                getParentActivity().requestPermissions(new String[]{MusicController.localPermission()}, PERMISSION_REQUEST);
            }
            return;
        }
        music().loadLocalTracks(result -> {
            loaded = true;
            tracks.clear();
            tracks.addAll(result);
            updateSubtitle();
            updateList();
        });
    }

    @Override
    public void onRequestPermissionsResultFragment(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == PERMISSION_REQUEST) {
            loadLocal(false);
            updateList();
        }
    }
}
