package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicAlbums;
import org.telegram.messenger.MusicController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RadialProgressView;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.blur3.capture.IBlur3Capture;
import org.telegram.ui.Components.blur3.capture.IBlur3Hash;

import java.util.ArrayList;

/** Musigram: a list of rows of different kinds; the rows of one group stand on a common rounded card. */
@SuppressLint("ViewConstructor")
class MusicListView extends RecyclerListView {

    static final int TRACK = 0, SOURCE = 1, HEADER = 2, MIX = 3, CHIPS = 4, SETTING = 5, TEXT = 6, SPACE = 7, LOADING = 8, CUSTOM = 9, ARCHIVE = 10, FILLER = 11, ALBUM = 12, NOTE = 13;

    /** A long press on a row, with the place of the finger in it. */
    interface Hold {
        void run(View row, float x, float y);
    }

    static class Item {
        final int type;
        /** Rows with the same number next to each other share a card; 0 is no card. */
        final int group;
        Object object;
        CharSequence text, value;
        int icon;
        boolean red;
        /** Stands out among the others: its card has the soft color of the accent. */
        boolean highlighted;
        /** A track or a place that is being chosen: whether it has a tick. Null for the usual ones. */
        Boolean checked;
        Runnable click, second;
        Hold hold;
        ArrayList<String> chips;
        org.telegram.messenger.Utilities.Callback<String> onChip;

        private Item(int type, int group) {
            this.type = type;
            this.group = group;
        }

        static Item track(int group, MessageObject track, Runnable play, Runnable menu) {
            final Item item = new Item(TRACK, group);
            item.object = track;
            item.click = play;
            item.second = menu;
            return item;
        }

        static Item source(int group, MusicController.Source source, Runnable open) {
            final Item item = new Item(SOURCE, group);
            item.object = source;
            item.click = open;
            return item;
        }

        /** @param menu opens on a long press */
        static Item source(int group, MusicController.Source source, Runnable open, Hold menu) {
            final Item item = source(group, source, open);
            item.hold = menu;
            return item;
        }

        /** @param menu opens on a long press */
        static Item album(int group, MusicAlbums.Album album, Runnable open, Hold menu) {
            final Item item = new Item(ALBUM, group);
            item.object = album;
            item.click = open;
            item.hold = menu;
            return item;
        }

        /** The first row only: it stays out of sight until the list is pulled. Such a list ends with a {@link #filler}. */
        static Item archive(ArrayList<MusicController.Source> sources, Runnable open) {
            final Item item = new Item(ARCHIVE, 0);
            item.object = sources;
            item.click = open;
            return item;
        }

        /** Takes the room a short list leaves, for the row over it to have where to hide. */
        static Item filler() {
            return new Item(FILLER, 0);
        }

        static Item header(int group, CharSequence text) {
            final Item item = new Item(HEADER, group);
            item.text = text;
            return item;
        }

        /** @param key what {@link MusicController#isPlayingFrom} knows the shuffled folder by */
        static Item mix(String key, CharSequence title, CharSequence subtitle, Runnable click) {
            final Item item = new Item(MIX, 0);
            item.object = key;
            item.text = title;
            item.value = subtitle;
            item.click = click;
            return item;
        }

        static Item chips(ArrayList<String> chips, org.telegram.messenger.Utilities.Callback<String> onChip) {
            final Item item = new Item(CHIPS, 0);
            item.chips = chips;
            item.onChip = onChip;
            return item;
        }

        static Item setting(int group, int icon, CharSequence text, CharSequence value, Runnable click) {
            final Item item = new Item(SETTING, group);
            item.icon = icon;
            item.text = text;
            item.value = value;
            item.click = click;
            return item;
        }

        static Item text(CharSequence text) {
            final Item item = new Item(TEXT, 0);
            item.text = text;
            return item;
        }

        /** A short explanation right under the card that it is about. */
        static Item note(CharSequence text) {
            final Item item = new Item(NOTE, 0);
            item.text = text;
            return item;
        }

        static Item space(int heightDp) {
            final Item item = new Item(SPACE, 0);
            item.icon = heightDp;
            return item;
        }

        static Item loading() {
            return new Item(LOADING, 0);
        }

        static Item custom(int group, View view) {
            final Item item = new Item(CUSTOM, group);
            item.object = view;
            return item;
        }
    }

    private final int account;
    private final ArrayList<Item> items = new ArrayList<>();
    private final ListAdapter adapter = new ListAdapter();
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path(), highlight = new Path();
    private int cardColor;
    final LinearLayoutManager layoutManager;

    /* the archive over the list */

    private final ArchivePull pull;

    private boolean hasArchive() {
        return !items.isEmpty() && items.get(0).type == ARCHIVE;
    }

    /** Goes to the first row; the hidden archive over it stays hidden. */
    void toTop(boolean smooth) {
        final int position = hasArchive() && pull.isHidden() ? 1 : 0;
        if (smooth) {
            smoothScrollToPosition(position);
        } else {
            stopScroll();
            layoutManager.scrollToPositionWithOffset(position, 0);
        }
    }

    /** Heights of the rows a list with the archive has. */
    int heightAt(int position) {
        final Item item = itemAt(position);
        if (item == null) {
            return 0;
        }
        switch (item.type) {
            case ARCHIVE:
            case SOURCE:
                return dp(70);
            case MIX:
                return dp(74);
            case LOADING:
                return dp(68);
            case SPACE:
                return dp(item.icon);
            case TEXT:
                return dp(96);
            default:
                return 0;
        }
    }

    private class FillerView extends View {
        FillerView(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int left = MusicListView.this.getMeasuredHeight() - MusicListView.this.getPaddingTop() - MusicListView.this.getPaddingBottom();
            for (int i = 1; i < items.size() && left > 0; i++) {
                left -= heightAt(i);
            }
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), Math.max(0, left));
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof FillerView) {
                getChildAt(i).forceLayout(); // the room depends on the paddings of the list
            }
        }
        super.onLayout(changed, l, t, r, b);
        startCollapse();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final boolean result = super.onTouchEvent(event);
        if (hasArchive() && (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL)) {
            pull.onReleased();
        }
        return result;
    }

    /* swiping the rows away */

    interface Swipe {
        /** One of the actions of {@link SwipeReveal}, or -1 for a row that stays. */
        int actionOf(Item item);
        void onSwiped(Item item, int action);
    }

    private Swipe swipe;
    private ItemTouchHelper swipeHelper;
    private final java.util.IdentityHashMap<View, SwipeReveal> reveals = new java.util.IdentityHashMap<>();
    private int collapseTop = -1, collapseHeight;
    private ValueAnimator collapse;

    /** Rows go away to the left, as the chats of Telegram do. */
    void setSwipe(Swipe swipe) {
        this.swipe = swipe;
        addOnItemTouchListener(new CaughtSwipe()); // before the helper, which is always the later one
        swipeHelper = new ItemTouchHelper(new ItemTouchHelper.Callback() {
            @Override
            public int getMovementFlags(@NonNull RecyclerView recyclerView, @NonNull ViewHolder holder) {
                return makeMovementFlags(0, dragged == null && actionAt(holder.getAdapterPosition()) >= 0 ? ItemTouchHelper.LEFT : 0);
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return false;
            }

            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull ViewHolder holder, @NonNull ViewHolder target) {
                return false;
            }

            @Override
            public void onSwiped(@NonNull ViewHolder holder, int direction) {
                final int position = holder.getAdapterPosition();
                final Item item = itemAt(position);
                final int action = actionAt(position);
                final int top = holder.itemView.getTop();
                // lets the row go: its view is to be used for another one
                swipeHelper.attachToRecyclerView(null);
                swipeHelper.attachToRecyclerView(MusicListView.this);
                if (action < 0) {
                    return;
                }
                collapseTop = top;
                collapseHeight = holder.itemView.getHeight();
                if (item.type == ARCHIVE) {
                    pull.hide();
                    toTop(false);
                }
                swipe.onSwiped(item, action);
            }

            /** Only moves the row. The usual one also lifts it, and a lifted view is drawn past the clip of its card. */
            @Override
            public void onChildDraw(@NonNull Canvas canvas, @NonNull RecyclerView recyclerView, @NonNull ViewHolder holder, float dX, float dY, int actionState, boolean isCurrentlyActive) {
                holder.itemView.setTranslationX(dX);
                holder.itemView.setTranslationY(dY);
            }

            @Override
            public float getSwipeThreshold(@NonNull ViewHolder holder) {
                return SwipeReveal.THRESHOLD;
            }

            @Override
            public float getSwipeEscapeVelocity(float defaultValue) {
                return 3500;
            }

            @Override
            public float getSwipeVelocityThreshold(float defaultValue) {
                return Float.MAX_VALUE;
            }
        });
        swipeHelper.attachToRecyclerView(this);
    }

    private int actionAt(int position) {
        final Item item = itemAt(position);
        return swipe == null || item == null ? -1 : swipe.actionOf(item);
    }

    /** Whether the row under the finger goes away when it is swiped. */
    boolean canSwipeAt(float x, float y) {
        final View child = findChildViewUnder(x, y);
        if (child == null) {
            return false;
        }
        final int position = getChildAdapterPosition(child);
        // the rows have no positions between an update of the list and its layout: told by the look then
        return position == NO_POSITION ? child instanceof SourceCell || child instanceof ArchiveCell : actionAt(position) >= 0;
    }

    /**
     * A finger that stops a moving list drags it at once, and rows are not swiped while the list is dragged. When such a
     * finger goes to the left, the list is let go, and the row can be taken.
     */
    private class CaughtSwipe implements OnItemTouchListener {
        private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private float startX, startY;
        private boolean caught;

        @Override
        public boolean onInterceptTouchEvent(@NonNull RecyclerView view, @NonNull MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                startX = event.getX();
                startY = event.getY();
                caught = getScrollState() == SCROLL_STATE_SETTLING && canSwipeAt(startX, startY);
            } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE && caught) {
                final float dx = event.getX() - startX, dy = Math.abs(event.getY() - startY);
                if (Math.abs(dx) > slop || dy > slop) {
                    caught = false;
                    if (-dx > dy) {
                        stopScroll();
                    }
                }
            }
            return false;
        }

        @Override
        public void onTouchEvent(@NonNull RecyclerView view, @NonNull MotionEvent event) {}

        @Override
        public void onRequestDisallowInterceptTouchEvent(boolean disallow) {}
    }

    /** The rows under the one that went away close up. */
    private void startCollapse() {
        if (collapseTop < 0) {
            return;
        }
        final int top = collapseTop, height = collapseHeight;
        collapseTop = -1;
        if (collapse != null) {
            collapse.cancel();
        }
        final ArrayList<View> moved = new ArrayList<>();
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i).getTop() >= top) {
                moved.add(getChildAt(i));
                getChildAt(i).setTranslationY(height);
            }
        }
        collapse = ValueAnimator.ofFloat(height, 0);
        collapse.addUpdateListener(animation -> {
            for (View view : moved) {
                view.setTranslationY((float) animation.getAnimatedValue());
            }
            invalidate();
        });
        collapse.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                for (View view : moved) {
                    view.setTranslationY(0);
                }
                invalidate();
            }
        });
        collapse.setDuration(220);
        collapse.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        collapse.start();
    }

    private void drawSwiped(Canvas canvas, View child, int position, long drawingTime) {
        final int group = groupAt(position);
        final float shift = child.getTranslationX();
        SwipeReveal reveal = reveals.get(child);
        if (reveal == null) {
            final int action = actionAt(position);
            if (action < 0) {
                super.drawChild(canvas, child, drawingTime);
                return;
            }
            reveal = new SwipeReveal(this, action, LocaleController.getString(action == SwipeReveal.HIDE ? R.string.MusigramArchiveHide : action == SwipeReveal.ARCHIVE ? R.string.MusigramToArchive : R.string.MusigramUnarchive));
            reveals.put(child, reveal);
        }
        canvas.save();
        final float top = child.getTop() + child.getTranslationY(), bottom = child.getBottom() + child.getTranslationY();
        canvas.clipRect(child.getLeft(), top, child.getRight(), bottom);
        if (group != 0) {
            path.rewind();
            rect.set(child.getLeft(), top - (groupAt(position - 1) == group ? dp(40) : 0), child.getRight(), bottom + (groupAt(position + 1) == group ? dp(40) : 0));
            path.addRoundRect(rect, dp(20), dp(20), Path.Direction.CW);
            canvas.clipPath(path);
        }
        rect.set(child.getLeft(), top, child.getRight(), bottom);
        reveal.draw(canvas, rect, shift);
        rect.offset(shift, 0);
        cardPaint.setColor(group == 0 ? MusicUi.background() : cardColor != 0 ? cardColor : MusicUi.card());
        final float radius = Math.min(dp(8), -shift / 2f);
        canvas.drawRoundRect(rect, radius, radius, cardPaint);
        super.drawChild(canvas, child, drawingTime);
        canvas.restore();
    }

    /* moving the rows */

    interface Reorder {
        /** Whether the row can be moved, and others can be put to its place. */
        default boolean canMove(Item item) {
            return item.type == TRACK;
        }
        /** A row went from one position of the list to another. */
        void onMoved(int from, int to);
        /** The finger let the row go. */
        void onDropped();
    }

    private ItemTouchHelper touchHelper;
    private Reorder reorder;
    private View dragged;

    /** A long press on a track lifts it, and it can be put to another place. Other rows are lifted by {@link #liftOnMove}. */
    void setReorder(Reorder reorder) {
        this.reorder = reorder;
        final DefaultItemAnimator animator = new DefaultItemAnimator();
        animator.setSupportsChangeAnimations(false);
        animator.setMoveDuration(180);
        setItemAnimator(animator);
        touchHelper = new ItemTouchHelper(new ItemTouchHelper.Callback() {
            @Override
            public int getMovementFlags(@NonNull RecyclerView recyclerView, @NonNull ViewHolder holder) {
                final Item item = itemAt(holder.getAdapterPosition());
                return item != null && reorder.canMove(item) ? makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) : 0;
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return false; // the rows hear the long press themselves
            }

            @Override
            public boolean isItemViewSwipeEnabled() {
                return false;
            }

            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull ViewHolder holder, @NonNull ViewHolder target) {
                final int from = holder.getAdapterPosition(), to = target.getAdapterPosition();
                final Item moved = itemAt(from), other = itemAt(to);
                if (moved == null || other == null || !reorder.canMove(other) || moved.group != other.group) {
                    return false;
                }
                items.remove(from);
                items.add(to, moved);
                adapter.notifyItemMoved(from, to);
                reorder.onMoved(from, to);
                return true;
            }

            @Override
            public void onSwiped(@NonNull ViewHolder holder, int direction) {}

            @Override
            public void onSelectedChanged(ViewHolder holder, int actionState) {
                super.onSelectedChanged(holder, actionState);
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && holder != null) {
                    dragged = holder.itemView;
                    dragged.setBackground(Theme.createRoundRectDrawable(dp(16), Theme.blendOver(MusicUi.card(), MusicUi.ripple())));
                }
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView, @NonNull ViewHolder holder) {
                super.clearView(recyclerView, holder);
                if (dragged == null) {
                    return;
                }
                dragged.setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
                dragged = null;
                reorder.onDropped();
            }
        });
        touchHelper.attachToRecyclerView(this);
    }

    boolean isDragging() {
        return dragged != null;
    }

    ArrayList<Item> getItems() {
        return items;
    }

    private View held;
    private Runnable onLift;
    private float touchX, touchY, heldX, heldY;

    /** After a long press that opened a menu: the row is lifted once the finger moves on. */
    void liftOnMove(View cell, Runnable onLift) {
        held = cell;
        this.onLift = onLift;
        heldX = touchX;
        heldY = touchY;
        requestDisallowInterceptTouchEvent(true);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        final int action = event.getActionMasked();
        touchX = event.getX();
        touchY = event.getY();
        if (action != MotionEvent.ACTION_MOVE) {
            held = null;
        } else if (held != null) {
            if (Math.hypot(touchX - heldX, touchY - heldY) <= ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                return true;
            }
            final View cell = held;
            held = null;
            onLift.run();
            // the menu follows the finger over the row too, and would take it back from the list
            cell.setOnTouchListener(null);
            requestDisallowInterceptTouchEvent(false); // the list takes the finger from the row
            lift(cell);
        }
        return super.dispatchTouchEvent(event);
    }

    private void lift(View cell) {
        final ViewHolder holder = findContainingViewHolder(cell);
        if (touchHelper != null && holder != null && dragged == null) {
            cell.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            touchHelper.startDrag(holder);
        }
    }

    MusicListView(Context context, int account) {
        super(context);
        this.account = account;
        setLayoutManager(layoutManager = new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false) {
            @Override
            public int scrollVerticallyBy(int dy, Recycler recycler, State state) {
                if (!hasArchive()) {
                    return super.scrollVerticallyBy(dy, recycler, state);
                }
                final int used = super.scrollVerticallyBy(pull.limit(dy), recycler, state);
                pull.onScrolled(used);
                return used;
            }
        });
        pull = new ArchivePull(this);
        setItemAnimator(null);
        setClipToPadding(false);
        setVerticalScrollBarEnabled(false);
        setAdapter(adapter);
        addItemDecoration(new CardsDecoration());
    }

    /** For a list that does not stand on the background of the app. */
    void setCardColor(int color) {
        cardColor = color;
    }

    /** The rows have several targets each and handle touches themselves. */
    @Override
    protected boolean allowSelectChildAtPosition(float x, float y) {
        return false;
    }

    private Item itemAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position) : null;
    }

    private boolean highlightedAt(int position) {
        final Item item = itemAt(position);
        return item != null && item.highlighted;
    }

    private int groupAt(int position) {
        final Item item = itemAt(position);
        return item == null ? 0 : item.group;
    }

    /** Cards are drawn under the rows, and the rows are clipped to them. */
    private void drawCards(Canvas canvas) {
        path.rewind();
        highlight.rewind();
        final int count = getChildCount();
        for (int i = 0; i < count; i++) {
            final int position = getChildAdapterPosition(getChildAt(i));
            final int group = groupAt(position);
            if (group == 0) {
                continue;
            }
            final View first = getChildAt(i);
            View last = first;
            int lastPosition = position;
            while (i + 1 < count && groupAt(getChildAdapterPosition(getChildAt(i + 1))) == group) {
                last = getChildAt(++i);
                lastPosition = getChildAdapterPosition(last);
            }
            final float top = first.getTop() + (first == dragged ? 0 : first.getTranslationY()) - (groupAt(position - 1) == group ? dp(40) : 0);
            final float bottom = last.getBottom() + (last == dragged ? 0 : last.getTranslationY()) + (groupAt(lastPosition + 1) == group ? dp(40) : 0);
            rect.set(first.getLeft(), top, first.getRight(), bottom);
            (highlightedAt(position) ? highlight : path).addRoundRect(rect, dp(20), dp(20), Path.Direction.CW);
        }
        cardPaint.setColor(cardColor != 0 ? cardColor : MusicUi.card());
        canvas.drawPath(path, cardPaint);
        cardPaint.setColor(MusicUi.soft());
        canvas.drawPath(highlight, cardPaint);
    }

    /** The cards; the glass over the list sees them too. */
    private class CardsDecoration extends ItemDecoration implements IBlur3Capture {
        @Override
        public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull State state) {
            final Item item = itemAt(parent.getChildAdapterPosition(view));
            if (item != null && item.group != 0) {
                outRect.left = outRect.right = dp(12);
            }
        }

        @Override
        public void onDraw(@NonNull Canvas canvas, @NonNull RecyclerView parent, @NonNull State state) {
            drawCards(canvas);
        }

        @Override
        public void capture(Canvas canvas, RectF position) {
            drawCards(canvas);
        }

        @Override
        public void captureCalculateHash(IBlur3Hash builder, RectF position) {
            builder.add(MusicUi.card());
            builder.add(MusicUi.soft());
            for (int i = 0; i < getChildCount(); i++) {
                builder.add(getChildAt(i).getTop());
                builder.add(groupAt(getChildAdapterPosition(getChildAt(i))));
            }
        }
    }

    @Override
    public boolean drawChild(Canvas canvas, View child, long drawingTime) {
        final int position = getChildAdapterPosition(child);
        final int group = groupAt(position);
        if (swipe != null) {
            if (child.getTranslationX() < 0) {
                drawSwiped(canvas, child, position, drawingTime);
                return true;
            }
            final SwipeReveal done = reveals.remove(child);
            if (done != null) {
                done.stop();
            }
        }
        if (child == dragged || group == 0 || groupAt(position - 1) == group && groupAt(position + 1) == group) {
            return super.drawChild(canvas, child, drawingTime);
        }
        // the first and the last row of a card: the ripple stays inside the round corners
        canvas.save();
        path.rewind();
        rect.set(child.getLeft(), child.getTop() - (groupAt(position - 1) == group ? dp(20) : 0), child.getRight(), child.getBottom() + (groupAt(position + 1) == group ? dp(20) : 0));
        rect.offset(0, child.getTranslationY());
        path.addRoundRect(rect, dp(20), dp(20), Path.Direction.CW);
        canvas.clipPath(path);
        final boolean result = super.drawChild(canvas, child, drawingTime);
        canvas.restore();
        return result;
    }

    @SuppressLint("NotifyDataSetChanged")
    void setItems(ArrayList<Item> fresh) {
        held = null;
        final boolean had = hasArchive();
        final int first = layoutManager.findFirstVisibleItemPosition();
        final View view = first < 0 ? null : layoutManager.findViewByPosition(first);
        items.clear();
        items.addAll(fresh);
        adapter.notifyDataSetChanged();
        if (had != hasArchive()) {
            // the rows stay where they are when the archive comes over them or goes
            pull.hide();
            if (view == null) {
                toTop(false);
            } else {
                final int position = Math.max(0, first + (had ? -1 : 1));
                layoutManager.scrollToPositionWithOffset(position, had && first == 0 ? 0 : view.getTop() - getPaddingTop());
            }
        }
    }

    /** Another track plays, or the music is paused: only the marks of the visible rows change. */
    void updatePlaying() {
        for (int i = 0; i < getChildCount(); i++) {
            final View child = getChildAt(i);
            if (child instanceof TrackCell) {
                ((TrackCell) child).updatePlaying();
            } else if (child instanceof SourceCell) {
                ((SourceCell) child).updatePlaying();
            } else if (child instanceof AlbumCell) {
                ((AlbumCell) child).updatePlaying();
            } else if (child instanceof MixCell) {
                ((MixCell) child).updatePlaying();
            }
        }
    }

    /** Files may have come or gone while the screen was away. */
    void updateDownloads() {
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof TrackCell) {
                ((TrackCell) getChildAt(i)).updateDownload();
            }
        }
    }

    boolean isNearEnd() {
        return layoutManager.findLastVisibleItemPosition() >= items.size() - 12;
    }

    private class ListAdapter extends SelectionAdapter {
        @Override
        public boolean isEnabled(ViewHolder holder) {
            final int type = holder.getItemViewType();
            return type == TRACK || type == SOURCE || type == SETTING || type == ARCHIVE || type == ALBUM; // a disabled row does not hear its clicks
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @Override
        public int getItemViewType(int position) {
            return items.get(position).type;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final Context context = parent.getContext();
            final View view;
            switch (viewType) {
                case TRACK:
                    view = new TrackCell(context);
                    break;
                case SOURCE:
                    view = new SourceCell(context, account);
                    break;
                case ALBUM:
                    view = new AlbumCell(context, account);
                    break;
                case ARCHIVE:
                    view = new ArchiveCell(context, account, pull.drawable);
                    break;
                case FILLER:
                    view = new FillerView(context);
                    break;
                case HEADER: {
                    final TextView text = MusicUi.label(context, 15, true);
                    text.setPadding(dp(16), dp(14), dp(16), dp(6));
                    view = text;
                    break;
                }
                case MIX:
                    view = new MixCell(context);
                    break;
                case SETTING:
                    view = new SettingCell(context);
                    break;
                case TEXT: {
                    final TextView text = MusicUi.label(context, 16, false);
                    text.setSingleLine(false);
                    text.setEllipsize(null);
                    text.setLineSpacing(dp(3), 1f);
                    text.setGravity(Gravity.CENTER);
                    text.setPadding(dp(36), dp(48), dp(36), dp(48));
                    view = text;
                    break;
                }
                case NOTE: {
                    final TextView text = MusicUi.label(context, 13, false);
                    text.setSingleLine(false);
                    text.setEllipsize(null);
                    text.setLineSpacing(dp(2), 1f);
                    text.setPadding(dp(28), dp(8), dp(28), dp(20));
                    view = text;
                    break;
                }
                case SPACE:
                    view = new View(context);
                    break;
                case LOADING: {
                    final FrameLayout frame = new FrameLayout(context);
                    final RadialProgressView progress = new RadialProgressView(context);
                    progress.setSize(dp(26));
                    progress.setProgressColor(MusicUi.gray());
                    frame.addView(progress, LayoutHelper.createFrame(40, 40, Gravity.CENTER, 0, 14, 0, 14));
                    view = frame;
                    break;
                }
                default:
                    view = new FrameLayout(context);
                    break;
            }
            view.setLayoutParams(new RecyclerView.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            return new Holder(view);
        }

        @Override
        @SuppressWarnings("unchecked")
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            final Item item = items.get(position);
            final View view = holder.itemView;
            switch (item.type) {
                case TRACK:
                    ((TrackCell) view).set((MessageObject) item.object, item.text, item.click, item.second, reorder != null ? () -> lift(view) : null);
                    ((TrackCell) view).setChecked(item.checked);
                    break;
                case ALBUM:
                    ((AlbumCell) view).set((MusicAlbums.Album) item.object, item.click, item.hold);
                    break;
                case SOURCE:
                    ((SourceCell) view).set((MusicController.Source) item.object, item.click, item.hold);
                    ((SourceCell) view).setMark(item.checked, item.second);
                    break;
                case ARCHIVE:
                    ((ArchiveCell) view).set((ArrayList<MusicController.Source>) item.object, item.click);
                    break;
                case FILLER:
                    view.requestLayout();
                    break;
                case HEADER:
                    ((TextView) view).setTextColor(MusicUi.accent());
                    ((TextView) view).setText(item.text);
                    break;
                case MIX:
                    ((MixCell) view).set(item);
                    break;
                case CHIPS:
                    bindChips((FrameLayout) view, item);
                    break;
                case SETTING:
                    ((SettingCell) view).set(item);
                    break;
                case TEXT:
                case NOTE:
                    ((TextView) view).setTextColor(MusicUi.gray());
                    ((TextView) view).setText(item.text);
                    break;
                case SPACE:
                    view.getLayoutParams().height = dp(item.icon);
                    break;
                case CUSTOM: {
                    final View custom = (View) item.object;
                    if (custom.getParent() instanceof ViewGroup) {
                        ((ViewGroup) custom.getParent()).removeView(custom);
                    }
                    ((FrameLayout) view).removeAllViews();
                    ((FrameLayout) view).addView(custom, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                    break;
                }
            }
        }

        private void bindChips(FrameLayout frame, Item item) {
            frame.removeAllViews();
            final ChipsLayout flow = new ChipsLayout(frame.getContext());
            for (String chip : item.chips) {
                final TextView text = MusicUi.label(frame.getContext(), 15, true);
                text.setText(chip);
                text.setTextColor(MusicUi.text());
                text.setGravity(Gravity.CENTER);
                text.setPadding(dp(16), 0, dp(16), 0);
                text.setMaxWidth(dp(280));
                text.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(22), MusicUi.card(), Theme.blendOver(MusicUi.card(), MusicUi.ripple())));
                text.setOnClickListener(v -> item.onChip.run(chip));
                flow.addView(text);
            }
            frame.addView(flow, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 12, 4, 12, 12));
        }
    }

    /** "Shuffle everything": plays the folder on screen in a random order. */
    static class MixCell extends FrameLayout {
        private final TextView title, subtitle;
        private final ImageView state;
        private String key;

        MixCell(Context context) {
            super(context);
            final FrameLayout button = new FrameLayout(context);
            final GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{MusicUi.button(), MusicUi.deepButton()});
            gradient.setCornerRadius(dp(20));
            button.setBackground(gradient);
            button.setForeground(Theme.createRadSelectorDrawable(0x26FFFFFF, 20, 20));
            addView(button, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 64, Gravity.TOP, 12, 0, 12, 10));
            state = MusicUi.icon(context, R.drawable.musigram_play, MusicUi.onButton());
            state.setBackground(Theme.createCircleDrawable(dp(42), ColorUtils.setAlphaComponent(MusicUi.onButton(), 0x2E)));
            button.addView(state, LayoutHelper.createFrame(42, 42, Gravity.LEFT | Gravity.CENTER_VERTICAL, 11, 0, 0, 0));
            final LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            title = MusicUi.label(context, 16, true);
            subtitle = MusicUi.label(context, 14, false);
            title.setTextColor(MusicUi.onButton());
            subtitle.setTextColor(MusicUi.onButton());
            texts.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            texts.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0));
            button.addView(texts, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.CENTER_VERTICAL, 65, 0, 52, 0));
            button.addView(MusicUi.icon(context, R.drawable.musigram_shuffle, MusicUi.onButton()), LayoutHelper.createFrame(24, 24, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 16, 0));
        }

        void set(Item item) {
            key = (String) item.object;
            title.setText(item.text);
            subtitle.setText(item.value);
            getChildAt(0).setOnClickListener(v -> item.click.run());
            updatePlaying();
        }

        void updatePlaying() {
            state.setImageResource(MusicController.isPlayingFrom(key) && MusicUi.isRunning() ? R.drawable.musigram_pause : R.drawable.musigram_play);
        }
    }

    /** Children one after another, moved to the next line when there is no room. */
    private static class ChipsLayout extends ViewGroup {
        ChipsLayout(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            setMeasuredDimension(width, place(width, false));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            place(r - l, true);
        }

        private int place(int width, boolean layout) {
            int x = 0, y = 0;
            for (int i = 0; i < getChildCount(); i++) {
                final View child = getChildAt(i);
                if (!layout) {
                    child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(dp(44), MeasureSpec.EXACTLY));
                }
                if (x > 0 && x + child.getMeasuredWidth() > width) {
                    x = 0;
                    y += dp(52);
                }
                if (layout) {
                    child.layout(x, y, x + child.getMeasuredWidth(), y + child.getMeasuredHeight());
                }
                x += child.getMeasuredWidth() + dp(8);
            }
            return getChildCount() == 0 ? 0 : y + dp(44);
        }
    }

    static class SettingCell extends LinearLayout {
        private final ImageView icon;
        private final TextView text, value;

        SettingCell(Context context) {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(16), 0, dp(16), 0);
            icon = MusicUi.icon(context, R.drawable.musigram_note, MusicUi.accent());
            text = MusicUi.label(context, 16, false);
            value = MusicUi.label(context, 15, false);
            value.setMaxWidth(dp(150)); // the name of a playlist may be long
            addView(icon, LayoutHelper.createLinear(24, 24));
            addView(text, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 14, 0, 8, 0));
            addView(value, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }

        void setText(CharSequence title) {
            text.setText(title);
        }

        void setIconColor(int color) {
            MusicUi.tint(icon, color);
        }

        void set(Item item) {
            icon.setImageResource(item.icon);
            MusicUi.tint(icon, item.red ? MusicUi.danger() : MusicUi.accent());
            text.setText(item.text);
            text.setTextColor(item.red ? MusicUi.danger() : MusicUi.text());
            value.setText(item.value);
            value.setTextColor(MusicUi.gray());
            value.setVisibility(TextUtils.isEmpty(item.value) ? GONE : VISIBLE);
            setBackground(Theme.createSelectorDrawable(MusicUi.ripple(), Theme.RIPPLE_MASK_ALL));
            setOnClickListener(v -> item.click.run());
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(54), MeasureSpec.EXACTLY));
        }
    }
}
