package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicReserve;
import org.telegram.messenger.MusicSimilar;
import org.telegram.messenger.MusicStorage;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;

/** Musigram: what the app keeps on the phone: the playlists with downloaded tracks, the covers, and the downloaded tracks. */
public class MusicStorageFragment extends MusicFragment {

    private static final int PLAYLISTS = 0, COVERS = 1, MUSIC = 2;
    private static final int[] TABS = {R.string.MusigramPlaylists, R.string.MusigramStorageCovers, R.string.MusigramStorageMusic};
    private static final int COLUMNS = 4;

    /** A playlist, a channel or an artist with something on the phone. */
    private static class Place {
        final long dialogId;
        final ArrayList<MessageObject> tracks;
        final int total;
        int count;
        long size;

        Place(MusicController.Source source) {
            dialogId = source.dialogId;
            tracks = new ArrayList<>(source.tracks);
            total = Math.max(source.count, tracks.size());
        }
    }

    private static class Contents {
        final ArrayList<Place> places = new ArrayList<>();
        final ArrayList<MessageObject> music = new ArrayList<>();
        /** By the id of the document, 0 for what is not on the phone. */
        final HashMap<Long, Long> sizes = new HashMap<>();
        long musicSize, otherSize, coversSize, reserveSize;
        final ArrayList<File> other = new ArrayList<>(), covers = new ArrayList<>(), pictures = new ArrayList<>();
    }

    private int tab = PLAYLISTS;
    private TextView title;
    private ImageView backButton;
    private GlassTabs chips;
    private Contents contents;
    private boolean loading, again;

    @Override
    protected int headerHeight() {
        return dp(56 + STRIP);
    }

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        bar.addView(backButton, LayoutHelper.createLinear(48, 48, 4, 0, 0, 0));
        title = MusicUi.label(context, 20, true);
        title.setText(getString(R.string.MusigramDownloads));
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 6, 0, 16, 0));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        final ArrayList<String> names = new ArrayList<>();
        for (int name : TABS) {
            names.add(getString(name));
        }
        chips = addHeaderTabs(context);
        chips.setTabs(names, null, this::setTab);
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        MusicUi.tint(backButton, MusicUi.text());
        updateChips();
    }

    private void updateChips() {
        chips.setColors(MusicUi.gray(), MusicUi.accent(), MusicUi.soft());
        chips.select(tab);
    }

    private void setTab(int index) {
        if (index != tab && listView != null) {
            tab = index;
            updateChips();
            updateList();
            listView.toTop(false);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        load();
    }

    @Override
    protected void onLibraryUpdated() {
        load();
    }

    /* what is on the phone */

    private void load() {
        if (loading) {
            again = true;
            return;
        }
        loading = true;
        final Contents found = new Contents();
        found.reserveSize = MusicReserve.getInstance(currentAccount).getSize();
        final ArrayList<MusicController.Source> sources = music().getSources(MusicController.FILTER_ALL);
        sources.addAll(music().getArchivedSources());
        final ArrayList<Place> places = new ArrayList<>();
        for (MusicController.Source source : sources) {
            if (source.type != MusicController.TYPE_LOCAL) {
                places.add(new Place(source));
            }
        }
        final ArrayList<MessageObject> tracks = music().getKnownTracks();
        tracks.addAll(MusicSimilar.getInstance(currentAccount).getAllTracks()); // the wave has loaded them
        TrackDownload.onFiles(() -> {
            lookThrough(found, places, tracks);
            AndroidUtilities.runOnUIThread(() -> {
                loading = false;
                contents = found;
                updateList();
                if (again && root != null) {
                    again = false;
                    load();
                }
            });
        });
    }

    private static void lookThrough(Contents found, ArrayList<Place> places, ArrayList<MessageObject> tracks) {
        final HashSet<String> known = new HashSet<>(MusicReserve.getPaths());
        for (MessageObject track : tracks) {
            if (!TrackActions.isOnServer(track) || found.sizes.containsKey(track.getDocument().id)) {
                continue;
            }
            if (MusicReserve.has(track)) {
                found.sizes.put(track.getDocument().id, 0L); // has a line of its own
                continue;
            }
            final File file = TrackDownload.fileOf(track);
            final long size = file != null && file.isFile() ? file.length() : 0;
            final boolean ready = size > 0 && size >= track.getSize();
            found.sizes.put(track.getDocument().id, ready ? size : 0L);
            if (size > 0) {
                known.add(file.getAbsolutePath());
            }
            if (ready) {
                found.music.add(track);
                found.musicSize += size;
            }
        }
        Collections.sort(found.music, (a, b) -> Long.compare(sizeOf(found, b), sizeOf(found, a)));
        for (Place place : places) {
            for (MessageObject track : place.tracks) {
                final long size = sizeOf(found, track);
                if (size > 0) {
                    place.count++;
                    place.size += size;
                }
            }
            if (place.count > 0) {
                found.places.add(place);
            }
        }
        Collections.sort(found.places, (a, b) -> Long.compare(b.size, a.size));

        for (File file : MusicStorage.loadedFiles()) {
            if (!known.contains(file.getAbsolutePath())) {
                found.other.add(file);
                found.otherSize += file.length();
            }
        }

        for (File file : MusicCovers.files()) {
            found.coversSize += file.length();
            if (file.getName().endsWith("_s.jpg")) {
                found.covers.add(file);
            }
        }
        final HashMap<File, Long> dates = new HashMap<>();
        for (File file : found.covers) {
            dates.put(file, file.lastModified());
        }
        Collections.sort(found.covers, (a, b) -> Long.compare(dates.get(b), dates.get(a)));
        // the ones that came from Telegram and from the search by the name
        final File cache = FileLoader.checkDirectory(FileLoader.MEDIA_DIR_CACHE);
        final File[] files = cache == null ? null : cache.listFiles();
        if (files != null) {
            for (File file : files) {
                final String name = file.getName().toLowerCase(Locale.US);
                if (file.isFile() && (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".webp"))) {
                    found.pictures.add(file);
                    found.coversSize += file.length();
                }
            }
        }
    }

    private static long sizeOf(Contents contents, MessageObject track) {
        final Long size = track.getDocument() == null ? null : contents.sizes.get(track.getDocument().id);
        return size == null ? 0 : size;
    }

    /* the tabs */

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        if (contents == null) {
            items.add(MusicListView.Item.loading());
        } else if (tab == PLAYLISTS) {
            for (Place place : contents.places) {
                items.add(MusicListView.Item.custom(1, createPlace(place)));
            }
            if (items.isEmpty()) {
                items.add(MusicListView.Item.text(getString(R.string.MusigramStorageEmpty)));
            }
        } else if (tab == COVERS) {
            addCovers(items);
        } else {
            addMusic(items);
        }
        return items;
    }

    private static MusicListView.Item clearItem(int group, int text, long size, Runnable click) {
        final MusicListView.Item item = MusicListView.Item.setting(group, R.drawable.msg_delete, getString(text), AndroidUtilities.formatFileSize(size), click);
        item.red = true;
        return item;
    }

    private void addMusic(ArrayList<MusicListView.Item> items) {
        if (contents.music.isEmpty() && contents.other.isEmpty() && contents.reserveSize == 0) {
            items.add(MusicListView.Item.text(getString(R.string.MusigramStorageEmpty)));
            return;
        }
        if (!contents.music.isEmpty()) {
            items.add(clearItem(1, R.string.MusigramStorageClearMusic, contents.musicSize, this::askClearMusic));
        }
        if (contents.reserveSize != 0) {
            items.add(clearItem(1, R.string.MusigramReserve, contents.reserveSize, this::askClearReserve));
        }
        if (!contents.other.isEmpty()) {
            items.add(clearItem(1, R.string.MusigramStorageOther, contents.otherSize, this::askClearOther));
        }
        items.add(MusicListView.Item.space(12));
        for (MessageObject track : contents.music) {
            final MusicListView.Item item = trackItem(2, track, contents.music, "downloads" + currentAccount, getString(R.string.MusigramDownloads));
            item.text = MusicUi.artist(track) + ", " + AndroidUtilities.formatFileSize(sizeOf(contents, track));
            items.add(item);
        }
    }

    private void addCovers(ArrayList<MusicListView.Item> items) {
        if (contents.coversSize == 0) {
            items.add(MusicListView.Item.text(getString(R.string.MusigramStorageNoCovers)));
            return;
        }
        items.add(clearItem(1, R.string.MusigramStorageClearCovers, contents.coversSize, this::askClearCovers));
        items.add(MusicListView.Item.space(8));
        final Context context = getContext();
        for (int start = 0; context != null && start < contents.covers.size(); start += COLUMNS) {
            final LinearLayout row = new LinearLayout(context);
            row.setPadding(dp(8), 0, dp(8), 0);
            for (int i = start; i < start + COLUMNS; i++) {
                final BackupImageView picture = new BackupImageView(context) {
                    @Override
                    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                        super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(View.MeasureSpec.getSize(widthMeasureSpec), View.MeasureSpec.EXACTLY));
                    }
                };
                if (i < contents.covers.size()) {
                    picture.setRoundRadius((int) MusicUi.coverRadius(80));
                    picture.setImage(ImageLocation.getForPath(contents.covers.get(i).getAbsolutePath()), null, null, null, null);
                }
                row.addView(picture, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 4, 4, 4, 4));
            }
            items.add(MusicListView.Item.custom(0, row));
        }
    }

    private View createPlace(Place place) {
        final Context context = listView.getContext();
        final LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(9), dp(4), dp(9));
        row.setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
        final BackupImageView avatar = new BackupImageView(context);
        MusicUi.setSourceAvatar(avatar, currentAccount, place.dialogId, 44);
        row.addView(avatar, LayoutHelper.createLinear(44, 44));
        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView name = MusicUi.label(context, 16, true);
        name.setText(MusicUi.peerName(currentAccount, place.dialogId));
        name.setTextColor(MusicUi.text());
        final TextView info = MusicUi.label(context, 14, false);
        info.setText(formatString(R.string.MusigramStoragePlaylist, place.count, place.total, AndroidUtilities.formatFileSize(place.size)));
        info.setTextColor(MusicUi.gray());
        texts.addView(name, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        texts.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));
        row.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 12, 0, 4, 0));
        final ImageView remove = MusicUi.button(context, R.drawable.msg_delete, R.string.MusigramDownloaded, () -> PlaylistDownload.askRemove(this, place.dialogId, PlaylistDownload.WHOLE));
        MusicUi.tint(remove, MusicUi.gray());
        row.addView(remove, LayoutHelper.createLinear(48, 48));
        row.setOnClickListener(v -> openSource(place.dialogId));
        return row;
    }

    /* clearing */

    private void askClearMusic() {
        final ArrayList<MessageObject> tracks = contents.music;
        AlbumMenu.ask(this, getString(R.string.MusigramStorageRemoveTitle), getString(R.string.MusigramStorageRemoveAllText), getString(R.string.MusigramJournalClearButton), () ->
            PlaylistDownload.removeFiles(currentAccount, tracks, () -> {}));
    }

    private void askClearReserve() {
        AlbumMenu.ask(this, getString(R.string.MusigramReserveTitle), getString(R.string.MusigramReserveText), getString(R.string.MusigramJournalClearButton), () ->
            MusicReserve.getInstance(currentAccount).clear());
    }

    private void askClearOther() {
        final ArrayList<File> files = contents.other;
        AlbumMenu.ask(this, getString(R.string.MusigramStorageRemoveTitle), getString(R.string.MusigramStorageOtherText), getString(R.string.MusigramJournalClearButton), () -> remove(files, this::load));
    }

    private void askClearCovers() {
        final ArrayList<File> pictures = contents.pictures;
        AlbumMenu.ask(this, getString(R.string.MusigramStorageRemoveCoversTitle), getString(R.string.MusigramStorageRemoveCoversText), getString(R.string.MusigramJournalClearButton), () ->
            MusicCovers.clear(() -> remove(pictures, () -> {
                ImageLoader.getInstance().clearMemory();
                load();
            })));
    }

    private void remove(ArrayList<File> files, Runnable done) {
        TrackDownload.onFiles(() -> {
            for (File file : files) {
                file.delete();
            }
            AndroidUtilities.runOnUIThread(() -> {
                MusicController.getInstance(currentAccount).checkFiles();
                done.run();
            });
        });
    }
}
