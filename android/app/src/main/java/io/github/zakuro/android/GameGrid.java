package io.github.zakuro.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * The game picker's grid (its lower view): the installed games as 3D cartridges (CartStage), each standing in a glass
 * tile, a page of 1x1, 2x2 or 3x3 at a time, with the picker's cursor on the chosen one. The pages lie side by side
 * and slide: with a finger (the page follows it, and a flick or more than half a page turns it), with L and R, or when
 * the cursor runs on past a page's edge; the carts follow on their springs. The D-pad (or stick) moves the cursor; a
 * tap chooses a tile and a tap on the chosen one plays it. The gear in the header asks for the EmblemDS settings page,
 * which the picker shows in the grid's place ({@link #showPage}); the grid's size is one of those settings
 * ({@link #stepSize}). A build without the cart model shows the games' HOME Menu art on the tiles instead.
 *
 * <p>The grid only shows and reports: the picker decides what a choice does ({@link Listener}).
 */
final class GameGrid extends LinearLayout {
    /** The sizes the grid steps through: tiles across (and down) a page. */
    static final int[] SIZES = {1, 2, 3};
    private static final String SIZE_PREF = "picker_grid_size";
    private static final int DEFAULT_SIZE = 2;
    static final int FOLDER_CARTS = 4;
    static final float ZOOM_AWAY = 0.24f;
    private static final int HEADER_GAP_DP = 6;
    private static final long FOLDER_DWELL_MS = 600, EDGE_DWELL_MS = 450;
    private static final float CENTRE_SHARE = 0.5f, HOVER_SCALE = 0.6f;
    private static final int LABEL_GAP_DP = 2;
    private static final int EDGE_DP = 24;
    private static final int TILE_RADIUS = 16;
    private static final int MAX_DOTS = 7;
    private static final int ARROWS_MIN_DP = 340, BACK_WIDTH_DP = 44;
    private static final String GAMES_TITLE = "Games", SETTINGS_TITLE = "Settings";
    /** A page turn's slide; a drag past the first or last page gives this share of the finger's way. */
    private static final long PAGE_SLIDE_MS = 320;
    private static final float EDGE_GIVE = 0.3f;
    /** A flick this fast (pages a second) turns the page, however short. */
    private static final float FLICK_PAGES_PER_SECOND = 1.2f;

    interface Listener {
        /** The cursor moved to an item (index in the items given), on the same page or on another. */
        void chosen(int item, boolean pageTurned, int direction);
        /** A or a tap on the chosen tile asks the picker to flash the cursor and activate the tile. */
        void activate(CursorFrame cursor, int item);
        boolean inputLocked();
        boolean choiceLocked();
        /** The gear was tapped: the EmblemDS settings page opens, or closes when it is open. */
        void settings();
        void leaveFolder(boolean carry);
        void drop(int position, int target);
        void cancel();
    }

    /**
     * A tile: its name, its cart (null in a build without the cart model), and the picture a flat tile shows in such a
     * build (null: the name alone), and whether that picture is pixel art to scale without smoothing.
     */
    static final class Item {
        final String name;
        final CartStage.Card card;
        final Bitmap picture;
        final boolean pixelArt;
        final List<Item> members;

        Item(String name, List<Item> members) {
            this.name = name; this.members = members;
            card = null; picture = null; pixelArt = false;
        }

        Item(String name, CartStage.Card card, Bitmap picture, boolean pixelArt) {
            this.name = name; this.card = card; this.picture = picture; this.pixelArt = pixelArt; members = null;
        }
    }

    private final Glass.Look look;
    private final Listener listener;
    private final CursorFrame frame;
    /** The carts over the tiles, or null in a build without the cart model. */
    private final CartStage stage;
    private final TilePage tiles;
    private final LinearLayout header, pages, dots;
    private final TextView previous, next;
    private final TextView title, back;
    private final FrameLayout arrange;
    private String folder;
    private boolean active = true, arranging, offered, aDown;
    private enum Aim { PLACE, HOVER, CONTROLLER }
    private Aim aim = Aim.PLACE;
    private int selected, size, origin = -1;
    private final Runnable holdA = () -> {
        if (aDown) {
            aDown = false;
            pickUp(selected);
        }
    };
    private final Runnable offer = () -> {
        if (carrying() && !locked()) {
            offered = true;
            preview();
        }
    };
    private final FrameLayout gear;
    /** The grid's body: the page of tiles, or the settings page over it (showPage). */
    private final FrameLayout body;
    private final Glass.WindowHost pageHost;
    private List<Item> items = new ArrayList<>();
    /** How far the pages have slid (1: one page to the left), and the slide under way to a page. */
    private float scroll;
    private ValueAnimator slide;
    private FolderZoom zoom;
    private View wall;
    private boolean cartsFit = true, editing;

    GameGrid(Context c, Glass.Look look, Listener listener) {
        super(c);
        this.look = look;
        this.listener = listener;
        setOrientation(VERTICAL);
        size = savedSize(c);

        // Keep the back and arrange buttons out of Android focus, like the gear.
        header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        back = Glass.label(c, look, "\u2039", 24, Glass.SEMIBOLD, look.ink);
        back.setGravity(Gravity.CENTER);
        back.setBackground(Glass.control(c, look, Glass.CHIP_RADIUS, true));
        back.setContentDescription("Back to games");
        back.setOnClickListener(v -> { if (!locked()) leaveFolder(); });
        back.setFocusable(false);
        LayoutParams backParams = new LayoutParams(dp(BACK_WIDTH_DP), dp(48));
        backParams.rightMargin = dp(HEADER_GAP_DP);
        header.addView(back, backParams);
        title = Glass.label(c, look, GAMES_TITLE, 17, Glass.SEMIBOLD, look.ink);
        title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LayoutParams(0, -2, 1));
        pages = new LinearLayout(c);
        pages.setGravity(Gravity.CENTER_VERTICAL);
        previous = pageArrow("‹", "Previous page", -1);
        next = pageArrow("›", "Next page", 1);
        pages.addView(previous, new LayoutParams(dp(32), dp(48)));
        dots = new LinearLayout(c);
        dots.setGravity(Gravity.CENTER_VERTICAL);
        pages.addView(dots, new LayoutParams(-2, -2));
        pages.addView(next, new LayoutParams(dp(32), dp(48)));
        header.addView(pages, new LayoutParams(-2, -2));
        arrange = headerButton("picker/icon_grid.png", "Move", "Arrange games");
        arrange.setOnClickListener(v -> toggleArrange());
        arrange.setFocusable(false);
        gear = headerButton("picker/icon_options.png", "\u2699", "3comp settings");
        gear.setOnClickListener(v -> { if (!listener.inputLocked() && !carrying()) listener.settings(); });
        gear.setFocusable(false);
        LayoutParams hp = new LayoutParams(-1, -2);
        hp.bottomMargin = dp(12);
        addView(header, hp);

        // the page, in a frame that draws the cursor (with room round it for the glow); the carts over the tiles
        frame = new CursorFrame(c, look, TILE_RADIUS);
        int glowRoom = dp(8);
        frame.setPadding(glowRoom, glowRoom, glowRoom, glowRoom);
        stage = CartStage.create(c);
        tiles = new TilePage(c);
        frame.addView(tiles, new FrameLayout.LayoutParams(-1, -1));
        if (stage != null) frame.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        body = new FrameLayout(c);
        body.addView(frame, new FrameLayout.LayoutParams(-1, -1));
        pageHost = new Glass.WindowHost(c);
        pageHost.setVisibility(GONE);
        body.addView(pageHost, new FrameLayout.LayoutParams(-1, -1));
        addView(body, new LayoutParams(-1, 0, 1));
    }

    private FrameLayout headerButton(String path, String fallback, String description) {
        Context c = getContext();
        FrameLayout button = new FrameLayout(c);
        Bitmap icon = Glass.icon(c, path);
        if (icon != null) {
            ImageView image = new ImageView(c);
            image.setImageBitmap(icon);
            image.setColorFilter(look.ink, PorterDuff.Mode.SRC_IN);
            button.addView(image, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        } else {
            TextView label = Glass.label(c, look, fallback, 14, Glass.SEMIBOLD, look.ink);
            button.addView(label, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        }
        button.setContentDescription(description);
        button.setBackground(Glass.control(c, look, Glass.CHIP_RADIUS, true));
        LayoutParams params = new LayoutParams(dp(48), dp(48));
        params.leftMargin = dp(HEADER_GAP_DP);
        header.addView(button, params);
        return button;
    }

    private int dp(float v) { return Glass.dp(getContext(), v); }

    private static int savedSize(Context c) {
        int saved = Exalt.prefs(c).getInt(SIZE_PREF, DEFAULT_SIZE);
        for (int s : SIZES) if (s == saved) return s;
        return DEFAULT_SIZE;
    }

    void enter() { if (stage != null) stage.enter(); }

    /** Whether the grid shows carts (a build with the cart model): what an Item's card is for. */
    boolean hasCarts() { return stage != null; }

    /** The cart's sticker's width over its height, for its labels (1 without carts). */
    float labelAspect() { return stage != null ? stage.labelAspect() : 1f; }

    /** The tiles, and which is chosen. */
    void setItems(List<Item> items, int selected, String folder, boolean lifting) {
        finishZoom();
        boolean opening = this.folder == null && folder != null && !this.items.isEmpty()
                && this.items.get(this.selected).members != null;
        boolean closing = this.folder != null && folder == null && items.get(selected).members != null;
        // The picker pauses the stage to let go of replaced cards. A zoom would draw those carts once more.
        boolean replacing = stage != null && stage.isPaused();
        if ((opening || closing) && !lifting && !replacing && active && tiles.getWidth() > 0 && Glass.canAnimate(this)
                && Glass.motionScale() > 0f) zoom = new FolderZoom(opening, (opening ? this.selected : selected) % perPage());
        clearCarry();
        this.items = new ArrayList<>(items);
        this.selected = selected;
        this.folder = folder;
        if (lifting) origin = selected;
        fill();
        preview();
        jumpTo(page());
        if (zoom != null) zoom.start();
    }

    boolean zooming() { return zoom != null; }

    private void finishZoom() { if (zoom != null) zoom.motion.end(); }

    // The glass and the GL surface share one clock. Keep only the visible outgoing tiles until it ends.
    private final class FolderZoom extends AnimatorListenerAdapter {
        final boolean opening;
        final int pivot;
        final float x, y;
        final FrameLayout outgoing = new FrameLayout(getContext());
        final ValueAnimator motion = ValueAnimator.ofFloat(0f, 1f);

        FolderZoom(boolean opening, int pivot) {
            this.opening = opening;
            this.pivot = pivot;
            View first = tiles.getChildAt(0);
            x = (pivot % size) * (first.getWidth() + tiles.gap()) + first.getWidth() / 2f;
            y = (pivot / size) * (first.getHeight() + tiles.gap()) + first.getHeight() / 2f;
            frame.setActive(false);
            frame.addView(outgoing, 0, new FrameLayout.LayoutParams(-1, -1));
            for (int i = tiles.getChildCount() - 1; i >= 0; i--) {
                View tile = tiles.getChildAt(i);
                int left = tile.getLeft() - tiles.getScrollX();
                if (left >= tiles.getWidth() || left + tile.getWidth() <= 0) continue;
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(tile.getWidth(), tile.getHeight());
                lp.leftMargin = left;
                lp.topMargin = tile.getTop();
                tiles.removeViewAt(i);
                outgoing.addView(tile, lp);
            }
        }

        void start() {
            // ValueAnimator applies the system duration scale itself.
            motion.setDuration(PAGE_SLIDE_MS);
            motion.setInterpolator(Glass.EASE);
            motion.addListener(this);
            motion.addUpdateListener(a -> {
                float t = a.getAnimatedFraction();
                transform(outgoing, 1f - t, opening);
                transform(tiles, t, !opening);
                if (stage != null) stage.zoom(t);
            });
            motion.start();
        }

        private void transform(ViewGroup group, float visible, boolean outside) {
            float travel = (outside ? ZOOM_AWAY : -1f) * (1f - visible);
            // Other pages stay off screen instead of expanding through this one from the same pivot.
            int first = group == tiles ? page() * perPage() : 0;
            int end = group == tiles ? Math.min(first + perPage(), items.size()) : group.getChildCount();
            for (int i = first; i < end; i++) {
                View tile = group.getChildAt(i);
                tile.setTranslationX((tile.getLeft() - group.getScrollX() + tile.getWidth() / 2f - x) * travel);
                tile.setTranslationY((tile.getTop() + tile.getHeight() / 2f - y) * travel);
                tile.setScaleX(visible);
                tile.setScaleY(visible);
                tile.setAlpha(visible);
            }
        }

        @Override public void onAnimationEnd(Animator a) {
            frame.removeView(outgoing);
            if (stage != null) stage.finishZoom();
            frame.setActive(active);
            zoom = null;
        }
    }

    private boolean locked() { return listener.choiceLocked(); }

    boolean carrying() { return origin >= 0; }

    private int lastSlot() { return items.size() - (folder == null ? 2 : 1); }

    private void updateHeader() {
        boolean settings = gear.isActivated();
        title.setTextSize(offered ? 14 : 17);
        back.setVisibility(!settings && folder != null ? VISIBLE : GONE);
        arrange.setVisibility(settings ? GONE : VISIBLE);
        arrange.setActivated(arranging || carrying());
        arrange.setContentDescription(arranging || carrying() ? "Finish arranging" : "Arrange games");
        pages.setVisibility(settings || offered ? GONE : VISIBLE);
        if (!offered) title.setText(settings ? SETTINGS_TITLE : folder == null ? GAMES_TITLE : folder);
        else {
            Item partner = items.get(selected);
            if (aim == Aim.HOVER) title.setText(partner.members == null ? "Drop to make a folder" : "Drop to add to folder");
            else title.setText((partner.members == null ? "X  Make folder with " : "X  Put in ") + partner.name);
        }
    }

    // Keep the original slots as dwell targets even while their carts make room.
    private void preview() {
        boolean hover = aim == Aim.HOVER;
        if (stage != null) {
            List<Item> cards = new ArrayList<>(java.util.Collections.nCopies(items.size(), null));
            for (int i = 0; i < items.size(); i++) cards.set(slotOf(i), items.get(i));
            stage.setCarts(cards, selected, hover ? origin : -1,
                    zoom == null ? -1 : zoom.pivot, zoom != null && zoom.opening);
        }
        int focus = carrying() && !hover ? origin : selected;
        if (carrying()) {
            View held = tiles.getChildAt(origin);
            held.setVisibility(hover && stage != null ? INVISIBLE : VISIBLE);
            if (stage == null) {
                held.setScaleX(hover ? HOVER_SCALE : 1f);
                held.setScaleY(held.getScaleX());
                held.setTranslationZ(hover ? dp(1) : 0f);
            }
        }
        for (int i = 0; i < items.size(); i++) {
            View tile = tiles.getChildAt(i);
            tile.setSelected(i == focus);
            tile.setActivated(carrying() && i == focus);
        }
        tiles.requestLayout();
        frame.follow(tiles.getChildAt(focus), hover && offered);
        showDots(false);
        updateHeader();
    }

    void toggleArrange() {
        if (!active || locked()) return;
        releaseA(true);
        arranging = !arranging && !carrying();
        if (carrying()) cancelCarry();
        else updateHeader();
    }

    void pressA() {
        if (locked()) return;
        if (arranging || carrying()) activate();
        else {
            aDown = true;
            postDelayed(holdA, ViewConfiguration.getLongPressTimeout());
        }
    }

    void releaseA(boolean cancelled) {
        removeCallbacks(holdA);
        boolean tap = aDown;
        aDown = false;
        if (tap && !cancelled) activate();
    }

    private void pickUp(int item) {
        if (!active || locked() || carrying() || item < 0 || item > lastSlot()) return;
        if (item != selected) choose(item);
        origin = selected;
        preview();
    }

    private boolean partner(int item) {
        return carrying() && folder == null && items.get(origin).members == null
                && item >= 0 && item <= lastSlot() && item != origin;
    }

    void acceptOffer() {
        if (!locked() && offered && aim == Aim.CONTROLLER) drop(true);
    }

    private void clearCarry() {
        releaseA(true);
        removeCallbacks(offer);
        tiles.stopTouch();
        offered = false;
        aim = Aim.PLACE;
        origin = -1;
    }

    private void cancelCarry() {
        clearCarry();
        listener.cancel();
    }

    private void drop(boolean combine) {
        int target = combine && offered ? selected : -1;
        clearCarry();
        listener.drop(selected, target);
    }

    private void leaveFolder() {
        boolean carry = carrying();
        clearCarry();
        listener.leaveFolder(carry);
    }

    boolean back() {
        releaseA(true);
        if (carrying() && folder != null) leaveFolder();
        else if (carrying()) cancelCarry();
        else if (arranging) toggleArrange();
        else if (folder != null) leaveFolder();
        else return false;
        return true;
    }

    /** Whether the grid has the controller (its cursor shows): not while a window over the top view has it. */
    void setActive(boolean on) {
        active = on;
        if (!on) { releaseA(true); tiles.stopTouch(); }
        frame.setActive(on);
    }

    /** Tiles across (and down) a page. */
    int size() { return size; }

    /** The next size (1x1, 2x2, 3x3, round again), kept for next time. */
    void stepSize() {
        int at = 0;
        for (int i = 0; i < SIZES.length; i++) if (SIZES[i] == size) at = i;
        size = SIZES[(at + 1) % SIZES.length];
        Exalt.prefs(getContext()).edit().putInt(SIZE_PREF, size).apply();
        fill();
        jumpTo(page());
    }

    /** Shows a page (the EmblemDS settings) in the grid's place, on glass; the tiles, carts and cursor step aside. */
    void showPage(View content) {
        pageHost.removeAllViews();
        pageHost.addView(content, new FrameLayout.LayoutParams(-1, -1));
        // the carts' surface is over every view: it goes, or it would cover the page
        if (stage != null) stage.setVisibility(INVISIBLE);
        frame.setVisibility(INVISIBLE);
        gear.setActivated(true);
        updateHeader();
        pageHost.setVisibility(VISIBLE);
    }

    void naming(boolean open) {
        editing = open;
        // An on-top surface can cover an attached dialog, just as it covers the settings page.
        if (stage != null && cartsFit) stage.setVisibility(open ? INVISIBLE : VISIBLE);
    }

    void finishExit() { pageHost.finishExit(); }

    /** The tiles are back (no page shown: nothing happens). */
    void hidePage() {
        if (pageHost.getVisibility() != VISIBLE) return;
        frame.setVisibility(VISIBLE);
        pageHost.close(() -> { if (stage != null && cartsFit) stage.setVisibility(VISIBLE); });
        gear.setActivated(false);
        updateHeader();
    }

    private int perPage() { return size * size; }

    private int pages() { return Math.max(1, (items.size() + perPage() - 1) / perPage()); }

    private int page() { return selected / perPage(); }

    /**
     * The cursor moves by dx, dy tiles. Across a page's left or right edge it goes on to the next or the last page,
     * on the same row; at its top or bottom it stays.
     */
    void move(int dx, int dy, boolean first) {
        if (listener.choiceLocked() || items.isEmpty()) return;
        int per = perPage(), page = selected / per, inPage = selected % per;
        int col = inPage % size + dx, row = inPage / size + dy;
        int next = -1;
        if (row >= 0 && row < size) {
            if (col >= 0 && col < size) next = page * per + row * size + col;
            else if (page + dx >= 0 && page + dx < pages()) {
                // A short last page: its last tile.
                next = Math.min(items.size() - 1, (page + dx) * per + row * size + (dx > 0 ? 0 : size - 1));
            }
        }
        if (next >= 0 && next < items.size() && next != selected) choose(next);
        else if (first) frame.bump(dx, dy, stage);
    }

    /** The page before or after (by), keeping the cursor's place on it where there is a tile. */
    void turnPage(int by) {
        if (listener.choiceLocked() || items.isEmpty()) return;
        tiles.cancelHold();
        int per = perPage(), page = selected / per + by;
        if (page < 0 || page >= pages()) return;
        // A page that holds only the Add tile has nowhere to put a carried cart.
        if (carrying() && page * per > lastSlot()) return;
        choose(Math.min(items.size() - 1, page * per + selected % per));
    }

    private void choose(int item) {
        choose(item, tiles.pointer == MotionEvent.INVALID_POINTER_ID ? Aim.CONTROLLER : Aim.PLACE);
    }

    private void choose(int item, Aim next) {
        releaseA(true);
        tiles.cancelHold();
        if (!partner(item)) next = Aim.PLACE;
        if (carrying()) item = Math.min(item, lastSlot());
        if (item == selected && aim == next) return;
        int from = page();
        int direction = Integer.compare(item, selected);
        if (carrying()) {
            removeCallbacks(offer);
            selected = item;
            aim = next;
            offered = false;
            preview();
            if (aim != Aim.PLACE) postDelayed(offer, FOLDER_DWELL_MS);
        } else {
            tiles.getChildAt(selected).setSelected(false);
            selected = item;
            if (stage != null) stage.choose(item);
            View tile = tiles.getChildAt(item);
            tile.setSelected(true);
            frame.point(tile);
            if (page() != from) showDots(false);
        }
        if (scroll != page()) slideTo(page());
        else if (slide != null) slide.cancel();
        if (!carrying()) listener.chosen(item, page() != from, direction);
    }

    /** A short press or the matching button on the other pane. */
    void activate() {
        if (items.isEmpty() || locked()) return;
        if (carrying()) drop(false);
        else if (arranging) pickUp(selected);
        else listener.activate(frame, selected);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_CANCEL || !listener.inputLocked()) return super.dispatchTouchEvent(e);
        if (e.getActionMasked() != MotionEvent.ACTION_DOWN) {
            MotionEvent cancel = MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
        }
        return true;
    }

    /**
     * A game is starting: its cart spins and slides into its slot (then, about two thirds of a second later,
     * whenSeated runs if the carts are drawing) and the header fades. Without carts nothing calls whenSeated: the
     * caller keeps a timer of its own.
     */
    void seat(Runnable whenSeated) {
        if (stage != null) stage.seat(whenSeated);
        else tiles.animate().alpha(0f).setDuration(260).start();
        frame.setActive(false);
        header.animate().alpha(0f).setDuration(200).start();
    }

    /** The start didn't happen: the cart is back in its tile and the header with it. */
    void unseat() {
        if (stage != null) stage.unseat();
        frame.setActive(true);
        header.animate().alpha(1f).setDuration(200).start();
        tiles.animate().alpha(1f).setDuration(200).start();
    }

    void pause() {
        finishZoom();
        clearCarry();
        finishExit();
        frame.stopBump();
        if (scroll != page() || (slide != null && slide.isRunning())) jumpTo(page());
        if (stage != null) stage.pause();
    }

    void resume() { if (stage != null) stage.resume(); }

    /** The carts stop drawing and let go of their labels before this view is replaced. */
    void release() {
        finishZoom();
        clearCarry();
        finishExit();
        if (slide != null) slide.cancel();
        header.animate().cancel();
        tiles.animate().cancel();
        tiles.recycleVelocity();
        tiles.removeAllViews();
        frame.point(null);
        pageHost.removeAllViews();
        if (stage != null) stage.release();
    }

    /** A child per original slot. Only a change of contents or size needs new views. */
    private void fill() {
        tiles.removeAllViews();
        for (int i = 0; i < items.size(); i++) {
            int item = i;
            View tile = tile(items.get(i));
            tile.setSelected(i == selected);
            tile.setOnClickListener(v -> {
                if (listener.choiceLocked() || tiles.getChildAt(item) != v) return;
                if (carrying()) { choose(slotOf(item)); drop(false); }
                else if (arranging) pickUp(item);
                else if (item == selected) activate();
                else choose(item);
            });
            tile.setFocusable(false); // a tap only, as the gear
            tiles.addView(tile);
        }
        frame.point(tiles.getChildAt(selected));
        showDots(true);
    }

    // Children keep their identity (and pictures) while their slots change under the cursor.
    private int slotOf(int item) {
        if (!carrying() || aim == Aim.HOVER) return item;
        if (item == origin) return selected;
        if (origin < item && item <= selected) return item - 1;
        if (selected <= item && item < origin) return item + 1;
        return item;
    }

    private TextView pageArrow(String glyph, String description, int direction) {
        Context c = getContext();
        TextView arrow = Glass.label(c, look, glyph, 22, Glass.SEMIBOLD, look.ink);
        arrow.setGravity(Gravity.CENTER);
        arrow.setBackground(Glass.control(c, look, Glass.CHIP_RADIUS, false));
        arrow.setContentDescription(description);
        arrow.setOnClickListener(v -> turnPage(direction));
        arrow.setFocusable(false);
        return arrow;
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (w != oldW) showDots(false);
    }

    private void showDots(boolean rebuild) {
        int count = pages();
        previous.setEnabled(page() > 0);
        next.setEnabled(page() + 1 < count);
        dots.setContentDescription("Page " + (page() + 1) + " of " + count);
        // A folder needs room for both Back and its title on half a landscape screen.
        boolean compact = getWidth() > 0 && getWidth() < dp(ARROWS_MIN_DP + (folder == null ? 0 : BACK_WIDTH_DP + HEADER_GAP_DP));
        previous.setVisibility(count > 1 && !compact ? VISIBLE : GONE);
        next.setVisibility(count > 1 && !compact ? VISIBLE : GONE);
        if (!rebuild && count <= MAX_DOTS) return;
        dots.removeAllViews();
        if (count <= 1) return;
        if (count > MAX_DOTS) {
            TextView pageCount = Glass.label(getContext(), look, (page() + 1) + " / " + count, 13, Glass.MEDIUM, look.ink);
            pageCount.setSingleLine(true);
            dots.addView(pageCount);
            return;
        }
        int diameter = dp(7), pitch = diameter + dp(6);
        View track = new View(getContext()) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                float r = diameter / 2f;
                paint.setColor(look.faint);
                for (int i = 0; i < count; i++) canvas.drawCircle(r + pitch * i, r, r, paint);
                // Stretch between stops, clamping the finger's overscroll to the end dots.
                float at = Math.max(0, Math.min(count - 1, scroll));
                float stretch = Math.abs(at - Math.round(at)) * pitch * 0.5f;
                paint.setColor(look.cursor);
                canvas.drawRoundRect(at * pitch - stretch, 0, at * pitch + diameter + stretch, diameter, r, r, paint);
            }
        };
        dots.addView(track, new LayoutParams(diameter + pitch * (count - 1), diameter));
    }

    /** Whether the tiles name their games: not on the smallest, where the name would not fit (the top view names it). */
    private boolean namesShown() { return size < 3; }

    private View tile(Item item) {
        Context c = getContext();
        FrameLayout tile = new FrameLayout(c);
        tile.setBackground(Glass.control(c, look, TILE_RADIUS, true));
        tile.setContentDescription(item.name);
        tile.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        int radius = dp(TILE_RADIUS);
        tile.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius); }
        });
        tile.setClipToOutline(true);
        boolean flat = stage == null;
        if (flat && item.members != null) {
            LinearLayout mosaic = new LinearLayout(c);
            mosaic.setOrientation(VERTICAL);
            int pad = dp(size == 3 ? 4 : 8);
            mosaic.setPadding(pad, pad, pad, pad + (namesShown() ? dp(30) : 0));
            int rows = item.members.size() > 2 ? 2 : 1, columns = item.members.size() == 1 ? 1 : 2;
            int gap = dp(LABEL_GAP_DP);
            for (int row = 0; row < rows; row++) {
                LinearLayout pair = new LinearLayout(c);
                for (int col = 0; col < columns; col++) {
                    int at = row * columns + col;
                    ImageView label = new ImageView(c);
                    if (at < item.members.size()) label.setImageBitmap(item.members.get(at).picture);
                    label.setPadding(gap, gap, gap, gap);
                    // In a wide tile the cells are wider than the labels: keep each row together in the middle.
                    if (columns == 2) label.setScaleType(col == 0 ? ImageView.ScaleType.FIT_END : ImageView.ScaleType.FIT_START);
                    pair.addView(label, new LayoutParams(0, -1, 1));
                }
                mosaic.addView(pair, new LayoutParams(-1, 0, 1));
            }
            tile.addView(mosaic, new FrameLayout.LayoutParams(-1, -1));
            flat = false;
        } else if (flat && item.picture != null) {
            ImageView picture = new ImageView(c);
            BitmapDrawable drawable = new BitmapDrawable(c.getResources(), item.picture);
            drawable.setFilterBitmap(!item.pixelArt);
            picture.setImageDrawable(drawable);
            if (!item.pixelArt && !look.dark && Glass.whiteMark(item.picture)) picture.setColorFilter(look.ink, PorterDuff.Mode.SRC_IN);
            // pixel art (a 48x48 icon) sits whole in the middle; a banner fills the tile
            picture.setScaleType(item.pixelArt ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
            int pad = item.pixelArt ? dp(size == 3 ? 10 : 18) : 0;
            picture.setPadding(pad, pad, pad, pad + (item.pixelArt && size < 3 ? dp(14) : 0));
            tile.addView(picture, new FrameLayout.LayoutParams(-1, -1));
        }
        // the name under the cart (or over the picture), except on the smallest tiles
        if (namesShown() || (flat && item.picture == null)) {
            boolean overPicture = flat && item.picture != null;
            TextView name = Glass.label(c, look, item.name, size == 1 ? 18 : 13, Glass.MEDIUM, overPicture ? 0xFFFFFFFF : look.ink);
            name.setGravity(flat && item.picture == null ? Gravity.CENTER : Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
            name.setMaxLines(flat ? 2 : 1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(dp(10), dp(8), dp(10), dp(8));
            if (overPicture) {
                // a dark fade under the name so it reads on any picture, in either look
                name.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xB3000000, 0x00000000}));
                name.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
            }
            name.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.addView(name, new FrameLayout.LayoutParams(-1, flat && item.picture == null ? -1 : -2, Gravity.BOTTOM));
            if (stage != null) tile.setTag(name);
        }
        return tile;
    }

    // --- the pages' slide ---------------------------------------------------------------------------

    /** The pages slid to here at once (a new set of tiles or size). */
    private void jumpTo(float page) {
        if (slide != null) slide.cancel();
        setScroll(page);
    }

    /** The pages slide to a page, decelerating; the carts follow on their springs. */
    private void slideTo(int page) {
        if (slide != null) slide.cancel();
        if (!Glass.canAnimate(this)) { setScroll(page); return; }
        slide = ValueAnimator.ofFloat(scroll, page);
        slide.setDuration(PAGE_SLIDE_MS);
        slide.setInterpolator(new DecelerateInterpolator(1.8f));
        slide.addUpdateListener(a -> setScroll((float) a.getAnimatedValue()));
        slide.start();
    }

    void wallpaper(View view) {
        wall = view;
        wall.setScaleX(1.025f);
        wall.setScaleY(1.025f);
        wall.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> moveWall(pages()));
    }

    private void moveWall(int count) {
        if (wall == null) return;
        float fraction = count <= 1 ? 0.5f : Math.max(0f, Math.min(1f, scroll / (count - 1)));
        ((Ground) wall.getBackground()).parallax((fraction - 0.5f) * 0.02f * wall.getWidth());
    }

    private void setScroll(float pages) {
        scroll = pages;
        int count = pages();
        moveWall(count);
        if (count > 1) {
            previous.setAlpha(0.4f + 0.6f * Math.max(0, Math.min(1, pages)));
            next.setAlpha(0.4f + 0.6f * Math.max(0, Math.min(1, count - 1 - pages)));
            if (count <= MAX_DOTS) dots.getChildAt(0).invalidate();
        }
        tiles.setScrollX(Math.round(pages * tiles.pageWidth()));
        if (stage != null) stage.scrollTo(pages);
        frame.invalidate(); // the cursor follows its tile
    }

    /** The finger let go at this many pages, going this fast (pages a second): the nearest page, or the next on a flick. */
    private void settle(float at, float pagesPerSecond) {
        int page = Math.round(at);
        if (Math.abs(pagesPerSecond) > FLICK_PAGES_PER_SECOND) page = (int) (pagesPerSecond > 0 ? Math.floor(at) + 1 : Math.ceil(at) - 1);
        page = Math.max(0, Math.min(pages() - 1, page));
        if (page != page()) {
            int per = perPage();
            choose(Math.min(items.size() - 1, page * per + selected % per));
        } else slideTo(page);
    }

    /**
     * The tiles: size x size equal cells with gaps on each page, the pages side by side (a page and a gap apart), slid
     * by the view's scroll. Taking the gesture here keeps the finger attached across page turns and lifts.
     */
    private final class TilePage extends ViewGroup {
        private final int touchSlop;
        private VelocityTracker velocity;
        private float downX, downY, downScroll, dwellX, dwellY;
        private boolean dragging;

        TilePage(Context c) {
            super(c);
            touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
        }

        private int gap() { return dp(size == 3 ? 10 : 14); }

        /** From one page to the next. */
        int pageWidth() { return getWidth() + gap(); }

        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w), height = MeasureSpec.getSize(h), gap = gap();
            int cellW = Math.max(0, (width - gap * (size - 1)) / size), cellH = Math.max(0, (height - gap * (size - 1)) / size);
            for (int i = 0; i < getChildCount(); i++)
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cellW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cellH, MeasureSpec.EXACTLY));
            setMeasuredDimension(width, height);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int gap = gap(), per = perPage(), width = r - l, height = b - t;
            int cellW = Math.max(0, (width - gap * (size - 1)) / size), cellH = Math.max(0, (height - gap * (size - 1)) / size);
            int nameRoom = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View cell = getChildAt(i);
                TextView name = (TextView) cell.getTag();
                if (name != null) nameRoom = Math.max(nameRoom, name.getMeasuredHeight());
                int slot = aim == Aim.HOVER && i == origin ? selected : slotOf(i), inPage = slot % per;
                int x = (slot / per) * (width + gap) + (inPage % size) * (cellW + gap), y = (inPage / size) * (cellH + gap);
                cell.layout(x, y, x + cell.getMeasuredWidth(), y + cell.getMeasuredHeight());
            }
            setScrollX(Math.round(scroll * (width + gap)));
            if (stage != null) {
                cartsFit = cellW > 0 && cellH > nameRoom;
                stage.setVisibility(cartsFit && !editing && !pageHost.closing() && pageHost.getVisibility() != VISIBLE ? VISIBLE : INVISIBLE);
                stage.layout(new CartStage.Layout(width, height, size, cellW, cellH, gap, Math.min(cellH, nameRoom)));
            }
        }

        private int pressed = -1, edge;
        private int pointer = MotionEvent.INVALID_POINTER_ID;
        private boolean overBack, lifted;
        private final Runnable hold = () -> {
            if (pressed >= 0 && !dragging) {
                pickUp(pressed);
                pressed = -1;
                if (carrying()) dragCart(downX, downY);
            }
        };
        private final Runnable edgeTurn = new Runnable() {
            @Override public void run() {
                if (pointer == MotionEvent.INVALID_POINTER_ID || !carrying() || locked()) return;
                int from = page();
                turnPage(edge);
                if (from != page()) postDelayed(this, EDGE_DWELL_MS);
            }
        };
        private final Runnable takeOut = () -> {
            if (overBack && !locked()) {
                int id = pointer;
                leaveFolder();
                // Lifting here keeps the cart in hand. Dragging back into the grid resumes the drop.
                pointer = id;
                lifted = true;
            }
        };

        private void cancelHold() {
            removeCallbacks(hold);
            pressed = -1;
        }

        private void stopTouch() {
            cancelHold();
            removeCallbacks(edgeTurn);
            removeCallbacks(takeOut);
            back.setActivated(false);
            pointer = MotionEvent.INVALID_POINTER_ID;
            edge = 0;
            dragging = overBack = lifted = false;
            recycleVelocity();
        }

        private int slot(float x, float y) {
            int col = (int) ((x + gap() / 2f) * size / pageWidth());
            int row = (int) ((y + gap() / 2f) * size / (getHeight() + gap()));
            return page() * perPage() + Math.max(0, Math.min(row, size - 1)) * size + Math.max(0, Math.min(col, size - 1));
        }

        private void dragCart(float x, float y) {
            float headerX = x + frame.getLeft() + body.getLeft() + getLeft() - header.getLeft();
            float headerY = y + frame.getTop() + body.getTop() + getTop() - header.getTop();
            boolean onBack = folder != null && headerX >= back.getLeft() && headerX < back.getRight()
                    && headerY >= back.getTop() && headerY < back.getBottom();
            if (overBack != onBack) {
                overBack = onBack;
                back.setActivated(onBack);
                removeCallbacks(takeOut);
                if (onBack) postDelayed(takeOut, EDGE_DWELL_MS);
            }
            int side = y < 0 ? 0 : x < dp(EDGE_DP) ? -1 : x > getWidth() - dp(EDGE_DP) ? 1 : 0;
            if (edge != side) {
                removeCallbacks(edgeTurn);
                edge = side;
                if (side != 0) postDelayed(edgeTurn, EDGE_DWELL_MS);
            }
            if (y >= 0) lifted = false;
            int at = y < 0 ? selected : slot(x, y);
            boolean centre = partner(at) && inCentre(at, x, y);
            if (at != selected || aim != Aim.HOVER || Math.abs(x - dwellX) > touchSlop || Math.abs(y - dwellY) > touchSlop) {
                dwellX = x; dwellY = y;
                if (centre && aim == Aim.HOVER && at == selected && !offered) {
                    removeCallbacks(offer);
                    postDelayed(offer, FOLDER_DWELL_MS);
                }
            }
            choose(at, centre ? Aim.HOVER : Aim.PLACE);
        }

        // Use the slot geometry, since the child itself may already have moved aside.
        private boolean inCentre(int at, float x, float y) {
            View cell = getChildAt(at);
            int w = cell.getWidth(), h = cell.getHeight();
            float cx = at % size * (w + gap()) + w / 2f;
            float cy = at % perPage() / size * (h + gap()) + h / 2f;
            return Math.abs(x - cx) <= w * CENTRE_SHARE / 2 && Math.abs(y - cy) <= h * CENTRE_SHARE / 2;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) { return true; }

        private void startDrag(MotionEvent e) {
            float dx = e.getX() - downX, dy = e.getY() - downY;
            if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                dragging = true;
                downX = e.getX(); downScroll = scroll;
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (locked()) {
                if (dragging) slideTo(page());
                stopTouch();
                return true;
            }
            if (action == MotionEvent.ACTION_DOWN) {
                stopTouch();
                pointer = e.getPointerId(0);
                dwellX = downX = e.getX(); dwellY = downY = e.getY(); downScroll = scroll;
                if (slide != null && slide.isRunning() && !carrying()) {
                    slide.cancel();
                    dragging = true;
                } else {
                    pressed = slot(downX, downY);
                    View tile = getChildAt(pressed);
                    if (tile == null || downX + getScrollX() < tile.getLeft() || downX + getScrollX() >= tile.getRight()
                            || downY < tile.getTop() || downY >= tile.getBottom()) pressed = -1;
                    if (!carrying() && pressed >= 0)
                        postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                }
            }
            if (pointer == MotionEvent.INVALID_POINTER_ID || action == MotionEvent.ACTION_POINTER_DOWN) return true;
            if (action == MotionEvent.ACTION_POINTER_UP) {
                if (e.getPointerId(e.getActionIndex()) != pointer) return true;
                action = MotionEvent.ACTION_UP;
            }
            int index = e.findPointerIndex(pointer);
            if (index < 0) action = MotionEvent.ACTION_CANCEL;
            if (carrying()) {
                if (action == MotionEvent.ACTION_CANCEL) cancelCarry();
                else {
                    dragCart(e.getX(index), e.getY(index));
                    if (action == MotionEvent.ACTION_UP) {
                        if (overBack) leaveFolder();
                        else if (lifted) stopTouch();
                        else drop(aim == Aim.HOVER);
                    }
                }
                return true;
            }
            track(e);
            switch (action) {
                case MotionEvent.ACTION_MOVE:
                    if (!dragging) {
                        if (Math.abs(e.getX() - downX) > touchSlop || Math.abs(e.getY() - downY) > touchSlop) {
                            cancelHold();
                        }
                        startDrag(e);
                        return true;
                    }
                    float to = downScroll - (e.getX() - downX) / pageWidth();
                    float last = pages() - 1;
                    // past the first or last page it gives only a little
                    if (to < 0) to *= EDGE_GIVE;
                    else if (to > last) to = last + (to - last) * EDGE_GIVE;
                    if (slide != null) slide.cancel();
                    setScroll(to);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        if (action == MotionEvent.ACTION_CANCEL) slideTo(page());
                        else {
                            velocity.computeCurrentVelocity(1000);
                            settle(scroll, -velocity.getXVelocity() / pageWidth());
                        }
                    } else if (action == MotionEvent.ACTION_UP && pressed >= 0) {
                        getChildAt(pressed).performClick();
                    }
                    stopTouch();
                    return true;
                default:
                    return true;
            }
        }

        @Override protected void onDetachedFromWindow() {
            if (slide != null && slide.isRunning()) jumpTo(page());
            stopTouch();
            super.onDetachedFromWindow();
        }

        private void recycleVelocity() {
            if (velocity != null) { velocity.recycle(); velocity = null; }
        }

        private void track(MotionEvent e) {
            if (velocity == null) velocity = VelocityTracker.obtain();
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) velocity.clear();
            velocity.addMovement(e);
        }
    }
}
