package io.github.zakuro.android;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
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
 * Fork: setting up every game of a folder in one go. The player picks the folder their games are in; 3comp reads which
 * games it holds (LibraryScan), lists them with what it found for each (update, DLC, whether it is set up already), and
 * sets the ticked ones up one after another with the same setup a single game gets (ExaltSetup.run). A game that fails
 * is reported and the next one goes on. The games a run hasn't done yet are kept (BatchQueue), so one that was
 * stopped, or that the app was closed in, carries on from the start page.
 *
 * <p>ExaltHome is the activity it fills, as it is for SetupWizard: it opens the folder picker, runs the job (its Work,
 * which outlives the page) and passes its progress on. What was found is kept for as long as the app's process lives,
 * so the page made again (turned, or back from the background) shows the same list.
 */
final class BatchSetup {
    /** The request its folder picker is opened with (ExaltHome.onActivityResult passes the answer back). */
    static final int PICK_LIBRARY = 12;
    private static final String FOLDER_PREF = "batch_folder";
    private static final int WARN = Compat.Rating.YELLOW.color;

    /** A game of the list. */
    static final class Item {
        final LibraryScan.Game game;
        /** set up already when the folder was read */
        final boolean installed;
        boolean chosen;
        Item(LibraryScan.Game game, boolean installed) { this.game = game; this.installed = installed; chosen = !installed; }
    }

    /** What the page shows, kept while the app's process lives. */
    static final class State {
        Uri folder;
        /** reading the folder: what it says, and the player's Stop */
        volatile boolean scanning, scanStop;
        volatile String scanStatus = "";
        String problem;
        List<Item> items;
        List<String> skipped = new ArrayList<>();
        boolean cut;
        /** the choices for all of them */
        boolean updates, dlc = true, toCard, shaders = true;
        /** the finished run: a line per game */
        volatile List<String> outcome;
        volatile String outcomeTitle;
        /** when the run and its game began and when it last said something new (SystemClock.elapsedRealtime; 0: no run) */
        volatile long runStarted, gameStarted, saidAt;
    }

    private static State kept; // main thread
    private static BatchSetup shown; // the page on screen, for the reading thread's progress

    private final ExaltHome host;
    private final Glass.Look look;
    private final State state;
    private final Handler main = new Handler(Looper.getMainLooper());

    private View root;
    private TextView title, status, space;
    private Glass.Content content;
    private LinearLayout footer;
    private ScrollView scroll;
    private Button go;
    /** the working page's clock: how long the run, its game and its step have taken, so a slow build doesn't look stuck */
    private TextView clock;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (clock == null) return;
            clock.setText(clockWords(android.os.SystemClock.elapsedRealtime(), state.runStarted, state.gameStarted, state.saidAt));
            main.postDelayed(this, 1000);
        }
    };

    private static String span(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? s / 3600 + " h " + s % 3600 / 60 + " min" : s >= 60 ? s / 60 + " min " + s % 60 + " s" : s + " s";
    }

    /** The clock's line: the times a run has taken (each 0 when not known). */
    static String clockWords(long now, long run, long game, long said) {
        if (run == 0) return "";
        String words = "Working for " + span(now - run);
        if (game != 0) words += "  ·  this game for " + span(now - game);
        if (said != 0 && now - said >= 60_000) words += "  ·  this step for " + span(now - said)
                + "\nStill working: building a large game can stay on one step for 20 minutes or more.";
        return words;
    }

    BatchSetup(ExaltHome host, Glass.Look look) {
        this.host = host; this.look = look;
        if (kept == null) {
            kept = new State();
            kept.toCard = GlobalSettings.newGamesToCard(host);
        }
        state = kept;
    }

    private int dp(int v) { return Glass.dp(host, v); }

    private TextView text(String words, float sp, int weight, int color) {
        TextView t = Glass.label(host, look, words, sp, weight, color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    /** Makes the page's views, for ExaltHome to put over its wallpaper. */
    View view() {
        LinearLayout window = new LinearLayout(host);
        window.setOrientation(LinearLayout.VERTICAL);
        window.setBackground(Glass.pane(host, look, Glass.PANEL_RADIUS));
        window.setPadding(dp(18), dp(18), dp(18), dp(16));
        title = text("", 20, Glass.SEMIBOLD, look.ink);
        title.setMaxLines(2);
        title.setPadding(dp(4), 0, 0, dp(10));
        window.addView(title);
        content = new Glass.Content(host);
        content.setPadding(dp(18), dp(16), dp(18), dp(16));
        scroll = new ScrollView(host);
        scroll.setFocusable(false); // the D-pad goes from line to line
        Glass.fadeEdges(scroll);
        scroll.addView(content);
        scroll.setBackground(Glass.tile(host, look, Glass.ROW_RADIUS));
        scroll.setClipToOutline(true);
        window.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        footer = new LinearLayout(host);
        footer.setGravity(Gravity.END);
        footer.setPadding(0, dp(12), 0, 0);
        android.widget.HorizontalScrollView buttons = new android.widget.HorizontalScrollView(host);
        buttons.setFillViewport(true);
        buttons.setFocusable(false);
        buttons.addView(footer);
        window.addView(buttons, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout page = new FrameLayout(host);
        page.addView(window, new FrameLayout.LayoutParams(-1, -1));
        int sides = dp(24), ends = dp(20);
        page.setPadding(sides, ends, sides, ends);
        page.setOnApplyWindowInsetsListener((v, all) -> {
            android.graphics.Insets cutout = all.getInsets(android.view.WindowInsets.Type.displayCutout());
            v.setPadding(sides + cutout.left, ends + cutout.top, sides + cutout.right, ends + cutout.bottom);
            return all;
        });
        root = page;
        shown = this;
        show();
        return page;
    }

    /** The page is gone (ExaltHome.onDestroy): the reading thread and a running job go on without it. */
    void detach() {
        if (shown == this) shown = null;
        main.removeCallbacks(tick);
        clock = null;
    }

    // ---- the pages ----

    void show() {
        if (root == null) return;
        content.removeAllViews();
        footer.removeAllViews();
        status = null; space = null; go = null;
        main.removeCallbacks(tick);
        clock = null;
        if (host.busy()) showWorking();
        else if (state.outcome != null) showOutcome();
        else if (state.scanning) showScanning();
        else if (state.items != null) showList();
        else showStart();
    }

    private Button foot(String label, boolean primary, View.OnClickListener click) {
        Button b = host.button(label, primary, click);
        b.setMinWidth(dp(132));
        b.setMinHeight(dp(48));
        b.setPadding(dp(18), 0, dp(18), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(10);
        footer.addView(b, lp);
        return b;
    }

    private Button action(String label, boolean primary, View.OnClickListener click) {
        Button b = host.button(label, primary, click);
        content.addView(b);
        return b;
    }

    private void heading(String words) {
        TextView t = text(words, 16, Glass.SEMIBOLD, look.ink);
        t.setPadding(0, content.getChildCount() == 0 ? 0 : dp(16), 0, dp(4));
        content.addView(t);
    }

    private TextView say(String words) {
        TextView t = text(words, 14, Glass.REGULAR, look.muted);
        t.setPadding(0, dp(2), 0, dp(6));
        content.addView(t);
        return t;
    }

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

    private interface Toggle { void on(boolean v); }

    private <B extends CompoundButton> B tick(B c, String label, boolean on, Toggle t) {
        c.setText(label); c.setTextSize(16); c.setTextColor(look.ink); c.setTypeface(Glass.font(host, Glass.REGULAR));
        c.setButtonTintList(android.content.res.ColorStateList.valueOf(look.cursor));
        c.setChecked(on);
        c.setPadding(dp(8), dp(6), dp(14), dp(6));
        c.setBackground(host.focusRow());
        c.setOnCheckedChangeListener((b, v) -> t.on(v));
        c.setMinHeight(dp(52));
        c.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return c;
    }

    private void focus(View to) { to.post(() -> { if (to.isAttachedToWindow()) to.requestFocusFromTouch(); }); }

    private static Uri lastFolder(Context c) {
        String kept = Exalt.prefs(c).getString(FOLDER_PREF, null);
        if (kept == null) return null;
        Uri uri = Uri.parse(kept);
        // only while the permission taken for it is still held
        for (android.content.UriPermission p : c.getContentResolver().getPersistedUriPermissions())
            if (p.isReadPermission() && p.getUri().equals(uri)) return uri;
        return null;
    }

    private static String folderName(Uri tree) {
        try {
            String path = android.provider.DocumentsContract.getTreeDocumentId(tree);
            String name = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf(':')) + 1);
            return name.isEmpty() ? path : name;
        } catch (RuntimeException e) { return "the folder"; }
    }

    private void showStart() {
        title.setText("Set up a folder of games");
        say("Choose the folder your games are in. 3comp looks through it and its subfolders (" + LibraryScan.MAX_DEPTH + " levels down) for your "
                + "own decrypted .3ds, .cci and .cia files, reads which game each one is, and lists them. Nothing is copied or changed "
                + "until you press Set Up.");
        say("A game's update and DLC .cia files in the same folder are matched to it.");
        if (state.problem != null) notice(state.problem, look.danger());
        BatchQueue.Saved left = BatchQueue.load(host);
        Button carryOn = null;
        if (left != null) {
            int n = left.games.size();
            notice("The last run didn't finish: " + n + (n == 1 ? " game is" : " games are") + " left (" + BatchQueue.names(left, 4) + ").", WARN);
            carryOn = action(n == 1 ? "Carry on with the game left" : "Carry on with the " + n + " games left", true, v -> resume(left));
            action("Forget the games left", false, v -> { BatchQueue.clear(host); show(); });
        }
        Button choose = action("Choose the games folder", left == null, v -> host.pickLibrary());
        Uri last = lastFolder(host);
        if (last != null) action("Look through " + folderName(last) + " again", false, v -> scan(last));
        foot("Back", false, v -> host.games());
        focus(carryOn != null ? carryOn : choose);
    }

    private void showScanning() {
        title.setText("Looking through " + folderName(state.folder));
        ProgressBar progress = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(look.cursor));
        content.addView(progress, new LinearLayout.LayoutParams(-1, dp(6)));
        status = text(state.scanStatus, 16, Glass.MEDIUM, look.ink);
        status.setPadding(0, dp(14), 0, dp(14));
        content.addView(status);
        say("Each file is read where it is to see which game it is. A large folder on a slow card can take a minute.");
        focus(foot("Stop", false, v -> { state.scanStop = true; status.setText("Stopping…"); }));
    }

    private String describe(Item item) {
        LibraryScan.Game g = item.game;
        StringBuilder line = new StringBuilder(g.entry.name).append("  ·  ").append(g.entry.region());
        Compat.Rating rating = Compat.rating(host, g.entry.id);
        line.append("  ·  ").append(rating == Compat.Rating.GREEN ? "Playable" : rating == Compat.Rating.YELLOW ? "In-game" : "Untested");
        if (item.installed) line.append("  ·  set up already");
        line.append('\n').append(g.rom.path());
        if (g.rom.size > 0) line.append(String.format(Locale.ROOT, "  ·  %.2f GB", g.rom.size / 1e9));
        if (g.update != null) line.append("\nUpdate: ").append(g.update.name);
        if (g.dlc != null) line.append("\nDLC: ").append(g.dlc.name);
        if (!g.duplicates.isEmpty()) line.append("\nLeft out, the same game: ").append(String.join(", ", g.duplicates));
        return line.toString();
    }

    private int chosen() {
        int n = 0;
        for (Item item : state.items) if (item.chosen) n++;
        return n;
    }

    /** What the ticked games take once set up, and what the largest of them needs free while it is built. */
    private void showSpace() {
        if (space == null) return;
        long kept = 0, card = 0, internal = 0, largest = 0;
        boolean toCard = state.toCard && GameStorage.card(host) != null;
        for (Item item : state.items) {
            if (!item.chosen) continue;
            LibraryScan.Game g = item.game;
            long files = Math.max(0, g.rom.size) + (state.dlc && g.dlc != null ? Math.max(0, g.dlc.size) : 0);
            long update = state.updates && g.update != null ? Math.max(0, g.update.size) : 0;
            // a game set up again stays where it is; its new files take the place of its old ones
            boolean onCard = item.installed ? GameStorage.place(host, g.entry.id) != GameStorage.Place.INTERNAL : toCard;
            ExaltSetup.Space s = new ExaltSetup.Space(files, update, 0, onCard);
            kept += s.kept;
            if (onCard) card += files; else internal += files;
            internal += s.kept - files;
            largest = Math.max(largest, s.internal - (onCard ? 0 : files));
        }
        int n = chosen();
        if (n == 0) { space.setText("No game is ticked."); return; }
        long needInternal = internal + largest, freeInternal = GameStorage.internalFree(host), freeCard = GameStorage.cardFree(host);
        String words = String.format(Locale.ROOT, "%d %s: about %.1f GB once set up. Needs about %.1f GB free on internal storage (it has %.1f GB)",
                n, n == 1 ? "game" : "games", kept / 1e9, needInternal / 1e9, freeInternal / 1e9);
        if (card > 0) words += String.format(Locale.ROOT, " and %.1f GB on the microSD card (it has %.1f GB)", card / 1e9, freeCard / 1e9);
        words += ". Each game takes about 5 to 20 minutes" + (state.updates ? ", longer with an update" : "") + ".";
        boolean tight = freeInternal < needInternal || card > 0 && freeCard < card;
        if (tight) words += "\nThat may not all fit: the games are set up in order, and one that doesn't fit is skipped and reported.";
        space.setText(words);
        space.setTextColor(tight ? WARN : look.muted);
    }

    private void changed() {
        showSpace();
        if (go == null) return;
        int n = chosen();
        go.setText(n == 1 ? "Set Up 1 Game" : "Set Up " + n + " Games");
        go.setEnabled(n > 0); go.setFocusable(n > 0); go.setAlpha(n > 0 ? 1f : 0.45f);
    }

    private void showList() {
        int updates = 0, dlc = 0, fresh = 0;
        for (Item item : state.items) {
            if (item.game.update != null) updates++;
            if (item.game.dlc != null) dlc++;
            if (!item.installed) fresh++;
        }
        title.setText(state.items.isEmpty() ? "No games in " + folderName(state.folder)
                : state.items.size() + (state.items.size() == 1 ? " game in " : " games in ") + folderName(state.folder));
        if (state.items.isEmpty()) {
            say("No decrypted .3ds, .cci or .cia game was found in this folder or the " + LibraryScan.MAX_DEPTH + " levels below it.");
        } else {
            say((fresh == state.items.size() ? "None of them is set up yet." : fresh == 0 ? "All of them are set up already; tick one to set it up again."
                    : fresh + " of them " + (fresh == 1 ? "is" : "are") + " not set up yet.") + " Tick the ones to set up.");
            List<CheckBox> boxes = new ArrayList<>();
            for (Item item : state.items) {
                CheckBox box = tick(new CheckBox(host), describe(item), item.chosen, on -> { item.chosen = on; changed(); });
                boxes.add(box);
                content.addView(box);
            }
            if (state.items.size() > 3) {
                action("Tick the ones not set up yet", false, v -> { for (int i = 0; i < boxes.size(); i++) boxes.get(i).setChecked(!state.items.get(i).installed); });
                action("Untick all", false, v -> { for (CheckBox box : boxes) box.setChecked(false); });
            }

            heading("For all of them");
            if (updates > 0) {
                content.addView(tick(new CheckBox(host), "Install the updates found (" + updates + ")", state.updates, on -> { state.updates = on; changed(); }));
                say("An update makes a game's build much longer (20 minutes to an hour), and 3comp's 60 fps and other changes to a game's "
                        + "code are made for particular versions: see the game's page. An update can also be installed later from there.");
            }
            if (dlc > 0) content.addView(tick(new CheckBox(host), "Add the DLC found (" + dlc + ")", state.dlc, on -> { state.dlc = on; changed(); }));
            content.addView(tick(new CheckBox(host), "Precompile shaders after each build", state.shaders, on -> state.shaders = on));
            boolean cardIn = GameStorage.card(host) != null;
            if (cardIn) {
                // one choice of two: radio buttons, as in a single game's setup
                RadioButton[] both = new RadioButton[2];
                both[0] = tick(new RadioButton(host), String.format(Locale.ROOT, "New games on internal storage  ·  %.1f GB free", GameStorage.internalFree(host) / 1e9),
                        !state.toCard, on -> { if (on) { state.toCard = false; both[1].setChecked(false); changed(); } });
                both[1] = tick(new RadioButton(host), String.format(Locale.ROOT, "New games on the microSD card  ·  %.1f GB free", GameStorage.cardFree(host) / 1e9),
                        state.toCard, on -> { if (on) { state.toCard = true; both[0].setChecked(false); changed(); } });
                content.addView(both[0]); content.addView(both[1]);
            } else state.toCard = false;
            if (GlobalSettings.anyChosen(host)) say("New games start with the settings chosen for all games in the game list's settings.");

            heading("Space and time");
            space = say("");
            say("Keep 3comp open and the device charging while it works: the screen stays on. A game that fails is reported, and the "
                    + "next one goes on.");
        }
        if (state.cut) notice("This folder has more than " + LibraryScan.MAX_FILES + " game files; only the first " + LibraryScan.MAX_FILES
                + " were read. Choose a subfolder to reach the rest.", WARN);
        if (!state.skipped.isEmpty()) {
            heading("Left out (" + state.skipped.size() + ")");
            int listed = 0;
            for (String line : state.skipped) {
                if (listed++ == 40) { say("…and " + (state.skipped.size() - 40) + " more."); break; }
                say(line);
            }
        }
        foot("Back", false, v -> host.games());
        Button other = foot("Another Folder", false, v -> host.pickLibrary());
        if (state.items.isEmpty()) { focus(other); return; }
        go = foot("", true, v -> start());
        changed();
        focus(go.isEnabled() ? go : other);
    }

    private void showWorking() {
        title.setText("Setting up your games");
        ProgressBar progress = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(look.cursor));
        content.addView(progress, new LinearLayout.LayoutParams(-1, dp(6)));
        status = text(host.workStatus(), 16, Glass.MEDIUM, look.ink);
        status.setPadding(0, dp(14), 0, dp(6));
        content.addView(status);
        clock = say("");
        clock.setPadding(0, 0, 0, dp(12));
        tick.run();
        say("Keep 3comp open and the device charging. The screen stays on. Stop ends the game being set up and leaves the rest; the "
                + "games already finished stay set up, and the rest can be carried on with later.");
        focus(foot("Stop", false, v -> { host.stopWork(); status.setText("Stopping…"); }));
    }

    private void showOutcome() {
        title.setText(state.outcomeTitle);
        for (String line : state.outcome) say(line).setTextColor(look.ink);
        foot("Another Folder", false, v -> { state.outcome = null; state.items = null; show(); });
        focus(foot("Games", true, v -> { state.outcome = null; state.items = null; host.games(); }));
    }

    /** B or Back: out of the result or the list to the start; false there, which leaves the page. */
    boolean back() {
        if (host.busy() || state.scanning) return true;
        if (state.outcome != null || state.items != null) {
            state.outcome = null; state.items = null; state.problem = null;
            show();
            return true;
        }
        return false;
    }

    // ---- reading the folder ----

    /** The folder picker's answer. */
    void picked(Uri tree) {
        Exalt.prefs(host).edit().putString(FOLDER_PREF, tree.toString()).apply();
        scan(tree);
    }

    private void scan(Uri tree) {
        if (state.scanning || host.busy()) return;
        state.folder = tree;
        state.scanning = true; state.scanStop = false; state.scanStatus = "Looking through the folder…";
        state.problem = null; state.items = null; state.outcome = null;
        Context app = host.getApplicationContext();
        State st = state;
        new Thread(() -> {
            LibraryScan.Result found = null;
            String problem = null;
            try {
                found = LibraryScan.scan(app, tree, new LibraryScan.Progress() {
                    @Override public void say(String words) {
                        st.scanStatus = words;
                        new Handler(Looper.getMainLooper()).post(() -> { if (shown != null && shown.status != null && st.scanning) shown.status.setText(words); });
                    }
                    @Override public boolean cancelled() { return st.scanStop; }
                });
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("EmblemDS", "Reading the games folder", e);
                problem = st.scanStop ? null : e.getMessage() == null ? "The folder can't be read." : e.getMessage();
            }
            LibraryScan.Result result = found;
            String why = problem;
            java.util.Set<String> installed = EmblemGames.installed(app);
            new Handler(Looper.getMainLooper()).post(() -> {
                st.scanning = false;
                st.problem = why;
                if (result != null) {
                    st.items = new ArrayList<>();
                    // a game whose setup was cut short is listed as not set up, so it is ticked again
                    for (LibraryScan.Game game : result.games)
                        st.items.add(new Item(game, installed.contains(game.entry.id) && !EmblemGames.setupUnfinished(app, game.entry.id)));
                    st.skipped = result.skipped;
                    st.cut = result.cut;
                }
                if (shown != null) shown.show();
            });
        }, "batch-scan").start();
        show();
    }

    // ---- setting them up ----

    private void start() {
        List<Item> run = new ArrayList<>();
        for (Item item : state.items) if (item.chosen) run.add(item);
        if (run.isEmpty()) return;
        BatchQueue.save(host, queue(state, run));
        host.setUpAll(state, run);
    }

    private static BatchQueue.File kept(LibraryScan.File f) {
        return f == null ? null : new BatchQueue.File(f.uri.toString(), f.name, f.folder, f.size);
    }

    private static LibraryScan.File found(BatchQueue.File f) {
        return f == null ? null : new LibraryScan.File(Uri.parse(f.uri), f.name, f.folder, f.size);
    }

    /** The run about to start, as BatchQueue keeps it. */
    private static BatchQueue.Saved queue(State state, List<Item> run) {
        BatchQueue.Saved s = new BatchQueue.Saved();
        s.folder = state.folder == null ? "" : state.folder.toString();
        s.updates = state.updates; s.dlc = state.dlc; s.toCard = state.toCard; s.shaders = state.shaders;
        for (Item item : run) {
            LibraryScan.Game g = item.game;
            s.games.add(new BatchQueue.Game(g.entry.id, g.entry.code, g.entry.name, kept(g.rom), kept(g.update), kept(g.dlc)));
        }
        return s;
    }

    /** Carries on with the games a run left, with the choices it was started with; the folder isn't read again. */
    private void resume(BatchQueue.Saved left) {
        if (host.busy() || state.scanning) return;
        Uri folder = left.folder.isEmpty() ? null : Uri.parse(left.folder);
        boolean held = false;
        if (folder != null) for (android.content.UriPermission p : host.getContentResolver().getPersistedUriPermissions())
            if (p.isReadPermission() && p.getUri().equals(folder)) held = true;
        if (!held) {
            // the files can't be read without the folder's permission: reading the folder again lists what is left
            state.problem = "3comp no longer has access to that folder. Choose it again: the games not set up yet are ticked.";
            BatchQueue.clear(host);
            show();
            return;
        }
        List<Item> run = new ArrayList<>();
        for (BatchQueue.Game g : left.games) {
            LibraryScan.Game game = new LibraryScan.Game(EmblemGames.identified(g.id, g.code, g.name), found(g.rom));
            game.update = found(g.update); game.dlc = found(g.dlc);
            run.add(new Item(game, false));
        }
        state.folder = folder; state.problem = null; state.outcome = null;
        state.updates = left.updates; state.dlc = left.dlc; state.toCard = left.toCard; state.shaders = left.shaders;
        host.setUpAll(state, run);
    }

    /** What the running job says. */
    void working(String words) {
        if (status == null) show();
        else status.setText(words);
    }

    /** The job ended (or could not start: said): its result is in the state. */
    void finished(String said) {
        if (state.outcome == null) state.problem = said;
        show();
    }

    private static String reason(Exception e) { return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }

    /**
     * Sets the games up one after another, on the job's worker thread. Each gets the setup a single game gets; one
     * that fails is written down and the next goes on. Stop ends the one being set up and leaves the rest.
     */
    static String runAll(Context app, State state, List<Item> items, ExaltSetup.Ui ui) {
        List<String> outcome = new ArrayList<>();
        int done = 0, failed = 0;
        boolean stopped = false;
        state.runStarted = android.os.SystemClock.elapsedRealtime();
        for (int i = 0; i < items.size(); i++) {
            LibraryScan.Game g = items.get(i).game;
            String name = g.entry.name;
            if (stopped || ui.cancelled()) { stopped = true; outcome.add("–  " + name + ": not started."); continue; }
            String prefix = "Game " + (i + 1) + " of " + items.size() + "  ·  " + name + "\n";
            state.gameStarted = state.saidAt = android.os.SystemClock.elapsedRealtime();
            String[] last = {null};
            ExaltSetup.Ui each = new ExaltSetup.Ui() {
                @Override public void say(String text) {
                    // the clock counts from the last time the words changed
                    if (!text.equals(last[0])) { last[0] = text; state.saidAt = android.os.SystemClock.elapsedRealtime(); }
                    ui.say(prefix + text);
                }
                @Override public boolean cancelled() { return ui.cancelled(); }
            };
            ExaltSetup.Request r = new ExaltSetup.Request();
            r.rom = g.rom.uri;
            if (state.dlc && g.dlc != null) r.dlc = g.dlc.uri;
            if (state.updates && g.update != null) r.update = g.update.uri;
            r.naga = true;
            r.shaders = state.shaders;
            try {
                // a game set up again stays where its files are
                boolean installed = EmblemGames.installed(app).contains(g.entry.id);
                r.toCard = installed ? GameStorage.place(app, g.entry.id) != GameStorage.Place.INTERNAL : state.toCard && GameStorage.card(app) != null;
                each.say("Starting setup…");
                ExaltSetup.Result made = ExaltSetup.run(app, r, each);
                StringBuilder line = new StringBuilder("✓  " + name + ": set up.");
                for (String note : made.notes) line.append("\n     ").append(note);
                if (r.shaders && !ui.cancelled()) line.append("\n     ").append(ExaltHome.precompile(app, made.id, each));
                if (!ui.cancelled()) {
                    each.say("Looking for mods and HD textures online…");
                    String online = ModSearch.summary(app, made.id);
                    if (online != null) line.append("\n     ").append(online);
                }
                outcome.add(line.toString());
                done++;
                BatchQueue.done(app, g.entry.id);
            } catch (Exception e) {
                android.util.Log.w("EmblemDS", "Batch setup of " + g.rom.path(), e);
                // stopped: it stays among the games left, to carry on with; failed: it would only fail again
                if (ui.cancelled()) { stopped = true; outcome.add("–  " + name + ": stopped."); }
                else { failed++; outcome.add("✗  " + name + ": " + reason(e)); BatchQueue.done(app, g.entry.id); }
            }
        }
        String title = done + " of " + items.size() + (items.size() == 1 ? " game" : " games") + " set up"
                + (stopped ? " (stopped)" : failed > 0 ? ", " + failed + " failed" : "");
        state.runStarted = state.gameStarted = state.saidAt = 0;
        if (stopped) outcome.add("The games not done are kept: \"Carry on\" on the folder page sets them up later.");
        state.outcomeTitle = title;
        state.outcome = outcome;
        return title + ".";
    }
}
