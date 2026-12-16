package io.github.zakuro.android;

import android.content.Context;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Setting a game up a step at a time, laid out as an older macOS installer: the steps down the left with the current one
 * highlighted, the step's page beside them, and Go Back and Continue under it. A step already passed can be opened again.
 * ExaltHome is the activity it fills: it opens the file pickers, runs the setup (ExaltSetup.run) and passes on its
 * progress.
 */
final class SetupWizard {
    /** The requests it opens file pickers with (ExaltHome.onActivityResult passes them back). */
    static final int PICK_GAME = 1, PICK_DLC = 4, PICK_UPDATE = 7, PICK_ZIPS = 8, PICK_FOLDER = 9, PICK_AZAHAR = 10;

    private enum Step {
        GAME("Select Game"), UPDATES("Updates and DLC"), EXTRAS("Extras"), STORAGE("Storage Location"), SUMMARY("Summary");
        final String title;
        Step(String title) { this.title = title; }
    }

    /** A warning's colour: the rating's yellow. */
    private static final int WARN = Compat.Rating.YELLOW.color;

    private final ExaltHome host;
    private final Glass.Look look;
    /** The choices so far; its expected is the installed game this sets up again, or null for a new one. */
    private final ExaltSetup.Request request = new ExaltSetup.Request();
    private Step step = Step.GAME;
    /** The furthest step reached: the steps up to it can be opened from the list. */
    private Step reached = Step.GAME;
    /** The game the chosen file is, once read; else why it can't be used (both null while it is read). */
    private EmblemGames.Entry game;
    private String gameProblem, dlcProblem;
    /** Counts the game files read, so the answer for one replaced since is dropped. */
    private int reading;
    /** The game this set up, once done, and what setup said about it. */
    private String finished, finishedText;
    /** Why the last setup failed, shown on the summary until another step is opened. */
    private String failure;

    private View root, highlight;
    private final TextView[] stepNames = new TextView[Step.values().length], stepDots = new TextView[Step.values().length];
    private TextView title, status;
    private ReadyTick ready;
    private Glass.Content content;
    private LinearLayout footer;
    private ScrollView scroll;

    SetupWizard(ExaltHome host, Glass.Look look, String expected) {
        this.host = host; this.look = look;
        request.expected = expected;
        request.naga = true; // unless the player unticks it
        // fork: a new game starts on the storage chosen for new games (the game list's settings)
        request.toCard = expected == null && GlobalSettings.newGamesToCard(host);
    }

    // ---- what is kept while the page is made again (turned, or back from the background) ----

    void save(Bundle out) {
        Bundle b = new Bundle();
        b.putString("step", step.name()); b.putString("reached", reached.name());
        b.putParcelable("rom", request.rom); b.putParcelable("dlc", request.dlc); b.putParcelable("update", request.update); b.putParcelable("azahar", request.azahar);
        ArrayList<Uri> uris = new ArrayList<>();
        boolean[] zips = new boolean[request.extras.size()];
        for (ExaltSetup.Extra e : request.extras) { zips[uris.size()] = e.zip; uris.add(e.uri); }
        b.putParcelableArrayList("extras", uris); b.putBooleanArray("zips", zips);
        b.putBoolean("naga", request.naga); b.putBoolean("toCard", request.toCard); b.putBoolean("shaders", request.shaders);
        b.putString("expected", request.expected);
        if (game != null) b.putStringArray("game", new String[]{game.id, game.code, game.name});
        b.putString("gameProblem", gameProblem); b.putString("dlcProblem", dlcProblem);
        b.putString("finished", finished); b.putString("finishedText", finishedText); b.putString("failure", failure);
        out.putBundle("wizard", b);
    }

    /** The page as save left it, or null when the state has none. */
    @SuppressWarnings("deprecation") // the typed getters need Android 13
    static SetupWizard restore(ExaltHome host, Glass.Look look, Bundle state) {
        Bundle b = state.getBundle("wizard");
        if (b == null) return null;
        SetupWizard w = new SetupWizard(host, look, b.getString("expected"));
        w.step = Step.valueOf(b.getString("step")); w.reached = Step.valueOf(b.getString("reached"));
        w.request.rom = b.getParcelable("rom"); w.request.dlc = b.getParcelable("dlc"); w.request.update = b.getParcelable("update"); w.request.azahar = b.getParcelable("azahar");
        ArrayList<Uri> uris = b.getParcelableArrayList("extras");
        boolean[] zips = b.getBooleanArray("zips");
        for (int i = 0; i < uris.size(); i++) w.request.extras.add(new ExaltSetup.Extra(uris.get(i), zips[i]));
        w.request.naga = b.getBoolean("naga"); w.request.toCard = b.getBoolean("toCard"); w.request.shaders = b.getBoolean("shaders", true);
        String[] g = b.getStringArray("game");
        if (g != null) w.game = EmblemGames.identified(g[0], g[1], g[2]);
        w.gameProblem = b.getString("gameProblem"); w.dlcProblem = b.getString("dlcProblem");
        w.finished = b.getString("finished"); w.finishedText = b.getString("finishedText"); w.failure = b.getString("failure");
        // the page went while the file was read
        if (w.request.rom != null && w.game == null && w.gameProblem == null) w.identifyGame(w.request.rom);
        return w;
    }

    // ---- the window ----

    private int dp(int v) { return Glass.dp(host, v); }

    private TextView text(String words, float sp, int weight, int color) {
        TextView t = Glass.label(host, look, words, sp, weight, color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    /** Makes the page's views, for ExaltHome to put over its wallpaper. */
    View view() {
        LinearLayout window = new LinearLayout(host);
        window.setBackground(Glass.pane(host, look, Glass.PANEL_RADIUS));
        window.setPadding(dp(18), dp(18), dp(18), dp(16));

        LinearLayout left = new LinearLayout(host);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(0, dp(34), dp(14), 0);
        left.addView(steps());
        left.addView(new View(host), new LinearLayout.LayoutParams(-1, 0, 1));
        TextView brand = Glass.brand(host, look);
        brand.setMaxLines(1);
        brand.setEllipsize(android.text.TextUtils.TruncateAt.END);
        left.addView(brand);
        ScrollView rail = new ScrollView(host);
        rail.setFillViewport(true);
        Glass.fadeEdges(rail);
        rail.setFocusable(false);
        rail.addView(left);
        window.addView(rail, new LinearLayout.LayoutParams(0, -1, 3));

        LinearLayout right = new LinearLayout(host);
        right.setOrientation(LinearLayout.VERTICAL);
        title = text("", 20, Glass.SEMIBOLD, look.ink);
        title.setMaxLines(1); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(dp(4), 0, 0, dp(10));
        LinearLayout heading = new LinearLayout(host);
        ready = new ReadyTick(host);
        ready.setVisibility(View.GONE);
        heading.addView(ready, new LinearLayout.LayoutParams(dp(26), dp(26)));
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        right.addView(heading);
        content = new Glass.Content(host);
        content.setPadding(dp(18), dp(16), dp(18), dp(16));
        scroll = new ScrollView(host);
        scroll.setFocusable(false); // the D-pad goes from line to line
        Glass.fadeEdges(scroll);
        scroll.addView(content);
        scroll.setBackground(Glass.tile(host, look, Glass.ROW_RADIUS));
        scroll.setClipToOutline(true);
        right.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        footer = new LinearLayout(host);
        footer.setGravity(Gravity.END);
        footer.setPadding(0, dp(12), 0, 0);
        android.widget.HorizontalScrollView buttons = new android.widget.HorizontalScrollView(host);
        buttons.setFillViewport(true);
        buttons.setFocusable(false);
        buttons.addView(footer);
        right.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        window.addView(right, new LinearLayout.LayoutParams(0, -1, 8));

        FrameLayout page = new FrameLayout(host);
        page.addView(window, new FrameLayout.LayoutParams(-1, -1));
        // a margin of wallpaper round the window, clear of a notch
        int sides = dp(24), ends = dp(20);
        page.setPadding(sides, ends, sides, ends);
        page.setOnApplyWindowInsetsListener((v, all) -> {
            android.graphics.Insets cutout = all.getInsets(android.view.WindowInsets.Type.displayCutout());
            v.setPadding(sides + cutout.left, ends + cutout.top, sides + cutout.right, ends + cutout.bottom);
            return all;
        });
        root = page;
        show();
        return page;
    }

    /** The steps' list: a line for each over a highlight that glides to the current one. */
    private View steps() {
        FrameLayout list = new FrameLayout(host);
        highlight = new View(host) {
            @Override public void onVisibilityAggregated(boolean visible) {
                super.onVisibilityAggregated(visible);
                if (!visible) {
                    animate().cancel();
                    setTranslationY(((View) stepDots[step.ordinal()].getParent()).getTop());
                }
            }

            @Override protected void onDetachedFromWindow() { animate().cancel(); super.onDetachedFromWindow(); }
        };
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(look.chosen());
        fill.setCornerRadius(dp(Glass.ROW_RADIUS));
        highlight.setBackground(fill);
        list.addView(highlight, new FrameLayout.LayoutParams(-1, 0));
        LinearLayout lines = new LinearLayout(host);
        lines.setOrientation(LinearLayout.VERTICAL);
        for (Step s : Step.values()) {
            LinearLayout line = new LinearLayout(host);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(10), 0, dp(8), 0);
            TextView dot = Glass.label(host, look, "", 13, Glass.BOLD, look.onAccent());
            dot.setGravity(Gravity.CENTER);
            int diameter = Math.max(dp(18), dot.getLineHeight());
            line.addView(dot, new LinearLayout.LayoutParams(diameter, diameter));
            TextView name = Glass.label(host, look, s.title, 15, Glass.MEDIUM, look.muted);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, -2, 1);
            np.leftMargin = dp(10);
            line.addView(name, np);
            line.setBackground(host.focusRow());
            line.setTag("step:" + s.name());
            line.setOnClickListener(v -> open(s));
            stepDots[s.ordinal()] = dot; stepNames[s.ordinal()] = name;
            line.setMinimumHeight(dp(48));
            line.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (s == step) placeHighlight(v);
            });
            lines.addView(line, new LinearLayout.LayoutParams(-1, -2));
        }
        list.addView(lines);
        return list;
    }

    /** The current step bold on the highlight, the ones passed ticked; only the ones passed can be opened. */
    private void showSteps() {
        boolean done = finished != null;
        for (Step s : Step.values()) {
            int i = s.ordinal();
            boolean current = s == step && !done, passed = done || i < reached.ordinal() && !current;
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(current ? look.chosen() : passed ? look.cursor : look.faint);
            if (current) dot.setStroke(dp(3), look.cursor);
            stepDots[i].setBackground(dot);
            stepDots[i].setText(passed ? "✓" : "");
            stepNames[i].setTextColor(current ? look.ink : look.muted);
            stepNames[i].setTypeface(Glass.font(host, current ? Glass.SEMIBOLD : Glass.MEDIUM));
            View line = (View) stepDots[i].getParent();
            boolean open = canOpen(s);
            line.setEnabled(open); line.setFocusable(open);
            line.setContentDescription(s.title + (current ? ", current step" : passed ? ", done" : ""));
        }
        highlight.setVisibility(done ? View.INVISIBLE : View.VISIBLE);
        View current = (View) stepDots[step.ordinal()].getParent();
        if (current.isLaidOut()) placeHighlight(current);
    }

    private void placeHighlight(View line) {
        android.view.ViewGroup.LayoutParams p = highlight.getLayoutParams();
        highlight.animate().cancel();
        if (p.height == 0 || !Glass.canAnimate(highlight)) highlight.setTranslationY(line.getTop());
        else if (highlight.getTranslationY() != line.getTop()) highlight.animate().translationY(line.getTop()).setDuration(Glass.GLIDE_MS).setInterpolator(Glass.EASE).start();
        if (p.height != line.getHeight()) { p.height = line.getHeight(); highlight.setLayoutParams(p); }
        line.post(() -> {
            if (line.isAttachedToWindow() && line == stepDots[step.ordinal()].getParent())
                line.requestRectangleOnScreen(new android.graphics.Rect(0, 0, line.getWidth(), line.getHeight()), true);
        });
    }

    private boolean canOpen(Step s) {
        return finished == null && !host.busy() && s != step && s.ordinal() <= reached.ordinal() && (s == Step.GAME || game != null);
    }

    private void open(Step s) {
        if (!canOpen(s)) return;
        boolean forward = s.ordinal() > step.ordinal();
        step = s;
        failure = null;
        show();
        scroll.scrollTo(0, 0);
        content.enter(forward);
    }

    /** Goes back a step (the pad's B, Back, Go Back); false on the first step or when done, which leave the page. */
    boolean back() {
        if (host.busy()) return true;
        if (finished != null || step == Step.GAME) return false;
        open(Step.values()[step.ordinal() - 1]);
        return true;
    }

    private void next() {
        Step following = Step.values()[step.ordinal() + 1];
        if (reached.ordinal() < following.ordinal()) reached = following;
        open(following);
    }

    // ---- the pages ----

    /** Fills the page for where setup is. The focus stays on the line that had it, else goes to the button to press next. */
    void show() { show(true); }

    /** keep false: the focus goes to the button to press next (a file was read, and Continue can be pressed now). */
    private void show(boolean keep) {
        if (root == null) return;
        View had = keep ? root.findFocus() : null;
        Object kept = had == null ? null : had.getTag();
        content.removeAllViews();
        footer.removeAllViews();
        status = null;
        showSteps();
        if (host.busy()) { showWorking(); return; }
        if (finished != null) { showFinished(); return; }
        title.setText(step.title);
        String blocked = null;
        switch (step) {
            case GAME: blocked = fillGame(); break;
            case UPDATES: fillUpdates(); break;
            case EXTRAS: fillExtras(); break;
            case STORAGE: blocked = fillStorage(); break;
            case SUMMARY: fillSummary(); break;
        }
        foot(step == Step.GAME ? "Cancel" : "Go Back", false, v -> { if (!back()) host.leaveSetup(); });
        Button go = foot(step == Step.SUMMARY ? "Set Up" : "Continue", true, v -> { if (step == Step.SUMMARY) host.setUp(request); else next(); });
        if (blocked != null) { go.setEnabled(false); go.setFocusable(false); go.setAlpha(0.45f); }
        View first = null;
        for (int i = 0; i < content.getChildCount() && first == null; i++) if (content.getChildAt(i).isFocusable()) first = content.getChildAt(i);
        focus(kept, blocked == null ? go : first != null ? first : (View) footer.getChildAt(0));
    }

    private void focus(Object kept, View otherwise) {
        View same = kept == null ? null : root.findViewWithTag(kept);
        View to = same != null && same.isEnabled() && same.isFocusable() ? same : otherwise;
        to.post(() -> { if (to.isAttachedToWindow()) to.requestFocusFromTouch(); });
    }

    private Button foot(String label, boolean primary, View.OnClickListener click) {
        Button b = host.button(label, primary, click);
        b.setTag("foot:" + label);
        b.setMinWidth(dp(132));
        b.setMinHeight(dp(48));
        b.setPadding(dp(18), 0, dp(18), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(10);
        footer.addView(b, lp);
        return b;
    }

    private void action(String label, View.OnClickListener click) { action(label, false, click); }

    private void action(String label, boolean primary, View.OnClickListener click) {
        Button b = host.button(label, primary, click);
        b.setTag(label);
        content.addView(b);
    }

    private void heading(String words) {
        TextView t = text(words, 16, Glass.SEMIBOLD, look.ink);
        t.setPadding(0, content.getChildCount() == 0 ? 0 : dp(16), 0, dp(4));
        content.addView(t);
    }

    private void say(String words) {
        TextView t = text(words, 14, Glass.REGULAR, look.muted);
        t.setPadding(0, dp(2), 0, dp(6));
        content.addView(t);
    }

    /** Something to read first: on a tint of its colour. */
    private void notice(String words, int color) {
        TextView t = text(words, 14, Glass.MEDIUM, look.ink);
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable back = new GradientDrawable();
        back.setColor((color & 0x00FFFFFF) | 0x2E000000);
        back.setStroke(dp(1), (color & 0x00FFFFFF) | 0x99000000);
        back.setCornerRadius(dp(Glass.ROW_RADIUS));
        t.setBackground(back);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(8), 0, dp(8));
        content.addView(t, lp);
    }

    /** The game file, which game it is and how well it runs. Returns why Continue has to wait, or null. */
    private String fillGame() {
        if (request.expected != null) say("Setting up " + EmblemGames.entry(request.expected).name + " again.");
        if (request.rom == null) {
            say("Choose your own copy of the game: a decrypted .3ds, .cci or .cia file. 3comp reads which game it is and whether "
                    + "it has been tested.");
            action("Choose the game file", true, v -> host.pickFile(PICK_GAME));
            // fork: several games at once (BatchSetup)
            if (request.expected == null) {
                heading("Several games at once");
                say("Choose the folder your games are in: 3comp finds every game in it and sets up the ones you tick, one after another.");
                action("Set up a folder of games", v -> host.openBatch());
            }
            return "no file";
        }
        heading(ExaltSetup.displayName(host, request.rom));
        if (gameProblem != null) {
            notice(gameProblem, look.danger());
            action("Choose another file", true, v -> host.pickFile(PICK_GAME));
            return gameProblem;
        }
        if (game == null) { say("Reading the file…"); return "reading"; }
        say(game.name + "  ·  " + game.region() + (game.code.isEmpty() ? "" : "  ·  " + game.code));
        Compat.Rating rating = Compat.rating(host, game.id);
        if (rating == Compat.Rating.GREEN) notice("Tested: this game can be played from start to finish.", rating.color);
        else if (rating == Compat.Rating.YELLOW) notice("Tested: this game gets in-game, but it has problems.", rating.color);
        else notice("Not confirmed to run: no test shows this release starting, so it may not start or may have problems. "
                + "You can still set it up and try it.", rating.color);
        if (request.expected == null && installed()) notice("This game is set up already. Setting it up again replaces its game "
                + "file and code; its saves, settings, mods and textures stay.", WARN);
        action("Choose another file", v -> host.pickFile(PICK_GAME));
        heading("Saves from Azahar (optional)");
        say("Choose Azahar's folder: the one picked when Azahar was set up, or the sdmc folder inside it. 3comp finds this "
                + "game's save there by its title ID and brings it in once the game is installed."
                + (installed() ? " The saves this game has now are kept as a recovery copy." : ""));
        if (request.azahar != null) say("Chosen: " + ExaltSetup.extraName(host, new ExaltSetup.Extra(request.azahar, false)));
        action(request.azahar == null ? "Choose the Azahar folder" : "Choose another folder", v -> host.pickFolder(PICK_AZAHAR));
        if (request.azahar != null) action("Don't import saves", v -> { request.azahar = null; show(); });
        return null;
    }

    private boolean installed() { return game != null && EmblemGames.installed(host).contains(game.id); }

    private String updateName() { return request.update == null ? null : ExaltSetup.displayName(host, request.update); }

    private void fillUpdates() {
        boolean kept = installed() && host.hasInstalledUpdate(game.id);
        heading("Game update");
        if (request.update != null) say("Chosen: " + updateName());
        else say(kept ? "The game keeps the update it has unless you choose another." : "None chosen: the game is set up as it was released.");
        action(request.update == null ? "Choose an update file (.cia)" : "Choose another update file", v -> host.pickFile(PICK_UPDATE));
        if (request.update != null) action(kept ? "Keep the installed update" : "Set up without an update", v -> { request.update = null; show(); });
        String tradeOff = ExaltHome.updateTradeOff(game);
        if (!tradeOff.isEmpty()) notice(tradeOff, WARN);

        heading("DLC");
        say("DLC is optional, and not every game has any. If you have this game's DLC as a decrypted .cia, add it here.");
        if (dlcProblem != null) notice(dlcProblem, look.danger());
        else if (request.dlc != null) say("Chosen: " + ExaltSetup.displayName(host, request.dlc));
        action(request.dlc == null ? "Add the DLC" : "Choose another DLC file", v -> host.pickFile(PICK_DLC));
        if (request.dlc != null) action("Set up without DLC", v -> { request.dlc = null; show(); });
    }

    private void fillExtras() {
        say("Optional: HD texture packs and mods, as ZIP, 7z or RAR files or as folders. 3comp tells which is which.");
        notice("Mods added here are built into the game's code: taking one out later means rebuilding the code. HD textures can "
                + "be switched off and on at any time.", WARN);
        for (ExaltSetup.Extra e : new ArrayList<>(request.extras))
            action("Remove  ·  " + ExaltSetup.extraName(host, e), v -> { request.extras.remove(e); show(); });
        action("Add ZIP, 7z or RAR files", v -> host.pickZips(PICK_ZIPS));
        action("Add a folder", v -> host.pickFolder(PICK_FOLDER));
        if (request.extras.size() > 1) say("They are added from the top down: where two texture packs draw the same texture, the lower one wins.");
        if (game.awakeningMods) {
            heading("Fire Emblem Awakening");
            content.addView(tick(new CheckBox(host), "Naga's Tear (experimental)", request.naga, on -> request.naga = on));
            say("You receive Naga's Tear the next time you enter the world map: Robin and Chrom find it, and Recall Fate appears in "
                    + "the map menu during battles. It can be switched off or on later in the game's menu.");
        }
    }

    /** Where the game goes, and whether it fits. Returns why Continue has to wait, or null. */
    private String fillStorage() {
        boolean installed = installed(), cardIn = GameStorage.card(host) != null;
        if (installed) request.toCard = GameStorage.place(host, game.id) != GameStorage.Place.INTERNAL;
        else if (!cardIn) request.toCard = false;
        if (installed) say("This game is on " + (request.toCard ? "the microSD card" : "internal storage") + " and stays there. It can be moved from the game list.");
        else {
            // one choice of two: radio buttons, as tapping the ticked one must keep it
            RadioButton internal = tick(new RadioButton(host), String.format(Locale.ROOT, "Internal storage  ·  %.1f GB free",
                    GameStorage.internalFree(host) / 1e9), !request.toCard, on -> choose(on, false));
            RadioButton card = tick(new RadioButton(host), cardIn ? String.format(Locale.ROOT, "microSD card  ·  %.1f GB free", GameStorage.cardFree(host) / 1e9)
                    : "microSD card  ·  none in this device", request.toCard, on -> choose(on, true));
            card.setEnabled(cardIn); card.setFocusable(cardIn); card.setAlpha(cardIn ? 1f : 0.45f);
            content.addView(internal); content.addView(card);
            if (cardIn) say("On the card: the game, its DLC, HD textures and HD movies. Its code, update, shader cache and saves stay on "
                    + "internal storage, which is faster.");
        }
        ExaltSetup.Space space = ExaltSetup.Space.of(host, request);
        heading("Space");
        say(String.format(Locale.ROOT, "Once set up, the game takes about %.1f GB.", space.kept / 1e9));
        String needs = String.format(Locale.ROOT, "Setup needs %.1f GB free on internal storage", space.internal / 1e9);
        if (space.card > 0) needs += String.format(Locale.ROOT, " and %.1f GB on the microSD card", space.card / 1e9);
        say(needs + ", which leaves room for the build and for what you add later.");
        for (ExaltSetup.Extra e : request.extras) if (!e.zip) { say("The folders you added aren't counted."); break; }
        String problem = space.problem(host);
        if (problem != null) notice(problem + " Free some space" + (installed || !cardIn ? "." : ", or choose the other storage."), look.danger());
        return problem;
    }

    /** The storage chosen: the page again, after the tick has drawn. */
    private void choose(boolean on, boolean toCard) {
        if (!on || request.toCard == toCard) return;
        request.toCard = toCard;
        content.post(this::show);
    }

    private void fillSummary() {
        if (failure != null) notice(failure, look.danger());
        row("Game", game.name + "  ·  " + game.region());
        row("Update", request.update != null ? updateName() : installed() && host.hasInstalledUpdate(game.id) ? "The one installed" : "None");
        row("DLC", request.dlc != null ? ExaltSetup.displayName(host, request.dlc) : "None");
        if (request.azahar != null) row("Saves", "From Azahar");
        List<String> names = new ArrayList<>();
        for (ExaltSetup.Extra e : request.extras) names.add(ExaltSetup.extraName(host, e));
        if (game.awakeningMods && request.naga) names.add("Naga's Tear");
        row("Extras", names.isEmpty() ? "None" : String.join(", ", names));
        row("Storage", (request.toCard ? "microSD card" : "Internal storage")
                + String.format(Locale.ROOT, ", about %.1f GB", ExaltSetup.Space.of(host, request).kept / 1e9));
        say("3comp builds the game's code for this device: about " + (request.update != null ? "20 minutes to an hour with an update"
                : "5 to 15 minutes") + ". Keep 3comp open and the device charging." + (installed() ? " Your saves stay as they are." : ""));
        content.addView(tick(new CheckBox(host), "Precompile shaders", request.shaders, on -> request.shaders = on));
        say("After the build, 3comp prepares this device's graphics driver for the game: the shaders every game uses, and those "
                + "of scenes already played here. A new scene still prepares its own the first time it appears. The shader cache "
                + "stays on internal storage, which is faster.");
    }

    private void row(String name, String value) {
        LinearLayout line = new LinearLayout(host);
        line.setPadding(0, dp(5), 0, dp(5));
        line.addView(text(name, 15, Glass.MEDIUM, look.muted), new LinearLayout.LayoutParams(dp(96), -2));
        line.addView(text(value, 15, Glass.MEDIUM, look.ink), new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(line);
    }

    private void showWorking() {
        title.setText("Setting up " + (game != null ? game.name : "the game"));
        ProgressBar progress = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(look.cursor));
        content.addView(progress, new LinearLayout.LayoutParams(-1, dp(6)));
        status = text(host.workStatus(), 16, Glass.MEDIUM, look.ink);
        status.setPadding(0, dp(14), 0, dp(14));
        content.addView(status);
        say("Keep 3comp open and the device charging. The screen stays on.");
        Button stop = foot("Stop", false, v -> { host.stopWork(); status.setText("Stopping…"); });
        focus(null, stop);
    }

    private void showFinished() {
        title.setText(EmblemGames.entry(finished).name + " is ready");
        title.setMaxLines(2);
        ready.setVisibility(View.VISIBLE);
        content.enter(true);
        notice(finishedText, look.cursor);
        action("Add an icon to the home screen", v -> android.widget.Toast.makeText(host, HomeShortcut.add(host, finished), android.widget.Toast.LENGTH_LONG).show());
        action("Saves, mods and settings", v -> host.openGamePage(finished));
        foot("Games", false, v -> host.games());
        focus(null, foot("Play", true, v -> host.play(finished)));
    }

    private interface Toggle { void on(boolean v); }

    private <B extends CompoundButton> B tick(B c, String label, boolean on, Toggle t) {
        c.setText(label); c.setTag(label); c.setTextSize(16); c.setTextColor(look.ink); c.setTypeface(Glass.font(host, Glass.REGULAR));
        c.setButtonTintList(android.content.res.ColorStateList.valueOf(look.cursor));
        c.setChecked(on);
        c.setPadding(dp(8), 0, dp(14), 0);
        c.setBackground(host.focusRow());
        c.setOnCheckedChangeListener((b, v) -> t.on(v));
        c.setMinHeight(dp(52));
        c.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return c;
    }

    // ---- files chosen ----

    /** What a file picker opened from here gave (one file, or several ZIPs). */
    void picked(int pick, List<Uri> uris) {
        Uri uri = uris.get(0);
        switch (pick) {
            case PICK_GAME: identifyGame(uri); break;
            case PICK_DLC: request.dlc = uri; checkDlc(); break;
            case PICK_UPDATE: request.update = uri; break;
            case PICK_AZAHAR: request.azahar = uri; break;
            default:
                for (Uri u : uris) {
                    boolean there = false;
                    for (ExaltSetup.Extra e : request.extras) there |= e.uri.equals(u);
                    if (!there) request.extras.add(new ExaltSetup.Extra(u, pick == PICK_ZIPS));
                }
        }
        show();
    }

    private interface Identified { void answer(EmblemGames.Entry found, String problem); }

    /** Reads which game the files are, on a worker thread; the answer comes on the main thread. */
    private void identify(Uri rom, Uri dlc, Identified then) {
        Context app = host.getApplicationContext();
        String expected = request.expected;
        new Thread(() -> {
            EmblemGames.Entry found = null;
            String problem = null;
            try {
                EmblemGames.Entry read = ExaltSetup.identify(app, rom, dlc);
                EmblemGames.checkSetup(read, expected);
                found = read;
            } catch (IOException e) { problem = e.getMessage(); }
            EmblemGames.Entry is = found;
            String why = problem;
            host.runOnUiThread(() -> then.answer(is, why));
        }, "setup-identify").start();
    }

    private void identifyGame(Uri rom) {
        request.rom = rom;
        EmblemGames.Entry before = game;
        game = null; gameProblem = null;
        int mine = ++reading;
        identify(rom, null, (found, problem) -> {
            if (mine != reading) return;
            gameProblem = problem;
            game = found;
            // an update and DLC chosen for another game don't come along
            if (before != null && (game == null || !before.id.equals(game.id))) { request.update = null; request.dlc = null; dlcProblem = null; }
            if (game != null && request.dlc != null) checkDlc();
            show(false);
        });
    }

    /** DLC that isn't this game's is said now, not once the game is copied, and left out. */
    private void checkDlc() {
        Uri dlc = request.dlc;
        dlcProblem = null;
        identify(request.rom, dlc, (found, problem) -> {
            if (!dlc.equals(request.dlc) || problem == null) return;
            request.dlc = null;
            dlcProblem = problem;
            show();
        });
    }

    /** Back from another page: shown again. */
    void returned() { show(); }

    // ---- the setup's progress ----

    /** What the running setup says. */
    void working(String text) {
        if (status == null) show();
        else status.setText(text);
    }

    /** The setup stopped or failed before the game was installed: the summary says why, with the choices kept. */
    void failed(String text) {
        failure = text;
        step = reached = Step.SUMMARY;
        show();
    }

    private final class ReadyTick extends View {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ValueAnimator draw = ValueAnimator.ofFloat(0f, 1f);

        ReadyTick(Context c) {
            super(c);
            pen.setColor(look.cursor);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeWidth(dp(2));
            draw.setDuration(Glass.FINISH_MS);
            draw.setInterpolator(Glass.EASE);
            draw.addUpdateListener(a -> invalidate());
        }

        @Override protected void onDraw(Canvas canvas) {
            float t = draw.isStarted() ? draw.getAnimatedFraction() : 1f;
            float w = getWidth();
            canvas.drawArc(w * .08f, w * .08f, w * .92f, w * .92f, -90, Math.min(360f, t * 540f), false, pen);
            float tick = Math.max(0f, 3f * t - 2f);
            if (tick <= 0f) return;
            float first = Math.min(1f, tick * 3f);
            canvas.drawLine(w * .29f, w * .51f, w * (.29f + .14f * first), w * (.51f + .14f * first), pen);
            if (tick > 1f / 3f) {
                float second = (tick * 3f - 1f) / 2f;
                canvas.drawLine(w * .43f, w * .65f, w * (.43f + .29f * second), w * (.65f - .32f * second), pen);
            }
        }

        @Override protected void onDetachedFromWindow() { draw.cancel(); super.onDetachedFromWindow(); }
    }

    void done(String id, String text) {
        finished = id;
        finishedText = text;
        step = reached = Step.SUMMARY;
        show();
        if (ready != null && Glass.canAnimate(ready)) {
            ready.draw.start();
            Glass.pop(stepDots[step.ordinal()]);
        }
    }
}
