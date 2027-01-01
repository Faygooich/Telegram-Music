package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.MusicWave;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.ui.Components.glass.GlassTabView;
import org.telegram.ui.MainTabsLayout;

/**
 * Musigram: what floats over the bottom of a screen: a glass pill with the track that plays and, on the main screen, the
 * tab bar of Telegram under it. The content fades out behind them.
 */
@SuppressLint("ViewConstructor")
public class MusicDock extends FrameLayout {

    private static final int MARGIN = 8, TABS = 56, PLAYER = 54, MAX_WIDTH = 368;

    /** The glass and the tabs of Telegram in the colors of Musigram. */
    public static final class Colors implements Theme.ResourcesProvider {
        /** From 0 to 1: how much of the page of the wave is seen, the panel over it has its colors. */
        private float wave;
        private boolean onCard;

        /** For the glass of a sheet, that stands on the color of the cards. */
        static Colors ofCard() {
            final Colors colors = new Colors();
            colors.onCard = true;
            return colors;
        }

        /** For what stands on the page of the wave itself. */
        static Colors ofWave() {
            final Colors colors = new Colors();
            colors.wave = 1f;
            return colors;
        }

        private int mix(int color, int overWave) {
            return ColorUtils.blendARGB(color, overWave, wave);
        }

        @Override
        public int getColor(int key) {
            if (onCard && !MusicUi.isDark() && (key == Theme.key_glass_targetMainTabs || key == Theme.key_windowBackgroundWhite)) {
                return MusicUi.background(); // white glass is not seen on a white card
            }
            if (key == Theme.key_glass_tabSelected || key == Theme.key_glass_tabSelectedText) {
                return mix(MusicUi.accent(), WaveColors.get().tabOn);
            } else if (key == Theme.key_glass_tabUnselected) {
                return mix(MusicUi.text(), WaveColors.get().tab);
            } else if (key == Theme.key_glass_targetMainTabs) {
                return mix(MusicUi.dock() | 0xFF000000, WaveColors.get().glass);
            } else if (key == Theme.key_windowBackgroundWhite) {
                return mix(MusicUi.card(), WaveColors.get().glass);
            }
            return Theme.getColor(key);
        }

        @Override
        public boolean isDark() {
            return wave > 0.5f ? WaveColors.get().dark : MusicUi.isDark();
        }
    }

    private final Colors colors;
    private final int account;
    private final Runnable openPlayer;
    private final MiniPlayerView player;
    private final FrameLayout pill;
    private final MainTabsLayout tabsLayout;
    private final GlassTabView[] tabs;
    private BlurredBackgroundDrawable pillGlass, tabsGlass;
    private final Paint fade = new Paint();
    private int fadeColor, fadeHeight;
    private float tabsVisibility = 1f;
    private float startX, startY;
    private boolean pulling;

    /**
     * @param colors of the tabs
     * @param tabs null for a screen without the tab bar
     */
    public MusicDock(Context context, BaseFragment fragment, Runnable openPlayer, Colors colors, GlassTabView[] tabs) {
        super(context);
        this.colors = colors;
        this.account = fragment.getCurrentAccount();
        this.openPlayer = openPlayer;
        this.tabs = tabs;
        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);

        player = new MiniPlayerView(context, fragment, openPlayer);
        pill = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(MeasureSpec.getSize(widthMeasureSpec), dp(MAX_WIDTH + MARGIN * 2)), MeasureSpec.EXACTLY), heightMeasureSpec);
            }
        };
        pill.setPadding(dp(MARGIN), dp(MARGIN), dp(MARGIN), dp(MARGIN));
        pill.addView(player, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, PLAYER));
        addView(pill, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, PLAYER + MARGIN * 2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0, 0, tabs == null ? 0 : TABS + MARGIN));

        if (tabs != null) {
            tabsLayout = new MainTabsLayout(context, colors);
            tabsLayout.setClipChildren(false);
            final int padding = dp(MARGIN + 4);
            tabsLayout.setPadding(padding, padding, padding, padding);
            tabsLayout.setMaxWidth(dp(MAX_WIDTH + MARGIN * 2));
            tabsLayout.setMinTabsWidth(dp(MAX_WIDTH - 8));
            for (GlassTabView tab : tabs) {
                tabsLayout.addView(tab);
                tabsLayout.setViewVisible(tab, true, false);
            }
            addView(tabsLayout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, TABS + MARGIN * 2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        } else {
            tabsLayout = null;
        }
    }

    /** A swipe up from the player or from the space around it does the same as a tap. */
    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        return pull(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            return pulling;
        }
        pull(event);
        return true;
    }

    private boolean pull(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            startX = event.getX();
            startY = event.getY();
            // without the tabs the space under the player belongs to it too
            final float bottom = tabsLayout == null || tabsVisibility == 0f ? getHeight() : pill.getY() + pill.getHeight();
            pulling = pill.getVisibility() == VISIBLE && startY >= pill.getY() && startY <= bottom;
        } else if (action == MotionEvent.ACTION_MOVE && pulling) {
            final float up = startY - event.getY();
            if (up > dp(16) && up > Math.abs(event.getX() - startX)) {
                pulling = false;
                getParent().requestDisallowInterceptTouchEvent(true);
                openPlayer.run();
                return true;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            pulling = false;
        }
        return false;
    }

    public MainTabsLayout getTabsLayout() {
        return tabsLayout;
    }

    public void setGlass(BlurredBackgroundDrawableViewFactory factory) {
        pillGlass = glass(factory, pill, PLAYER / 2f);
        if (tabsLayout != null) {
            tabsGlass = glass(factory, tabsLayout, TABS / 2f);
        }
    }

    private BlurredBackgroundDrawable glass(BlurredBackgroundDrawableViewFactory factory, View view, float radius) {
        final BlurredBackgroundDrawable drawable = factory.create(view, BlurredBackgroundProviderImpl.mainTabs(colors));
        drawable.setRadius(dp(radius));
        drawable.setPadding(dp(MARGIN - 0.334f));
        view.setBackground(drawable);
        return drawable;
    }

    /** The space of the system bar under the pills. */
    public void setInset(int bottom) {
        setPadding(0, 0, 0, bottom);
    }

    /** 1 with the tabs, 0 with the player alone in their place. */
    public void setTabsVisibility(float visibility) {
        if (tabsLayout == null) {
            return;
        }
        tabsVisibility = visibility;
        tabsLayout.setAlpha(visibility);
        tabsLayout.setTranslationY((1f - visibility) * dp(TABS / 2f));
        tabsLayout.setVisibility(visibility == 0f ? GONE : VISIBLE);
        pill.setTranslationY((1f - visibility) * dp(TABS + MARGIN));
        invalidate();
    }

    private boolean isWavePlaying() {
        return MusicWave.getInstance(account).isPlaying();
    }

    /** The page of the wave is the player of the wave: the small one leaves it, and stays there for all other music. */
    public void setWave(float visible) {
        if (colors.wave == visible) {
            return;
        }
        colors.wave = visible;
        player.setWave(visible);
        update();
        updateTabColors();
    }

    public void update() {
        final boolean ofWave = isWavePlaying();
        final boolean playing = MusicUi.playing() != null && (colors.wave < 1f || !ofWave);
        pill.setAlpha(ofWave ? 1f - colors.wave : 1f);
        if (playing != (pill.getVisibility() == VISIBLE)) {
            pill.setVisibility(playing ? VISIBLE : GONE);
            invalidate();
        }
        player.update();
    }

    public void updateProgress() {
        player.updateProgress();
    }

    public void updateColors() {
        player.updateColors();
        updateTabColors();
    }

    private void updateTabColors() {
        if (pillGlass != null) {
            pillGlass.updateColors();
        }
        if (tabsGlass != null) {
            tabsGlass.updateColors();
        }
        if (tabs != null) {
            for (GlassTabView tab : tabs) {
                tab.updateColorsLottie();
            }
            tabsLayout.invalidate();
        }
        pill.invalidate();
        invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final boolean playing = pill.getVisibility() == VISIBLE;
        final float content = Math.max(tabsLayout == null ? 0 : dp(TABS + MARGIN) * tabsVisibility, playing ? dp(PLAYER + MARGIN) : 0);
        if (content == 0) {
            return;
        }
        if (colors.wave == 1f) {
            return; // nothing is scrolled there, and the sea has its own color at the bottom
        }
        final int height = getPaddingBottom() + dp(40);
        final int color = MusicUi.background();
        if (fadeColor != color || fadeHeight != height) {
            fadeColor = color;
            fadeHeight = height;
            fade.setShader(new LinearGradient(0, 0, 0, height, new int[]{ColorUtils.setAlphaComponent(color, 0), ColorUtils.setAlphaComponent(color, 0xD8)}, null, Shader.TileMode.CLAMP));
        }
        fade.setAlpha(Math.round(255 * (1f - colors.wave)));
        canvas.save();
        canvas.translate(0, getHeight() - height);
        canvas.drawRect(0, 0, getWidth(), height, fade);
        canvas.restore();
    }

    /** Over the page of the wave. */
    public static int waveHeight(int account) {
        return height(true) - (MusicWave.getInstance(account).isPlaying() ? dp(PLAYER + MARGIN) : 0);
    }

    /** Height of what stands over the bottom of a screen, without the inset of the system. */
    static int height(boolean tabs) {
        return (tabs ? dp(TABS + MARGIN) : 0) + (MusicUi.playing() != null ? dp(PLAYER + MARGIN) : 0);
    }
}
