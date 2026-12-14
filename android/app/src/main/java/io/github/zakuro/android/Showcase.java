package io.github.zakuro.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.util.List;
import java.util.Objects;

/**
 * The game picker's top view (the upper screen of a device with two, or the upper or left part of one screen): the
 * chosen game's HOME Menu banner as the 3DS shows it (its 3D model, BannerView, or else its flat picture) over the
 * game's blurred HOME Menu art, and below it a
 * pane of glass with what the game is: its title logo or name, publisher, how well it runs (Compat), its release
 * region, whether its DLC is in, and badges for what EmblemDS adds to it. The pane scrolls (touch, or the right
 * stick through {@link #scrollInfo}). A legend names the buttons: A Play, X Options, Y Mods / Textures; a tap on one
 * does the same.
 *
 * <p>Built once per look; {@link #show} changes what it shows (the art crossfades). The X and Y windows open over it
 * ({@link #openWindow}); the 3D banner is hidden meanwhile, since its GL surface is drawn over the window's views. When
 * a game starts, {@link #leave} slides the banner and the panes off in different directions while its cart slots into
 * the grid.
 *
 * <p>It holds the bitmaps it is given only while it shows them: the picker owns and releases them.
 */
final class Showcase extends FrameLayout {
    /** Shown.place for a game whose files are on internal storage (not shown as a fact). */
    static final String INTERNAL = "Internal storage";
    /** The pane's share of the view's height (the banner is in the space above it). */
    private static final float PANE_SHARE = 0.47f;
    private static final long LEAVE_MS = 260, LEAVE_STAGGER_MS = 40;

    /** What the legend's buttons do. */
    interface Actions {
        void play();
        void options();
        void mods();
    }

    /** A badge: what EmblemDS adds to a game, whether it is on, and its icon (assets/picker; null: text alone). */
    static final class Badge {
        final String label, icon;
        final boolean on;

        Badge(String label, String icon, boolean on) { this.label = label; this.icon = icon; this.on = on; }
    }

    /** What the showcase shows for a game. */
    static final class Shown {
        final EmblemGames.Entry game;
        final String id;
        final Bitmap logo;
        /** Its baked HOME Menu banner (CartArt.model; null: the logo stands in for it). */
        final File model;
        final String name, publisher, product, place;
        /** Its version (ExaltSetup.versionLabel; null: not read yet, or unreadable). */
        final String version;
        final boolean failed, dlc;
        final Compat.Rating rating;
        final List<Badge> badges;

        Shown(EmblemGames.Entry game, String id, Bitmap logo, File model, String name, String publisher, String product, String place,
                String version, boolean failed, boolean dlc, Compat.Rating rating, List<Badge> badges) {
            this.game = game; this.id = id; this.logo = logo; this.model = model; this.name = name; this.publisher = publisher;
            this.product = product; this.place = place; this.version = version; this.failed = failed; this.dlc = dlc;
            this.rating = rating; this.badges = badges;
        }
    }

    private final Glass.Look look;
    private final Actions actions;
    private final LinearLayout column, strip, pane, info;
    private final ChipFlow legend;
    private final View optionsButton, modsButton;
    /** Flashes the X or Y button when it is chosen (GamePicker.chooseWindow). */
    private final CursorFrame legendCursor;
    private final TextView playLabel, optionsLabel, scrollHint;
    private final FrameLayout space;
    /** The banner in the space above the pane: the 3D model, or the flat picture when there is none. */
    private final BannerView bannerModel;
    private final ImageView bannerPicture;
    private final ScrollView paneScroll;
    private final ImageView logo;
    private final TextView name, publisher, notes, clock;
    private final ChipFlow facts, badges;
    private final Glass.WindowHost windowHost;
    private Shown shown;
    /** Whether the tile that adds a game is shown. */
    private boolean adding;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int bannerGeneration;
    private int direction;
    private static final int REPEAT_MS = 150;
    private long lastMove;
    private boolean repeating;
    /** The words and the flat logo came with the moves and stay as they are: only the 3D banner was waiting. */
    private final Runnable settledChoice = () -> {
        repeating = false;
        readBanner();
    };
    /** bannerRead: this game's banner file has been tried, so a missing model means the flat logo stays. */
    private boolean readingBanner, bannerRead, hasBannerModel, leaving, released;

    Showcase(Context c, Glass.Look look, Actions actions) {
        super(c);
        this.look = look;
        this.actions = actions;
        column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(22), dp(14), dp(22), dp(14));
        addView(column, new LayoutParams(-1, -1));

        // the strip along the top: the app's name and version, the time and the battery
        strip = new LinearLayout(c);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setBackground(Glass.pane(c, look, Glass.CHIP_RADIUS + 4));
        strip.setPadding(dp(16), dp(7), dp(16), dp(7));
        TextView brand = Glass.brand(c, look);
        brand.setSingleLine(true); brand.setEllipsize(TextUtils.TruncateAt.END);
        strip.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        clock = Glass.label(c, look, "", 14, Glass.MEDIUM, look.ink);
        clock.setSingleLine(true); clock.setEllipsize(TextUtils.TruncateAt.END);
        strip.addView(clock);
        column.addView(strip, new LinearLayout.LayoutParams(-1, -2));

        // the game's banner art above the pane
        space = new FrameLayout(c);
        bannerPicture = new ImageView(c);
        bannerPicture.setScaleType(ImageView.ScaleType.FIT_CENTER);
        // a logo standing in for the banner keeps some room round it, as the banner would
        bannerPicture.setPadding(dp(48), dp(20), dp(48), dp(20));
        space.addView(bannerPicture, new LayoutParams(-1, -1));
        bannerModel = new BannerView(c);
        bannerModel.setVisibility(INVISIBLE);
        space.addView(bannerModel, new LayoutParams(-1, -1));
        column.addView(space, new LinearLayout.LayoutParams(-1, 0, 1f - PANE_SHARE));

        // the pane: logo or name, publisher, the facts, the badges, notes; it scrolls when they don't fit
        pane = new LinearLayout(c);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setBackground(Glass.pane(c, look, Glass.PANEL_RADIUS));
        paneScroll = new ScrollView(c);
        // not focusable: in touch mode the first D-pad press would only move the focus to it (the picker's cursor moves itself)
        paneScroll.setFocusable(false);
        paneScroll.setVerticalScrollBarEnabled(false);
        Glass.fadeEdges(paneScroll);
        paneScroll.setFillViewport(true);
        info = new LinearLayout(c);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(20), dp(14), dp(20), dp(14));
        logo = new ImageView(c);
        logo.setScaleType(ImageView.ScaleType.FIT_START);
        logo.setAdjustViewBounds(true);
        info.addView(logo, new LinearLayout.LayoutParams(-2, dp(40)));
        name = Glass.label(c, look, "", 22, Glass.SEMIBOLD, look.ink);
        name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(name);
        publisher = Glass.label(c, look, "", 13, Glass.REGULAR, look.muted);
        publisher.setMaxLines(2); publisher.setEllipsize(TextUtils.TruncateAt.END);
        publisher.setPadding(0, dp(4), 0, 0);
        info.addView(publisher);
        facts = new ChipFlow(c, dp(8), dp(8), false);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
        fp.topMargin = dp(12);
        info.addView(facts, fp);
        badges = new ChipFlow(c, dp(8), dp(8), false);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = dp(10);
        info.addView(badges, bp);
        notes = Glass.label(c, look, "", 13, Glass.REGULAR, look.muted);
        notes.setPadding(0, dp(10), 0, 0);
        info.addView(notes);
        paneScroll.addView(info);
        pane.addView(paneScroll, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, 0, PANE_SHARE);
        pp.topMargin = dp(8);
        column.addView(pane, pp);

        // the buttons' legend, under the pane
        legend = new ChipFlow(c, dp(4), 0, true);
        playLabel = Glass.label(c, look, "Play", 13, Glass.MEDIUM, look.ink);
        legend.addView(button("A", playLabel, null, actions::play));
        optionsLabel = Glass.label(c, look, "Options", 13, Glass.MEDIUM, look.ink);
        optionsButton = button("X", optionsLabel,
                "picker/icon_options.png", actions::options);
        modsButton = button("Y", Glass.label(c, look, "Mods / Textures", 13, Glass.MEDIUM, look.ink),
                "picker/icon_mods.png", actions::mods);
        legend.addView(optionsButton);
        legend.addView(modsButton);
        scrollHint = Glass.label(c, look, "Scroll", 13, Glass.MEDIUM, look.muted);
        scrollHint.setGravity(Gravity.CENTER);
        scrollHint.setPadding(dp(6), 0, dp(6), 0);
        scrollHint.setVisibility(GONE);
        legend.addView(scrollHint);
        legendCursor = new CursorFrame(c, look, Glass.CHIP_RADIUS);
        legendCursor.markOnlyWhileFlashing();
        // room for the flash's glow round a button, taken back from the column's padding
        int glowRoom = dp(6);
        legendCursor.setPadding(glowRoom, glowRoom, glowRoom, glowRoom);
        legendCursor.addView(legend, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(-glowRoom, dp(4) - glowRoom, -glowRoom, -glowRoom);
        column.addView(legendCursor, lp);
        View.OnLayoutChangeListener updateHint = (v, l, t, r, b, ol, ot, or, ob) -> updateScrollHint();
        paneScroll.addOnLayoutChangeListener(updateHint);
        info.addOnLayoutChangeListener(updateHint);

        // the X and Y windows open here, over everything
        windowHost = new Glass.WindowHost(c);
        windowHost.setPadding(dp(18), dp(14), dp(18), dp(14));
        windowHost.setVisibility(GONE);
        // an open window takes every tap: the pane and the buttons under it are faded out, not gone
        windowHost.setClickable(true);
        addView(windowHost, new LayoutParams(-1, -1));
    }

    private int dp(float v) { return Glass.dp(getContext(), v); }

    CursorFrame legendCursor() { return legendCursor; }

    /** The Y (Mods / Textures) button, else the X (Options) one. */
    View windowButton(boolean mods) { return mods ? modsButton : optionsButton; }

    /** One button of the legend: its letter in a round glass key, then what it does; a tap does it. */
    private View button(String key, TextView text, String icon, Runnable run) {
        Context c = getContext();
        LinearLayout b = new LinearLayout(c);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setBackground(Glass.control(c, look, Glass.CHIP_RADIUS, icon != null));
        b.setPadding(dp(8), dp(4), dp(10), dp(4));
        b.setMinimumWidth(dp(48)); b.setMinimumHeight(dp(48));
        TextView letter = Glass.label(c, look, key, 12, Glass.BOLD, look.ink);
        letter.setGravity(Gravity.CENTER);
        GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(look.tile);
        round.setStroke(Math.max(1, dp(1)), look.edge);
        letter.setBackground(round);
        int cap = Math.max(dp(22), Math.max(letter.getLineHeight(), (int) Math.ceil(letter.getPaint().measureText(key))) + dp(6));
        b.addView(letter, new LinearLayout.LayoutParams(cap, cap));
        Bitmap picture = icon == null ? null : Glass.icon(c, icon);
        if (picture != null) {
            ImageView i = new ImageView(c);
            i.setImageBitmap(picture);
            i.setColorFilter(look.ink, PorterDuff.Mode.SRC_IN);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(15), dp(15));
            ip.leftMargin = dp(7);
            b.addView(i, ip);
        }
        text.setMaxLines(2); text.setEllipsize(TextUtils.TruncateAt.END);
        text.setPadding(dp(6), 0, 0, 0);
        b.addView(text);
        b.setOnClickListener(v -> run.run());
        b.setFocusable(false); // a tap only: a focusable view would take the first D-pad press out of touch mode (the picker moves its own cursor)
        return b;
    }

    void setSafeInsets(android.graphics.Insets insets) {
        column.setPadding(dp(22) + insets.left, dp(14) + insets.top, dp(22) + insets.right, dp(14) + insets.bottom);
        windowHost.setPadding(dp(18) + insets.left, dp(14) + insets.top, dp(18) + insets.right, dp(14) + insets.bottom);
    }

    private void updateScrollHint() {
        scrollHint.setVisibility(!adding && (paneScroll.canScrollVertically(1) || paneScroll.canScrollVertically(-1)) ? VISIBLE : GONE);
    }

    /** The time and battery in the strip. */
    void status(String text) { clock.setText(text); }

    /** Scrolls the pane by a share of its height (the right stick: -1 up .. 1 down per step). */
    void scrollInfo(float by) { paneScroll.smoothScrollBy(0, Math.round(by * paneScroll.getHeight() * 0.25f)); }

    /** Shows a game, keeping the pane in place while the same game's data changes. */
    void show(Shown next) {
        Shown previous = shown;
        if (same(previous, next)) return;
        boolean changedGame = previous == null || previous.game != next.game || !TextUtils.equals(previous.id, next.id);
        shown = next;
        adding = false;
        space.setVisibility(VISIBLE);
        publisher.setMaxLines(2);
        playLabel.setText("Play");
        optionsLabel.setText("Options");
        optionsButton.setVisibility(VISIBLE);
        modsButton.setVisibility(VISIBLE);
        if (changedGame || !Objects.equals(previous.model, next.model)) requestBanner();
        else {
            showBanner();
            if (previous.logo != next.logo && !hasBannerModel && !repeating) swingPicture();
        }
        String title = next.name != null && !next.name.isEmpty() ? next.name : next.game.name;
        name.setText(title);
        logo.setContentDescription(title);
        String by = next.publisher != null && !next.publisher.isEmpty() ? next.publisher : null;
        publisher.setText(next.id == null ? "Not set up: choose it to set it up from your own copy"
                : (by != null ? by + "  ·  " : "") + (next.product != null && !next.product.isEmpty() ? next.product : next.game.code));

        facts.removeAllViews();
        facts.setVisibility(VISIBLE);
        facts.addView(ratingChip(next.rating));
        facts.addView(chip(flag(next.game.region()) + "  " + next.game.region(), null, false));
        if (next.version != null) facts.addView(chip(next.version, null, false));
        if (next.dlc) facts.addView(chip("DLC  ✓", "picker/icon_dlc.png", false));
        if (next.place != null && !next.place.equals(INTERNAL)) facts.addView(chip(next.place, "picker/icon_storage.png", false));

        badges.removeAllViews();
        for (Badge badge : next.badges) badges.addView(chip(badge.label + "  ·  " + (badge.on ? "On" : "Off"), badge.icon, badge.on));
        badges.setVisibility(next.badges.isEmpty() ? GONE : VISIBLE);

        notes.setText(next.failed ? "It stopped last time: its page opens to check its files." : "");
        notes.setVisibility(next.failed ? VISIBLE : GONE);
        if (changedGame) resetPane();
        updateScrollHint();
    }

    void showAdd() {
        if (!adding) showSummary("Add a game", "Set up a 3DS game from your own copy of it", true);
    }

    void showFolder(String title, String contents) {
        if (space.getVisibility() != GONE || !TextUtils.equals(name.getText(), title)
                || !TextUtils.equals(publisher.getText(), contents)) showSummary(title, contents, false);
    }

    private void showSummary(String title, String contents, boolean add) {
        adding = add;
        shown = null;
        requestBanner();
        space.setVisibility(add ? VISIBLE : GONE);
        name.setText(title);
        publisher.setMaxLines(add ? 2 : Integer.MAX_VALUE);
        publisher.setText(contents);
        facts.removeAllViews(); facts.setVisibility(GONE);
        badges.removeAllViews(); badges.setVisibility(GONE);
        notes.setVisibility(GONE);
        playLabel.setText(add ? "Add" : "Open");
        optionsLabel.setText("Folder");
        optionsButton.setVisibility(add ? GONE : VISIBLE);
        modsButton.setVisibility(GONE);
        resetPane();
        updateScrollHint();
    }

    private void resetPane() {
        paneScroll.scrollTo(0, 0);
        settleWords();
        if (repeating) main.postDelayed(settledChoice, REPEAT_MS);
        else cascade();
    }

    private void cascade() {
        if (!Glass.canAnimate(info) || windowOpen() || leaving) return;
        for (int i = 0; i < info.getChildCount(); i++)
            Glass.rise(info.getChildAt(i), dp(10), Math.max(0, i - 1) * 30); // logo and title share a beat
    }

    private void settleWords() {
        main.removeCallbacks(settledChoice);
        for (int i = 0; i < info.getChildCount(); i++) Glass.finishRise(info.getChildAt(i));
    }

    void moved(int side) {
        direction = side;
        long now = android.os.SystemClock.uptimeMillis();
        repeating = now - lastMove < REPEAT_MS && Glass.motionScale() > 0f;
        lastMove = now;
    }

    private void settlePicture() {
        bannerPicture.animate().cancel();
        bannerPicture.setRotationY(0f);
        bannerPicture.setScaleX(1f); bannerPicture.setScaleY(1f);
    }

    private void requestBanner() {
        bannerGeneration++;
        bannerRead = false;
        hasBannerModel = false;
        bannerModel.show(null, 0);
        settlePicture();
        showBanner();
        if (repeating) return;
        if (shown != null && shown.model != null) readBanner();
        else swingPicture();
    }

    private void swingPicture() {
        if (direction != 0 && shown != null && shown.logo != null && !windowOpen() && !leaving && Glass.canAnimate(bannerPicture)) {
            bannerPicture.setRotationY(direction * 30f);
            bannerPicture.setScaleX(0.88f); bannerPicture.setScaleY(0.88f);
            bannerPicture.animate().rotationY(0f).scaleX(1f).scaleY(1f).setDuration(Glass.SWING_MS).setInterpolator(Glass.EASE).start();
        }
    }

    /** Keep only the latest request while a read is already under way. */
    private void readBanner() {
        if (released || repeating || readingBanner || shown == null || shown.model == null) return;
        int generation = bannerGeneration;
        File file = shown.model;
        readingBanner = true;
        new Thread(() -> {
            BannerView.Model model = BannerView.read(file);
            main.post(() -> {
                readingBanner = false;
                if (released) return;
                if (generation != bannerGeneration) { readBanner(); return; }
                bannerModel.show(model, windowOpen() || leaving ? 0 : direction);
                bannerRead = true;
                hasBannerModel = model != null;
                showBanner();
                if (model == null) swingPicture();
            });
        }, "emblem-banner").start();
    }

    private void showBanner() {
        bannerModel.setVisibility(hasBannerModel && !windowOpen() && !windowHost.closing() && !leaving ? VISIBLE : INVISIBLE);
        // a flat logo a moment before the 3D banner would only flash; while moving fast it is all there is to show
        boolean awaitingModel = shown != null && shown.model != null && !bannerRead && !repeating;
        Bitmap flat = shown == null || hasBannerModel || awaitingModel ? null : shown.logo;
        Bitmap paneLogo = shown == null || !hasBannerModel ? null : shown.logo;
        Glass.showMark(bannerPicture, look, flat);
        Glass.showMark(logo, look, paneLogo);
        logo.setVisibility(paneLogo != null ? VISIBLE : GONE);
        name.setVisibility(paneLogo != null ? GONE : VISIBLE);
    }

    private static boolean same(Shown a, Shown b) {
        return a != null && a.game == b.game && TextUtils.equals(a.id, b.id) && a.logo == b.logo
                && Objects.equals(a.model, b.model)
                && TextUtils.equals(a.name, b.name) && TextUtils.equals(a.publisher, b.publisher) && TextUtils.equals(a.product, b.product)
                && TextUtils.equals(a.place, b.place) && TextUtils.equals(a.version, b.version) && a.failed == b.failed && a.dlc == b.dlc && a.rating == b.rating && sameBadges(a.badges, b.badges);
    }

    private static boolean sameBadges(List<Badge> a, List<Badge> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).label.equals(b.get(i).label) || !Objects.equals(a.get(i).icon, b.get(i).icon) || a.get(i).on != b.get(i).on) return false;
        return true;
    }

    /** A region's flag (emoji; drawn by the system's emoji font). */
    private static String flag(String region) {
        switch (region) {
            case "EUR": return "🇪🇺";
            case "JPN": return "🇯🇵";
            case "KOR": return "🇰🇷";
            case "World": return "🌐";
            default: return "🇺🇸";
        }
    }

    /** The rating: a dot in its colour and its word, on a tint of the colour. */
    private View ratingChip(Compat.Rating rating) {
        Context c = getContext();
        LinearLayout chip = new LinearLayout(c);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(10), dp(5), dp(12), dp(5));
        GradientDrawable back = new GradientDrawable();
        back.setCornerRadius(dp(Glass.CHIP_RADIUS));
        back.setColor((rating.color & 0x00FFFFFF) | 0x33000000);
        back.setStroke(Math.max(1, dp(1)), (rating.color & 0x00FFFFFF) | 0x99000000);
        chip.setBackground(back);
        View dot = new View(c);
        GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(rating.color);
        dot.setBackground(round);
        chip.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));
        TextView text = Glass.label(c, look, rating.label, 13, Glass.SEMIBOLD, look.ink);
        text.setPadding(dp(7), 0, 0, 0);
        chip.addView(text);
        return chip;
    }

    /** Enabled enhancements have a finer blue edge than a focused control. */
    private View chip(String text, String icon, boolean on) {
        Context c = getContext();
        LinearLayout chip = new LinearLayout(c);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(10), dp(5), dp(12), dp(5));
        chip.setBackground(on ? Glass.accent(c, look, Glass.CHIP_RADIUS, 1f) : Glass.tile(c, look, Glass.CHIP_RADIUS));
        Bitmap picture = icon == null ? null : Glass.icon(c, icon);
        if (picture != null) {
            ImageView i = new ImageView(c);
            i.setImageBitmap(picture);
            i.setColorFilter(look.ink, PorterDuff.Mode.SRC_IN);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(16), dp(16));
            ip.rightMargin = dp(6);
            chip.addView(i, ip);
        }
        chip.addView(Glass.label(c, look, text, 13, Glass.MEDIUM, look.ink));
        return chip;
    }

    /**
     * Opens a window (the X or Y window) over the view, on a pane of glass; the 3D banner is hidden while it is open
     * (its surface is drawn over the window). Replaces a window already open.
     */
    void openWindow(View content) {
        windowHost.removeAllViews();
        windowHost.addView(content, new LayoutParams(-1, -1));
        // the banner's surface is over every view: it goes, or it would cover the window
        bannerModel.setVisibility(INVISIBLE);
        column.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        windowHost.setVisibility(VISIBLE);
        fadeColumn();
    }

    boolean windowOpen() { return windowHost.getVisibility() == VISIBLE; }

    void finishExit() { windowHost.finishExit(); }

    /** Closes the open window: the banner and the pane are back. */
    void closeWindow() {
        if (!windowOpen()) return;
        windowHost.close(this::showBanner);
        column.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        fadeColumn();
    }

    private void fadeColumn() {
        column.animate().cancel();
        float alpha = windowOpen() ? 0f : 1f;
        if (!Glass.canAnimate(column)) column.setAlpha(alpha);
        else column.animate().alpha(alpha).setDuration(Glass.GLIDE_MS).setInterpolator(Glass.EASE).start();
    }

    /**
     * A game is starting: the strip and the banner slide up, the pane down and the legend off to the right, one after
     * another a moment apart (the game's cart slots into the grid meanwhile).
     */
    void leave() {
        leaving = true;
        settleWords();
        settlePicture();
        bannerModel.setVisibility(INVISIBLE);
        DecelerateInterpolator ease = new DecelerateInterpolator(1.6f);
        float h = getHeight(), w = getWidth();
        strip.animate().translationY(-h * 0.4f).alpha(0f).setStartDelay(0).setDuration(LEAVE_MS).setInterpolator(ease).start();
        space.animate().translationY(-h).setStartDelay(LEAVE_STAGGER_MS / 2).setDuration(LEAVE_MS).setInterpolator(ease).start();
        pane.animate().translationY(h).alpha(0f).setStartDelay(LEAVE_STAGGER_MS).setDuration(LEAVE_MS).setInterpolator(ease).start();
        legend.animate().translationX(w).alpha(0f).setStartDelay(2 * LEAVE_STAGGER_MS).setDuration(LEAVE_MS).setInterpolator(ease).start();
    }

    /** The start failed: the panes are back in their places. */
    void comeBack() {
        leaving = false;
        if (repeating) { repeating = false; readBanner(); }
        showBanner();
        for (View v : new View[]{strip, space, pane, legend}) {
            v.animate().cancel();
            v.animate().translationX(0f).translationY(0f).alpha(1f).setStartDelay(0).setDuration(LEAVE_MS).start();
        }
    }

    void pause() {
        finishExit();
        column.animate().cancel();
        column.setAlpha(windowOpen() ? 0f : 1f);
        direction = 0;
        settleWords();
        settlePicture();
        bannerModel.pause();
    }

    void resume() {
        bannerModel.resume();
        if (repeating) { repeating = false; readBanner(); }
    }

    /** Lets go of the pictures and stops animations before this view is replaced. */
    void release() {
        finishExit();
        released = true;
        settleWords();
        settlePicture();
        windowHost.removeAllViews();
        column.setAlpha(1f);
        for (View v : new View[]{column, strip, space, pane, legend}) v.animate().cancel();
        logo.setImageDrawable(null);
        bannerPicture.setImageDrawable(null);
        bannerModel.release();
        shown = null;
    }

    @Override protected void onDetachedFromWindow() {
        settleWords();
        settlePicture();
        super.onDetachedFromWindow();
    }

    /** Chips left to right, wrapping to a new line instead of running off the screen. */
    private static final class ChipFlow extends android.view.ViewGroup {
        private final int hGap, vGap;
        /** Whether each line ends at the right edge (the legend), else starts at the left (the badges). */
        private final boolean toEnd;

        ChipFlow(Context c, int hGap, int vGap, boolean toEnd) { super(c); this.hGap = hGap; this.vGap = vGap; this.toEnd = toEnd; }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec), x = 0, y = 0, line = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View chip = getChildAt(i);
                if (chip.getVisibility() == GONE) continue;
                chip.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED);
                if (x > 0 && x + chip.getMeasuredWidth() > width) { x = 0; y += line + vGap; line = 0; }
                x += chip.getMeasuredWidth() + hGap;
                line = Math.max(line, chip.getMeasuredHeight());
            }
            setMeasuredDimension(width, y + line);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l, y = 0, first = 0;
            while (first < getChildCount()) {
                // one line: the chips that fit, then placed from the left or so that the line ends at the right
                int end = first, lineWidth = 0, line = 0;
                for (; end < getChildCount(); end++) {
                    View chip = getChildAt(end);
                    if (chip.getVisibility() == GONE) continue;
                    int w = chip.getMeasuredWidth();
                    if (lineWidth > 0 && lineWidth + w > width) break;
                    lineWidth += w + hGap;
                    line = Math.max(line, chip.getMeasuredHeight());
                }
                if (end == first) end++; // a chip wider than the line still takes a line of its own
                int x = toEnd ? Math.max(0, width - (lineWidth - hGap)) : 0;
                for (int i = first; i < end; i++) {
                    View chip = getChildAt(i);
                    if (chip.getVisibility() == GONE) continue;
                    int w = chip.getMeasuredWidth(), h = chip.getMeasuredHeight(), top = y + (line - h) / 2;
                    chip.layout(x, top, x + w, top + h);
                    x += w + hGap;
                }
                y += line + vGap;
                first = end;
            }
        }
    }
}
