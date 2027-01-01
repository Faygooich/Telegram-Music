package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.EmojiThemes;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ThemesHorizontalListCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.ThemeActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;

/** Musigram: how the app looks: the themes of Telegram with their accents, the covers, the player and the glass. */
public class MusicAppearanceFragment extends MusicFragment {

    private static final int PICK_THEME = 4711;
    private static final int MAX_THEME_SIZE = 10 * 1024 * 1024;

    private final ArrayList<Theme.ThemeInfo> ownThemes = new ArrayList<>(), otherThemes = new ArrayList<>();
    private ImageView backButton;
    private TextView title;
    private ThemesHorizontalListCell themesView;
    private HorizontalScrollView accentsScroll;
    private LinearLayout accentsView;
    private Theme.ThemeInfo accentsOf;
    private int accentsCount;

    @Override
    public boolean onFragmentCreate() {
        // themes saved in Telegram on any device are kept by the account
        Theme.loadRemoteThemes(currentAccount, true);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.themeListUpdated);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.themeListUpdated);
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.themeListUpdated) {
            if (root != null) {
                updateThemes();
                updateList();
            }
            return;
        }
        super.didReceivedNotification(id, account, args);
    }

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        bar.addView(backButton, LayoutHelper.createLinear(48, 48, 4, 0, 0, 0));
        title = MusicUi.label(context, 20, true);
        title.setText(getString(R.string.MusigramAppearance));
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 6, 0, 16, 0));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        fillThemes();
        themesView = new ThemesHorizontalListCell(context, this, ThemeActivity.THEME_TYPE_BASIC, ownThemes, otherThemes) {
            @Override
            public void selectTheme(Theme.ThemeInfo themeInfo, View from) {
                setFollowsSystem(false); // chosen by hand, it stays
                super.selectTheme(themeInfo, from);
            }

            @Override
            public void setBackgroundColor(int color) {
                super.setBackgroundColor(MusicUi.card());
            }

            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(dp(148), MeasureSpec.EXACTLY));
            }
        };
        themesView.setFocusable(false);

        accentsScroll = new HorizontalScrollView(context);
        accentsScroll.setHorizontalScrollBarEnabled(false);
        accentsScroll.setClipToPadding(false);
        accentsScroll.setPadding(dp(12), dp(2), dp(12), dp(14));
        accentsView = new LinearLayout(context);
        accentsScroll.addView(accentsView);
        updateAccents();
    }

    private void fillThemes() {
        ownThemes.clear();
        otherThemes.clear();
        for (Theme.ThemeInfo theme : new ArrayList<>(Theme.themes)) {
            if (theme.info != null && theme.info.document == null) {
                continue; // made for another platform, there is nothing to show
            }
            (theme.pathToFile != null ? otherThemes : ownThemes).add(theme);
        }
        Collections.sort(ownThemes, (a, b) -> Integer.compare(order(a), order(b)));
    }

    /** The two themes Musigram is drawn with go first. */
    private static int order(Theme.ThemeInfo theme) {
        return "Night".equals(theme.getKey()) ? -2 : "Day".equals(theme.getKey()) ? -1 : theme.sortIndex;
    }

    private void updateThemes() {
        fillThemes();
        themesView.notifyDataSetChanged(listView.getWidth() - dp(24));
    }

    private void updateAccents() {
        final Theme.ThemeInfo theme = Theme.getActiveTheme();
        final int count = theme == null || theme.themeAccents == null ? 0 : theme.themeAccents.size();
        if (accentsOf != theme || accentsCount != count) {
            accentsOf = theme;
            accentsCount = count;
            accentsView.removeAllViews();
            for (int i = 0; i < count; i++) {
                final Theme.ThemeAccent accent = theme.themeAccents.get(i);
                if (accent.accentColor != 0) {
                    accentsView.addView(new AccentView(getContext(), theme, accent), LayoutHelper.createLinear(46, 46, 0, 0, 4, 0));
                }
            }
        }
        for (int i = 0; i < accentsView.getChildCount(); i++) {
            accentsView.getChildAt(i).invalidate();
        }
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        MusicUi.tint(backButton, MusicUi.text());
        themesView.setBackgroundColor(0);
        updateAccents();
    }

    @Override
    protected void onLibraryUpdated() {}

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        items.add(MusicListView.Item.header(1, getString(R.string.MusigramTheme)));
        items.add(MusicListView.Item.custom(1, themesView));
        if (accentsView.getChildCount() > 1) {
            items.add(MusicListView.Item.custom(1, accentsScroll));
        }
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_moon, getString(R.string.MusigramThemeSystem), onOff(followsSystem()), this::toggleSystem));
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_add, getString(R.string.MusigramThemeFile), "", this::pickTheme));
        items.add(MusicListView.Item.text(getString(R.string.MusigramThemeInfo)));
        items.add(MusicListView.Item.setting(2, R.drawable.musigram_note, getString(R.string.MusigramCoverShape), getString(shapeName()), this::nextShape));
        items.add(MusicListView.Item.setting(2, R.drawable.musigram_palette, getString(R.string.MusigramColorfulPlayer), onOff(MusicUi.colorfulPlayer()), () -> {
            MusicUi.setColorfulPlayer(!MusicUi.colorfulPlayer());
            updateList();
        }));
        items.add(MusicListView.Item.setting(2, R.drawable.musigram_wave, getString(R.string.MusigramWaveLook), getString(waveName()), this::nextWave));
        if (LiteMode.isBlurSupported()) {
            items.add(MusicListView.Item.setting(2, R.drawable.musigram_tune, getString(R.string.MusigramGlass), onOff(LiteMode.isEnabled(LiteMode.FLAG_CHAT_BLUR)), this::toggleGlass));
        }
        return items;
    }

    private static String onOff(boolean on) {
        return getString(on ? R.string.MusigramOn : R.string.MusigramOff);
    }

    /* themes */

    private static boolean followsSystem() {
        return Theme.selectedAutoNightType == Theme.AUTO_NIGHT_TYPE_SYSTEM;
    }

    private static void setFollowsSystem(boolean follows) {
        if (follows == followsSystem()) {
            return;
        }
        Theme.selectedAutoNightType = follows ? Theme.AUTO_NIGHT_TYPE_SYSTEM : Theme.AUTO_NIGHT_TYPE_NONE;
        Theme.saveAutoNightThemeConfig();
    }

    private void toggleSystem() {
        final boolean follows = !followsSystem();
        final Theme.ThemeInfo current = Theme.getActiveTheme();
        if (follows && current != null && current.isDark()) {
            Theme.setCurrentNightTheme(current); // the dark one in use is the one for the night
        }
        setFollowsSystem(follows);
        if (follows) {
            Theme.checkAutoNightThemeConditions(true);
        }
        updateList();
    }

    private void pickTheme() {
        try {
            final Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, PICK_THEME);
        } catch (Exception e) {
            FileLog.e(e);
            sayWrongFile();
        }
    }

    private void sayWrongFile() {
        if (root != null) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.MusigramThemeWrongFile)).show();
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        if (requestCode != PICK_THEME || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();
        Utilities.globalQueue.postRunnable(() -> {
            final File file = new File(ApplicationLoader.applicationContext.getCacheDir(), "picked.attheme");
            final String name = copyTheme(uri, file) ? themeName(uri) : null;
            AndroidUtilities.runOnUIThread(() -> {
                if (name == null) {
                    sayWrongFile();
                    return;
                }
                setFollowsSystem(false);
                final Theme.ThemeInfo theme = Theme.applyThemeFile(file, name, null, false);
                if (theme == null) {
                    sayWrongFile();
                    return;
                }
                EmojiThemes.saveCustomTheme(theme, theme.currentAccentId);
                if (root != null) {
                    updateThemes();
                    updateList();
                }
            });
        });
    }

    /** Any file can be picked: it is a theme only when it has colors that are known. */
    private static boolean copyTheme(Uri uri, File file) {
        try (InputStream in = ApplicationLoader.applicationContext.getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(file)) {
            if (in == null) {
                return false;
            }
            final byte[] buffer = new byte[16 * 1024];
            int read, total = 0;
            while ((read = in.read(buffer)) > 0) {
                total += read;
                if (total > MAX_THEME_SIZE) {
                    return false;
                }
                out.write(buffer, 0, read);
            }
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
        try {
            return Theme.getThemeFileValues(file, null, new String[1]).size() > 0;
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
    }

    private static String themeName(Uri uri) {
        String name = null;
        try (Cursor cursor = ApplicationLoader.applicationContext.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                name = cursor.getString(0);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        // it becomes the name of a file
        name = name == null ? "" : name.replaceAll("(?i)\\.attheme$", "").replaceAll("[^\\p{L}\\p{N} _-]", "").trim();
        if (name.length() > 60) {
            name = name.substring(0, 60);
        }
        return name.isEmpty() ? "Theme" : name;
    }

    /* the rest of the look */

    private static int shapeName() {
        final int shape = MusicUi.coverShape();
        return shape == MusicUi.SHAPE_SQUARE ? R.string.MusigramShapeSquare : shape == MusicUi.SHAPE_CIRCLE ? R.string.MusigramShapeCircle : R.string.MusigramShapeRound;
    }

    private void nextShape() {
        final int shape = MusicUi.coverShape();
        MusicUi.setCoverShape(shape == MusicUi.SHAPE_ROUND ? MusicUi.SHAPE_SQUARE : shape == MusicUi.SHAPE_SQUARE ? MusicUi.SHAPE_CIRCLE : MusicUi.SHAPE_ROUND);
        redrawAll();
    }

    private static int waveName() {
        final int look = MusicUi.waveLook();
        return look == MusicUi.WAVE_PALE ? R.string.MusigramWavePale : look == MusicUi.WAVE_OFF ? R.string.MusigramOff : R.string.MusigramWaveBright;
    }

    private void nextWave() {
        final int look = MusicUi.waveLook();
        MusicUi.setWaveLook(look == MusicUi.WAVE_BRIGHT ? MusicUi.WAVE_PALE : look == MusicUi.WAVE_PALE ? MusicUi.WAVE_OFF : MusicUi.WAVE_BRIGHT);
        redrawAll();
    }

    private void toggleGlass() {
        LiteMode.toggleFlag(LiteMode.FLAG_CHAT_BLUR, !LiteMode.isEnabled(LiteMode.FLAG_CHAT_BLUR));
        redrawAll();
    }

    /** What is under this screen was drawn with the old look. */
    private void redrawAll() {
        updateList();
        if (getParentLayout() != null) {
            getParentLayout().rebuildAllFragmentViews(false, false);
        }
        if (root != null) {
            onThemeColorsChanged();
        }
    }

    /** One of the colors the theme can take. */
    private static class AccentView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Theme.ThemeInfo theme;
        private final Theme.ThemeAccent accent;

        AccentView(Context context, Theme.ThemeInfo theme, Theme.ThemeAccent accent) {
            super(context);
            this.theme = theme;
            this.accent = accent;
            setContentDescription(getString(R.string.MusigramAccent));
            setOnClickListener(v -> {
                if (theme.currentAccentId != accent.id) {
                    EmojiThemes.saveCustomTheme(theme, accent.id);
                    Theme.switchThemeWithReveal(theme, false, accent.id, this);
                }
            });
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            final float cx = getWidth() / 2f, cy = getHeight() / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(accent.accentColor | 0xFF000000);
            final boolean chosen = theme.currentAccentId == accent.id;
            canvas.drawCircle(cx, cy, dp(chosen ? 13 : 18), paint);
            if (chosen) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2.5f));
                canvas.drawCircle(cx, cy, dp(18), paint);
            }
        }
    }

    @Override
    public void clearViews() {
        super.clearViews();
        accentsOf = null;
        themesView = null;
        accentsView = null;
        accentsScroll = null;
    }
}
