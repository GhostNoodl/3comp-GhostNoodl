package io.github.zakuro.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

/**
 * One game's page, opened from the game picker (GamePicker) or from the game's menu: set a game up from the player's
 * own files (SetupWizard, ExaltSetup), or, once it is set up, play it, rebuild its code for new mods, set it up again,
 * and move its in-game saves in and out as save ZIPs.
 *
 * <p>Drawn as the picker is (Glass): the page is a pane of glass over the look's wallpaper, under the game's logo.
 */
public final class ExaltHome extends Activity {
    /** The installed game's title ID; with none, the page sets a game up. */
    static final String EXTRA_GAME = "emblem_game";
    /** Fork: with no game, the page sets up every game of a folder (BatchSetup) instead of one. */
    static final String EXTRA_BATCH = "emblem_batch";
    // SetupWizard's pickers use 1, 4, 7, 8 and 9
    // apart from SetupWizard's PICK_ requests: the same activity receives both
    private static final int EXPORT_SAVES = 2, RESTORE_SAVES = 3, IMPORT_AZAHAR = 5, IMPORT_FILE = 6, INSTALL_UPDATE = 11;
    private TextView heading, status;
    private ProgressBar progress;
    private LinearLayout actions;
    private boolean busy;
    /** Setting a game up: the steps' page, in place of the game's. */
    private SetupWizard wizard;
    /** Fork: setting up a folder of games: its page, in place of the wizard's and the game's. */
    private BatchSetup batch;
    /** The installed game this page is for, or null while setting one up. */
    private String id;
    private EmblemGames.Entry entry;
    private final Ground.Clock wallClock = new Ground.Clock();
    private boolean resumed, launching;
    private android.graphics.Bitmap logo;
    /** The front end's look (dark or light). */
    private Glass.Look look;
    private ImageView logoView;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        EmblemGames.migrate(this);
        id = state == null ? getIntent().getStringExtra(EXTRA_GAME) : state.getString(EXTRA_GAME, getIntent().getStringExtra(EXTRA_GAME));
        if (id != null && !EmblemGames.installed(this).contains(id)) id = null;
        entry = EmblemGames.entry(id);
        look = Glass.look(this);
        // what the player chose before the page was made again (turned, or back from the background)
        if (state != null) wizard = SetupWizard.restore(this, look, state);
        if (wizard == null && id == null && getIntent().getBooleanExtra(EXTRA_BATCH, false)) batch = new BatchSetup(this, look);
        if (wizard == null && batch == null && id == null) wizard = new SetupWizard(this, look, null);
        build();
        Work.attach(workPage, pageKey());
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        wallClock.play(!launching);
    }

    @Override protected void onPause() {
        resumed = false;
        wallClock.play(false);
        super.onPause();
    }

    @Override protected void onRestart() {
        super.onRestart();
        // back from another page: what changed meanwhile shows
        if (batch != null) { batch.show(); return; }
        if (wizard != null) { wizard.returned(); return; }
        refresh();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (id != null) state.putString(EXTRA_GAME, id);
        if (wizard != null) wizard.save(state);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void build() {
        getWindow().setDecorFitsSystemWindows(false);
        if (wizard != null || batch != null) {
            releaseArt();
            logoView = null; heading = null; status = null; progress = null; actions = null;
            FrameLayout page = new FrameLayout(this);
            wallClock.cover(page, look);
            page.addView(batch != null ? batch.view() : wizard.view());
            setContentView(page);
            hideBars();
            return;
        }
        LinearLayout page = new LinearLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                int available = Math.min(dp(520) + getPaddingLeft() + getPaddingRight(), MeasureSpec.getSize(width));
                super.onMeasure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY), height);
            }
        };
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(dp(32), dp(24), dp(32), dp(24));

        // the game's logo above the pane, where it has one (read from its file when it was set up)
        logoView = new ImageView(this);
        logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logoView.setMaxWidth(dp(420));
        logoView.setAdjustViewBounds(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(96));
        lp.bottomMargin = dp(14);
        page.addView(logoView, lp);
        loadArt();

        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setGravity(Gravity.CENTER_HORIZONTAL);
        pane.setBackground(Glass.pane(this, look, Glass.PANEL_RADIUS));
        pane.setPadding(dp(28), dp(22), dp(28), dp(20));
        page.addView(pane, new LinearLayout.LayoutParams(-1, -2));

        TextView brand = Glass.brand(this, look);
        brand.setGravity(Gravity.CENTER);
        pane.addView(brand);
        heading = Glass.label(this, look, "", 26, Glass.SEMIBOLD, look.ink);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(4), 0, 0);
        pane.addView(heading);
        View bar = new View(this);
        GradientDrawable accent = new GradientDrawable(); accent.setColor(look.cursor); accent.setCornerRadius(dp(2));
        bar.setBackground(accent);
        LinearLayout.LayoutParams barSize = new LinearLayout.LayoutParams(dp(40), dp(3)); barSize.setMargins(0, dp(10), 0, dp(6));
        pane.addView(bar, barSize);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(look.cursor));
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams ps = new LinearLayout.LayoutParams(-1, dp(4)); ps.setMargins(0, dp(12), 0, 0);
        pane.addView(progress, ps);
        status = Glass.label(this, look, "", 14, Glass.REGULAR, look.muted);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(10), 0, dp(10));
        pane.addView(status);

        actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        pane.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        refresh();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        Glass.fadeEdges(scroll);
        wallClock.cover(scroll, look);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.displayCutout() | WindowInsets.Type.systemBars());
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        FrameLayout centred = new FrameLayout(this);
        centred.addView(page, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        scroll.addView(centred);
        setContentView(scroll);
        hideBars();
    }

    /** The whole screen for the page: the system bars come back with a swipe. Once the content is set (the window has its controller then). */
    private void hideBars() {
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) { bars.hide(WindowInsets.Type.systemBars()); bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
    }

    /** The installed game's logo, when it was read; else no logo. */
    private void loadArt() {
        releaseArt();
        if (id != null && Backdrop.extracted(this, id)) logo = Backdrop.logo(this, id);
        Glass.showMark(logoView, look, logo);
        logoView.setVisibility(logo != null ? View.VISIBLE : View.GONE);
    }

    private void releaseArt() {
        if (logoView != null) logoView.setImageDrawable(null);
        if (logo != null) logo.recycle();
        logo = null;
    }

    @Override protected void onDestroy() {
        Work.detach(workPage); releaseArt();
        if (batch != null) batch.detach();
        super.onDestroy();
    }

    private String name() { return entry != null ? entry.name : "a game"; }

    private void refresh() {
        actions.removeAllViews();
        heading.setText(name());
        if (busy) {
            // only for a job that looks at it (setup, rebuild); a short save import just finishes
            if (shownWork != null && !shownWork.done && shownWork.setCancelled != null) actions.addView(button("Stop", false, v -> { stopWork(); status.setText("Stopping…"); }));
        } else {
            boolean unfinished = EmblemGames.setupUnfinished(this, id);
            boolean launchFailed = EmblemGames.launchFailed(this, id);
            boolean outdated = !unfinished && codeOutdated();
            boolean unrecorded = !unfinished && !outdated && codeUnrecorded();
            if (status.getText().length() == 0) {
                status.setText(unfinished
                        ? "Setup didn't finish, so the game's mods or files may be incomplete. Set it up again."
                        : outdated
                        ? "3comp was updated. Update this game's code to match before playing: the code built before is reused and only "
                                + "what changed is compiled, so it takes a few minutes (up to 15 if nothing was kept from the last build)."
                        : unrecorded
                        ? "This game was set up before 3comp recorded what its code is built from, so it may run code from an older "
                                + "version of 3comp (older fixes). It plays; Update the game's code makes sure. This first time it compiles the "
                                + "whole game (up to 15 minutes), without the game file."
                        : launchFailed
                        ? "The game stopped last time. If it named a mod, turn that mod off under Mods. Set it up again if its files are damaged, or try again."
                        : "Ready.");
            }
            if (outdated) actions.addView(button("Update the game's code", true, v -> rebuild()));
            else if (!unfinished) actions.addView(button("Play", true, v -> { EmblemGames.setLaunchFailed(this, id, false); play(); }));
            if (launchFailed && GameSettings.load(this, id).flag("custom_driver"))
                actions.addView(button("Use system driver", false, v -> useSystemDriver()));
            if (unrecorded) actions.addView(button("Update the game's code (up to 15 minutes)", false, v -> rebuild()));
            else if (!unfinished && !outdated && Exalt.codePending(this, id)) actions.addView(button("Rebuild for these mods (5-15 minutes)", false, v -> rebuild()));
            // the runtime refuses a mod it can't apply whole, so its switches have to be here as well as in the game's menu
            if (!Exalt.list(this, id).isEmpty()) actions.addView(button("Mods", false, v -> chooseMods()));
            // before a start too: a setting the game can't start with is changed here
            actions.addView(button("Settings", false, v -> openSettings()));
            if (!unfinished) actions.addView(button("Install an update from a file", false, v -> confirmInstallUpdate()));
            if (!unfinished && hasInstalledUpdate(id)) actions.addView(button("Remove the update", false, v -> confirmRemoveUpdate()));
            actions.addView(button("Set up the game again", false, v -> { wizard = new SetupWizard(this, look, id); build(); }));
            actions.addView(button("Export in-game saves", false, v -> pickSaves(true)));
            actions.addView(button("Restore in-game saves", false, v -> pickSaves(false)));
            actions.addView(button("Import saves from Azahar", false, v -> pickAzahar()));
            actions.addView(button("Import one save file", false, v -> pickSaveFile()));
            if (SaveTransfer.canUndo(this, id)) actions.addView(button("Undo the last restore or import", false, v -> undoRestore()));
            actions.addView(button("Back to the games", false, v -> games()));
        }
        View first = actions.getChildAt(0);
        if (first != null) first.post(first::requestFocusFromTouch);
    }

    /** Leaves setup: back to the game's page when it set the game up again, else to the game picker. */
    void leaveSetup() {
        if (id == null) { games(); return; }
        openGamePage(id);
    }

    /** The installed game's page, in place of setup. */
    void openGamePage(String game) {
        wizard = null;
        id = game; entry = EmblemGames.entry(game);
        build();
    }

    /** Plays the game just set up, from its page (where a start that fails says why). */
    void play(String game) {
        openGamePage(game);
        play();
    }

    boolean busy() { return busy; }

    /** Stops the running job, when it can be stopped (setup, rebuild). */
    void stopWork() { if (shownWork != null && shownWork.setCancelled != null) shownWork.stop(); }

    String workStatus() { return shownWork != null ? shownWork.status : ""; }

    Button button(String label, boolean primary, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextSize(16);
        b.setTextColor(primary ? look.onAccent() : look.ink);
        b.setTypeface(Glass.font(this, Glass.MEDIUM));
        b.setStateListAnimator(null);
        b.setSingleLine(false); b.setMinHeight(dp(52));
        b.setBackground(primary ? Glass.primary(this, look) : Glass.row(this, look));
        b.setOnClickListener(v -> { if (v.isAttachedToWindow() && !isFinishing()) l.onClick(v); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, dp(6), 0, dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    /** A row of setup that shows the chosen row's glass while it has the focus (the D-pad's place), clear otherwise. */
    android.graphics.drawable.Drawable focusRow() {
        return Glass.control(this, look, Glass.ROW_RADIUS, false);
    }

    /** The view A went down on and whether B went down here: a release acts only on the press it ends. */
    private View aPressedOn;
    private boolean bPressedHere;

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) { aPressedOn = null; bPressedHere = false; }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        // A press that opened this page (the picker acts on key down) goes on here as key repeats and ends as a key up;
        // only a key down that starts on this page may click, and only the view it went down on (a refresh can replace
        // the focused button while A is held), or the held button would click whatever is focused when it is released.
        boolean first = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
        if (e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_A) {
            if (first) aPressedOn = getCurrentFocus();
            else if (e.getAction() == KeyEvent.ACTION_UP) {
                View pressed = aPressedOn; aPressedOn = null;
                if (pressed != null && !e.isCanceled() && pressed == getCurrentFocus() && pressed.isAttachedToWindow()) pressed.performClick();
            }
            return true;
        }
        if (e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B) {
            if (first) bPressedHere = true;
            else if (e.getAction() == KeyEvent.ACTION_UP) {
                boolean pressed = bPressedHere; bPressedHere = false;
                if (pressed && !e.isCanceled()) back();
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public void onBackPressed() { back(); }

    /** B or Back: a step back in setup, else out of the page. */
    private void back() {
        if (batch != null) { if (!batch.back()) games(); return; }
        if (busy) return;
        if (wizard == null) games();
        else if (!wizard.back()) leaveSetup();
    }

    /** Back to the game picker. */
    void games() {
        startActivity(new Intent(this, GamePicker.class).putExtra(GamePicker.EXTRA_CHOOSE, true));
        finish();
    }

    /** The imported mods with their switches; Apply links the switched-on ones into place, as the game menu's Apply and restart does. */
    private void chooseMods() {
        if (busy) return;
        java.util.List<Exalt.Layer> layers = Exalt.list(this, id);
        String[] names = new String[layers.size()];
        boolean[] on = new boolean[layers.size()];
        for (int i = 0; i < names.length; i++) { names[i] = layers.get(i).name; on[i] = layers.get(i).on; }
        Palette.question(this, false).setTitle("Mods")
                .setMultiChoiceItems(names, on, (d, which, checked) -> on[which] = checked)
                .setPositiveButton("Apply", (d, which) -> applyMods(layers, on))
                .setNegativeButton("Cancel", null).show();
    }

    private void applyMods(java.util.List<Exalt.Layer> layers, boolean[] on) {
        busy = true;
        status.setText("Applying mods…");
        refresh();
        android.content.Context app = getApplicationContext();
        String game = id;
        new Thread(() -> {
            String error = null;
            try {
                for (int i = 0; i < on.length; i++) if (layers.get(i).on != on[i]) Exalt.setOn(app, game, layers.get(i).name, on[i]);
                Exalt.apply(app, game);
            } catch (Exception e) { error = e.getMessage(); }
            String failed = error;
            runOnUiThread(() -> {
                busy = false;
                status.setText(failed != null ? "Mods could not be applied: " + failed
                        : EmblemGames.setupUnfinished(app, game) ? "Mods applied. Setup is still incomplete." : "Mods applied. Press Play.");
                refresh();
            });
        }, "exalt-home-mods").start();
    }

    private void openSettings() {
        try {
            SettingsDialog.show(this, id, GameImport.active(this, id), name(), false, () -> {
                status.setText("Settings saved. They apply the next time you play.");
                refresh();
            }, null, null, null, null);
        } catch (Exception e) {
            status.setText("Settings unavailable: " + e.getMessage());
        }
    }

    private void useSystemDriver() {
        GameSettings settings = GameSettings.load(this, id);
        settings.values.put("custom_driver", false);
        try {
            settings.save(this);
            status.setText("System driver selected.");
        } catch (IllegalStateException e) {
            status.setText(e.getMessage());
        }
        refresh();
    }

    private void launching(boolean value) {
        busy = launching = value;
        wallClock.play(resumed && !launching && !isFinishing());
    }

    private void play() {
        if (busy) return;
        String game = id;
        launching(true);
        refresh();
        android.content.Context app = getApplicationContext();
        // another game may still run in the background (left with Home): ask before its process ends
        new Thread(() -> {
            String running = GamePicker.runningGame(app);
            if (running != null && !running.equals(game)) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    launching(false);
                    refresh();
                    GamePicker.confirmSwitch(this, running, () -> start(game));
                });
                return;
            }
            runOnUiThread(() -> { busy = false; start(game); });
        }, "emblem-check-running").start();
    }

    /** Ends another game's process (the player agreed, or none runs), then starts the game. */
    private void start(String game) {
        if (busy || isFinishing() || isDestroyed()) return;
        launching(true);
        if (actions.getChildCount() != 0) refresh();
        EmblemGames.setCurrent(this, game);
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            boolean fresh;
            try { fresh = GamePicker.endOtherGame(app, game); }
            catch (java.io.IOException e) {
                runOnUiThread(() -> { launching(false); status.setText(e.getMessage()); refresh(); });
                return;
            }
            GameImport.recoverBeforeLaunch(app, game);
            // making the Intent may re-stage mods, so it is made here, off the UI thread
            Intent ready = null;
            Exception failure = null;
            try {
                ready = GameLaunch.intent(app, game);
                if (fresh) ready.addFlags(GameLaunch.FRESH_TASK);
            }
            catch (Exception e) { failure = e; }
            Intent intent = ready;
            Exception problem = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                try {
                    if (problem != null) throw problem;
                    GameLaunch.start(this, intent);
                    releaseArt();
                    finish();
                } catch (Exception e) {
                    launching(false);
                    // a card that is out isn't the game failing
                    if (GameStorage.place(this, game) != GameStorage.Place.CARD_MISSING) EmblemGames.setLaunchFailed(this, game, true);
                    status.setText("The game could not start: " + e.getMessage());
                    refresh();
                }
            });
        }, "emblem-play").start();
    }

    /** A file for setup (SetupWizard's request), or an update to install (INSTALL_UPDATE). */
    void pickFile(int request) {
        if (busy) return;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), request);
    }

    /** One or more archives for setup. */
    void pickZips(int request) {
        if (busy) return;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), request);
    }

    /** A folder for setup. */
    void pickFolder(int request) {
        if (busy) return;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION), request);
    }

    /** Fork: the folder a batch setup looks through; the permission is kept, so the folder can be read again later. */
    void pickLibrary() {
        if (busy) return;
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), BatchSetup.PICK_LIBRARY);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "No file picker is available.", Toast.LENGTH_LONG).show();
        }
    }

    /** Fork: the one-game setup's page hands over to the folder's. */
    void openBatch() {
        startActivity(new Intent(this, ExaltHome.class).putExtra(EXTRA_BATCH, true));
        finish();
    }

    // Azahar's save is a folder, so this picks one: its sdmc folder, or anything down to title/<high>/<low>/data.
    private void pickAzahar() {
        if (busy) return;
        startActivityForResult(SaveTransfer.azaharPick(), IMPORT_AZAHAR);
    }

    private void pickSaveFile() {
        if (busy) return;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), IMPORT_FILE);
    }

    /** A loose save file replaces one slot of the game's save, which the player names: nothing here guesses it. */
    private void chooseSlotFor(Uri uri, String saves) {
        android.content.Context app = getApplicationContext();
        String name = ExaltSetup.displayName(app, uri);
        new Thread(() -> {
            try {
                java.io.File files = app.getFilesDir();
                java.util.List<String> slots;
                byte[] head;
                try (SaveArchive.Guard ignored = SaveArchive.lock(files, saves)) {
                    SaveArchive.recover(files, saves);
                    slots = SaveArchive.slots(files, saves);
                }
                try (java.io.InputStream in = app.getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("Cannot read the chosen file.");
                    head = Streams.readUpTo(in, 4);
                }
                if (slots.isEmpty()) throw new java.io.IOException("This game has no saves yet. Start the game and save once, or restore a full backup ZIP first.");
                int guess = Math.max(-1, slots.indexOf(SaveArchive.suggestSlot(slots, name, head)));
                runOnUiThread(() -> askSlot(uri, saves, name, slots, guess));
            } catch (Exception e) {
                runOnUiThread(() -> status.setText(e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        }, "save-file-slots").start();
    }

    private void askSlot(Uri uri, String saves, String name, java.util.List<String> slots, int guess) {
        if (isFinishing() || isDestroyed()) return;
        int[] chosen = {guess};
        AlertDialog dialog = Palette.question(this, true)
                .setTitle("Replace which save slot with " + name + "?")
                .setSingleChoiceItems(slots.toArray(new String[0]), guess, (d, which) -> {
                    chosen[0] = which;
                    ((AlertDialog) d).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                })
                .setPositiveButton("Replace", (d, w) -> importFile(uri, saves, slots.get(chosen[0])))
                .setNegativeButton("Cancel", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(guess >= 0);
    }

    private void importFile(Uri uri, String saves, String slot) {
        android.content.Context app = getApplicationContext();
        run("Importing " + slot + "…", work -> {
            java.io.File files = app.getFilesDir();
            try (SaveArchive.Guard ignored = SaveArchive.lock(files, saves)) {
                SaveArchive.recover(files, saves);
                try (java.io.InputStream in = app.getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("Cannot read the chosen file.");
                    SaveArchive.restoreFile(files, saves, slot, in);
                }
            }
            return slot + " replaced. Your previous saves are kept as a recovery copy.";
        });
    }

    private void pickSaves(boolean export) {
        if (busy) return;
        startActivityForResult(export ? SaveTransfer.exportPick(id) : SaveTransfer.restorePick(), export ? EXPORT_SAVES : RESTORE_SAVES);
    }

    /**
     * The page's job (setup, rebuild, saves), one per process: its worker outlives the page, so a page made again
     * (turned, or back from the background) shows the job's progress and result, and no second job starts beside it.
     * Its state changes on the main thread (ui); apart from the Activity so the host's tests can check it.
     */
    static final class Work implements ExaltSetup.Ui {
        interface Task { String run(Work work) throws Exception; }
        /** A page showing a job: called with its progress, then once with its result. */
        interface Page { void show(Work work); }
        private static Work current; // main thread only
        /** the page that started it (pageKey) */
        final String page;
        private final java.util.concurrent.Executor ui;
        private Page shown;
        /** the latest progress; then the result, once done */
        String status;
        boolean done;
        /** a setup: the title it set up (written by the worker before its result is posted) */
        volatile String made;
        /** whether the job failed: its result is why */
        boolean failed;
        /** whether Stop can end the job, and whether the player pressed it */
        private final java.util.function.Consumer<Boolean> setCancelled;
        private volatile boolean stopRequested;

        private Work(String page, String status, java.util.concurrent.Executor ui, java.util.function.Consumer<Boolean> setCancelled) {
            this.page = page; this.status = status; this.ui = ui; this.setCancelled = setCancelled;
        }

        void stop() {
            stopRequested = true;
            setCancelled.accept(true);
        }
        @Override public boolean cancelled() { return stopRequested; }
        @Override public void activated(String id) { made = id; }

        /** Runs task on a worker thread for the page; null while another job runs. A result nobody saw is dropped. */
        static Work start(Page shown, String page, String working, java.util.concurrent.Executor ui, Task task) {
            return start(shown, page, working, ui, null, task);
        }

        /** Reset native cancellation before the worker and its Stop button can run. */
        static Work start(Page shown, String page, String working, java.util.concurrent.Executor ui, java.util.function.Consumer<Boolean> setCancelled, Task task) {
            if (current != null && !current.done) return null;
            if (setCancelled != null) setCancelled.accept(false);
            Work work = new Work(page, working, ui, setCancelled);
            current = work;
            work.shown = shown;
            new Thread(() -> {
                String result;
                boolean failed = false;
                try { result = task.run(work); }
                catch (Exception e) { result = "Failed: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); failed = true; }
                String text = result;
                boolean didFail = failed;
                ui.execute(() -> { work.done = true; work.failed = didFail; work.status = text; work.update(); });
            }, "emblem-home").start();
            work.update();
            return work;
        }

        /** Shows the job the page started, if one is running or finished unseen, on that page made again. */
        static void attach(Page shown, String page) {
            if (current == null || !current.page.equals(page)) return;
            current.shown = shown;
            current.update();
        }

        static void detach(Page shown) { if (current != null && current.shown == shown) current.shown = null; }

        @Override public void say(String text) { ui.execute(() -> { status = text; update(); }); }

        private void update() {
            if (shown == null) return;
            if (done && current == this) current = null; // seen
            shown.show(this);
        }
    }

    private final Work.Page workPage = this::show;

    /** Which page this is, as it was opened: a page made again finds its job by it. */
    private String pageKey() {
        // fork: a batch setup's job belongs to its own page, not to the one-game setup page (both have no game)
        if (getIntent().getBooleanExtra(EXTRA_BATCH, false) && getIntent().getStringExtra(EXTRA_GAME) == null) return "batch";
        return String.valueOf(getIntent().getStringExtra(EXTRA_GAME));
    }

    private void run(String working, Work.Task task) { run(working, false, task); }

    private void run(String working, boolean cancellable, Work.Task task) {
        // the main thread's own handler, not this page's: the job may outlive the page
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        if (Work.start(workPage, pageKey(), working, main::post, cancellable ? ExaltSetup::nativeSetCancelled : null, task) != null) return;
        if (batch != null) batch.finished(ExaltSetup.BUSY);
        else if (wizard != null) wizard.failed(ExaltSetup.BUSY);
        else status.setText(ExaltSetup.BUSY);
    }

    /** The job's progress, or its result once done. */
    private Work shownWork;

    private void show(Work work) {
        if (isDestroyed()) return;
        shownWork = work;
        if (batch != null) {
            // fork: the folder's page shows its own job (BatchSetup.runAll): its progress, then a line per game
            boolean was = busy;
            busy = !work.done;
            if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (busy && was) batch.working(work.status);
            else if (busy) batch.show();
            else batch.finished(work.status);
            return;
        }
        if (!work.done) {
            if (!busy) {
                busy = true;
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (wizard != null) wizard.show();
                else { progress.setVisibility(View.VISIBLE); refresh(); }
            }
            if (wizard != null) wizard.working(work.status);
            else status.setText(work.status);
            return;
        }
        busy = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (wizard == null) { progress.setVisibility(View.GONE); status.setText(work.status); refresh(); return; }
        if (work.made == null) { wizard.failed(work.status); return; }
        id = work.made; entry = EmblemGames.entry(id);
        if (!work.failed) { wizard.done(work.made, work.status); return; }
        // installed, but a later step failed: the game's page says what to do about it
        openGamePage(work.made);
        status.setText(work.status);
        refresh();
    }

    private void undoRestore() {
        if (busy) return;
        String saves = id;
        android.content.Context app = getApplicationContext();
        run("Going back to your earlier saves…", work -> SaveTransfer.undo(app, saves));
    }

    private void rebuild() {
        if (busy) return;
        String rebuilt = id;
        android.content.Context app = getApplicationContext();
        run("Starting the rebuild…", true, work -> {
            ExaltSetup.rebuild(app, rebuilt, work);
            // a start refused for outdated code counted as a failed launch (GamePicker.startFailed)
            EmblemGames.setLaunchFailed(app, rebuilt, false);
            return "The game's code is rebuilt for this version of 3comp and your mods. Press Play.";
        });
    }

    /** Whether the game has an update installed (ExaltSetup.installedUpdate); when that can't be told (logged), no. */
    boolean hasInstalledUpdate(String game) {
        try { return ExaltSetup.installedUpdate(this, game) != null; }
        catch (java.io.IOException e) { android.util.Log.w("EmblemDS", "Can't tell whether " + game + " has an update installed", e); return false; }
    }

    /** What the player gives up with an update: 3comp's changes to the game's code that aren't made for it ("" for none). */
    static String updateTradeOff(EmblemGames.Entry game) {
        if (game == null) return "";
        if (game.awakeningMods)
            return "3comp's changes to " + game.name + "'s code are made for the cartridge release, so the updated game plays "
                    + "without them. Removing the update brings them back.";
        String update = EmblemGames.supportedUpdate(game);
        if (update == null) return "";
        return "Choose update " + update + ": native 60 fps and 3comp's other enhancements for " + game.name + " are made for it and "
                + "for the cartridge release, so the game plays without them with an older update."
                + (game == EmblemGames.SUN || game == EmblemGames.ULTRA_MOON ? " The one-screen layout works only without an update." : "");
    }

    /** Asked before the file is picked, so the picked file goes straight to installUpdate. */
    private void confirmInstallUpdate() {
        if (busy) return;
        Palette.question(this, false).setTitle("Install an update?")
                .setMessage("Choose the game's update file (.cia), encrypted or decrypted. 3comp decrypts it if it is encrypted and "
                        + "compiles the game's code again from it" + (hasInstalledUpdate(id) ? ", in place of the update installed now" : "")
                        + ": an update changes most of the code, so this takes about 20 minutes to an hour. In-game saves stay where "
                        + "they are; quick saves made before may not load with the update."
                        + (updateTradeOff(entry).isEmpty() ? "" : "\n\n" + updateTradeOff(entry)))
                .setPositiveButton("Choose the file", (d, w) -> pickFile(INSTALL_UPDATE))
                .setNegativeButton("Cancel", null).show();
    }

    private void installUpdate(Uri update) {
        if (busy) return;
        String updated = id;
        android.content.Context app = getApplicationContext();
        run("Starting the update…", true, work -> {
            ExaltSetup.installUpdate(app, updated, update, work);
            EmblemGames.setLaunchFailed(app, updated, false);
            return "The update is installed and the game's code is built from it. Press Play.";
        });
    }

    private void confirmRemoveUpdate() {
        if (busy) return;
        Palette.question(this, true).setTitle("Remove the update?")
                .setMessage("3comp compiles the game's code from the cartridge release again (about 20 minutes to an hour). "
                        + "An in-game save made with the update may not load without it: export your saves first. Quick saves made with "
                        + "the update may not load either.")
                .setPositiveButton("Remove", (d, w) -> removeUpdate())
                .setNegativeButton("Cancel", null).show();
    }

    private void removeUpdate() {
        if (busy) return;
        String updated = id;
        android.content.Context app = getApplicationContext();
        run("Starting the rebuild…", true, work -> {
            ExaltSetup.removeUpdate(app, updated, work);
            EmblemGames.setLaunchFailed(app, updated, false);
            return "The update is removed and the game's code is built from the cartridge release again. Press Play.";
        });
    }

    /** ExaltSetup.codeOutdated; also when that can't be told (the reason is logged), so the game isn't played with it. */
    private boolean codeOutdated() {
        try { return ExaltSetup.codeOutdated(this, id); }
        catch (java.io.IOException e) { android.util.Log.w("EmblemDS", "Can't tell whether " + id + "'s code is current", e); return true; }
    }

    /** ExaltSetup.codeUnrecorded; also when that can't be told (the reason is logged), so the page warns. */
    private boolean codeUnrecorded() {
        try { return ExaltSetup.codeUnrecorded(this, id); }
        catch (java.io.IOException e) { android.util.Log.w("EmblemDS", "Can't tell whether " + id + "'s code is recorded", e); return true; }
    }

    /** Sets the game up as the wizard's request says, with its progress on the wizard's page. */
    void setUp(ExaltSetup.Request request) {
        if (busy) return;
        android.content.Context app = getApplicationContext();
        run("Starting setup…", true, work -> {
            ExaltSetup.Result made = ExaltSetup.run(app, request, work);
            EmblemGames.Entry game = EmblemGames.entry(made.id);
            StringBuilder text = new StringBuilder(game.name + " is set up. Play it here or from the game list; its menu (Back in game) "
                    + "has the settings, mods and textures.");
            if (request.naga && game.awakeningMods) text.append("\n\nNaga's Tear is on (experimental): you'll receive it the next time you enter the world map.");
            if (!made.notes.isEmpty()) text.append("\n\n").append(String.join("\n", made.notes));
            if (request.shaders) text.append("\n\n").append(precompile(app, made.id, work));
            // fork: whether GameBanana has HD texture packs or mods for it (off with the lookup's switch)
            if (!work.cancelled() && GlobalSettings.onlineLookup(app)) {
                work.say("Looking for mods and HD textures online…");
                String online = ModSearch.summary(app, made.id);
                if (online != null) text.append("\n\n").append(online);
            }
            return text.toString();
        });
    }

    /** Fork: sets up the ticked games of a folder, one after another, with their progress on the folder's page. */
    void setUpAll(BatchSetup.State state, java.util.List<BatchSetup.Item> items) {
        if (busy) return;
        android.content.Context app = getApplicationContext();
        run("Starting…", true, work -> BatchSetup.runAll(app, state, items, work));
    }

    /** The game is set up whatever happens here: a failure is only said. */
    static String precompile(android.content.Context c, String id, ExaltSetup.Ui ui) {
        try {
            if (ShaderPrecompile.current(c, id)) return "Its shaders are already precompiled.";
            ui.say("Precompiling shaders…");
            String said = ShaderPrecompile.run(c, id, ui);
            return ui.cancelled() ? "Shader precompile stopped: what was made is kept, and the game compiles the rest as it plays." : said;
        } catch (Exception e) {
            android.util.Log.w("EmblemDS", "Shader precompile for " + id + " failed", e);
            return "Shaders not precompiled: " + e.getMessage() + " The game compiles them as it plays.";
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        java.util.List<Uri> uris = new java.util.ArrayList<>();
        if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return;
        if (batch != null) {
            if (request != BatchSetup.PICK_LIBRARY) return;
            try { getContentResolver().takePersistableUriPermission(uris.get(0), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException e) { android.util.Log.w("EmblemDS", "The games folder's permission can't be kept", e); }
            batch.picked(uris.get(0));
            return;
        }
        if (wizard != null) { wizard.picked(request, uris); return; }
        Uri uri = uris.get(0);
        String saves = id;
        if (saves == null) return;
        android.content.Context app = getApplicationContext();
        if (request == INSTALL_UPDATE) { installUpdate(uri); return; }
        if (request == IMPORT_FILE) { chooseSlotFor(uri, saves); return; }
        if (request == IMPORT_AZAHAR) { run("Importing Azahar saves…", work -> SaveTransfer.importAzahar(app, saves, uri)); return; }
        if (request == EXPORT_SAVES) run("Exporting saves…", work -> SaveTransfer.export(app, saves, uri));
        if (request == RESTORE_SAVES) run("Restoring saves…", work -> SaveTransfer.restore(app, saves, uri));
    }
}
