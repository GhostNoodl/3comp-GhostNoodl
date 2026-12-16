package io.github.zakuro.android;

import android.app.AlertDialog;
import android.app.Dialog;
import android.app.Presentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;

/**
 * ExaltDS's in-game menu: a panel that slides in from the left (Back, or the controller's menu button), after Somniel's
 * sidebar. Plain Android views in a full-screen dialog over the game, which pauses while it is open.
 *
 * Live: the performance monitor. Saved at once and applied by "Apply and restart" (the game reads them at start): combat
 * frame rate, 16:9, feet, resolution, HD textures, mods and the GPU driver.
 */
final class Sidebar {
    static final int PICK_MOD = 0x5100, PICK_DRIVER = 0x5101, PICK_CODE = 0x5102, PICK_ZIP = 0x5103, EXPORT_SAVES = 0x5104, IMPORT_SAVES = 0x5105, PICK_VIDEO = 0x5106;
    private static final String[] PERF = {"Off", "FPS", "FPS + frame time", "FPS + frame time + temps"};

    private final Game game;
    private final String id;
    private float dp;
    private Dialog dialog;
    private FrameLayout root;
    private View scrim;
    private LinearLayout panel, main, mods, drivers;
    private ScrollView scroll;
    private boolean open, handedOff, closing, busy, movieImport;
    private GameSettings s;
    /** what this run started with, to tell which changes need a restart */
    private final String started;
    private boolean modsChanged;
    private Button apply;
    private TextView modsStatus, driverStatus;
    private Button rebuildRow, stopMoviesRow;
    private LinearLayout modsList;
    /** The front end's look (dark or light), which the menu follows. */
    private Glass.Look look;

    Sidebar(Game game, String id) {
        this.game = game; this.id = id;
        s = GameSettings.load(game, id);
        started = snapshot(s);
    }

    /** The settings that take effect at once. */
    private static final List<String> LIVE = java.util.Arrays.asList("device_hud", "fast_forward_max", "fast_forward_mode");

    /** The settings that need a restart; the live ones are left out (each as its default). */
    private static String snapshot(GameSettings s) {
        java.util.Map<String, Object> kept = new java.util.HashMap<>();
        for (GameSettings.Setting setting : GameSettings.ALL) if (LIVE.contains(setting.key)) kept.put(setting.key, s.values.put(setting.key, setting.initial));
        String out = s.json() + "|" + s.resolution + "|" + s.textures + "|" + s.driver;
        for (java.util.Map.Entry<String, Object> e : kept.entrySet()) if (e.getValue() == null) s.values.remove(e.getKey()); else s.values.put(e.getKey(), e.getValue());
        return out;
    }

    static final String NAGA_NOTICE = "You'll receive Naga's Tear the next time you enter the world map: Robin and Chrom "
            + "find it, and Recall Fate appears in the map menu during battles.\n\n"
            + "Naga's Tear is experimental. It needs a restart: choose Apply and restart.";

    private void notice(String title, String message) {
        AlertDialog d = new AlertDialog.Builder(ui(), game.palette().dialogTheme()).setTitle(title).setMessage(message)
                .setPositiveButton("OK", null).create();
        show(d, false);
    }

    /** Download/3comp_logs, for bug reports (LogExporter). No call into the runtime: works while the game is hung. */
    private void saveLog() {
        toast("Saving the log…");
        new Thread(() -> {
            try { LogExporter.toast(game, "Log saved to " + LogExporter.saveCurrent(game, FlightLog.read(game, id))); }
            catch (Exception e) { android.util.Log.e("Zakuro", "Saving the log", e); LogExporter.toast(game, "Could not save the log: " + e.getMessage()); }
        }, "ExaltDS log").start();
    }

    // ---- updates (UpdatePrompt) ----

    private void checkUpdate() {
        UpdatePrompt.check(game, new UpdatePrompt.Window() {
            @Override public void say(String message) { toast(message); }
            @Override public AlertDialog.Builder question() { return new AlertDialog.Builder(ui(), game.palette().dialogTheme()); }
            @Override public void show(AlertDialog dialog) { Sidebar.this.show(dialog, false); }
        });
    }
    private int px(float v) { return Math.round(v * dp); }
    boolean isOpen() { return open; }
    /** a picker is up: the menu's window may go while the game's activity is stopped */
    private boolean picking;

    // ---- open and close ----

    void open() {
        if (open || game.isFinishing() || game.isDestroyed()) return;
        open = true; handedOff = false;
        s = GameSettings.load(game, id);
        game.command(Game.PAUSE);
        root = null;
        showDialog();
        show(main);
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        panel.setTranslationX(-panelWidth());
        panel.animate().translationX(0).setDuration(Glass.GLIDE_MS).setInterpolator(Glass.EASE).start();
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(Glass.GLIDE_MS).setInterpolator(Glass.EASE).start();
        // Only the first group of actions enters with the panel. Lower settings own their disabled alpha.
        for (int i = 0, delay = 0; i < main.getChildCount(); i++) {
            View row = main.getChildAt(i);
            if (!(row instanceof Button)) break;
            if (row.getVisibility() != View.VISIBLE) continue;
            Glass.rise(row, px(10), delay);
            delay = Math.min(100, delay + 15);
        }
    }

    /** Puts the built menu in a window of its own: on the bottom screen when there is one, else over the game. */
    private void showDialog() {
        dialog = newDialog();
        if (root == null) build();
        else if (root.getParent() instanceof ViewGroup) ((ViewGroup) root.getParent()).removeView(root);
        try { prepare(dialog).show(); }
        catch (WindowManager.InvalidDisplayException | WindowManager.BadTokenException refused) {
            android.util.Log.w("Zakuro", "The bottom screen refused the menu", refused);
            if (root.getParent() instanceof ViewGroup) ((ViewGroup) root.getParent()).removeView(root);
            dialog = new Dialog(game, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
            panel.getLayoutParams().width = panelWidth();
            prepare(dialog).show();
        }
        Window w = dialog.getWindow();
        if (android.os.Build.VERSION.SDK_INT >= 33 && !(dialog instanceof Presentation))
            dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        w.setDecorFitsSystemWindows(false);
        if (w.getInsetsController() != null) {
            w.getInsetsController().hide(WindowInsets.Type.systemBars());
            w.getInsetsController().setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private Dialog prepare(Dialog d) {
        press = new Palette.Press();
        d.setContentView(root);
        d.setOnKeyListener((x, code, e) -> key(code, e));
        d.setOnDismissListener(x -> {
            if (dialog != d) return;
            dialog = null;
            press = null;
            dismissChild();
            closing = false;
            // A picker can take the window away. Its result puts the sidebar back without resuming the game.
            if (!open || picking) return;
            if (busy && !game.isFinishing() && !game.isDestroyed()) {
                showDialog();
                return;
            }
            open = false;
            if (!busy && !handedOff) game.command(Game.RESUME);
        });
        Window w = d.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setLayout(-1, -1);
        w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        if (d instanceof Presentation) w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        return d;
    }

    /** Starts a picker (on the main screen); the menu comes back when its result arrives. */
    private void launch(Intent intent, int request) {
        picking = true;
        try { game.startActivityForResult(intent, request); }
        catch (RuntimeException e) { picking = false; throw e; }
    }

    /** The display of the bottom screen on a dual-screen device, where the menu goes so that it is within reach; null on one screen. */
    private Display bottom() { return game.bottomDisplay(); }

    private Dialog newDialog() {
        int theme = android.R.style.Theme_Translucent_NoTitleBar_Fullscreen;
        Display display = bottom();
        if (display != null) {
            Presentation presentation = new Presentation(game, display, theme);
            // a window of the second display; show() falls back to the main screen when the display refuses it
            return presentation;
        }
        return new Dialog(game, theme);
    }

    /** The panel is a strip of the main screen, and the whole bottom screen when the menu is there. */
    private int panelWidth() {
        Display display = bottom();
        if (display == null || !(dialog instanceof Presentation)) return Math.min(px(360), game.getWindowManager().getCurrentWindowMetrics().getBounds().width());
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        display.getRealMetrics(metrics);
        return metrics.widthPixels;
    }

    /**
     * Shows a dialog the menu opened. Made from the menu's window on the bottom screen, it has to be a window of that
     * kind (a presentation, type 2037 as WindowManager defines it): an ordinary dialog's window is refused there. Like
     * the menu's, it takes no input focus there (see onKey).
     */
    private boolean show(AlertDialog d, boolean destructive) {
        if (game.isFinishing() || game.isDestroyed()) return false;
        if (dialog instanceof Presentation) {
            d.getWindow().setType(TYPE_PRESENTATION);
            d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        }
        try { d.show(); }
        catch (WindowManager.InvalidDisplayException | WindowManager.BadTokenException e) {
            android.util.Log.w("Zakuro", "Menu dialog lost its window", e);
            return false;
        }
        child = d;
        game.palette().dialog(d, destructive);
        return true;
    }

    /** The child window, which also receives forwarded keys on a second display. */
    private Dialog child;

    /**
     * Keys for the menu on the bottom screen, which Game passes on. The menu's windows there take no input focus: a
     * focusable window that is touched makes the bottom screen the one keys go to, and it stays so after the menu closes,
     * so the controller and Back would reach the bottom screen's own app instead of the game. Without focus, the
     * framework moves no focus between rows either; this does. On one screen the menu's window has the keys itself.
     */
    boolean onKey(KeyEvent e) {
        if (!open || !(dialog instanceof Presentation)) return false;
        int code = e.getKeyCode();
        boolean up = e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled();
        if (child != null && child.isShowing()) {
            View tree = child.getWindow().getDecorView();
            // as Back on a focused dialog: a dialog made not cancelable keeps it
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B) { if (up) child.onBackPressed(); return true; }
            return navigate(tree, e);
        }
        child = null;
        if (code == KeyEvent.KEYCODE_BUTTON_A) return navigate(root, e);
        if (key(code, e)) return true;
        return navigate(root, e);
    }

    /** Hands a key to the focused view of a window that has no input focus; moves the focus on the d-pad. */
    private boolean navigate(View tree, KeyEvent e) {
        View focused = tree.findFocus();
        int code = e.getKeyCode();
        // A confirms like the d-pad's centre (a list's item, a button, a check box)
        KeyEvent sent = code == KeyEvent.KEYCODE_BUTTON_A
                ? new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), KeyEvent.KEYCODE_DPAD_CENTER, e.getRepeatCount(), e.getMetaState(), e.getDeviceId(), e.getScanCode(), e.getFlags(), e.getSource())
                : e;
        if (focused != null && tree.dispatchKeyEvent(sent)) return true;
        int direction;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: direction = View.FOCUS_UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: direction = View.FOCUS_DOWN; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: direction = View.FOCUS_LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: direction = View.FOCUS_RIGHT; break;
            default: return code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER;
        }
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        View next = focused == null ? null : focused.focusSearch(direction);
        if (next != null) next.requestFocusFromTouch();
        else if (focused == null) tree.requestFocus(View.FOCUS_DOWN);
        return true;
    }

    private static final int TYPE_PRESENTATION = 2037; // WindowManager.LayoutParams.TYPE_PRESENTATION, which is not in the SDK

    /** What dialogs the menu opens are made from: its own window's context, so that they appear on the screen it is on. */
    private android.content.Context ui() { return dialog != null ? dialog.getContext() : game; }

    private void dismissChild() {
        if (child != null) { child.dismiss(); child = null; }
    }

    void dismissNow() {
        open = false;
        dismissChild();
        if (dialog != null) dialog.dismiss();
    }

    /** The edge swipe steps out of an open dialog first, as Back does. */
    void swipedAway() {
        if (child != null && child.isShowing()) child.onBackPressed();
        else close();
    }

    /** Closes the panel; the game resumes unless an action hands the pause to a dialog of its own. */
    void close() { close(false); }
    private void close(boolean handOff) {
        if (!open || dialog == null || closing || picking) return;
        if (busy) { toast("Wait for the current operation to finish."); return; }
        closing = true;
        handedOff = handOff;
        Dialog d = dialog;
        if (!Glass.canAnimate(panel)) { d.dismiss(); return; }
        scrim.animate().alpha(0f).setDuration(Glass.QUICK_MS).setInterpolator(Glass.EASE).start();
        panel.animate().translationX(-panelWidth()).setDuration(Glass.QUICK_MS).setInterpolator(Glass.EASE)
                .withEndAction(d::dismiss).start();
    }

    private Palette.Press press;
    private boolean key(int code, KeyEvent e) {
        boolean up = e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B) { if (up) back(); return true; }
        if (code == KeyEvent.KEYCODE_BUTTON_MODE || code == KeyEvent.KEYCODE_BUTTON_START || code == KeyEvent.KEYCODE_BUTTON_THUMBR) { if (up) close(); return true; }
        if (code == KeyEvent.KEYCODE_BUTTON_A) {
            if (dialog != null && press.released(dialog, e)) dialog.getCurrentFocus().performClick();
            return true;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_L1 || code == KeyEvent.KEYCODE_BUTTON_R1) {
            if (up) scroll.pageScroll(code == KeyEvent.KEYCODE_BUTTON_L1 ? View.FOCUS_UP : View.FOCUS_DOWN);
            return true;
        }
        return false;
    }

    // a running job keeps its page, where its progress is; close() says to wait
    private void back() { if (main.getVisibility() == View.VISIBLE || busy) close(); else show(main); }

    private void show(LinearLayout page) {
        if (page != main) finishRows();
        // back on the main page: rebuild it, so rows that depend on an import (feet, HD textures) are current
        if (page == main && main.getVisibility() != View.VISIBLE) { main.removeAllViews(); buildMain(); refreshApply(); }
        for (LinearLayout p : new LinearLayout[]{main, mods, drivers}) p.setVisibility(p == page ? View.VISIBLE : View.GONE);
        if (page == mods) refreshMods();
        if (page == drivers) refreshDrivers();
        scroll.scrollTo(0, 0);
        View first = null;
        for (int i = 0; i < page.getChildCount() && first == null; i++) {
            View v = page.getChildAt(i);
            if (v.getVisibility() == View.VISIBLE && v.isFocusable() && v.isEnabled()) first = v;
        }
        if (first != null) { View f = first; f.post(f::requestFocusFromTouch); } // the Thor stays in touch mode; plain requestFocus shows no ring
    }

    private void finishRows() {
        for (int i = 0; i < main.getChildCount() && main.getChildAt(i) instanceof Button; i++)
            Glass.finishRise(main.getChildAt(i));
    }

    // ---- layout ----

    private void build() {
        look = Glass.look(game);
        dp = ui().getResources().getDisplayMetrics().density;
        // a swipe in from an edge closes the menu, as it opened it (the bottom screen has no system back gesture); watched, not swallowed
        EdgeSwipe swipe = new EdgeSwipe(dp, game::edgeSwipe);
        root = new FrameLayout(ui()) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) { swipe.onTouch(e, getWidth()); return super.dispatchTouchEvent(e); }
            @Override protected void onDetachedFromWindow() {
                if (this == root) {
                    finishRows();
                    panel.animate().cancel(); panel.setTranslationX(0f);
                    scrim.animate().cancel(); scrim.setAlpha(1f);
                }
                super.onDetachedFromWindow();
            }
        };
        scrim = new View(ui());
        scrim.setBackgroundColor(0x99000000);
        scrim.setOnClickListener(v -> close());
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        panel = new LinearLayout(ui());
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{look.panelTop(), look.panelBottom()});
        float r = px(18);
        bg.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0});
        bg.setStroke(Math.max(1, px(1)), look.edge);
        panel.setBackground(bg);
        panel.setClipToOutline(true);
        panel.setClickable(true);
        root.addView(panel, new FrameLayout.LayoutParams(panelWidth(), -1, Gravity.START));

        String name = Glass.APP_NAME;
        TextView title = text(name, 22, look.ink);
        title.setTypeface(Glass.font(game, Glass.SEMIBOLD));
        String version = "  " + Glass.shownVersion(game);
        android.text.SpannableString ss = new android.text.SpannableString(name + version);
        // the version after the name, small and muted
        ss.setSpan(new android.text.style.RelativeSizeSpan(0.55f), name.length(), ss.length(), 0);
        ss.setSpan(new android.text.style.ForegroundColorSpan(look.muted), name.length(), ss.length(), 0);
        title.setText(Glass.withMark(game, ss));
        title.setPadding(0, 0, 0, 0);
        // the game's wordmark on the right, beside the X (read from the game's own file; absent until it is read, or where it can't be)
        ImageView logo = new ImageView(ui());
        logo.setScaleType(ImageView.ScaleType.FIT_END);
        logo.setVisibility(View.GONE);
        EmblemGames.Entry entry = EmblemGames.entry(id);
        logo.setContentDescription(entry != null ? entry.name : id);
        LinearLayout head = new LinearLayout(ui());
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(px(20), px(14), px(60), px(4));
        head.addView(title);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(28), 1f);
        lp.setMargins(px(16), px(2), 0, 0); // a little below the name's centre, within the row
        head.addView(logo, lp);
        FrameLayout header = new FrameLayout(ui());
        header.addView(head, new FrameLayout.LayoutParams(-1, -2));
        // closes the menu without a swipe
        ImageView x = new ImageView(ui());
        x.setImageDrawable(new Glyph(Glyph.Kind.CLOSE, look.ink, look.tileEdge));
        x.setBackground(focusBg());
        x.setContentDescription("Close the menu");
        x.setOnClickListener(v -> close());
        x.setPadding(px(6), px(6), px(6), px(6));
        FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(px(48), px(48), Gravity.TOP | Gravity.END);
        xp.setMargins(0, px(10), px(10), 0);
        header.addView(x, xp);
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));
        new Thread(() -> {
            android.graphics.Bitmap found = EmblemGames.isAwakening(id) ? Logo.load(game, id) : CartArt.banner(game, id);
            // an opaque banner picture (no logo in the banner) is no wordmark: the name alone then
            android.graphics.Bitmap mark = found != null && found.hasAlpha() ? found : null;
            if (mark != null) game.runOnUiThread(() -> { Glass.showMark(logo, look, mark); logo.setVisibility(View.VISIBLE); });
        }, "exalt-logo").start();
        View accent = new View(ui());
        GradientDrawable ab = new GradientDrawable();
        ab.setColor(look.cursor); ab.setCornerRadius(px(2));
        accent.setBackground(ab);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(px(32), px(3));
        alp.setMargins(px(20), px(2), 0, px(8));
        panel.addView(accent, alp);

        main = column(); mods = column(); drivers = column();
        LinearLayout pages = column();
        pages.addView(main); pages.addView(mods); pages.addView(drivers);
        scroll = new ScrollView(ui());
        Glass.fadeEdges(scroll);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(pages);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        buildMain(); buildMods(); buildDrivers();
        refreshApply();
    }

    private void buildMain() {
        apply = row("Apply and restart", Glyph.Kind.APPLY, v -> restart(false));
        apply.setTextColor(look.cursor);
        apply.setTypeface(Glass.font(game, Glass.SEMIBOLD));
        main.addView(apply);
        main.addView(row("Resume", Glyph.Kind.RESUME, v -> close()));
        main.addView(row("Quick Save", Glyph.Kind.QUICK_SAVE, v -> { game.saveState(0); close(true); }));
        main.addView(row("Quick Load", Glyph.Kind.QUICK_LOAD, v -> { close(true); game.confirmLoad(); }));
        main.addView(row("Save to slot", Glyph.Kind.SLOT_SAVE, v -> { close(true); game.slotMenu(true); }));
        main.addView(row("Load from slot", Glyph.Kind.SLOT_LOAD, v -> { close(true); game.slotMenu(false); }));
        main.addView(row("Export saves", Glyph.Kind.EXPORT, v -> exportSaves()));
        main.addView(row("Import saves", Glyph.Kind.IMPORT, v -> importSaves()));
        main.addView(divider());

        // performance monitor: live
        TextView perfLabel = label("Performance monitor: " + PERF[Exalt.perfLevel(game)]);
        main.addView(perfLabel);
        SeekBar perf = seek(3, Exalt.perfLevel(game));
        perf.setContentDescription("Performance monitor");
        perf.setStateDescription(PERF[perf.getProgress()]);
        perf.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p, boolean user) {
                perfLabel.setText("Performance monitor: " + PERF[p]);
                b.setStateDescription(PERF[p]);
                Exalt.prefs(game).edit().putInt("perf_level", p).apply();
                game.setPerfLevel(p);
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        main.addView(perf, new LinearLayout.LayoutParams(-1, px(40)));
        // the device HUD (time, battery, network) on the bottom screen: live; the picture moves down for it at the next start
        main.addView(check("Device HUD", s.flag("device_hud"), on -> {
            s.values.put("device_hud", on);
            try { s.save(game); } catch (Exception e) { toast("Could not save: " + e.getMessage()); }
            game.setDeviceHud(on);
            refreshApply();
        }));
        if (game.hasTouchControls()) main.addView(row("Edit touch controls", v -> { close(true); game.editTouchControls(); }));
        main.addView(divider());

        // fast forward (the triggers, or the on-screen button): live
        main.addView(label("Fast Forward"));
        String[] tops = {"2×", "3×"};
        Button top = row("", null);
        top.setText("Max speed: " + tops[fastForwardMax() - FAST_FORWARD_LOWEST_MAX] + "  ▾");
        top.setOnClickListener(v -> choose("Max speed", tops, fastForwardMax() - FAST_FORWARD_LOWEST_MAX, i -> {
            s.values.put("fast_forward_max", i + FAST_FORWARD_LOWEST_MAX); fastForwardChanged(); top.setText("Max speed: " + tops[i] + "  ▾");
        }));
        main.addView(top);
        String[] modes = {"Toggle (press to step)", "Hold"};
        Button mode = row("", null);
        mode.setText("Trigger: " + modes[fastForwardHold() ? 1 : 0] + "  ▾");
        mode.setOnClickListener(v -> choose("Trigger", modes, fastForwardHold() ? 1 : 0, i -> {
            s.values.put("fast_forward_mode", i == 1 ? "hold" : "toggle"); fastForwardChanged(); mode.setText("Trigger: " + modes[i] + "  ▾");
        }));
        main.addView(mode);
        main.addView(divider());

        main.addView(label("Takes effect after Apply and restart"));
        // EmblemDS's Awakening-only options (overrides and layers at Awakening's addresses); 16:9, combat and HD movies
        // are each game's own, shown where its entry has them
        boolean awakening = EmblemGames.isAwakening(id);
        EmblemGames.Entry entry = EmblemGames.entry(id);
        if (entry != null && entry.combat.length > 0) {
            String[] speeds = new String[entry.combat.length + 1];
            speeds[0] = "30 fps (original)";
            for (int i = 0; i < entry.combat.length; i++) speeds[i + 1] = entry.combat[i][0];
            Button combat = row("", null);
            combat.setText("Combat: " + speeds[Exalt.combat(s, entry)] + "  ▾");
            combat.setOnClickListener(v -> choose("Combat", speeds, Exalt.combat(s, entry), i -> {
                Exalt.setCombat(s, entry, i); save(); combat.setText("Combat: " + speeds[i] + "  ▾");
            }));
            main.addView(combat);
        }
        String[] scales = {"1× (native)", "2×", "3×", "4×"};
        CheckBox halfBottom = check("Half-res bottom screen", s.flag("half_res_bottom"), on -> { s.values.put("half_res_bottom", on); save(); });
        Button res = row("", null);
        res.setText("Resolution: " + scales[s.resolution - 1] + "  ▾");
        res.setOnClickListener(v -> choose("Resolution", scales, s.resolution - 1, i -> {
            s.resolution = i + 1; save(); res.setText("Resolution: " + scales[i] + "  ▾"); halvesAt(halfBottom, s.resolution);
        }));
        main.addView(res);
        halvesAt(halfBottom, s.resolution);
        main.addView(halfBottom);
        if (entry != null && entry.wide != null) main.addView(check("16:9 widescreen", Exalt.wide(s, entry), on -> { Exalt.setWide(s, entry, on); save(); }));
        Exalt.Layer feet = Exalt.feet(game, id);
        CheckBox feetBox = check("Feet on the ground (feet mod)", feet != null && feet.on, on -> {
            Exalt.Layer f = Exalt.feet(game, id);
            if (f != null) { Exalt.setOn(game, id, f.name, on); modsChanged = true; refreshApply(); }
        });
        if (feet == null) { feetBox.setEnabled(false); feetBox.setAlpha(0.45f); feetBox.setText("Feet mod: import it in Mods / textures"); }
        if (awakening) main.addView(feetBox);
        // Naga's Tear: offers the relic to campaigns that don't have it yet (Robin and Chrom's scene on the world map).
        // A campaign that has it keeps it in its save; turning this off only stops offering it.
        Exalt.Layer naga = Exalt.naga(game, id);
        CheckBox nagaBox = check("Naga's Tear (experimental)", naga != null && naga.on, on -> {
            Exalt.Layer n = Exalt.naga(game, id);
            if (n != null) { Exalt.setOn(game, id, n.name, on); modsChanged = true; refreshApply(); }
            if (on) notice("Naga's Tear", NAGA_NOTICE);
        });
        if (naga == null) { nagaBox.setEnabled(false); nagaBox.setAlpha(0.45f); nagaBox.setText("Naga's Tear: set it up from the start page"); }
        if (awakening) main.addView(nagaBox);
        // SpotPass bonuses (exalt-mods' bonus_box.c): Nintendo's servers are gone, so the Bonus Box gets everything they
        // delivered. A save keeps what it received when this goes off.
        if (awakening) main.addView(check("Unlock bonus box content", s.flag("bonus_box"), on -> { s.values.put("bonus_box", on); save(); }));
        // Gen 7 Pokemon: Start jumps a cutscene to its end (oras-mods' overrides-gen7-skip); read at launch
        if (EmblemGames.isGen7(id)) main.addView(check("Skip cutscenes (Start)", s.flag("skip_cutscenes"), on -> { s.values.put("skip_cutscenes", on); save(); }));
        boolean pack = hasPack();
        CheckBox hd = check("HD textures", pack && s.textures, on -> { s.textures = on; save(); });
        if (!pack) { hd.setEnabled(false); hd.setAlpha(0.45f); hd.setText("HD textures: import a pack in Mods / textures"); }
        main.addView(hd);
        main.addView(divider());

        // (Recall Fate is chosen from the game's own map menu; "Replace native game code" is left out for now: setup
        // builds the game code on the device)
        main.addView(row("Mods / textures", Glyph.Kind.MODS, v -> show(mods)));
        main.addView(row("GPU driver", Glyph.Kind.GPU, v -> show(drivers)));
        main.addView(row("All settings", Glyph.Kind.SETTINGS, v -> { close(true); game.openSettings(); }));
        main.addView(divider());
        if (Exalt.is(game) && ExaltTelemetry.available(game))
            main.addView(check("Share anonymous diagnostics", ExaltTelemetry.enabled(game), on -> {
                ExaltTelemetry.setConsent(game, on);
                game.telemetry(on);
            }));
        main.addView(row("Save diagnostic log", Glyph.Kind.LOG, v -> saveLog()));
        if (ExaltUpdater.available(game)) main.addView(row("Check for updates", Glyph.Kind.UPDATE, v -> checkUpdate()));
        main.addView(divider());
        // restarted from here, not by Game.confirmRestart: switched mods have to be staged first
        main.addView(row("Restart game", Glyph.Kind.RESTART, v -> show(game.restartQuestion(ui())
                .setPositiveButton("Restart", (d, w) -> restart(false)).setNegativeButton("Cancel", null).create(), true)));
        main.addView(row("Switch or add game", Glyph.Kind.SWITCH, v -> { close(true); game.confirmPicker(); }));
        main.addView(row("Set up the game again", Glyph.Kind.SETUP, v -> { close(true); game.confirmHome(); }));
        Button quit = row("Quit 3comp", Glyph.Kind.QUIT, v -> { close(true); game.confirmQuit(); });
        quit.setTextColor(look.danger());
        main.addView(quit);
    }

    /** The lowest top speed offered (settings.rs FAST_FORWARD_LEVELS). */
    private static final int FAST_FORWARD_LOWEST_MAX = 2;
    private int fastForwardMax() { return Math.round(s.number("fast_forward_max")); }
    private boolean fastForwardHold() { return "hold".equals(s.values.get("fast_forward_mode")); }

    private void fastForwardChanged() {
        try { s.save(game); } catch (Exception e) { toast("Could not save: " + e.getMessage()); }
        game.setFastForward(fastForwardMax(), fastForwardHold());
        refreshApply();
    }

    private boolean hasPack() {
        try { return GameSettings.hasTextures(GameImport.active(game, id), id); } catch (Exception e) { return false; }
    }

    private void save() {
        try { s.save(game); } catch (Exception e) { toast("Could not save: " + e.getMessage()); }
        refreshApply();
    }

    private void refreshApply() {
        if (apply == null) return;
        boolean pending = modsChanged || !snapshot(s).equals(started);
        apply.setVisibility(pending ? View.VISIBLE : View.GONE);
    }

    /** Saves are written already; mods are linked into place, then the game starts again with the saved settings. */
    private void restart(boolean importSaves) {
        if (busy || closing) return;
        busy = true;
        toast("Restarting…");
        boolean linkMods = modsChanged;
        new Thread(() -> {
            String error = null;
            try {
                Exalt.recoverMovies(GameImport.modsDir(GameImport.active(game, id), id));
                if (linkMods || Exalt.layersDirty(Exalt.layers(game, id))) Exalt.apply(game, id);
                if (importSaves) SaveArchive.confirmImport(game.getFilesDir(), id);
            } catch (Exception e) {
                if (importSaves) discardImport(game.getFilesDir());
                error = e.toString();
            }
            String failed = error;
            game.runOnUiThread(() -> {
                busy = false;
                if (failed != null) { toast("Could not restart: " + failed); return; }
                close(true);
                game.relaunch();
            });
        }, "exalt-apply").start();
    }

    // ---- mods and textures ----

    private void buildMods() {
        mods.addView(backRow("Mods / textures"));
        modsStatus = text("", 14, look.muted);
        modsStatus.setPadding(px(20), px(10), px(20), px(8));
        mods.addView(modsStatus);
        modsList = column();
        mods.addView(modsList);
        mods.addView(row("Import from ZIP", v -> pick(PICK_ZIP)));
        mods.addView(row("Import from folder", v -> pick(PICK_MOD)));
        rebuildRow = row("Rebuild for these mods (5-15 minutes)", v -> { close(true); game.confirmHome("Rebuild for these mods?",
                "Mods that patch the game's code already work, but the patched parts run in a slower mode. Rebuilding builds them into the game's library. The game closes and the start screen opens: press Rebuild for these mods there. It takes 5 to 15 minutes; keep 3comp open and the device charging. Unsaved progress is lost; saves, save states, mods and textures are kept."); });
        mods.addView(rebuildRow);
        mods.addView(row("Remove a mod", v -> removeMod()));
        mods.addView(row("Remove texture pack", v -> removePack()));
        boolean movies = hasMovies();
        if (movies) mods.addView(row("HD movies from your video", v -> pickVideo()));
        if (movies) mods.addView(row("Remove HD movies", v -> removeMovies()));
        if (movies) {
            stopMoviesRow = row("Stop the HD movie import", v -> { });
            // not row's own listener, which does nothing while a job runs
            stopMoviesRow.setOnClickListener(v -> { ExaltMovies.cancel(); importStatus("HD movies: stopping…"); });
            stopMoviesRow.setVisibility(movieImport ? View.VISIBLE : View.GONE);
            mods.addView(stopMoviesRow);
        }
        TextView note = text("Choose ZIP, 7z or RAR archives as downloaded (several at once is fine) or an extracted folder. A mod holds a romfs folder" + (EmblemGames.isPokemon(id) ? "" : " (like the feet mod)") + ", code patches (ips) or modpacks; a texture pack holds PNG pictures and is added to the installed pack." + (movies ? " HD movies: choose your own video of the game's anime movies (a disc rip or a recording); 3comp finds each movie in it and plays it in place of the game's. That takes a while." : "") + " Mod changes take effect when the game next starts.", 12, look.muted);
        note.setPadding(px(20), px(8), px(20), px(12));
        mods.addView(note);
    }

    private void refreshMods() {
        modsList.removeAllViews();
        List<Exalt.Layer> layers = Exalt.list(game, id);
        for (Exalt.Layer l : layers)
            modsList.addView(check(l.name, l.on, on -> { Exalt.setOn(game, id, l.name, on); modsChanged = true; refreshApply(); }));
        if (movieImport) return; // the import shows its progress there
        boolean rebuild = Exalt.codePending(game, id);
        rebuildRow.setVisibility(rebuild ? View.VISIBLE : View.GONE);
        modsStatus.setText((layers.isEmpty() ? "No mods imported." : layers.size() + (layers.size() == 1 ? " mod." : " mods."))
                + (rebuild ? "\nCode patches are active. Rebuilding for these mods (below) is optional." : "")
                + "\nHD texture pack: " + (hasPack() ? (s.textures ? "installed, on" : "installed, off") : "none")
                + (hasMovies() ? "\nHD movies: " + (ExaltMovies.installed(game, id) ? "installed" : "none") : ""));
    }

    /** Whether HD movies know this game's movies (its entry says so). */
    private boolean hasMovies() { return EmblemGames.hasHdMovies(id); }

    private void recallFate() {
        if (!Exalt.is(game)) return;
        int[] turns = game.recallTurns();
        if (turns.length == 0) { toast("Nothing to recall yet: the start of each player phase of this battle is kept from the next one on."); return; }
        String[] names = new String[turns.length];
        for (int i = 0; i < names.length; i++) names[i] = "Turn " + turns[i] + " · Player Phase";
        AlertDialog d = new AlertDialog.Builder(ui(), game.palette().dialogTheme()).setTitle("Recall Fate")
                // the recall first, then a plain close, which resumes the game (a hand-off would leave it paused)
                .setItems(names, (x, i) -> { game.command(Game.RECALL | turns[i] << 4); close(); })
                .setNegativeButton("Cancel", null).create();
        show(d, false);
    }

    private void removeMod() {
        List<Exalt.Layer> layers = Exalt.list(game, id);
        if (layers.isEmpty()) { toast("No mods to remove."); return; }
        String[] names = new String[layers.size()];
        for (int i = 0; i < names.length; i++) names[i] = layers.get(i).name;
        AlertDialog d = new AlertDialog.Builder(ui(), game.palette().dialogTheme()).setTitle("Remove a mod")
                .setItems(names, (x, i) -> {
                    try { Exalt.delete(game, id, names[i]); }
                    catch (IllegalStateException e) { toast(e.getMessage()); return; }
                    modsChanged = true; refreshMods(); refreshApply(); toast("Removed " + names[i] + ".");
                })
                .setNegativeButton("Cancel", null).create();
        show(d, false);
    }

    // ---- GPU driver ----

    private Button driverRow;

    private void buildDrivers() {
        drivers.addView(backRow("GPU driver"));
        driverRow = row("", v -> chooseDriver());
        drivers.addView(driverRow);
        drivers.addView(row("Import driver ZIP", v -> pick(PICK_DRIVER)));
        driverStatus = text("A driver ZIP holds meta.json and the driver's .so (Turnip, for example). Only import drivers you trust: they run inside the app. The change applies after Apply and restart.", 12, look.muted);
        driverStatus.setPadding(px(20), px(8), px(20), px(12));
        drivers.addView(driverStatus);
    }

    /** The imported GPU drivers: each one's folder name (its uuid) and its name and version. */
    static List<String[]> installedDrivers(Context context) {
        List<String[]> out = new ArrayList<>();
        File[] folders = new File(context.getFilesDir(), "drivers").listFiles(f -> f.isDirectory() && f.getName().matches("[0-9a-fA-F-]{36}"));
        if (folders != null) for (File f : folders) try {
            String library = GameSettings.driverLibrary(f);
            org.json.JSONObject meta = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(new File(f, "meta.json").toPath()), java.nio.charset.StandardCharsets.UTF_8));
            out.add(new String[]{f.getName(), meta.optString("name", library) + " " + meta.optString("driverVersion", "")});
        } catch (Exception ignored) { }
        return out;
    }

    private void refreshDrivers() {
        String name = "System driver";
        if (s.flag("custom_driver")) for (String[] d : installedDrivers(game)) if (d[0].equals(s.driver)) name = d[1].trim();
        driverRow.setText("Driver: " + name + "  ▾");
    }

    private void chooseDriver() {
        List<String[]> list = installedDrivers(game);
        String[] names = new String[list.size() + 1];
        names[0] = "System driver";
        int at = 0;
        for (int i = 0; i < list.size(); i++) { names[i + 1] = list.get(i)[1].trim(); if (s.flag("custom_driver") && list.get(i)[0].equals(s.driver)) at = i + 1; }
        choose("GPU driver", names, at, i -> {
            s.values.put("custom_driver", i > 0);
            if (i > 0) s.driver = list.get(i - 1)[0];
            save(); refreshDrivers();
        });
    }

    // ---- file pickers (Game forwards the results) ----

    private void pick(int request) {
        Intent intent = request == PICK_MOD
                ? new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
                : new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(request == PICK_CODE || request == PICK_ZIP ? "*/*" : "application/zip").addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        // archives are told apart by their first bytes (ZIP or 7z), so no type filter: file managers label them in many ways
        if (request == PICK_ZIP) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { launch(intent, request); }
        catch (android.content.ActivityNotFoundException e) { toast("No file picker is available."); }
    }

    private void exportSaves() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_TITLE, EmblemGames.saveZipName(id));
        try { launch(intent, EXPORT_SAVES); }
        catch (android.content.ActivityNotFoundException e) { toast("No file picker is available."); }
    }

    private void importSaves() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/x-zip", "application/octet-stream"});
        try { launch(intent, IMPORT_SAVES); }
        catch (android.content.ActivityNotFoundException e) { toast("No file picker is available."); }
    }

    /** Writes the in-game saves (the game is paused, and holds the save lock itself) to the chosen ZIP. */
    private void exportTo(Uri uri) {
        busy = true;
        toast("Exporting saves…");
        new Thread(() -> {
            String message;
            try (java.io.OutputStream out = game.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new java.io.IOException("Cannot write the chosen file.");
                SaveArchive.exportZip(game.getFilesDir(), id, out);
                message = "Saves exported.";
            } catch (Exception e) { message = "Export failed: " + e.getMessage(); }
            String done = message;
            game.runOnUiThread(() -> { busy = false; toast(done); });
        }, "exalt-saves").start();
    }

    /**
     * Copies the chosen ZIP aside as a draft; once the player confirms, Game.prepareSaves restores it at the next start,
     * before the game opens any save. A draft never confirmed is never restored.
     */
    private void importFrom(Uri uri) {
        busy = true;
        java.io.File files = game.getFilesDir();
        new Thread(() -> {
            String error = null;
            try (java.io.InputStream in = game.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new java.io.IOException("Cannot read the chosen file.");
                java.nio.file.Path draft = SaveArchive.importDraft(files, id);
                try (java.io.OutputStream out = java.nio.file.Files.newOutputStream(draft)) {
                    byte[] buffer = new byte[65536]; long total = 0; int n;
                    while ((n = in.read(buffer)) != -1) {
                        total += n;
                        if (total > SaveArchive.MAX_ZIP_BYTES) throw new java.io.IOException("This file is too large to be a save export.");
                        out.write(buffer, 0, n);
                    }
                }
                SaveArchive.validateImportDraft(files, id);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
                discardImport(files);
            }
            String failed = error;
            game.runOnUiThread(() -> {
                busy = false;
                if (failed != null) { toast("Import failed: " + failed); return; }
                show(new AlertDialog.Builder(ui(), game.palette().dialogTheme()).setTitle("Import saves?")
                        .setMessage("Your current in-game saves are replaced (a recovery copy is kept) and the game restarts. Save states are not touched.")
                        .setPositiveButton("Import and restart", (d, w) -> restart(true))
                        .setNegativeButton("Cancel", (d, w) -> discardImport(files))
                        .setOnCancelListener(d -> discardImport(files)).create(), true);
            });
        }, "exalt-saves").start();
    }

    private void discardImport(java.io.File files) {
        try { SaveArchive.discardImport(files, id); }
        catch (java.io.IOException e) { android.util.Log.w("Zakuro", "Discarding a save import draft", e); }
    }

    /** True when the result was one of the sidebar's pickers. */
    // ---- HD movies from the player's video (ExaltMovies) ----

    private void pickVideo() {
        if (busy) { toast("Another import is running."); return; }
        String why = ExaltMovies.unavailable();
        if (why != null) { toast(why); return; }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/*").addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { launch(intent, PICK_VIDEO); }
        catch (android.content.ActivityNotFoundException e) { toast("No file picker is available."); }
    }

    private void importVideo(Uri uri) {
        busy = true; movieImport = true;
        // not built yet when the picked video comes back to a new process; showMods reads movieImport then
        if (stopMoviesRow != null) stopMoviesRow.setVisibility(View.VISIBLE);
        importStatus("HD movies: starting…");
        ExaltMovies.importInBackground(game, id, uri, new ExaltMovies.Listener() {
            @Override public void status(String text) { importStatus("HD movies: " + text); }

            @Override public void done(String summary, Exception failure) {
                String message = failure == null ? "HD movies imported. " + summary + " Apply and restart to see them."
                        : "HD movie import failed: " + failure.getMessage();
                game.runOnUiThread(() -> {
                    busy = false; movieImport = false;
                    if (stopMoviesRow != null) stopMoviesRow.setVisibility(View.GONE);
                    if (failure == null) modsChanged = true;
                    toast(message);
                    if (open) { refreshMods(); refreshApply(); }
                });
            }
        });
    }

    private void removeMovies() {
        if (busy) { toast("An import is running."); return; }
        if (!ExaltMovies.installed(game, id)) { toast("No HD movies are installed."); return; }
        AlertDialog d = new AlertDialog.Builder(ui(), game.palette().dialogTheme()).setTitle("Remove HD movies")
                .setMessage("Remove the HD movies? The game plays its own movies again. Import them from your video to get them back.")
                .setPositiveButton("Remove", (x, w) -> {
                    try {
                        if (ExaltMovies.remove(game, id)) { modsChanged = true; toast("HD movies removed."); }
                    } catch (java.io.IOException e) { toast(e.getMessage()); }
                    refreshMods(); refreshApply();
                })
                .setNegativeButton("Cancel", null).create();
        show(d, true);
    }

    boolean result(int request, int code, Intent data) {
        if (picking) {
            picking = false;
            // the game puts its bottom screen back when it resumes, over the menu's window: once that is done, the menu's goes on top again
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (!open || game.isFinishing()) return;
                if (dialog != null) { dialog.setOnDismissListener(null); dialog.dismiss(); } // dismissing is not closing: no resume, the new window follows
                showDialog();
            });
        }
        if (request == PICK_VIDEO) {
            if (code == android.app.Activity.RESULT_OK && data != null && data.getData() != null && !busy) importVideo(data.getData());
            return true;
        }
        if (request == EXPORT_SAVES || request == IMPORT_SAVES) {
            if (code == android.app.Activity.RESULT_OK && data != null && data.getData() != null && !busy) {
                if (request == EXPORT_SAVES) exportTo(data.getData()); else importFrom(data.getData());
            }
            return true;
        }
        if (request != PICK_MOD && request != PICK_ZIP && request != PICK_DRIVER && request != PICK_CODE) return false;
        if (code != android.app.Activity.RESULT_OK || data == null || busy) return true;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return true;
        busy = true;
        if (request == PICK_MOD || request == PICK_ZIP) { importPicked(uris, request == PICK_ZIP); return true; }
        Uri uri = uris.get(0);
        toast(request == PICK_CODE ? "Replacing native game code…" : "Importing driver…");
        new Thread(() -> {
            String message;
            try {
                if (request == PICK_CODE) { GameImport.replaceCode(game, id, uri, (bytes, files, name) -> { }); message = "Native game code replaced. Apply and restart to use it."; }
                else { Launcher.installDriver(game, id, uri); message = "Driver imported and selected."; }
            } catch (Exception e) { message = "Import failed: " + e.getMessage(); }
            String done = message;
            game.runOnUiThread(() -> {
                busy = false;
                s = GameSettings.load(game, id); // the driver import saved its choice itself
                if (request == PICK_CODE && !done.startsWith("Import failed")) modsChanged = true; // shows Apply and restart
                toast(done);
                if (open) { refreshDrivers(); refreshApply(); }
            });
        }, "exalt-import").start();
        return true;
    }

    private void importStatus(String text) { game.runOnUiThread(() -> { if (modsStatus != null) modsStatus.setText(text); }); }
    /** The picked folder or archives, one after another (ModImport); the clash question as one of the menu's dialogs. */
    private void importPicked(List<Uri> uris, boolean zip) {
        ModImport.start(game, id, uris, zip, new ModImport.Ui() {
            @Override public void status(String text) { importStatus(text); }

            @Override public void askClashes(String message, ModImport.Answer answer) {
                boolean[] chosen = {false};
                AlertDialog d = new AlertDialog.Builder(ui(), game.palette().dialogTheme()).setTitle("Some pictures are already installed")
                        .setMessage(message)
                        .setPositiveButton("Overwrite", (x, w) -> { chosen[0] = true; answer.choose(true); })
                        .setNeutralButton("Skip", (x, w) -> { chosen[0] = true; answer.choose(false); })
                        .setNegativeButton("Cancel", null)
                        // only a button decides: cancelling leaves part of the pack out, and the prompt pops up mid-import, where
                        // a touch outside it or the Duo's edge swipe (which also sends Back) was meant for the menu
                        .setCancelable(false).create();
                d.setOnDismissListener(x -> { if (!chosen[0]) answer.cancel(); });
                if (!show(d, true)) answer.cancel();
            }

            @Override public void finished(List<String> messages, boolean imported, boolean failed) {
                busy = false;
                s = GameSettings.load(game, id); // ModImport switched a new pack on
                if (imported) modsChanged = true;
                // a toast shows two lines: what each of several picks did, or why one failed, must stay readable
                if (messages.size() > 1 || failed) {
                    AlertDialog d = new AlertDialog.Builder(ui(), game.palette().dialogTheme()).setTitle(failed ? "Import finished with problems" : "Import finished")
                            .setMessage(String.join("\n\n", messages)).setPositiveButton("OK", null).create();
                    show(d, false);
                } else toast(String.join("\n", messages));
                if (open) { refreshMods(); refreshApply(); }
            }
        });
    }

    private void removePack() {
        if (!hasPack()) { toast("No texture pack is installed."); return; }
        AlertDialog d = new AlertDialog.Builder(ui(), game.palette().dialogTheme()).setTitle("Remove texture pack")
                .setMessage("Remove every imported HD picture? Import the pack again to get them back.")
                .setPositiveButton("Remove", (x, w) -> {
                    if (busy) { toast("An import is running."); return; }
                    busy = true;
                    importStatus("Removing the texture pack…");
                    // thousands of pictures, maybe on a microSD card: deleting them takes long enough to freeze the screen
                    new Thread(() -> {
                        String failed = null;
                        try { GameImport.removeTextures(game, id); }
                        catch (Exception e) { failed = "Could not remove the pack: " + e.getMessage(); }
                        String problem = failed;
                        game.runOnUiThread(() -> {
                            busy = false;
                            if (problem == null) { s.textures = false; save(); modsChanged = true; toast("Texture pack removed."); }
                            else toast(problem);
                            if (open) { refreshMods(); refreshApply(); }
                        });
                    }, "exalt-remove-pack").start();
                })
                .setNegativeButton("Cancel", null).create();
        show(d, true);
    }

    // ---- widgets (after Somniel's skin, in ExaltDS colours) ----

    private interface Toggle { void on(boolean v); }
    private interface Choice { void pick(int i); }

    /** A list to choose from, as a dialog of the menu (a popup's window would take input focus on the bottom screen). */
    private void choose(String title, String[] names, int selected, Choice c) {
        AlertDialog d = new AlertDialog.Builder(ui(), game.palette().dialogTheme()).setTitle(title)
                .setSingleChoiceItems(names, selected, (x, i) -> { c.pick(i); x.dismiss(); })
                .setNegativeButton("Cancel", null).create();
        show(d, false);
    }

    private void toast(String t) { Toast.makeText(game, t, Toast.LENGTH_LONG).show(); }

    private LinearLayout column() { LinearLayout l = new LinearLayout(ui()); l.setOrientation(LinearLayout.VERTICAL); return l; }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(ui()); t.setText(s); t.setTextSize(sp); t.setTextColor(color); t.setTypeface(Glass.font(game, Glass.REGULAR)); return t;
    }

    private TextView label(String s) {
        TextView t = text(s, 13, look.muted);
        t.setLetterSpacing(0.02f);
        t.setPadding(px(20), px(8), px(20), 0);
        return t;
    }

    private View divider() {
        View v = new View(ui());
        v.setBackgroundColor(look.tileEdge);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, px(1)));
        lp.setMargins(px(20), px(6), px(20), px(6));
        v.setLayoutParams(lp);
        return v;
    }

    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(px(8), px(1), px(8), px(1));
        return lp;
    }

    private android.graphics.drawable.Drawable focusBg() {
        return Glass.control(ui(), look, Glass.ROW_RADIUS, false);
    }

    /** A row led by one of the menu's icons. */
    private Button row(String label, Glyph.Kind icon, View.OnClickListener l) {
        Button b = row(label, l);
        Glyph g = new Glyph(icon, look.cursor, look.tileEdge);
        g.setBounds(0, 0, px(30), px(30));
        b.setCompoundDrawables(g, null, null, null);
        b.setCompoundDrawablePadding(px(12));
        return b;
    }

    private Button row(String label, View.OnClickListener l) {
        Button b = new Button(ui());
        b.setText(label); b.setAllCaps(false); b.setTextSize(16);
        b.setTypeface(Glass.font(game, Glass.MEDIUM));
        b.setTextColor(look.ink);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setPadding(px(14), 0, px(14), 0);
        b.setStateListAnimator(null);
        b.setBackground(focusBg());
        b.setOnClickListener(v -> {
            if (busy || closing || picking) return;
            l.onClick(v);
        });
        b.setMinHeight(px(48));
        b.setLayoutParams(rowParams());
        return b;
    }

    private Button backRow(String title) {
        Button b = row("‹  " + title, v -> show(main));
        b.setTypeface(Glass.font(game, Glass.SEMIBOLD));
        return b;
    }

    /** The half-res bottom screen takes 2x or 4x alone (zakuro_gpu::bottom_scale); at 1x and 3x its box keeps its state, greyed. */
    static void halvesAt(CompoundButton box, int resolution) {
        boolean halves = resolution == 2 || resolution == 4;
        box.setEnabled(halves);
        box.setAlpha(halves ? 1f : 0.45f);
    }

    private CheckBox check(String label, boolean on, Toggle t) {
        CheckBox c = new CheckBox(ui());
        c.setText(label); c.setTextSize(16); c.setTextColor(look.ink); c.setTypeface(Glass.font(game, Glass.REGULAR));
        c.setButtonTintList(android.content.res.ColorStateList.valueOf(look.cursor));
        c.setChecked(on);
        c.setPadding(px(8), 0, px(14), 0);
        c.setBackground(focusBg());
        c.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton button, boolean checked) {
                if (!busy && !closing && !picking) {
                    try { t.on(checked); return; }
                    catch (IllegalStateException e) { toast(e.getMessage()); }
                }
                button.setOnCheckedChangeListener(null);
                button.setChecked(!checked);
                button.setOnCheckedChangeListener(this);
            }
        });
        c.setMinHeight(px(48));
        c.setLayoutParams(rowParams());
        return c;
    }

    private SeekBar seek(int max, int value) {
        SeekBar s = new SeekBar(ui());
        float r = px(3);
        GradientDrawable track = new GradientDrawable(); track.setColor(look.tileEdge); track.setCornerRadius(r);
        GradientDrawable fill = new GradientDrawable(); fill.setColor(look.cursor); fill.setCornerRadius(r);
        android.graphics.drawable.LayerDrawable bar = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                track, new android.graphics.drawable.ClipDrawable(fill, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)});
        bar.setId(0, android.R.id.background); bar.setId(1, android.R.id.progress);
        bar.setLayerHeight(0, px(6)); bar.setLayerHeight(1, px(6));
        bar.setLayerGravity(0, Gravity.CENTER_VERTICAL); bar.setLayerGravity(1, Gravity.CENTER_VERTICAL);
        s.setProgressDrawable(bar);
        GradientDrawable knob = new GradientDrawable(); knob.setShape(GradientDrawable.OVAL); knob.setColor(look.cursor); knob.setStroke(Math.max(1, px(2)), look.onAccent()); knob.setSize(px(18), px(18));
        s.setThumb(knob);
        s.setMax(max); s.setKeyProgressIncrement(1); s.setProgress(value);
        s.setPadding(px(28), px(8), px(28), px(8));
        s.setBackground(focusBg());
        return s;
    }
}
