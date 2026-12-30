package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Musigram: the words in the player, in the place of the cover. Lines with times follow the song, and a tap on one goes
 * there.
 */
@SuppressLint("ViewConstructor")
class LyricsView extends ScrollView {

    /** After a finger the list stays where it was left for this long. */
    private static final long HOLD = 4000;

    private final LinearLayout column;
    private final ArrayList<TextView> views = new ArrayList<>();
    private List<LyricsText.Line> lines;
    private MessageObject track;
    private MusicLyrics.Result result;
    private int current = -1, token;
    private long touched;
    private boolean follow;

    LyricsView(Context context) {
        super(context);
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(0, dp(20), 0, dp(20));
        addView(column, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        setVerticalScrollBarEnabled(false);
        setVerticalFadingEdgeEnabled(true);
        setFadingEdgeLength(dp(48));
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    void set(MessageObject track) {
        if (this.track == track) {
            return;
        }
        this.track = track;
        load();
    }

    /** The whole file came: its tags may have the words that were missing. */
    void fileReady() {
        if (track != null && result != null && !result.loading && (result.isEmpty() || result.lines == null && !result.fromFile)) {
            load();
        }
    }

    private void load() {
        final int asked = ++token;
        result = null;
        message(getString(R.string.MusigramLyricsLoading));
        MusicLyrics.load(track, answer -> {
            if (asked == token) {
                show(answer);
            }
        });
    }

    private void message(String text) {
        lines = null;
        views.clear();
        column.removeAllViews();
        add(text, 17, MusicUi.gray()).setGravity(Gravity.CENTER);
        scrollTo(0, 0);
    }

    private TextView add(String text, int size, int color) {
        final TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        view.setTextColor(color);
        view.setLineSpacing(dp(4), 1f);
        column.addView(view, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return view;
    }

    private void show(MusicLyrics.Result answer) {
        final boolean same = result != null && answer.plain != null && answer.plain.equals(result.plain);
        result = answer;
        if (same) {
            return;
        }
        if (answer.isEmpty()) {
            if (answer.failed) {
                message(getString(R.string.MusigramLyricsFailed));
                column.getChildAt(0).setOnClickListener(v -> load());
            } else {
                message(getString(answer.instrumental ? R.string.MusigramLyricsInstrumental : R.string.MusigramLyricsNone));
            }
            return;
        }
        views.clear();
        column.removeAllViews();
        lines = answer.lines;
        current = -1;
        touched = 0;
        if (lines == null) {
            add(answer.plain, 18, MusicUi.text());
        } else {
            for (LyricsText.Line line : lines) {
                final TextView view = add(line.text.isEmpty() ? "♪" : line.text, 22, MusicUi.gray());
                view.setTypeface(AndroidUtilities.bold());
                view.setPadding(0, dp(7), 0, dp(7));
                view.setOnClickListener(v -> seek(line.time));
                views.add(view);
            }
        }
        final TextView source = add(getString(answer.fromFile ? R.string.MusigramLyricsFromFile : R.string.MusigramLyricsFromLrclib), 13, MusicUi.gray());
        source.setPadding(0, dp(18), 0, 0);
        scrollTo(0, 0);
        follow = true;
        progress();
    }

    private void seek(long time) {
        final MessageObject playing = MusicUi.playing();
        if (playing != track || playing == null) {
            return;
        }
        final long duration = playing.audioDurationMs > 0 ? playing.audioDurationMs : (long) (playing.getDuration() * 1000);
        if (duration <= 0 || time >= duration) {
            return;
        }
        touched = 0;
        MediaController.getInstance().seekToProgress(playing, time / (float) duration);
    }

    /** Marks the line that is sung now and keeps it in sight. */
    void progress() {
        final MessageObject playing = MusicUi.playing();
        if (lines == null || playing == null || playing != track || getHeight() == 0) {
            return;
        }
        // the position may not be known yet right after the start
        final long position = playing.audioPositionMs > 0 ? playing.audioPositionMs : (long) (playing.audioProgress * playing.getDuration() * 1000);
        final int line = LyricsText.lineAt(lines, position);
        if (line == current && !follow) {
            return;
        }
        if (current >= 0) {
            views.get(current).setTextColor(MusicUi.gray());
        }
        current = line;
        if (line >= 0) {
            views.get(line).setTextColor(MusicUi.text());
        }
        if (SystemClock.elapsedRealtime() - touched > HOLD) {
            final View view = views.get(Math.max(0, line));
            smoothScrollTo(0, Math.max(0, view.getTop() + view.getHeight() / 2 - getHeight() / 3));
            follow = false;
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (follow) {
            post(this::progress);
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        touched = SystemClock.elapsedRealtime();
        return super.dispatchTouchEvent(event);
    }
}
