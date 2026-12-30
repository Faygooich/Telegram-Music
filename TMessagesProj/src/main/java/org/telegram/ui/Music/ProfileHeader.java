package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.formatString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.PeerColorActivity;
import org.telegram.ui.Stars.StarGiftPatterns;

/**
 * Musigram: the user on the third tab as Telegram shows them: the photo in full quality or the video in its place, the
 * status or the star of Premium after the name, the chosen color and pattern of the profile behind.
 */
@SuppressLint("ViewConstructor")
class ProfileHeader extends LinearLayout {

    private static final int AVATAR = 112;

    private final int account;
    private final BackupImageView avatar;
    private final TextView name, info;
    private final BadgeView badge;
    private final AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable pattern;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private MessagesController.PeerColor color;
    private int shaderColor1, shaderColor2, shaderWidth;
    private String shownPhoto;

    ProfileHeader(Context context, int account) {
        super(context);
        this.account = account;
        setWillNotDraw(false);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        pattern = new AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable(this, false, dp(20), AnimatedEmojiDrawable.CACHE_TYPE_ALERT_PREVIEW_STATIC);

        avatar = new BackupImageView(context);
        avatar.setRoundRadius(dp(AVATAR / 2f));
        addView(avatar, LayoutHelper.createLinear(AVATAR, AVATAR));

        final LinearLayout line = new LinearLayout(context);
        line.setGravity(Gravity.CENTER_VERTICAL);
        name = MusicUi.label(context, 22, true);
        name.setMaxWidth(AndroidUtilities.displaySize.x - dp(24 * 2 + 34));
        line.addView(name, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        badge = new BadgeView(context);
        line.addView(badge, LayoutHelper.createLinear(28, 28, 6, 0, 0, 0));
        addView(line, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 30, 0, 14, 0, 0));

        info = MusicUi.label(context, 15, false);
        info.setSingleLine(false);
        info.setGravity(Gravity.CENTER);
        info.setLineSpacing(dp(3), 1f);
        addView(info, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));
        setTopInset(0);
    }

    /** The color goes under the status bar. */
    void setTopInset(int top) {
        setPadding(dp(24), top + dp(26), dp(24), dp(22));
    }

    /** The profile has a color of its own: what is over it is white. */
    boolean isColored() {
        return color != null;
    }

    void update() {
        final TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
        if (user == null) {
            return;
        }
        final MessagesController controller = MessagesController.getInstance(account);
        final ImageLocation big = ImageLocation.getForUser(account, user, ImageLocation.TYPE_BIG);
        final ImageLocation small = ImageLocation.getForUser(account, user, ImageLocation.TYPE_SMALL);
        final ImageLocation video = ImageLocation.getForUser(account, user, ImageLocation.TYPE_VIDEO_BIG);
        final String key = user.id + "_" + (user.photo == null ? 0 : user.photo.photo_id) + "_" + (video != null);
        if (!key.equals(shownPhoto)) {
            shownPhoto = key;
            final AvatarDrawable placeholder = new AvatarDrawable(user);
            if (video != null) {
                avatar.getImageReceiver().setImage(video, ImageLoader.AUTOPLAY_FILTER, big, null, small, "50_50", placeholder, 0, null, user, 0);
            } else {
                // no filter: the photo as it is, 640 pixels wide, and not its thumb made bigger
                avatar.getImageReceiver().setImage(big, null, small, "50_50", placeholder, 0, null, user, 0);
            }
        }

        final boolean collectible = DialogObject.isEmojiStatusCollectible(user.emoji_status);
        color = collectible ? MessagesController.PeerColor.fromCollectible(user.emoji_status) : null;
        final int colorId = UserObject.getProfileColorId(user);
        if (color == null && colorId >= 0 && controller.profilePeerColors != null) {
            color = controller.profilePeerColors.getColor(colorId);
        }
        final long patternId = color == null ? 0 : collectible ? UserObject.getProfileEmojiId(user) : UserObject.getOnlyProfileEmojiId(user);
        if (patternId != 0) {
            pattern.set(patternId, false);
        } else {
            pattern.set((Drawable) null, false);
        }

        final Long status = UserObject.getEmojiStatusDocumentId(user);
        badge.set(status == null ? 0 : status, collectible, controller.isPremiumUser(user));
        name.setText(UserObject.getUserName(user));
        final int count = Math.max(0, MusicController.getInstance(account).getSource(0).count);
        final String username = UserObject.getPublicUsername(user);
        final String tracks = formatString(R.string.MusigramProfileInfo, formatPluralString("MusigramTracks", count));
        info.setText(username == null ? tracks : "@" + username + "\n" + tracks);
        updateColors();
    }

    void updateColors() {
        name.setTextColor(isColored() ? 0xFFFFFFFF : MusicUi.text());
        info.setTextColor(isColored() ? 0xCCFFFFFF : MusicUi.gray());
        if (color != null) {
            pattern.setColor(color.patternColor != 0 ? color.patternColor : PeerColorActivity.adaptProfileEmojiColor(color.getBgColor1(MusicUi.isDark())));
        }
        badge.updateColors();
        invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (color == null) {
            return;
        }
        final int color1 = color.getBgColor1(MusicUi.isDark()), color2 = color.getBgColor2(MusicUi.isDark());
        final float cy = avatar.getTop() + avatar.getHeight() / 2f;
        if (color1 != shaderColor1 || color2 != shaderColor2 || shaderWidth != getWidth()) {
            shaderColor1 = color1;
            shaderColor2 = color2;
            shaderWidth = getWidth();
            paint.setShader(new RadialGradient(0, 0, dp(190), new int[]{color2, color1}, null, Shader.TileMode.CLAMP));
        }
        rect.set(0, -dp(30), getWidth(), getHeight());
        canvas.save();
        canvas.translate(getWidth() / 2f, cy);
        rect.offset(-getWidth() / 2f, -cy);
        canvas.drawRoundRect(rect, dp(24), dp(24), paint);
        canvas.restore();
        rect.set(avatar.getLeft(), avatar.getTop(), avatar.getRight(), avatar.getBottom());
        StarGiftPatterns.drawProfileAnimatedPattern(canvas, pattern, getWidth(), cy * 2, 1f, rect, 1f);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        pattern.attach();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        pattern.detach();
    }

    /** The emoji status, or the star of Premium when there is none. */
    private class BadgeView extends View {
        private final AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable drawable;
        private final Drawable star;

        BadgeView(Context context) {
            super(context);
            drawable = new AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable(this, false, dp(26), AnimatedEmojiDrawable.CACHE_TYPE_EMOJI_STATUS);
            star = ContextCompat.getDrawable(context, R.drawable.msg_premium_liststar).mutate();
        }

        void set(long statusId, boolean collectible, boolean premium) {
            setVisibility(statusId != 0 || premium ? VISIBLE : GONE);
            if (statusId != 0) {
                drawable.set(statusId, false);
            } else {
                drawable.set(premium ? star : null, false);
            }
            drawable.setParticles(collectible, false);
        }

        void updateColors() {
            final int color = isColored() ? 0xFFFFFFFF : MusicUi.accent();
            star.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
            drawable.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            final int pad = (int) dpf2(1);
            drawable.setBounds(pad, pad, getWidth() - pad, getHeight() - pad);
            drawable.draw(canvas);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            drawable.attach();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            drawable.detach();
        }
    }
}
