package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/** Musigram: the queue, a sheet over the player: what played last, what plays now and what comes next. */
@SuppressLint("ViewConstructor")
class QueueSheet extends BottomSheet implements NotificationCenter.NotificationCenterDelegate {

    private static final int[] EVENTS = {
        NotificationCenter.messagePlayingDidStart, NotificationCenter.messagePlayingDidReset,
        NotificationCenter.messagePlayingPlayStateChanged, NotificationCenter.moreMusicDidLoad
    };

    private final BaseFragment fragment;
    private final Runnable beforeLeave;
    private final MusicListView list;

    /** @param beforeLeave closes the player when a menu opens another screen */
    QueueSheet(BaseFragment fragment, Runnable beforeLeave) {
        super(fragment.getParentActivity(), false);
        this.fragment = fragment;
        this.beforeLeave = beforeLeave;
        final Context context = getContext();
        fixNavigationBar(MusicUi.background());
        setBackgroundColor(MusicUi.background());

        final FrameLayout frame = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                // a sheet asks for "at most" this width, and the rows would shrink to their texts
                super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((int) (AndroidUtilities.displaySize.y * 0.82f), MeasureSpec.EXACTLY));
            }
        };
        list = new MusicListView(context, fragment.getCurrentAccount());
        list.setPadding(0, dp(22), 0, dp(16));
        frame.addView(list, MusicUi.fill());
        // the handle that says the sheet can be pulled down, on the background that hides the rows under it
        final View handle = new View(context) {
            private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                paint.setColor(MusicUi.line());
                canvas.drawRoundRect(getWidth() / 2f - dp(18), dp(8), getWidth() / 2f + dp(18), dp(12), dp(2), dp(2), paint);
            }
        };
        handle.setBackground(Theme.createRoundRectDrawable(dp(14), 0, MusicUi.background()));
        frame.addView(handle, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 20, Gravity.TOP));
        setCustomView(frame);

        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            for (int event : EVENTS) {
                NotificationCenter.getInstance(account).addObserver(this, event);
            }
        }
        update();
    }

    private void update() {
        final MediaController controller = MediaController.getInstance();
        final MessageObject playing = MusicUi.playing();
        if (playing == null) {
            return;
        }
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        final MessageObject previous = MusicController.getPreviousTrack();
        if (previous != null) {
            items.add(MusicListView.Item.header(1, getString(R.string.MusigramPlayedBefore)));
            items.add(item(1, previous, () -> controller.playAgain(previous)));
            items.add(MusicListView.Item.space(10));
        }
        final MusicListView.Item now = MusicListView.Item.header(2, getString(R.string.MusigramPlayingNow));
        now.highlighted = true;
        items.add(now);
        final MusicListView.Item current = item(2, playing, MusicController::togglePlayback);
        current.highlighted = true;
        items.add(current);
        items.add(MusicListView.Item.space(10));

        final ArrayList<MessageObject> upNext = controller.getUpNext();
        items.add(MusicListView.Item.header(3, getString(upNext.isEmpty() ? R.string.MusigramQueueEnd : R.string.MusigramUpNext)));
        for (MessageObject track : upNext) {
            items.add(item(3, track, () -> controller.playFromQueue(track)));
        }
        if (upNext.isEmpty()) {
            items.add(MusicListView.Item.space(8));
        }
        list.setItems(items);
    }

    private MusicListView.Item item(int group, MessageObject track, Runnable play) {
        return MusicListView.Item.track(group, track, play, () -> new TrackMenuSheet(fragment, track, () -> {
            dismiss();
            beforeLeave.run();
        }).show());
    }

    @Override
    public void didReceivedNotification(int id, int account, @NonNull Object... args) {
        if (id == NotificationCenter.messagePlayingPlayStateChanged) {
            list.updatePlaying();
        } else if (id == NotificationCenter.messagePlayingDidReset && MusicUi.playing() == null) {
            dismiss();
        } else {
            update();
        }
    }

    /** The sheet follows the list: pulled down at its top it closes. */
    @Override
    protected boolean canDismissWithSwipe() {
        return false;
    }

    @Override
    public void dismissInternal() {
        super.dismissInternal();
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            for (int event : EVENTS) {
                NotificationCenter.getInstance(account).removeObserver(this, event);
            }
        }
    }
}
