package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.getString;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MusicAlbums;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicHoldSpeed;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.utils.glass.source.GlassSourceColor;

import java.io.File;

/** Musigram: colors, texts and small views shared by the music screens. */
public final class MusicUi {

    /** Of the cover in a player while the track is paused. */
    static final float PAUSED_SCALE = 0.88f;

    private MusicUi() {}

    /** Apart from {@link View#animate}: a swipe of the cover cancels all that runs there. */
    static void animateScale(View view, float scale) {
        final ObjectAnimator animator = ObjectAnimator.ofPropertyValuesHolder(view, PropertyValuesHolder.ofFloat(View.SCALE_X, scale), PropertyValuesHolder.ofFloat(View.SCALE_Y, scale));
        animator.setAutoCancel(true);
        animator.setDuration(420);
        animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        animator.start();
    }

    /* colors: the own look of the app is dark or light with the coral of its logo; any other theme of Telegram gives its own */

    public static final int CORAL = 0xFFFF4A33;
    private static final int DARK_CORAL = 0xFFC92C14;

    private static class Palette {
        final Theme.ThemeInfo theme;
        final int accentId, themeBackground, themeAccent;

        final boolean dark;
        final int background, card, text, gray, accent, onAccent, button, onButton, bright, soft, dock, line, danger;

        Palette(Theme.ThemeInfo theme, int accentId) {
            this.theme = theme;
            this.accentId = accentId;
            themeBackground = Theme.getColor(Theme.key_windowBackgroundGray);
            themeAccent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader);
            final boolean own = theme != null && ("Night".equals(theme.getKey()) || "Day".equals(theme.getKey()));
            int main;
            if (own) {
                dark = theme.isDark();
                background = dark ? 0xFF000000 : 0xFFF1F1F3;
                card = dark ? 0xFF181819 : 0xFFFFFFFF;
                text = dark ? 0xFFFFFFFF : 0xFF1A1D21;
                gray = dark ? 0xFF9A9AA1 : 0xFF6B7075;
                line = dark ? 0xFF38383C : 0xFFE3E5E8;
                danger = dark ? 0xFFFF6B93 : 0xFFB0124A;
                dock = dark ? 0xF7262629 : 0xF7FFFFFF;
                final Theme.ThemeAccent chosen = theme.getAccent(false);
                main = chosen == null || chosen.accentColor == 0 ? CORAL : opaque(chosen.accentColor);
            } else {
                background = opaque(themeBackground);
                final int white = opaque(Theme.getColor(Theme.key_windowBackgroundWhite));
                dark = ColorUtils.calculateLuminance(white) < 0.35;
                final int black = opaque(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                text = readable(black, white, 4.5, dark);
                // themes with one color for everything still need cards that can be told from the background
                card = ColorUtils.calculateContrast(white, background) < 1.03 ? ColorUtils.blendARGB(white, text, 0.05f) : white;
                gray = readable(opaque(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2)), card, 3, dark);
                line = ColorUtils.blendARGB(card, text, 0.14f);
                danger = readable(opaque(Theme.getColor(Theme.key_text_RedBold)), card, 3, dark);
                dock = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(card, text, dark ? 0.06f : 0f), 0xF7);
                main = opaque(themeAccent);
                if (ColorUtils.calculateContrast(main, card) < 1.8) {
                    main = opaque(Theme.getColor(Theme.key_featuredStickers_addButton));
                }
            }
            if (own && (main == CORAL || main == DARK_CORAL)) {
                accent = dark ? CORAL : DARK_CORAL;
                button = 0xFFDB3520;
                onButton = 0xFFFFFFFF;
                bright = CORAL;
                soft = dark ? 0xFF381D1A : 0xFFFFE9E5;
            } else {
                accent = readable(main, card, dark ? 3.5 : 4, dark);
                bright = main;
                button = main;
                onButton = on(button);
                soft = ColorUtils.blendARGB(card, main, dark ? 0.2f : 0.12f);
            }
            onAccent = on(accent);
        }

        private static int opaque(int color) {
            return color | 0xFF000000;
        }

        private static int on(int color) {
            return ColorUtils.calculateContrast(0xFFFFFFFF, color) >= 2.6 ? 0xFFFFFFFF : 0xFF14171A;
        }

        /** The color itself, or as little lighter or darker as it takes to read it. */
        private static int readable(int color, int on, double contrast, boolean dark) {
            int result = color;
            for (int i = 1; i <= 10 && ColorUtils.calculateContrast(result, on) < contrast; i++) {
                result = ColorUtils.blendARGB(color, dark ? 0xFFFFFFFF : 0xFF000000, i / 10f);
            }
            return result;
        }
    }

    private static Palette palette;

    private static Palette palette() {
        final Theme.ThemeInfo theme = Theme.getActiveTheme();
        final int accentId = theme == null ? -1 : theme.currentAccentId;
        final Palette current = palette;
        if (current == null || current.theme != theme || current.accentId != accentId
            || current.themeBackground != Theme.getColor(Theme.key_windowBackgroundGray)
            || current.themeAccent != Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader)) {
            return palette = new Palette(theme, accentId);
        }
        return current;
    }

    public static boolean isDark() {
        return palette().dark;
    }

    public static int background() {
        return palette().background;
    }

    public static int card() {
        return palette().card;
    }

    public static int text() {
        return palette().text;
    }

    public static int gray() {
        return palette().gray;
    }

    public static int accent() {
        return palette().accent;
    }

    /** The name of what plays now: in a gray theme the accent is dimmer than the names around, so it stays bright. */
    public static int playingText() {
        final float[] hsv = new float[3];
        Color.colorToHSV(accent(), hsv);
        return hsv[1] < 0.15f ? text() : accent();
    }

    /** Signs on a spot of the accent color. */
    public static int onAccent() {
        return palette().onAccent;
    }

    /** Fill of the main buttons; a bit deeper than the logo, so that small white texts on it are easy to read. */
    public static int button() {
        return palette().button;
    }

    public static int onButton() {
        return palette().onButton;
    }

    /** Progress, the like and other small bright things without text on them. */
    public static int bright() {
        return palette().bright;
    }

    /** Signs on a big spot of the bright color. */
    public static int onBright() {
        return Palette.on(bright());
    }

    public static int soft() {
        return palette().soft;
    }

    public static int dock() {
        return palette().dock;
    }

    public static int line() {
        return palette().line;
    }

    public static int danger() {
        return palette().danger;
    }

    public static int ripple() {
        return isDark() ? 0x1FFFFFFF : 0x14000000;
    }

    /** The end of a gradient that starts with the color of the buttons. */
    static int deepButton() {
        return button() == 0xFFDB3520 ? 0xFFB0283F : ColorUtils.blendARGB(button(), 0xFF000000, 0.22f);
    }

    /* texts */

    public static TextView label(Context context, float size, boolean bold) {
        final TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        view.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        if (bold) {
            view.setTypeface(AndroidUtilities.bold());
        }
        return view;
    }

    public static String title(MessageObject track) {
        final String title = track.getMusicTitle();
        return title == null ? "" : title.replace('\n', ' ');
    }

    public static String artist(MessageObject track) {
        final String artist = track.getMusicAuthor();
        return artist == null ? "" : artist.replace('\n', ' ');
    }

    public static String time(double seconds) {
        return AndroidUtilities.formatShortDuration((int) Math.max(0, seconds));
    }

    public static String peerName(int account, long dialogId) {
        if (dialogId == 0) {
            return getString(R.string.MusigramLiked);
        }
        if (dialogId == MusicController.LOCAL_ID) {
            return getString(R.string.MusigramLocal);
        }
        if (dialogId == UserConfig.getInstance(account).getClientUserId()) {
            return getString(R.string.MusigramSavedMessages);
        }
        final TLObject peer = MessagesController.getInstance(account).getUserOrChat(dialogId);
        if (peer instanceof TLRPC.User) {
            return UserObject.getUserName((TLRPC.User) peer);
        }
        return peer instanceof TLRPC.Chat ? ((TLRPC.Chat) peer).title : "";
    }

    /** "Channel, 312 tracks" */
    public static String describe(int account, MusicController.Source source) {
        final String tracks = source.count < 0 ? null : formatPluralString("MusigramTracks", source.count);
        final int kind;
        if (source.type == MusicController.TYPE_LIKED) {
            return tracks == null ? "" : tracks;
        } else if (source.type == MusicController.TYPE_LOCAL) {
            return tracks == null ? getString(R.string.MusigramLocalAccess) : tracks;
        } else if (source.type == MusicController.TYPE_OWN) {
            kind = R.string.MusigramPlaylist;
        } else if (source.type == MusicController.TYPE_ARTIST) {
            kind = R.string.MusigramArtistKind;
        } else if (source.type == MusicController.TYPE_CHANNEL) {
            kind = R.string.MusigramChannel;
        } else {
            kind = source.dialogId > 0 ? R.string.MusigramFriend : R.string.MusigramGroup;
        }
        return tracks == null ? getString(kind) : getString(kind) + ", " + tracks;
    }

    /* pictures */

    private static final int[][] GRADIENTS = {
        {0xFF4FA8E8, 0xFF2B6FC2}, {0xFF8E7BE8, 0xFF5B4FC4}, {0xFFE08A4C, 0xFFB9533A}, {0xFF57B98A, 0xFF2C7F6B},
        {0xFFE07A9B, 0xFFA8456F}, {0xFF4DB6C4, 0xFF2A7893}, {0xFFD6686A, 0xFF97394A}
    };

    /** A cover for the tracks without one: a gradient that is always the same for the same track, with a note. */
    static class PlaceholderDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] colors;
        private final Drawable icon;
        private final float radius;
        /** Off while a play or pause sign stands over the cover. */
        boolean showIcon = true;

        PlaceholderDrawable(Context context, int[] colors, int iconColor, int iconRes, float radius) {
            this.colors = colors;
            icon = ContextCompat.getDrawable(context, iconRes).mutate();
            icon.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN));
            this.radius = radius;
        }

        @Override
        protected void onBoundsChange(@NonNull android.graphics.Rect bounds) {
            paint.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom, colors, null, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            final android.graphics.Rect bounds = getBounds();
            canvas.drawRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom, radius, radius, paint);
            if (!showIcon) {
                return;
            }
            final int half = (int) (Math.min(bounds.width(), bounds.height()) * 0.24f);
            icon.setBounds(bounds.centerX() - half, bounds.centerY() - half, bounds.centerX() + half, bounds.centerY() + half);
            icon.draw(canvas);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            icon.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {}

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static PlaceholderDrawable placeholder(Context context, MessageObject track, float radius) {
        final int[] colors = GRADIENTS[((artist(track) + title(track)).hashCode() & 0x7fffffff) % GRADIENTS.length];
        return new PlaceholderDrawable(context, colors, 0xE6FFFFFF, R.drawable.musigram_note, radius);
    }

    private static Drawable likedAvatar(Context context, float radius) {
        return new PlaceholderDrawable(context, new int[]{bright(), bright()}, onAccent(), R.drawable.musigram_heart_filled, radius);
    }

    /**
     * The best cover there is for now: the one inside the audio file, the one Telegram keeps, the one found by the name.
     * When the file is on the phone and nobody has looked into it yet, its cover comes a moment later.
     *
     * @param size the side of the view in dp, for the round corners
     */
    static PlaceholderDrawable setCover(BackupImageView view, MessageObject track, boolean large, float size) {
        return setCover(view, track, large, (int) coverRadius(size));
    }

    /** A large cover with corners of its own, the same in every look. */
    static void setRoundCover(BackupImageView view, MessageObject track, int radius) {
        setCover(view, track, true, radius);
    }

    /** A small cover in a pill is a circle in every look: the corners of a square would stick out of its round end. */
    static void setPillCover(BackupImageView view, MessageObject track, float size) {
        setCover(view, track, false, dp(size) / 2);
    }

    private static PlaceholderDrawable setCover(BackupImageView view, MessageObject track, boolean large, int radius) {
        view.setRoundRadius(radius);
        final PlaceholderDrawable placeholder = placeholder(view.getContext(), track, radius);
        view.setTag(track);
        applyCover(view, track, large, placeholder);
        return placeholder;
    }

    /** The cover of an album, or a placeholder. {@code size} is the side of the view in dp. */
    static void setAlbumCover(BackupImageView view, MusicAlbums.Album album, boolean large, float size) {
        final int radius = (int) coverRadius(size);
        view.setRoundRadius(radius);
        final int[] colors = GRADIENTS[(album.title.hashCode() & 0x7fffffff) % GRADIENTS.length];
        final PlaceholderDrawable placeholder = new PlaceholderDrawable(view.getContext(), colors, 0xE6FFFFFF, R.drawable.musigram_note, radius);
        if (!applyAlbumCover(view, album, large, placeholder)) {
            view.setImage(null, null, placeholder, null);
        }
    }

    private static boolean applyAlbumCover(BackupImageView view, MusicAlbums.Album album, boolean large, PlaceholderDrawable placeholder) {
        final TLRPC.Photo photo = album == null ? null : album.photo();
        final TLRPC.PhotoSize size = photo == null ? null : FileLoader.getClosestPhotoSizeWithSize(photo.sizes, large ? 1280 : 320);
        if (size == null) {
            return false;
        }
        view.getImageReceiver().setCurrentAccount(album.coverMessage().currentAccount);
        final TLRPC.PhotoSize small = large ? FileLoader.getClosestPhotoSizeWithSize(photo.sizes, 320) : null;
        view.setImage(ImageLocation.getForPhoto(size, photo), null, small == null || small == size ? null : ImageLocation.getForPhoto(small, photo), null, placeholder, null, 0, 1, album.coverMessage());
        return true;
    }

    private static void applyCover(BackupImageView view, MessageObject track, boolean large, PlaceholderDrawable placeholder) {
        // the user has chosen this one: it goes before all the others
        if (applyAlbumCover(view, MusicController.getInstance(track.currentAccount).albums().albumOf(track), large, placeholder)) {
            return;
        }
        final File inside = MusicCovers.find(track, large);
        if (inside != null) {
            view.setImage(ImageLocation.getForPath(inside.getAbsolutePath()), null, null, null, placeholder, null, 0, 1, track);
            return;
        }
        final TLRPC.Document document = track.getDocument();
        TLRPC.PhotoSize thumb = document == null ? null : FileLoader.getClosestPhotoSizeWithSize(document.thumbs, large ? 640 : 160);
        if (!(thumb instanceof TLRPC.TL_photoSize) && !(thumb instanceof TLRPC.TL_photoSizeProgressive)) {
            thumb = null;
        }
        final ImageLocation thumbLocation = thumb == null ? null : ImageLocation.getForDocument(thumb, document);
        final String url = track.getArtworkUrl(!large), smallUrl = large ? track.getArtworkUrl(true) : null;
        if (large && !TextUtils.isEmpty(url)) {
            // until the large one is there, or when it is nowhere: the same picture the lists show
            final ImageLocation small = thumbLocation != null ? thumbLocation : ImageLocation.getForPath(smallUrl);
            view.setImage(ImageLocation.getForPath(url), null, small, null, placeholder, null, 0, 1, track);
        } else if (thumbLocation != null) {
            view.setImage(thumbLocation, null, null, null, placeholder, null, 0, 1, track);
        } else if (!TextUtils.isEmpty(url)) {
            view.setImage(ImageLocation.getForPath(url), null, null, null, placeholder, null, 0, 1, track);
        } else {
            view.setImage(null, null, placeholder, track);
        }
        if (large || thumbLocation == null) {
            MusicCovers.request(track, () -> {
                if (view.getTag() == track && MusicCovers.find(track, large) != null) {
                    applyCover(view, track, large, placeholder);
                }
            });
        }
    }

    /* what the user chose in the look of the app */

    static final int SHAPE_ROUND = 0, SHAPE_SQUARE = 1, SHAPE_CIRCLE = 2;

    private static SharedPreferences lookPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("musigram_look", Context.MODE_PRIVATE);
    }

    static int coverShape() {
        return lookPrefs().getInt("shape", SHAPE_ROUND);
    }

    static void setCoverShape(int shape) {
        lookPrefs().edit().putInt("shape", shape).apply();
    }

    /** The player takes the color of the cover. */
    static boolean colorfulPlayer() {
        return lookPrefs().getBoolean("colorful", true);
    }

    static void setColorfulPlayer(boolean colorful) {
        lookPrefs().edit().putBoolean("colorful", colorful).apply();
    }

    /** The sea of the wave: in the accent color, in the color of the app with a little of the accent, or none. */
    static final int WAVE_BRIGHT = 0, WAVE_PALE = 1, WAVE_OFF = 2;

    static int waveLook() {
        return lookPrefs().getInt("wave", WAVE_BRIGHT);
    }

    static void setWaveLook(int look) {
        lookPrefs().edit().putInt("wave", look).apply();
    }

    /** What a player in the color of the cover has behind it, the color of a card without a cover. */
    static int backdropOf(@Nullable Bitmap cover) {
        if (cover == null || cover.isRecycled()) {
            return card();
        }
        final float[] hsv = new float[3];
        Color.colorToHSV(AndroidUtilities.getDominantColor(cover), hsv);
        if (isDark()) {
            hsv[1] = Math.min(hsv[1] * 1.2f, 0.75f);
            hsv[2] = Math.max(0.22f, Math.min(hsv[2], 0.42f));
        } else {
            hsv[1] = Math.min(hsv[1], 0.28f);
            hsv[2] = 0.94f;
        }
        return Color.HSVToColor(hsv);
    }

    /** The color of the cover goes over to the one of a card, where the buttons are. */
    static int[] backdropColors(int top) {
        return new int[]{top, ColorUtils.blendARGB(top, card(), 0.55f), card()};
    }

    /** Round corners of a square cover with the side of this many dp, in pixels. */
    static float coverRadius(float size) {
        switch (coverShape()) {
            case SHAPE_CIRCLE:
                return dp(size) / 2f;
            case SHAPE_SQUARE:
                return dp(Math.max(3, size * 0.03f));
            default:
                return dp(Math.max(10, Math.min(28, size * 0.22f)));
        }
    }

    public static void setSourceAvatar(BackupImageView view, int account, long dialogId, int size) {
        view.setRoundRadius(dp(size / 2f));
        view.getImageReceiver().setCurrentAccount(account);
        if (dialogId == 0) {
            view.setImage(null, null, likedAvatar(view.getContext(), dp(size / 2f)), null);
            return;
        }
        if (dialogId == MusicController.LOCAL_ID) {
            view.setImage(null, null, new PlaceholderDrawable(view.getContext(), new int[]{soft(), soft()}, bright(), R.drawable.musigram_phone, dp(size / 2f)), null);
            return;
        }
        final AvatarDrawable avatar = new AvatarDrawable();
        final TLObject peer = MessagesController.getInstance(account).getUserOrChat(dialogId);
        if (dialogId == UserConfig.getInstance(account).getClientUserId()) {
            avatar.setAvatarType(AvatarDrawable.AVATAR_TYPE_SAVED);
            avatar.setScaleSize(.8f);
            view.setImage(null, null, avatar, null);
            return;
        }
        avatar.setInfo(account, peer);
        view.setForUserOrChat(peer, avatar);
    }

    /* views */

    public static ImageView icon(Context context, int res, int color) {
        final ImageView view = new ImageView(context);
        view.setScaleType(ImageView.ScaleType.CENTER);
        view.setImageResource(res);
        tint(view, color);
        return view;
    }

    public static ImageView button(Context context, int res, int description, Runnable onClick) {
        final ImageView view = icon(context, res, text());
        view.setBackground(Theme.createSelectorDrawable(ripple(), 1));
        view.setContentDescription(getString(description));
        view.setOnClickListener(v -> onClick.run());
        return view;
    }

    /** While "next" or "previous" is held the track goes faster or slower, a tap still skips. */
    @SuppressLint("ClickableViewAccessibility")
    static void holdForSpeed(View view, boolean faster) {
        view.setOnLongClickListener(v -> {
            final float speed = MusicHoldSpeed.get();
            MediaController.getInstance().startHoldSpeed(faster ? speed : 1f / speed);
            return true;
        });
        view.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                MediaController.getInstance().stopHoldSpeed();
            }
            return false;
        });
    }

    /** The camera of Telegram on a gray circle: a corner of a picture that can be changed. */
    static ImageView cameraBadge(Context context, int size) {
        final ImageView view = icon(context, R.drawable.filled_premium_camera, 0xFFFFFFFF);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        final int padding = dp(size * 0.2f);
        view.setPadding(padding, padding, padding, padding);
        view.setBackground(Theme.createCircleDrawable(dp(size), 0xFF878787));
        return view;
    }

    public static void tint(ImageView view, int color) {
        view.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
    }

    /**
     * The glass of the bar with the tabs over one even color: for sheets and for what is scrolled with the list, where
     * there is nothing to see through.
     */
    static BlurredBackgroundDrawable evenGlass(View view, float radius, int under, MusicDock.Colors colors) {
        final GlassSourceColor source = new GlassSourceColor();
        source.setColor(under);
        final BlurredBackgroundDrawable glass = new BlurredBackgroundDrawableViewFactory(source).create(view, BlurredBackgroundProviderImpl.mainTabs(colors));
        glass.setHasPadding(false);
        glass.setRadius(dp(radius));
        view.setBackground(glass);
        return glass;
    }

    /** Buttons with a sign and a text side by side on one glass. */
    static void styleGlassButton(TextView view) {
        style(view, text(), Theme.createRadSelectorDrawable(ripple(), 23, 23));
    }

    /** A pill with an icon and a text. */
    public static TextView pill(Context context, int iconRes, CharSequence text, boolean primary, Runnable onClick) {
        final TextView view = label(context, 16, true);
        view.setText(text);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(16), 0, dp(16), 0);
        view.setTag(iconRes);
        stylePill(view, primary);
        view.setOnClickListener(v -> onClick.run());
        return view;
    }

    public static void stylePill(TextView view, boolean primary) {
        style(view, primary ? onButton() : accent(), Theme.createSimpleSelectorRoundRectDrawable(dp(25), primary ? button() : soft(), Theme.blendOver(primary ? button() : soft(), 0x26FFFFFF)));
    }

    private static void style(TextView view, int color, Drawable background) {
        view.setTextColor(color);
        view.setBackground(background);
        final int iconRes = view.getTag() instanceof Integer ? (Integer) view.getTag() : 0;
        if (iconRes != 0) {
            final Drawable icon = ContextCompat.getDrawable(view.getContext(), iconRes).mutate();
            icon.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
            icon.setBounds(0, 0, dp(20), dp(20));
            view.setCompoundDrawables(new InlineIcon(icon), null, null, null);
            view.setCompoundDrawablePadding(dp(8));
        }
    }

    /** A compound drawable that stands next to a centered text instead of the edge of the view. */
    private static class InlineIcon extends Drawable {
        private final Drawable icon;

        InlineIcon(Drawable icon) {
            this.icon = icon;
            setBounds(0, 0, dp(20), dp(20));
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            float shift = 0;
            if (getCallback() instanceof TextView) {
                final TextView view = (TextView) getCallback();
                if (view.getLayout() != null && view.getLayout().getLineCount() > 0) {
                    shift = (view.getWidth() - view.getCompoundPaddingLeft() - view.getCompoundPaddingRight() - view.getLayout().getLineWidth(0)) / 2f;
                }
            }
            canvas.save();
            canvas.translate(Math.max(0, shift), 0);
            icon.draw(canvas);
            canvas.restore();
        }

        @Override
        public int getIntrinsicWidth() {
            return dp(20);
        }

        @Override
        public int getIntrinsicHeight() {
            return dp(20);
        }

        @Override
        public void setAlpha(int alpha) {
            icon.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {}

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    public static boolean isCurrent(MessageObject track) {
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        return playing != null && playing.isMusic() && MediaController.isSameTrack(playing, track);
    }

    public static MessageObject playing() {
        final MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        return playing != null && playing.isMusic() ? playing : null;
    }

    public static boolean isRunning() {
        return playing() != null && !MediaController.getInstance().isMessagePaused();
    }

    /** Height of the panel over the bottom of a screen, without the inset of the system. */
    public static int dockHeight(boolean tabs, boolean tabsCollapsed) {
        return MusicDock.height(tabs && !tabsCollapsed);
    }

    static FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
    }

    public static boolean isOwnChannel(int account, long dialogId) {
        final TLRPC.Chat chat = dialogId < 0 ? MessagesController.getInstance(account).getChat(-dialogId) : null;
        return chat != null && chat.creator && ChatObject.isChannelAndNotMegaGroup(chat);
    }
}
