package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.MusicJournal;
import org.telegram.messenger.MusicSimilar;
import org.telegram.messenger.MusicWave;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;

import java.util.ArrayList;

/** Musigram: the page of the wave. It is the player of the wave only: other music plays in the usual one. */
public class MusicWaveFragment extends MusicFragment {

    private static final int COVER = 290;
    /** Height of the screen under which everything but the cover gets smaller. */
    private static final int COMPACT_UNDER = 740;
    /** Milliseconds from the start page to the player and back. */
    private static final int TO_PLAYER = 1150, TO_START = 760;

    private static final int[] MODES = {MusicWave.USUAL, MusicWave.FAVORITE, MusicWave.FORGOTTEN, MusicWave.UNKNOWN};
    private static final int[] ABOUT = {R.string.MusigramWaveUsualAbout, R.string.MusigramWaveFavoriteAbout, R.string.MusigramWaveForgottenAbout, R.string.MusigramWaveUnknownAbout};

    /** The colors of the bar with the tabs: the page has the same glass. */
    private final MusicDock.Colors waveColors = MusicDock.Colors.ofWave();
    private WaveView sea;
    private LinearLayout page;
    private GlassTabs modes;
    private TrackSeekBar seek;
    private TrackExtras extras;
    private FrameLayout stage;
    private LyricsView lyrics;
    private boolean wordsShown;
    private ImageView more;
    private TextView name, why;
    private ImageView usual;
    /** The track whose heart was shown last, and how. */
    private MessageObject heartOf;
    private boolean heartOn;
    private int skips;
    private Drawable repeatGlass, repeatOn;
    private float coverScale = 1f;
    private BackupImageView cover;
    private ImageView queue, tune, dislike, previous, play, following, like, repeat;
    private TextView title, artist, next;
    private LinearLayout nextRow, controls;
    private boolean compact;
    private PillCover nextCover;
    private TrackActions actions;
    private MessageObject shown;
    /** Of the cover that is shown: the user may have chosen another one in the look of the app. */
    private int coverShape;
    private int dockHeight;
    private boolean resumed;
    private WaveStart start;
    /** From 0, the page before the music, to 1, the player. */
    private float time;
    private boolean playerShown;
    private ValueAnimator transition;
    /** The user chooses genres in the place of the modes, see {@link #pickGenres}. */
    private boolean picking;
    /** The wave asked for them: it has too little own music to start with. */
    private boolean pickAsked;
    /** From 0, the usual page, to 1, the genres. */
    private float pick;
    private ValueAnimator pickAnimator;
    /** Milliseconds from the modes to the genres and back. */
    private static final int TO_GENRES = 420;
    /** The page is not seen yet: it opens as it has to be. */
    private boolean opening;

    /** Name of a mode of the wave. */
    static String nameOf(int mode) {
        return getString(mode == MusicWave.FAVORITE ? R.string.MusigramWaveFavorite : mode == MusicWave.FORGOTTEN ? R.string.MusigramWaveForgotten
            : mode == MusicWave.UNKNOWN ? R.string.MusigramWaveUnknown : R.string.MusigramWaveUsual);
    }

    private MusicWave wave() {
        return MusicWave.getInstance(currentAccount);
    }

    /** The track of the wave, null when it does not play. */
    private MessageObject playing() {
        return wave().isPlaying() ? MusicUi.playing() : null;
    }

    @Override
    public boolean onFragmentCreate() {
        getNotificationCenter().addObserver(this, NotificationCenter.musicWaveChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.musicSleepTimerChanged);
        getNotificationCenter().addObserver(this, NotificationCenter.moreMusicDidLoad);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        getNotificationCenter().removeObserver(this, NotificationCenter.musicWaveChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.musicSleepTimerChanged);
        getNotificationCenter().removeObserver(this, NotificationCenter.moreMusicDidLoad);
        super.onFragmentDestroy();
    }

    @Override
    protected void createContent(Context context) {
        actions = new TrackActions(navigation(), BulletinFactory.of(navigation()));
        shown = null;
        listView.setVisibility(View.GONE);
        final WaveColors colors = WaveColors.get(); // the rest gets them in updateColors()
        sea = new WaveView(context, glassEngine::invalidate);
        root.addView(sea, 0, MusicUi.fill());

        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(18), 0, dp(4), 0);
        name = MusicUi.label(context, 24, true);
        name.setText(getString(R.string.MusigramWave));
        bar.addView(name, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 12, 0));
        usual = MusicUi.button(context, R.drawable.musigram_close, R.string.MusigramWaveFromOff, () -> wave().clearSeed());
        usual.setVisibility(View.GONE);
        bar.addView(usual, LayoutHelper.createLinear(48, 48));
        tune = MusicUi.button(context, R.drawable.musigram_tune, R.string.MusigramWaveTune, this::showTune);
        bar.addView(tune, LayoutHelper.createLinear(48, 48));
        more = MusicUi.button(context, R.drawable.musigram_more, R.string.MusigramTrackMenu, () -> withTrack(this::openTrackMenu));
        bar.addView(more, LayoutHelper.createLinear(48, 48));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        page = new LinearLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                setCompact(MeasureSpec.getSize(heightMeasureSpec) < dp(COMPACT_UNDER));
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        compact = false;
        page.setOrientation(LinearLayout.VERTICAL);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        root.addView(page, root.indexOfChild(header), MusicUi.fill());
        start = new WaveStart(context, sea, this::onStartButton);
        root.addView(start, root.indexOfChild(header), MusicUi.fill());
        time = pick = 0;
        playerShown = picking = false;
        // whatever moves the player moves the ends of the transition too
        page.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> setTime(time));

        final ArrayList<String> modeNames = new ArrayList<>();
        for (int mode : MODES) {
            modeNames.add(nameOf(mode));
        }
        modes = new GlassTabs(context);
        modes.setTabs(modeNames, null, index -> wave().setMode(MODES[index]));
        glass(modes, GlassTabs.HEIGHT / 2f);
        page.addView(modes, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, GlassTabs.HEIGHT, 12, 4, 12, 0));

        stage = new Square(context);
        stage.setClipChildren(false);
        cover = new BackupImageView(context);
        cover.setElevation(dp(18));
        cover.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Math.min(MusicUi.coverRadius(COVER), Math.min(view.getWidth(), view.getHeight()) / 2f));
            }
        });
        cover.setOnClickListener(v -> openPlayer());
        cover.getImageReceiver().setDelegate((receiver, set, thumb, memCache) -> updateBackdrop());
        stage.addView(cover);
        // the words take the place of the cover
        lyrics = new LyricsView(context, colors.text, colors.words);
        lyrics.setVisibility(View.GONE);
        wordsShown = false;
        final FrameLayout middle = new FrameLayout(context);
        middle.setClipChildren(false);
        middle.addView(stage, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        // the cover may go out of its bounds, this frame keeps the scrolled words inside, as in the other player
        final FrameLayout lyricsFrame = new FrameLayout(context);
        lyricsFrame.addView(lyrics, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        middle.addView(lyricsFrame, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP, 28, 0, 28, 0));
        page.addView(middle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f, 0, 10, 0, 10));

        title = MusicUi.label(context, 30, true);
        artist = MusicUi.label(context, 16, false);
        why = MusicUi.label(context, 13, false);
        for (TextView view : new TextView[]{title, artist, why}) {
            view.setGravity(Gravity.CENTER);
        }
        why.setCompoundDrawablePadding(dp(6));
        why.setPadding(dp(12), 0, dp(12), 0);
        page.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38, 20, 0, 20, 0));
        page.addView(artist, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 22, 20, 2, 20, 0));
        page.addView(why, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 28, Gravity.CENTER_HORIZONTAL, 20, 0, 20, 0));
        seek = new TrackSeekBar(context, colors.seek, colors.time);
        seek.setPadding(dp(28), 0, dp(28), 0);
        page.addView(seek, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 0, 2, 0, 0));

        controls = new LinearLayout(context);
        controls.setGravity(Gravity.CENTER);
        dislike = MusicUi.button(context, R.drawable.musigram_dislike, R.string.MusigramWaveOff, () -> {
            withTrack(actions::dislike);
        });
        previous = MusicUi.button(context, R.drawable.musigram_prev, R.string.MusigramPrevTrack, () -> MediaController.getInstance().playPreviousMessage());
        following = MusicUi.button(context, R.drawable.musigram_next, R.string.MusigramNextTrack, () -> MediaController.getInstance().playNextMessage());
        like = MusicUi.button(context, R.drawable.musigram_heart, R.string.MusigramAddToProfile, () -> withTrack(track -> {
            actions.tapHeart(track);
            updateLike();
        }));
        like.setOnLongClickListener(v -> {
            withTrack(actions::addToPlaylist);
            return true;
        });
        MusicUi.holdForSpeed(previous, false);
        MusicUi.holdForSpeed(following, true);
        for (ImageView view : new ImageView[]{dislike, previous, following, like}) {
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            final int padding = dp(view == previous || view == following ? 9 : 13);
            view.setPadding(padding, padding, padding, padding);
        }
        play = MusicUi.icon(context, R.drawable.musigram_play, colors.play);
        play.setScaleType(ImageView.ScaleType.FIT_CENTER);
        play.setPadding(dp(21), dp(21), dp(21), dp(21));
        play.setOnClickListener(v -> {
            if (playing() != null) {
                MusicController.togglePlayback();
            } else {
                startWave();
            }
        });
        ScaleStateListAnimator.apply(play);
        controls.addView(dislike, LayoutHelper.createLinear(50, 50));
        controls.addView(previous, LayoutHelper.createLinear(54, 54, 0f, 8, 0, 8, 0));
        controls.addView(play, LayoutHelper.createLinear(84, 84));
        controls.addView(following, LayoutHelper.createLinear(54, 54, 0f, 8, 0, 8, 0));
        controls.addView(like, LayoutHelper.createLinear(50, 50));
        controls.setClipChildren(false);
        page.addView(controls, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 84, 0, 8, 0, 14));

        final LinearLayout bottom = new LinearLayout(context);
        bottom.setClipChildren(false);
        nextRow = new LinearLayout(context);
        nextRow.setGravity(Gravity.CENTER_VERTICAL);
        glass(nextRow, 28);
        ScaleStateListAnimator.apply(nextRow, 0.06f, 1.2f);
        nextRow.setPadding(dp(8), 0, dp(18), 0);
        nextRow.setOnClickListener(v -> new QueueSheet(navigation(), () -> {}).show());
        nextCover = new PillCover(context, 40);
        nextRow.addView(nextCover, LayoutHelper.createLinear(40, 40));
        next = MusicUi.label(context, 15, false);
        nextRow.addView(next, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 12, 0, 12, 0));
        queue = MusicUi.icon(context, R.drawable.musigram_queue, colors.text);
        nextRow.addView(queue, LayoutHelper.createLinear(24, 24));
        bottom.addView(nextRow, LayoutHelper.createLinear(0, 56, 1f, 0, 0, 8, 0));
        repeat = MusicUi.button(context, R.drawable.musigram_repeat, R.string.MusigramRepeat, () -> {
            SharedConfig.setRepeatMode(SharedConfig.repeatMode == 2 ? 0 : 2);
            updateRepeat();
        });
        repeatGlass = glass(repeat, 28);
        ScaleStateListAnimator.apply(repeat, 0.06f, 1.2f);
        bottom.addView(repeat, LayoutHelper.createLinear(56, 56));
        page.addView(bottom, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56, 12, 0, 12, 0));

        extras = new TrackExtras(context, actions, colors.sign, colors.active, colors.ripple, this::toggleWords, this::onFileReady);
        glass(extras, 24);
        page.addView(extras, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 12, 8, 12, 0));
    }

    @Override
    protected MusicDock.Colors glassColors() {
        return waveColors;
    }

    private void toggleWords() {
        if (!wordsShown && shown == null) {
            return;
        }
        wordsShown = !wordsShown;
        MusicPlayerSheet.fade(stage, !wordsShown, 0.88f, 0);
        MusicPlayerSheet.fade(lyrics, wordsShown, 1f, dp(28));
        extras.setWords(wordsShown);
        if (wordsShown) {
            lyrics.set(shown);
            lyrics.reopen();
        }
    }

    /** On a low screen the rest gets smaller, so that there is a place for the cover. Called while the page is measured. */
    private void setCompact(boolean value) {
        if (compact == value || extras == null) {
            return;
        }
        compact = value;
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, value ? 23 : 30);
        title.getLayoutParams().height = dp(value ? 30 : 38);
        final int side = dp(value ? 64 : 84), padding = dp(value ? 16 : 21);
        play.setPadding(padding, padding, padding, padding);
        play.getLayoutParams().width = play.getLayoutParams().height = side;
        final LinearLayout.LayoutParams row = (LinearLayout.LayoutParams) controls.getLayoutParams();
        row.height = side;
        row.topMargin = dp(value ? 0 : 8);
        row.bottomMargin = dp(value ? 6 : 14);
        ((LinearLayout.LayoutParams) seek.getLayoutParams()).topMargin = dp(value ? 0 : 2);
        for (View view : new View[]{title, play, controls, seek}) {
            view.forceLayout();
        }
    }

    /** The whole file is here: it may have the words and a better cover. */
    private void onFileReady() {
        if (shown == null || lyrics == null) {
            return;
        }
        if (wordsShown) {
            lyrics.fileReady();
        }
        if (MusicCovers.find(shown, true) == null) {
            requestCover(shown);
        }
    }

    private void requestCover(MessageObject track) {
        MusicCovers.request(track, () -> {
            if (shown == track && cover != null) {
                MusicUi.setCover(cover, track, true, COVER);
            }
        });
    }

    /** The sea is what is seen through the glass. */
    @Override
    protected void setupGlass() {
        final WaveView sea = this.sea;
        getBaseSimpleGlass().setViews(root, (View) null, getResourceProvider());
        getBaseSimpleGlass().setCapture((canvas, position) -> sea.drawSea(canvas));
    }

    /* between the page before the music and the player */

    private void updateSea() {
        // before the music the button floats, so the sea moves too
        final boolean floats = SharedConfig.animationsEnabled() && (!playerShown || transition != null);
        sea.setRunning(resumed && (floats || playing() != null && MusicUi.isRunning()));
        start.invalidate();
    }

    private void showPlayer(boolean shown) {
        final boolean animated = resumed && !opening && page.getWidth() > 0 && SharedConfig.animationsEnabled();
        if (playerShown == shown && (animated || transition == null)) {
            return;
        }
        playerShown = shown;
        if (transition != null) {
            transition.cancel();
        }
        final float end = shown ? 1 : 0;
        if (!animated) {
            setTime(end);
            return;
        }
        final ValueAnimator animator = transition = ValueAnimator.ofFloat(time, end);
        animator.setDuration((long) (Math.abs(end - time) * (shown ? TO_PLAYER : TO_START)));
        animator.setInterpolator(new LinearInterpolator()); // each part has its own
        animator.addUpdateListener(animation -> {
            if (page != null) {
                setTime((float) animation.getAnimatedValue());
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (transition == animation) {
                    transition = null;
                    if (page != null) {
                        updateSea();
                    }
                }
            }
        });
        animator.start();
    }

    /**
     * The button comes out of the water and goes to its place in the player, a large wave takes the modes from the bottom,
     * and when it goes down, the cover and the rest come up from under it, the nearest to the button first.
     */
    private void setTime(float time) {
        this.time = time;
        if (page.getWidth() == 0) {
            return;
        }
        final int top = page.getPaddingTop(), bottom = page.getHeight() - page.getPaddingBottom() - dp(4) - modes.getHeight();
        start.setPick(pick);
        start.setSpace(page.getWidth(), top, bottom, bottom + modes.getHeight(), picking);
        final int playX = xOf(play) + play.getWidth() / 2;
        start.setEnd(playX, yOf(play) + play.getHeight() / 2f, play.getWidth() / 2f);
        start.setTime(time);
        play.setVisibility(time == 1 ? View.VISIBLE : View.INVISIBLE);

        // the modes go under the water at the bottom and come back over the cover
        final float sunk = WaveStart.smooth(WaveStart.part(time, 0, 0.26f)), back = ease(time, 0.5f, 0.86f);
        final boolean below = time < 0.38f;
        modes.setTranslationY(below ? bottom - modes.getTop() + dp(36) * sunk : -dp(18) * (1 - back));
        modes.setAlpha((below ? 1 - sunk : back) * (1 - pick));
        modes.setVisibility(pick == 1 ? View.INVISIBLE : View.VISIBLE);

        if (!wordsShown) {
            rise(stage, ease(time, 0.36f, 0.86f), WaveStart.part(time, 0.36f, 0.46f), 130, 0.6f);
        }
        rise(title, ease(time, 0.5f, 0.88f), ease(time, 0.5f, 0.8f), 44, 1);
        rise(artist, ease(time, 0.54f, 0.92f), ease(time, 0.54f, 0.84f), 44, 1);
        rise(why, ease(time, 0.56f, 0.93f), ease(time, 0.56f, 0.85f), 44, 1);
        rise(seek, ease(time, 0.58f, 0.94f), ease(time, 0.58f, 0.86f), 32, 1);
        for (ImageView view : new ImageView[]{previous, following, dislike, like}) {
            final float delay = view == previous || view == following ? 0 : 0.07f;
            final float out = ease(time, 0.6f + delay, 0.93f + delay);
            view.setTranslationX((playX - xOf(view) - view.getWidth() / 2f) * 0.7f * (1 - out));
            rise(view, 1, out, 0, 1);
            view.setScaleX(0.5f + 0.5f * out);
            view.setScaleY(0.5f + 0.5f * out);
        }
        final float row = ease(time, 0.64f, 0.96f), last = ease(time, 0.7f, 1);
        rise(nextRow, row, row, 48, 0);
        rise(repeat, row, row, 48, 0);
        rise(extras, last, last, 48, 1);
        // the button of the menu makes room for itself
        final float menu = ease(time, 0.6f, 0.9f);
        rise(more, 1, menu, 0, 1);
        tune.setTranslationX(more.getWidth() * (1 - menu));
        usual.setTranslationX(more.getWidth() * (1 - menu));
    }

    private static float ease(float time, float from, float to) {
        return CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(WaveStart.part(time, from, to));
    }

    /**
     * @param up from 0, under its place, to 1, in it
     * @param from distance in dp
     * @param scale at the start, 0 to leave it alone
     */
    private static void rise(View view, float up, float alpha, float from, float scale) {
        view.setVisibility(alpha > 0 ? View.VISIBLE : View.INVISIBLE);
        view.setAlpha(alpha);
        view.setTranslationY(dp(from) * (1 - up));
        if (scale > 0) {
            view.setScaleX(scale + (1 - scale) * up);
            view.setScaleY(scale + (1 - scale) * up);
        }
    }

    /** The place of a view of the page, without what moves it for a time. */
    private int xOf(View view) {
        int x = 0;
        for (View at = view; at != page; at = (View) at.getParent()) {
            x += at.getLeft();
        }
        return x;
    }

    private int yOf(View view) {
        int y = 0;
        for (View at = view; at != page; at = (View) at.getParent()) {
            y += at.getTop();
        }
        return y;
    }

    /* genres */

    /** @param asked by the wave, not by the user */
    private void pickGenres(boolean asked) {
        if (page == null || picking) {
            return;
        }
        if (wordsShown) {
            toggleWords();
            stage.animate().cancel(); // the cover goes away together with the player
        }
        final ArrayList<String> chosen = wave().getGenres();
        pickAsked = asked;
        start.setGenres(chosen == null ? new ArrayList<>() : chosen, asked, getString(asked ? R.string.MusigramWaveGenresSkip : R.string.MusigramWaveGenresCancel), () -> {
            endPick();
            if (asked) { // plays what there is and does not ask again
                wave().setGenres(new ArrayList<>());
                startWave();
            }
        });
        setPicking(true);
    }

    private void endPick() {
        if (picking) {
            start.endGenres();
            setPicking(false);
        }
    }

    /** The button of the start page. */
    private void onStartButton() {
        if (!picking) {
            startWave();
            return;
        }
        final ArrayList<String> genres = start.getGenres();
        if (pickAsked && genres.isEmpty()) {
            actions.say(R.raw.error, getString(R.string.MusigramWaveGenresNone));
            return;
        }
        endPick();
        wave().setGenres(genres);
        if (playing() == null) {
            startWave();
        } else if (!MusicUi.isRunning()) {
            MusicController.togglePlayback();
        }
    }

    private void setPicking(boolean value) {
        picking = value;
        if (pickAnimator != null) {
            pickAnimator.cancel();
        }
        final float end = value ? 1 : 0;
        if (resumed && SharedConfig.animationsEnabled()) {
            pickAnimator = ValueAnimator.ofFloat(pick, end);
            pickAnimator.addUpdateListener(animation -> {
                pick = (float) animation.getAnimatedValue();
                if (page != null) {
                    setTime(time);
                }
            });
            pickAnimator.setDuration(TO_GENRES);
            pickAnimator.setInterpolator(CubicBezierInterpolator.EASE_BOTH);
            pickAnimator.start();
        } else {
            pick = end;
            setTime(time);
        }
        updatePlayer();
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (picking) {
            if (invoked) {
                endPick(); // the wave will ask the next time
            }
            return false;
        }
        return super.onBackPressed(invoked);
    }

    private void showTune() {
        final MusicWave wave = wave();
        final boolean uncounted = wave.isUncounted();
        ItemOptions.makeOptions(navigation(), tune).setDrawScrim(false)
            .addIf(!picking, R.drawable.musigram_note, getString(R.string.MusigramWaveGenres), () -> pickGenres(false))
            .add(R.drawable.musigram_shuffle, getString(R.string.MusigramWaveShake), () -> {
                wave.shake();
                sea.stir();
                actions.say(R.raw.contact_check, getString(R.string.MusigramWaveShaken));
            })
            .add(uncounted ? R.drawable.musigram_wave : R.drawable.musigram_eye_off, getString(uncounted ? R.string.MusigramWaveCount : R.string.MusigramWaveUncount), () -> setUncounted(!uncounted))
            .add(R.drawable.musigram_dislike, getString(R.string.MusigramWaveHidden), () -> navigation().presentFragment(new MusicWaveHiddenFragment()))
            .setGravity(Gravity.RIGHT)
            .show();
    }

    private void setUncounted(boolean uncounted) {
        wave().setUncounted(uncounted);
        actions.say(R.raw.contact_check, getString(uncounted ? R.string.MusigramWaveUncountedInfo : R.string.MusigramWaveCounted));
    }

    /** Why this track plays, or that it is not counted. */
    private void updateWhy(MessageObject track) {
        final MusicWave.Seed seed = wave().getSeed();
        final boolean uncounted = wave().isUncounted();
        name.setText(seed == null ? getString(R.string.MusigramWave) : formatString(R.string.MusigramWaveFrom, seed.name));
        usual.setVisibility(seed == null ? View.GONE : View.VISIBLE);
        MusicUi.tint(tune, uncounted ? WaveColors.get().active : WaveColors.get().text);
        final String text = uncounted ? getString(R.string.MusigramWaveUncounted) : reasonOf(track, seed);
        if (text != null || track != null) { // the row goes away as it is
            why.setText(text);
        }
        final Drawable sign = uncounted ? why.getContext().getDrawable(R.drawable.musigram_close).mutate() : null;
        if (sign != null) {
            sign.setBounds(0, 0, dp(14), dp(14));
            sign.setColorFilter(new PorterDuffColorFilter(WaveColors.get().time, PorterDuff.Mode.SRC_IN));
        }
        why.setCompoundDrawables(null, null, sign, null);
        why.setContentDescription(uncounted ? getString(R.string.MusigramWaveCount) : null);
        why.setOnClickListener(uncounted ? v -> setUncounted(false) : null);
        why.setClickable(uncounted);
    }

    private String reasonOf(MessageObject track, MusicWave.Seed seed) {
        switch (MusicWave.reasonOf(track)) {
            case MusicWave.SEED:
                return seed == null ? null : formatString(R.string.MusigramWaveFrom, seed.name);
            case MusicWave.SIMILAR:
                return formatString(MusicSimilar.isStarter(track) ? R.string.MusigramWaveStarter : R.string.MusigramWaveSimilar, MusicUi.peerName(track.currentAccount, track.getDialogId()));
            case MusicWave.FORWARDED:
                return formatString(R.string.MusigramWaveForwarded, MusicUi.peerName(track.currentAccount, track.getDialogId()));
            case MusicWave.FRESH_POST:
                return getString(R.string.MusigramWaveWhyFresh);
            case MusicWave.FRESH:
                return getString(R.string.MusigramWaveWhyNew);
            case MusicWave.LONG_AGO:
                return getString(R.string.MusigramWaveWhyForgotten);
            case MusicWave.ARTIST:
                return getString(R.string.MusigramWaveWhyArtist);
            case MusicWave.SESSION:
                return getString(R.string.MusigramWaveWhySession);
            case MusicWave.HOURS:
                return getString(R.string.MusigramWaveWhyHours);
            case MusicWave.LIBRARY:
                return getString(R.string.MusigramWaveWhyLibrary);
            default:
                return null; // put there by the user
        }
    }

    private void startWave() {
        wave().toggle(() -> actions.say(R.raw.error, getString(wave().isOffline() ? R.string.MusigramWaveOffline : R.string.MusigramWaveNothing)), () -> pickGenres(true));
    }

    /** Keeps the cover square, in the middle and not too large. */
    private static class Square extends FrameLayout {
        Square(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            final int side = MeasureSpec.makeMeasureSpec(Math.min(dp(COVER), Math.min(getMeasuredWidth() - dp(40), getMeasuredHeight())), MeasureSpec.EXACTLY);
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).measure(side, side);
            }
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            for (int i = 0; i < getChildCount(); i++) {
                final View child = getChildAt(i);
                final int x = (getWidth() - child.getMeasuredWidth()) / 2, y = (getHeight() - child.getMeasuredHeight()) / 2;
                child.layout(x, y, x + child.getMeasuredWidth(), y + child.getMeasuredHeight());
            }
        }
    }

    private void withTrack(org.telegram.messenger.Utilities.Callback<MessageObject> action) {
        final MessageObject track = playing();
        if (track != null) {
            action.run(track);
        }
    }

    private void openPlayer() {
        if (playing() != null) {
            new MusicPlayerSheet(navigation()).show();
        }
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        return new ArrayList<>();
    }

    @Override
    protected void updateInsets() {
        super.updateInsets();
        if (page != null) {
            page.setPadding(0, insetTop + headerHeight(), 0, insetBottom + MusicDock.waveHeight(currentAccount) + dp(8));
        }
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        final WaveColors colors = WaveColors.get();
        root.setBackgroundColor(colors.bottom);
        header.setBackground(null);
        sea.setColors(colors);
        start.setColors(colors);
        modes.setColors(colors.tab, colors.tabOn, colors.tabSpot);
        for (TextView view : new TextView[]{name, title, next}) {
            view.setTextColor(colors.text);
        }
        why.setTextColor(colors.time);
        artist.setTextColor(colors.artist);
        for (ImageView view : new ImageView[]{usual, tune, more, dislike, previous, following, like}) {
            MusicUi.tint(view, colors.text);
            view.setBackground(Theme.createSelectorDrawable(colors.ripple, 1));
        }
        MusicUi.tint(tune, wave().isUncounted() ? colors.active : colors.text);
        MusicUi.tint(queue, colors.text);
        seek.setColors(colors.seek, colors.time);
        lyrics.setColors(colors.text, colors.words);
        MusicUi.tint(play, colors.play);
        play.setBackground(Theme.createSimpleSelectorCircleDrawable(dp(84), colors.button, colors.buttonPressed));
        repeatOn = Theme.createCircleDrawable(dp(56), colors.button);
        extras.setColors(colors.sign, colors.active, colors.ripple);
        if (colors.look == MusicUi.WAVE_BRIGHT) {
            extras.getDownload().setColors(colors.text, colors.onWhite, 0x40FFFFFF);
        }
        extras.getDownload().invalidate();
    }

    @Override
    protected void updatePlayer() {
        super.updatePlayer();
        if (root == null || page == null) {
            return;
        }
        final MusicWave wave = wave();
        final MessageObject track = playing();
        final boolean playing = track != null, running = playing && MusicUi.isRunning();
        final int dock = MusicDock.waveHeight(currentAccount);
        if (dockHeight != dock) {
            dockHeight = dock;
            updateInsets(); // the small player has come or gone
        }
        if (picking && pickAsked && playing) {
            endPick(); // the wave was started from another place
            return; // the end of the choice has updated all
        }
        showPlayer(playing && !picking);
        updateSea();
        updateWhy(track);
        play.setImageResource(running ? R.drawable.musigram_pause : R.drawable.musigram_play);
        play.setContentDescription(getString(running ? R.string.MusigramPause : R.string.MusigramPlay));
        play.setAlpha(wave.isStarting() ? 0.6f : 1f);
        for (ImageView view : new ImageView[]{dislike, previous, following, like}) {
            view.setEnabled(playing);
        }
        final int mode = wave.getMode();
        int selected = -1;
        for (int i = 0; i < MODES.length; i++) {
            if (MODES[i] == mode) {
                selected = i;
            }
        }
        modes.select(selected);
        sea.setWeather(picking ? 0 : Math.max(0, selected), wave.isStarting());
        if (picking) {
            start.setMode(getString(R.string.MusigramWaveGenresTitle), getString(R.string.MusigramWaveGenresAbout), false);
        } else {
            start.setMode(nameOf(mode), getString(wave.isStarting() ? R.string.MusigramWaveStarting : ABOUT[Math.max(0, selected)]), wave.isStarting());
        }
        if (playing) {
            seek.update(track);
        }
        final float scale = running || !playing ? 1f : MusicUi.PAUSED_SCALE;
        if (coverScale != scale) {
            coverScale = scale;
            MusicUi.animateScale(cover, scale);
        }
        if (track != null && (shown != track || coverShape != MusicUi.coverShape())) {
            title.setText(MusicUi.title(track));
            artist.setText(MusicUi.artist(track));
            coverShape = MusicUi.coverShape();
            cover.invalidateOutline();
            MusicUi.setCover(cover, track, true, COVER);
            cover.setContentDescription(MusicUi.title(track) + ", " + MusicUi.artist(track));
            requestCover(track);
        }
        if (shown != track) {
            if (shown != null && track != null && skips != MusicJournal.getSkips()) {
                sea.stir();
            }
            skips = MusicJournal.getSkips();
            shown = track;
            if (track != null) {
                extras.set(track);
            }
            if (wordsShown) {
                if (track == null) {
                    toggleWords();
                    stage.animate().cancel(); // the cover goes away together with the player
                    setTime(time);
                } else {
                    lyrics.set(track);
                }
            }
        }
        updateBackdrop();
        extras.updateTimer();
        updateLike();
        updateRepeat();
        updateNext();
    }

    /** Without the sea the page takes the color of the cover, as the usual player does. */
    private void updateBackdrop() {
        if (sea == null || cover == null) {
            return;
        }
        final boolean colorful = playing() != null && MusicUi.colorfulPlayer();
        sea.setBackdrop(MusicUi.backdropOf(colorful ? cover.getImageReceiver().getBitmap() : null));
    }

    private void updateLike() {
        final WaveColors colors = WaveColors.get();
        if (shown != null) {
            actions.showHeart(like, shown, colors.text);
            final boolean on = MusicController.getInstance(currentAccount).isInLikeTarget(shown);
            if (on && !heartOn && heartOf == shown) {
                sea.splash(xOf(like) + like.getWidth() / 2f);
            }
            heartOn = on;
            heartOf = shown;
        }
        if (shown == null || colors.look == MusicUi.WAVE_BRIGHT) { // the accent is not seen on the bright sea
            MusicUi.tint(like, colors.text);
        }
    }

    private void updateRepeat() {
        final boolean on = SharedConfig.repeatMode == 2;
        repeat.setSelected(on);
        MusicUi.tint(repeat, on ? WaveColors.get().onButton : WaveColors.get().text);
        final Drawable background = on ? repeatOn : repeatGlass;
        if (repeat.getBackground() != background) {
            repeat.setBackground(background);
            glassEngine.invalidate(); // what was under it is not kept while it is off
        }
    }

    private void updateNext() {
        if (shown == null) {
            return; // the row goes away as it is
        }
        final ArrayList<MessageObject> upNext = MediaController.getInstance().getUpNext();
        nextCover.setVisibility(upNext.isEmpty() ? View.GONE : View.VISIBLE);
        if (upNext.isEmpty()) {
            next.setText(getString(R.string.MusigramQueueEnd));
            return;
        }
        final SpannableStringBuilder text = new SpannableStringBuilder(getString(R.string.MusigramNext));
        text.setSpan(new ForegroundColorSpan(WaveColors.get().pale), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append(MusicUi.title(upNext.get(0)));
        next.setText(text);
        nextCover.set(upNext.get(0));
    }

    @Override
    protected void onLibraryUpdated() {
        if (page != null) {
            updateLike();
        }
    }

    @Override
    public void onResume() {
        resumed = true;
        opening = true; // what has changed meanwhile was not seen
        super.onResume();
        opening = false;
    }

    @Override
    public void onPause() {
        super.onPause();
        resumed = false;
        if (sea != null) {
            sea.setRunning(false);
        }
        if (transition != null) {
            transition.end();
        }
        if (pickAnimator != null) {
            pickAnimator.end();
        }
    }

    @Override
    public void clearViews() {
        super.clearViews();
        if (transition != null) {
            transition.cancel();
        }
        if (pickAnimator != null) {
            pickAnimator.cancel();
        }
        picking = false;
        start = null;
        coverScale = 1f;
        extras = null;
        lyrics = null;
        wordsShown = false;
        page = null;
        modes = null;
        seek = null;
        sea = null;
        cover = null;
        shown = null;
        heartOf = null;
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.musicSleepTimerChanged) {
            if (extras != null) {
                extras.updateTimer();
            }
            return;
        }
        if (id == NotificationCenter.messagePlayingProgressDidChanged && seek != null) {
            seek.update(playing());
            if (wordsShown) {
                lyrics.progress();
            }
        }
        super.didReceivedNotification(id, account, args);
    }

    @Override
    public boolean canParentTabsSlide(MotionEvent ev, boolean forward) {
        return forward;
    }

    @Override
    public boolean isLightStatusBar() {
        return !WaveColors.get().dark;
    }

    @Override
    public int getNavigationBarColor() {
        return WaveColors.get().bottom;
    }

    @Override
    public int getThemedColor(int key) {
        return key == Theme.key_windowBackgroundGray ? WaveColors.get().bottom : super.getThemedColor(key);
    }
}
