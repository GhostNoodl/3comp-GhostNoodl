package io.github.zakuro.android;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.app.Presentation;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.File;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.zakuro.android.Glass.dp;

/**
 * EmblemDS's launcher: the game picker, in the style of a console's home menu (frosted glass, rounded corners, a
 * dark and a light look: Glass.Look). Two views:
 * <ul>
 * <li>the top view (Showcase): the chosen game's HOME Menu banner (its 3D model, BannerView, or its picture) over its
 * blurred HOME Menu art, and a pane with what it is (compatibility, region, DLC, what EmblemDS adds);
 * <li>the grid (GameGrid): the installed games as 3D cartridges (CartStage) with labels from their own icons, 1x1, 2x2
 * or 3x3 a page, and a blank cart with a + to add a game; the gear opens the EmblemDS settings page in its place.
 * </ul>
 * With two screens the top view is on the upper one and the grid on the lower one; with one, they sit side by side
 * (held sideways) or one above the other (held upright). A blue cursor marks the chosen tile or line and flashes twice
 * on a choice (CursorFrame). X opens the game's options and Y its mods and textures, in windows over the top view.
 * Pictures and details are read from the player's own game file (CartArt, Backdrop).
 *
 * <p>The pictures are loaded once while the picker is open and let go when a game starts, so the picker costs the
 * game nothing.
 *
 * <p>Opening the app starts a game straight away when only one is set up, or the last one played when the player
 * ticked the box; a game's home-screen icon starts that game ({@link #EXTRA_LAUNCH}); the game's menu ("Switch or add
 * game") opens the picker with {@link #EXTRA_CHOOSE}, after warning that unsaved progress will be lost.
 *
 * <p>The game runs in a process of its own (":game", the manifest). Starting another game while one is still running
 * there (left with Home rather than through its menu) ends that process first, after the same warning.
 */
public final class GamePicker extends Activity implements DisplayManager.DisplayListener {
    private static final String TAG = "EmblemDS";
    /** Opened to choose: never starts a game by itself. */
    static final String EXTRA_CHOOSE = "emblem_choose";
    /** Opened from a game's icon on the home screen (HomeShortcut): start that game (its title ID). */
    static final String EXTRA_LAUNCH = "emblem_launch";
    /** A game starts this long after it is chosen even if the cart's seating never reports back. */
    private static final int SEAT_TIMEOUT_MS = 1200;

    private DisplayManager displayManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SecondScreen secondScreen;
    private boolean resumed, starting;
    private boolean waitingForLaunchConsent;
    /** The background music (null: this build has none) and the picker's sounds. */
    private MenuMusic menuMusic;
    private MenuSounds sounds;
    /** The splash over the picker while it plays, else null; it plays once for each start of the app. */
    private FrameLayout splash;
    private static boolean splashPlayed;
    private String pendingStartNote;
    private Runnable pendingOpen;
    /** The top view while it is shown (here or on the other screen), else null. */
    private Showcase showcase;
    /** The grid while it is shown (here or on the other screen), else null. */
    private GameGrid grid;
    /** Both displays follow the same clock, including across a screen swap. */
    private final Ground.Clock wallClock = new Ground.Clock();
    private Glass.Look look;
    /** Each set-up game's pictures and details, by title ID, loaded while the picker is open (releaseArt). */
    private final Map<String, Bitmap> logos = new HashMap<>(), tileArt = new HashMap<>();
    private final Map<String, Map<String, String>> details = new HashMap<>();
    private final Set<String> readingCarts = new HashSet<>(), failedCarts = new HashSet<>();
    private final Set<String> readingBackdrops = new HashSet<>(), failedBackdrops = new HashSet<>();

    /** The games in EmblemGames.ALL's order: their installed title IDs (null: not set up). */
    private List<String> ids = new ArrayList<>();
    /** Catalog index for game actions, independent of where the cart is parked. */
    private int game;
    private PickerLayout layout;
    private PickerLayout.Entry inside;
    private boolean lifting;
    private AlertDialog naming;
    private EditText nameField;
    private PickerLayout.Entry editingFolder;
    private String nameDraft;
    // A folder points to a member so the current game and shortcuts retain their launch ID.
    private final List<Integer> tiles = new ArrayList<>();
    private static final int ADD_TILE = -1;

    /** The windows: over the top view (OPTIONS, MODS, ADD), or in the grid's place (SETTINGS, the app's own). */
    private enum PickerWindow { NONE, OPTIONS, MODS, SETTINGS, FOLDER }
    private PickerWindow window = PickerWindow.NONE;
    private final Map<String, String> windowValues = new HashMap<>();
    /** The open window's lines, what each does, and the pointed-at one; its cursor. */
    private final List<View> rows = new ArrayList<>();
    private final List<Runnable> rowActions = new ArrayList<>();
    private int selected;
    /** The settings page's volume slider and its line's index (-1: none). */
    private SeekBar volumeBar;
    private int volumeRow = -1;
    private LinearLayout listColumn;
    private ScrollView windowScroll;
    private CursorFrame windowCursor, flashCursor;
    /** What the windows offer for the chosen game (its saves, update, enhancements, driver, mods), and their jobs. */
    private final GameMenus menus = new GameMenus(new GameMenus.Host() {
        @Override public Activity activity() { return GamePicker.this; }
        @Override public void refresh() {
            if (isFinishing() || isDestroyed()) return;
            if (window != PickerWindow.NONE) fillWindow();
            if (!starting) showGame();
        }
        @Override public void openPage(String id) { GamePicker.this.openPage(id); }
        @Override public void play(String id) {
            if (id.equals(installedId(game))) { closeWindow(); GamePicker.this.play(); }
        }
    });
    /** The window's note: a move's question, progress or outcome, or what an action said; null for none. */
    private String note;
    private TextView noteText;
    /** A move waiting to be confirmed: to the card (true) or to internal storage (false); null for none. */
    private Boolean confirmMove;
    private int moveRequest;
    private boolean bPressedHere;
    /** The move's warning is shown (askMove measured), and whether it said the game is running (runMove rechecks). */
    private boolean moveReady, moveWarnedRunning;
    private boolean moving;
    /**
     * Fork: deleting the chosen game (GameRemoval): 0 not asked, 1 asked (keep the saves or not), 2 asked again for the
     * saves; what the question says once measured; and whether the job that locks the page (moving) can't be stopped.
     */
    private int deleteStep;
    private boolean unstoppable;
    /** Fork: moving every game (settings page): asked (to the card or back), ready once measured, and its Stop. */
    private Boolean confirmMoveAll;
    private boolean moveAllReady;
    private volatile boolean stopMoveAll;
    /** Play the chosen game once the picker shows (its home-screen icon was tapped while another game ran). */
    private String playWhenShown;
    /** The right stick's push on the top view's pane (-1 up .. 1 down; 0 at rest), repeated while held. */
    private float stickScroll;
    private final Runnable scrollStep = new Runnable() {
        @Override public void run() {
            if (stickScroll == 0f) return;
            if (!inputLocked()) {
                if (windowScroll != null) windowScroll.smoothScrollBy(0, Math.round(stickScroll * windowScroll.getHeight() * 0.25f));
                else if (showcase != null) showcase.scrollInfo(stickScroll);
            }
            handler.postDelayed(this, STICK_REPEAT_MS);
        }
    };
    private static final long STICK_REPEAT_MS = 90;
    private static final float STICK_DEAD_ZONE = 0.35f;
    private int batteryPercent = -1;
    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) {
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                batteryPercent = level >= 0 && scale > 0 ? Math.round(100f * level / scale) : -1;
            }
            showStatus();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        EmblemGames.migrate(this);
        displayManager = getSystemService(DisplayManager.class);
        displayManager.registerDisplayListener(this, handler);
        boolean choosing = getIntent() != null && getIntent().getBooleanExtra(EXTRA_CHOOSE, false);
        Set<String> installed = EmblemGames.installed(this);
        String direct = launchRequest(getIntent());
        String current = direct != null ? direct : EmblemGames.current(this);
        // Straight into a game: the one whose home-screen icon was tapped, the only one, or the last one played when
        // the player asked for that. Not after a failed start, when the game's page shows instead to fix its files; not
        // with its card out; and not over another game still running (the picker asks first).
        if (savedInstanceState == null && (direct != null || !choosing && current != null && (installed.size() == 1 || EmblemGames.autoStart(this)))
                && GameStorage.place(this, current) != GameStorage.Place.CARD_MISSING) {
            if (EmblemGames.launchFailed(this, current) || EmblemGames.setupUnfinished(this, current)) {
                startActivity(new Intent(this, ExaltHome.class).putExtra(ExaltHome.EXTRA_GAME, current));
                finish();
                return;
            }
            String running = runningGame(this);
            if (running == null || running.equals(current)) {
                waitingForLaunchConsent = askDiagnostics(() -> launchNow(current));
                if (!waitingForLaunchConsent) launchNow(current);
                return;
            }
            playWhenShown = current;
        }
        moveToMainDisplay();
        if (isFinishing()) return;
        // a game's session that ended without closing (a crash, a kill) is saved now; one started from here saves its own
        if (savedInstanceState == null) FlightLog.saveLeftovers(this);
        loadGames();
        sounds = MenuSounds.get(this);
        // the track is rolled here: one for each time the picker is loaded
        if (MenuMusic.available(this)) menuMusic = new MenuMusic(this);
        game = current != null ? Math.max(0, ids.indexOf(current)) : 0;
        if (savedInstanceState != null) {
            game = savedInstanceState.getInt("game", game);
            if (savedInstanceState.getBoolean("inside")) inside = layout.folderOf(installedId(game));
            window = PickerWindow.valueOf(savedInstanceState.getString("openWindow", PickerWindow.NONE.name()));
            selected = savedInstanceState.getInt("row");
            note = savedInstanceState.getString("note");
            String id = installedId(game);
            if (id != null && id.equals(savedInstanceState.getString("moveTitle"))) measureMove(id, savedInstanceState.getBoolean("moveToCard"));
        }
        askDiagnostics(null);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("game", game);
        state.putBoolean("inside", inside != null || lifting);
        state.putString("openWindow", window.name());
        state.putInt("row", selected);
        state.putString("note", note);
        if (confirmMove != null) {
            state.putString("moveTitle", installedId(game));
            state.putBoolean("moveToCard", confirmMove);
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // a game's home-screen icon while the picker is open: that game, started as with Play (onResume)
        String direct = launchRequest(intent);
        if (direct != null && !moving && !menus.busy() && !starting && !waitingForLaunchConsent && !isFinishing()) {
            closeWindow();
            loadGames();
            inside = null;
            lifting = false;
            game = Math.max(0, ids.indexOf(direct));
            playWhenShown = direct;
        }
    }

    /** The installed game a home-screen icon asks for, or null. */
    private String launchRequest(Intent intent) {
        String id = intent == null ? null : intent.getStringExtra(EXTRA_LAUNCH);
        return id != null && EmblemGames.installed(this).contains(id) ? id : null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (!starting && !waitingForLaunchConsent && !isFinishing()) {
            loadGames();
            loadArt();
            if (!placeList()) {
                fillGrid();
                showGame();
                if (window != PickerWindow.NONE) fillWindow();
            }
            if (pendingStartNote != null) {
                showNote(pendingStartNote);
                pendingStartNote = null;
            }
        }
        if (pendingOpen != null) {
            Runnable open = pendingOpen;
            pendingOpen = null;
            open.run();
        }
        if (showcase != null && showcase.isAttachedToWindow()) showcase.resume();
        if (grid != null && grid.isAttachedToWindow()) grid.resume();
        if (!starting && !waitingForLaunchConsent && !isFinishing()) showSplash();
        if (splash == null && grid != null) grid.enter();
        playShortcut();
        syncPlayback();
        IntentFilter status = new IntentFilter(Intent.ACTION_TIME_TICK);
        status.addAction(Intent.ACTION_TIME_CHANGED);
        status.addAction(Intent.ACTION_BATTERY_CHANGED);
        registerReceiver(statusReceiver, status);
        showStatus();
    }

    @Override
    protected void onPause() {
        resumed = false;
        suspendNaming();
        if (editingFolder != null) {
            if (layout.rename(editingFolder, nameDraft)) PickerLayout.save(this, layout);
            editingFolder = null;
            nameDraft = null;
        }
        restoreLift();
        if (splash != null) endSplash(splash);
        bPressedHere = false;
        if (flashCursor != null) { flashCursor.cancelFlash(); flashCursor = null; }
        if (windowCursor != null) windowCursor.stopBump();
        stickScroll = 0f;
        handler.removeCallbacks(scrollStep);
        if (showcase != null) showcase.pause();
        if (grid != null) grid.pause();
        syncPlayback();
        unregisterReceiver(statusReceiver);
        dismissSecondScreen();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        displayManager.unregisterDisplayListener(this);
        menus.reset();
        if (menuMusic != null) menuMusic.release();
        releaseViews();
        handler.removeCallbacksAndMessages(null);
        releaseArt();
        super.onDestroy();
    }

    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); placeList(); }
    @Override public void onDisplayAdded(int id) { placeList(); }
    @Override public void onDisplayRemoved(int id) { placeList(); }
    @Override public void onDisplayChanged(int id) { placeList(); }

    /** Asks once (in a build with a diagnostics server) whether to share anonymous diagnostics; true while it asks. */
    private boolean askDiagnostics(Runnable then) {
        if (!ExaltTelemetry.available(this) || ExaltTelemetry.consent(this) != null) return false;
        Palette.question(this, false).setTitle("Share anonymous diagnostics?")
                .setMessage(ExaltTelemetry.QUESTION).setCancelable(false)
                .setPositiveButton("Share", (x, w) -> { ExaltTelemetry.setConsent(this, true); if (then != null) then.run(); })
                .setNegativeButton("No thanks", (x, w) -> { ExaltTelemetry.setConsent(this, false); if (then != null) then.run(); })
                .show();
        return true;
    }

    // --- the games --------------------------------------------------------------------------------

    private void loadGames() {
        if (layout == null) layout = PickerLayout.load(this);
        String previous = installedId(game);
        ids = EmblemGames.installedIds(this);
        if ((window == PickerWindow.OPTIONS || window == PickerWindow.MODS)
                && !java.util.Objects.equals(previous, installedId(game))) closeWindow();
        for (String id : ids) {
            if (id == null) continue;
            if (!failedCarts.contains(id) && !readingCarts.contains(id) && !CartArt.extracted(this, id)) extractArt(id, true);
            if (!failedBackdrops.contains(id) && !readingBackdrops.contains(id) && !Backdrop.current(this, id)) extractArt(id, false);
        }
    }

    private void extractArt(String id, boolean cart) {
        Set<String> reading = cart ? readingCarts : readingBackdrops;
        Set<String> failed = cart ? failedCarts : failedBackdrops;
        reading.add(id);
        Context app = getApplicationContext();
        // reading the game file again can rename a game 3comp doesn't know (EmblemGames.rename)
        String nameBefore = nameOf(id);
        new Thread(() -> {
            String problem;
            try { problem = cart ? CartArt.extract(app, id) : Backdrop.extract(app, id); }
            catch (RuntimeException e) {
                if (!cart) Log.w(TAG, "Backdrop of " + id, e);
                problem = e.toString();
            }
            if (cart && problem != null) Log.w(TAG, "Cart art of " + id + ": " + problem);
            boolean success = problem == null;
            handler.post(() -> {
                reading.remove(id);
                if (!success) { failed.add(id); return; }
                if (isDestroyed() || isFinishing()) return;
                if (!cart) {
                    // The old pictures can still be on screen while the replacement fades in.
                    logos.remove(id); details.remove(id);
                }
                if (!resumed || starting) return;
                loadArt();
                // Drop and cancel both rebuild the tiles. Replacing them sooner would lose the pickup.
                if (grid != null && !grid.carrying() && (cart || !java.util.Objects.equals(nameBefore, nameOf(id)))) fillGrid();
                if (id.equals(installedId(game)) || chosenFolder() != null) showGame();
            });
        }, cart ? "emblem-cart-art" : "emblem-backdrop").start();
    }

    /** Loads the set-up games' pictures and details that aren't loaded yet (small: a few hundred kilobytes). */
    private void loadArt() {
        for (String id : ids) {
            if (id == null || !Backdrop.extracted(this, id) || details.containsKey(id)) continue;
            Bitmap logo = Backdrop.logo(this, id);
            if (logo != null) logos.put(id, logo);
            details.put(id, Backdrop.info(this, id));
        }
    }

    /** Lets go of every picture the picker holds: a game is starting, or the picker is closing. */
    private void releaseArt() {
        for (CartStage.Card card : cards.values()) recycleCard(card);
        cards.clear();
        for (Bitmap b : logos.values()) b.recycle();
        for (Bitmap b : tileArt.values()) b.recycle();
        logos.clear();
        tileArt.clear();
        details.clear();
    }

    /**
     * A game's cart for the grid (index in EmblemGames.ALL, or ADD_TILE for the blank one that adds a game), made once
     * and kept while its key holds: the key changes when its label must be made again (its art was read), and the
     * same card keeps the cart's place and motion on the grid.
     */
    private CartStage.Card card(int index, float labelAspect) {
        String key;
        if (index == ADD_TILE) key = "add";
        else {
            String id = installedId(index);
            key = id + (CartArt.extracted(this, id) ? "/art/" : "/set/") + EmblemGames.ALL[index].name;
        }
        CartStage.Card card = cards.get(key);
        if (card == null) {
            if (index == ADD_TILE) card = new CartStage.Card(key, CartArt.addLabel(labelAspect), CartArt.backCode(""));
            else {
                EmblemGames.Entry entry = EmblemGames.ALL[index];
                card = new CartStage.Card(key, CartArt.label(this, entry, installedId(index), labelAspect), CartArt.backCode(entry.code));
            }
            cards.put(key, card);
        }
        return card;
    }

    /** The name the picker shows for a game set up, or null. */
    private static String nameOf(String id) {
        EmblemGames.Entry entry = EmblemGames.entry(id);
        return entry == null ? null : entry.name;
    }

    /** The grid's carts by key (card). */
    private final Map<String, CartStage.Card> cards = new HashMap<>();

    private static void recycleCard(CartStage.Card card) {
        if (card.label != null) card.label.recycle();
        if (card.back != null && card.back != card.label) card.back.recycle();
    }

    // --- screens ----------------------------------------------------------------------------------

    /** Opened on the lower panel (a launcher there), the picker asks for the main display, as the game does. */
    private void moveToMainDisplay() {
        if (getDisplay() == null || getDisplay().getDisplayId() == Display.DEFAULT_DISPLAY) return;
        Display main = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        if (main == null || !main.isValid() || main.getState() == Display.STATE_OFF) return;
        try {
            startActivity(new Intent(this, getClass()).putExtras(getIntent()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle());
            finish();
        } catch (SecurityException | android.content.ActivityNotFoundException e) {
            Log.w(TAG, "Could not move the picker to the main display: " + e);
        }
    }

    private static final String SWAP_SCREENS_PREF = "picker_swap_screens";

    private boolean screensSwapped() { return Exalt.prefs(this).getBoolean(SWAP_SCREENS_PREF, false); }

    /** The lowest-numbered usable public display other than the activity's. */
    private Display secondDisplay() {
        int own = getDisplay() != null ? getDisplay().getDisplayId() : Display.DEFAULT_DISPLAY;
        Display lowest = null;
        for (Display d : displayManager.getDisplays()) {
            int id = d.getDisplayId();
            if (id == own || !d.isValid() || d.getState() == Display.STATE_OFF || (d.getFlags() & Display.FLAG_PRIVATE) != 0) continue;
            if (lowest == null || id < lowest.getDisplayId()) lowest = d;
        }
        return lowest;
    }

    /** Builds each pane on its host display and returns whether the views changed. */
    private boolean placeList() {
        if (!resumed || isFinishing() || isDestroyed() || starting || waitingForLaunchConsent) return false;
        Glass.Look wanted = Glass.look(this);
        Display display = secondDisplay();
        boolean swapped = screensSwapped();
        String single = "one:" + layoutKey(this);
        String where = display == null ? single : "two:" + display.getDisplayId() + ":" + swapped + ":"
                + layoutKey(this) + ":" + layoutKey(createDisplayContext(display));
        if (wanted == look && where.equals(placed) && (display == null || secondScreen != null && secondScreen.isShowing())) return false;
        releaseViews();
        look = wanted;
        if (display != null) {
            try {
                SecondScreen screen = new SecondScreen(this, display, swapped);
                secondScreen = screen;
                screen.setOnDismissListener(dialog -> {
                    if (secondScreen != screen) return;
                    secondScreen = null;
                    placed = null;
                    placeList();
                });
                screen.show();
                setScreen(swapped ? gridScreen(this) : topScreen(this));
                placed = where;
                afterViews();
                return true;
            } catch (WindowManager.InvalidDisplayException | WindowManager.BadTokenException e) {
                Log.w(TAG, "Could not show the picker on display " + display.getDisplayId(), e);
                releaseViews();
            }
        }
        setScreen(oneScreen());
        placed = single;
        afterViews();
        return true;
    }

    /** Refresh-rate and brightness events leave this key alone. */
    private static String layoutKey(Context c) {
        Configuration cfg = c.getResources().getConfiguration();
        return cfg.orientation + ":" + cfg.screenWidthDp + ":" + cfg.screenHeightDp + ":" + cfg.densityDpi + ":" + cfg.fontScale;
    }

    private String placed;

    private void setScreen(View content) {
        setContentView(withWallpaper(content));
        fullscreen(getWindow(), content);
    }

    /** One continuous wallpaper under both halves on a single display. Insets stay on the content. */
    private View withWallpaper(View content) {
        if (content == showcase) {
            wallClock.cover(content, look);
            return content;
        }
        FrameLayout screen = new FrameLayout(content.getContext());
        View wall = new View(content.getContext());
        wallClock.cover(wall, look);
        screen.addView(wall, new FrameLayout.LayoutParams(-1, -1));
        screen.addView(content, new FrameLayout.LayoutParams(-1, -1));
        grid.wallpaper(wall);
        return screen;
    }

    /** New views show the chosen game and rebuild the open window with its current state. */
    private void afterViews() {
        fillGrid();
        showGame();
        showStatus();
        if (window != PickerWindow.NONE) buildWindow();
        if (editingFolder != null) {
            // The replacement grid needs its own window token before the editor can attach.
            GameGrid host = grid;
            host.post(() -> {
                if (resumed && host == grid && editingFolder != null && naming == null
                        && layout.entries().contains(editingFolder)) nameFolder(editingFolder);
            });
        }
        if (splashPlayed && splash == null && grid != null) grid.enter();
    }

    private void releaseViews() {
        suspendNaming();
        restoreLift();
        flashCursor = null;
        bPressedHere = false;
        if (showcase != null) { showcase.release(); showcase = null; }
        if (grid != null) { grid.release(); grid = null; }
        rows.clear(); rowActions.clear();
        volumeBar = null;
        listColumn = null; noteText = null; windowScroll = null; windowCursor = null;
        dismissSecondScreen();
    }

    private void dismissSecondScreen() {
        SecondScreen screen = secondScreen;
        if (screen == null) return;
        secondScreen = null;
        placed = null;
        screen.dismiss();
    }

    private static void fullscreen(Window window, View root) {
        if (window == null) return;
        WindowManager.LayoutParams attrs = window.getAttributes();
        attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        window.setAttributes(attrs);
        window.setDecorFitsSystemWindows(false);
        WindowInsetsController c = window.getInsetsController();
        if (c != null) { c.hide(WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
        int left = root.getPaddingLeft(), top = root.getPaddingTop(), right = root.getPaddingRight(), bottom = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            // the cutout and any bars shown; not the gesture areas, which the hidden bars still reserve on handhelds
            Insets safe = insets.getInsets(WindowInsets.Type.displayCutout() | WindowInsets.Type.systemBars());
            if (v instanceof Showcase) ((Showcase) v).setSafeInsets(safe);
            else v.setPadding(left + safe.left, top + safe.top, right + safe.right, bottom + safe.bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    /** The top view (Showcase), its buttons wired to the picker. */
    private View topScreen(Context c) {
        showcase = new Showcase(c, look, new Showcase.Actions() {
            @Override public void play() { if (!inputLocked() && grid != null && window == PickerWindow.NONE) grid.activate(); }
            @Override public void options() { chooseWindow(PickerWindow.OPTIONS); }
            @Override public void mods() { chooseWindow(PickerWindow.MODS); }
        });
        return showcase;
    }

    /** The grid on the game's ground. */
    private View gridScreen(Context c) {
        FrameLayout screen = new FrameLayout(c);
        int pad = dp(c, 16);
        screen.setPadding(pad, pad, pad, pad);
        grid = new GameGrid(c, look, new GameGrid.Listener() {
            @Override public void chosen(int item, boolean pageTurned, int direction) {
                sound(pageTurned ? MenuSounds.Sound.PAGE : MenuSounds.Sound.HOVER);
                chooseGame(tiles.get(item), direction);
            }

            @Override public void activate(CursorFrame cursor, int item) {
                if (window != PickerWindow.NONE || item < 0 || item >= tiles.size()) return;
                int index = tiles.get(item);
                flashChoice(cursor, () -> {
                    if (item >= tiles.size() || tiles.get(item) != index || index != game) return;
                    if (index == ADD_TILE) addGame();
                    else if (chosenFolder() != null) {
                        inside = chosenFolder();
                        game = ids.indexOf(inside.games().get(0));
                        refreshGrid();
                    } else play();
                });
            }

            @Override public boolean inputLocked() { return GamePicker.this.inputLocked(); }

            @Override public boolean choiceLocked() { return inputLocked() || moving || menus.busy(); }

            @Override public void leaveFolder(boolean carry) {
                closeWindow();
                inside = null;
                lifting = carry;
                refreshGrid();
            }

            @Override public void drop(int position, int target) { dropCart(position, target); }

            @Override public void cancel() {
                restoreLift();
                refreshGrid();
            }

            @Override public void settings() { toggleWindow(PickerWindow.SETTINGS); }
        });
        screen.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        return screen;
    }

    /** One screen: the top view and the grid side by side (held sideways) or one above the other (held upright). */
    private View oneScreen() {
        boolean upright = getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(upright ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        screen.addView(topScreen(this), upright ? new LinearLayout.LayoutParams(-1, 0, 1f) : new LinearLayout.LayoutParams(0, -1, 1.35f));
        View grid = gridScreen(this);
        screen.addView(grid, upright ? new LinearLayout.LayoutParams(-1, 0, 1f) : new LinearLayout.LayoutParams(0, -1, 1f));
        return screen;
    }

    /** The time and the battery's charge, in the top view's strip. */
    private void showStatus() {
        String time = DateFormat.getTimeFormat(this).format(new Date()).replace(' ', '\u202F');
        String text = batteryPercent >= 0 ? time + "    " + batteryPercent + "%" : time;
        if (showcase != null) showcase.status(text);
    }

    /** The size of a game's HOME Menu icon: a picture this small is pixel art, a banner is larger. */
    private static final int SMDH_ICON_PX = 48;

    private PickerLayout.Entry chosenFolder() {
        return inside == null && !lifting && layout != null ? layout.folderOf(installedId(game)) : null;
    }

    private void refreshGrid() {
        fillGrid();
        showGame();
    }

    private void restoreLift() {
        if (lifting) inside = layout.folderOf(installedId(game));
        lifting = false;
    }

    private void suspendNaming() {
        if (naming == null) return;
        if (naming.isShowing()) nameDraft = nameField.getText().toString();
        else editingFolder = null;
        naming.dismiss();
        naming = null;
        nameField = null;
    }

    private void nameFolder(PickerLayout.Entry folder) {
        // The grid may be in a non-focusable Presentation. Give the IME its own window on that display.
        Context c = grid.getContext();
        EditText field = new EditText(c);
        field.setSingleLine();
        field.setTextColor(look.ink);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setFilters(new android.text.InputFilter[]{(src, start, end, dest, from, to) -> {
            int room = PickerLayout.MAX_NAME_LENGTH - Character.codePointCount(dest, 0, from)
                    - Character.codePointCount(dest, to, dest.length());
            if (Character.codePointCount(src, start, end) <= room) return null;
            return src.subSequence(start, Character.offsetByCodePoints(src, start, Math.max(0, room)));
        }});
        boolean restoring = editingFolder == folder && nameDraft != null;
        field.setText(restoring ? nameDraft : folder.name());
        FrameLayout inset = new FrameLayout(c);
        inset.setPadding(dp(c, 20), 0, dp(c, 20), 0); // the field in line with the title and buttons
        inset.addView(field);
        AlertDialog dialog = Palette.question(c, false).setTitle("Folder name").setView(inset)
                .setPositiveButton("OK", (d, w) -> {
                    if (layout.rename(folder, field.getText().toString())) {
                        PickerLayout.save(this, layout);
                        refreshGrid();
                    }
                }).setNegativeButton("Cancel", null).create();
        Window editor = dialog.getWindow();
        editor.setType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG);
        WindowManager.LayoutParams params = editor.getAttributes();
        params.token = grid.getWindowToken();
        editor.setAttributes(params);
        editor.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        field.setOnEditorActionListener((v, action, event) -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        // Pad keys are forwarded by the activity and never take this window out of touch mode, so its
        // buttons cannot be focused: A and B act on the dialog itself. The press that opened it may still
        // be held, so a release only counts after its own press was seen here.
        boolean[] pressedHere = new boolean[1];
        dialog.setOnKeyListener((d, code, e) -> {
            if (code != KeyEvent.KEYCODE_BUTTON_A && code != KeyEvent.KEYCODE_BUTTON_B) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN) pressedHere[0] = true;
            else if (pressedHere[0] && e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) {
                if (code == KeyEvent.KEYCODE_BUTTON_B) d.cancel();
                else dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            }
            return true;
        });
        GameGrid host = grid;
        dialog.setOnDismissListener(d -> {
            if (naming == dialog) {
                naming = null;
                nameField = null;
                editingFolder = null;
                nameDraft = null;
            }
            if (host == grid) host.naming(false);
        });
        try {
            dialog.show();
            naming = dialog;
            editingFolder = folder;
            nameField = field;
            host.naming(true);
            field.requestFocus();
            if (restoring) field.setSelection(field.length());
            else field.selectAll();
        } catch (WindowManager.InvalidDisplayException | WindowManager.BadTokenException e) {
            // A display can disappear between the drop and its dialog. The default name is already saved.
            Log.w(TAG, "Could not show folder name", e);
        }
    }

    private void dropCart(int position, int target) {
        String id = installedId(game);
        boolean changed, created = false;
        if (inside != null) changed = layout.moveInto(id, inside, position);
        else if (target >= 0) {
            String other = installedId(tiles.get(target));
            PickerLayout.Entry folder = layout.folderOf(other);
            if (folder == null) created = changed = layout.makeFolder(id, other, null);
            else changed = layout.moveInto(id, folder, folder.games().size());
        } else if (lifting) changed = layout.moveOut(id, position);
        else changed = layout.move(layout.entries().get(tiles.indexOf(game)), position);
        lifting = false;
        if (changed) PickerLayout.save(this, layout);
        refreshGrid();
        if (created) nameFolder(chosenFolder());
    }

    private void fillGrid() {
        if (grid == null) return;
        if (layout.reconcile(ids)) PickerLayout.save(this, layout);
        if (inside != null && !layout.entries().contains(inside)) inside = null;
        String current = installedId(game);
        if (playWhenShown != null) inside = layout.folderOf(playWhenShown);
        if (inside != null && !inside.games().contains(current)) game = ids.indexOf(inside.games().get(0));
        tiles.clear();
        List<GameGrid.Item> items = new ArrayList<>();
        Set<String> usedCards = new HashSet<>();
        Map<String, GameGrid.Item> games = new HashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            if (id == null) continue;
            // The stage already has the sticker. Only the flat grid needs a separate picture.
            if (!grid.hasCarts() && !tileArt.containsKey(id) && CartArt.extracted(this, id)) {
                Bitmap banner = CartArt.banner(this, id);
                Bitmap picture = banner != null ? banner : CartArt.icon(this, id);
                if (picture != null) tileArt.put(id, picture);
            }
            Bitmap art = grid.hasCarts() ? null : tileArt.get(id);
            CartStage.Card cart = grid.hasCarts() ? card(i, grid.labelAspect()) : null;
            if (cart != null) usedCards.add(cart.key);
            games.put(id, new GameGrid.Item(EmblemGames.ALL[i].name, cart, art, art != null && art.getWidth() <= SMDH_ICON_PX));
        }
        CartStage.Card addCart = grid.hasCarts() ? card(ADD_TILE, grid.labelAspect()) : null;
        if (addCart != null) usedCards.add(addCart.key);
        if (inside != null) {
            for (String id : inside.games()) {
                tiles.add(ids.indexOf(id));
                items.add(games.get(id));
            }
        } else {
            for (PickerLayout.Entry entry : layout.entries()) {
                if (!entry.isFolder()) {
                    tiles.add(ids.indexOf(entry.id));
                    items.add(games.get(entry.id));
                    continue;
                }
                // Preview the lift beside its source. B can still return it without touching the save.
                boolean source = lifting && entry.games().contains(current);
                List<String> members = new ArrayList<>(entry.games());
                if (source) members.remove(current);
                if (!members.isEmpty()) {
                    tiles.add(members.contains(current) ? game : ids.indexOf(members.get(0)));
                    List<GameGrid.Item> preview = new ArrayList<>();
                    for (String id : members) {
                        preview.add(games.get(id));
                        if (preview.size() == GameGrid.FOLDER_CARTS) break;
                    }
                    items.add(new GameGrid.Item(entry.name(), preview));
                }
                if (source) {
                    tiles.add(game);
                    items.add(games.get(current));
                }
            }
            items.add(new GameGrid.Item("Add a game", addCart, null, false));
            tiles.add(ADD_TILE);
        }
        if (!tiles.contains(game)) {
            if (window != PickerWindow.SETTINGS) closeWindow();
            game = tiles.get(0);
        }
        if (window == PickerWindow.FOLDER && chosenFolder() == null) closeWindow();
        boolean replacing = cards.size() > usedCards.size();
        // The GL thread can still hold its old slots until it pauses and the new cards are published.
        if (replacing) grid.pause();
        grid.setItems(items, tiles.indexOf(game), inside == null ? null : inside.name(), lifting);
        if (replacing) {
            cards.values().removeIf(card -> {
                if (usedCards.contains(card.key)) return false;
                recycleCard(card);
                return true;
            });
            if (resumed && grid.isAttachedToWindow()) grid.resume();
        }
    }

    private String installedId(int index) { return index >= 0 && index < ids.size() ? ids.get(index) : null; }

    /** The chosen tile in both panes. */
    private void showGame() {
        if (showcase == null) return;
        PickerLayout.Entry folder = chosenFolder();
        if (folder != null) {
            List<String> names = new ArrayList<>();
            for (String member : folder.games()) names.add(name(member));
            showcase.showFolder(folder.name(), android.text.TextUtils.join("\n", names));
            return;
        }
        String id = installedId(game);
        if (id == null) {
            showcase.showAdd();
            return;
        }
        EmblemGames.Entry entry = EmblemGames.ALL[game];
        Bitmap logo = logos.get(id);
        Map<String, String> info = details.get(id);
        GameStorage.Place place = GameStorage.place(this, id);
        String where = place == GameStorage.Place.INTERNAL ? Showcase.INTERNAL
                : place == GameStorage.Place.CARD ? "On microSD card" : "microSD card not in";
        File version = EmblemGames.version(this, id);
        boolean dlc = version != null && new File(version, GameImport.DLC_PATH).isFile();
        // A flat HOME Menu banner can be a texture sheet; the wordmark is the fallback.
        File model = CartArt.extracted(this, id) ? CartArt.model(this, id) : null;
        showcase.show(new Showcase.Shown(entry, id, logo, model,
                info == null ? null : info.get("name"), info == null ? null : info.get("publisher"),
                info == null ? null : info.get("product"), where, versionOf(id),
                EmblemGames.launchFailed(this, id), dlc, Compat.rating(this, entry.id), badges(entry, id, version)));
    }

    /** Each set-up game's version label (ExaltSetup.versionLabel), read once on a worker; "" when it can't be read. */
    private final Map<String, String> versions = new HashMap<>();

    /** The game's version label, null until read (reading it starts here, and shows the game again when done). */
    private String versionOf(String id) {
        if (versions.containsKey(id)) { String label = versions.get(id); return label == null || label.isEmpty() ? null : label; }
        versions.put(id, null); // being read
        Context app = getApplicationContext();
        new Thread(() -> {
            String label;
            try { label = ExaltSetup.versionLabel(app, id); }
            catch (Exception e) { Log.w(TAG, "Version of " + id, e); label = null; }
            String read = label == null ? "" : label;
            handler.post(() -> {
                versions.put(id, read);
                if (resumed && !starting && !isDestroyed() && !isFinishing() && id.equals(installedId(game))) showGame();
            });
        }, "emblem-version").start();
        return null;
    }

    /**
     * What EmblemDS adds to a game that it has, each with whether it is on: 16:9, faster combat, No glow, HD textures
     * (any game takes a pack), HD movies.
     */
    private List<Showcase.Badge> badges(EmblemGames.Entry entry, String id, File version) {
        List<Showcase.Badge> out = new ArrayList<>();
        GameSettings s = GameSettings.load(this, id);
        if (entry.wide != null) out.add(new Showcase.Badge("16:9", "picker/icon_widescreen.png", Exalt.wide(s, entry)));
        if (entry.combat.length > 0) out.add(new Showcase.Badge("60 fps combat", "picker/icon_60fps.png", Exalt.combat(s, entry) > 0));
        if (entry.noGlow) out.add(new Showcase.Badge("No glow", "picker/icon_no_outline.png", s.enhancements.contains("No glow")));
        out.add(new Showcase.Badge("HD textures", "picker/icon_hd_textures.png", GameSettings.hasTextures(version, id) && s.textures));
        if (entry.hdMovies) out.add(new Showcase.Badge("HD movies", "picker/icon_hd_movies.png", GameSettings.hasMovies(version, id)));
        return out;
    }

    /** The chosen game becomes index (in EmblemGames.ALL): its cart and the top view follow. */
    private void chooseGame(int index, int direction) {
        // a job of the windows is about the chosen game: it stays chosen until the job ends
        if (inputLocked() || moving || menus.busy() || index == game) return;
        // a window is about the game it was opened for
        if (window != PickerWindow.NONE) closeWindow();
        if (showcase != null) showcase.moved(direction);
        game = index;
        showGame();
    }

    // --- the windows over the top view: options (X), mods and textures (Y), adding a game ----------------

    private void toggleWindow(PickerWindow which) {
        if (inputLocked() || moving || !windowAvailable(which)) return;
        if (window == which) back();
        else openWindow(which);
    }

    /** X or Y, or a tap on its button: with no window open, the button on the top screen flashes twice, then its window opens. */
    private void chooseWindow(PickerWindow requested) {
        PickerWindow which = requested == PickerWindow.OPTIONS && chosenFolder() != null ? PickerWindow.FOLDER : requested;
        if (window != PickerWindow.NONE || showcase == null) { toggleWindow(which); return; }
        if (inputLocked() || moving || !windowAvailable(which)) return;
        CursorFrame cursor = showcase.legendCursor();
        cursor.point(showcase.windowButton(which == PickerWindow.MODS));
        flashChoice(cursor, () -> toggleWindow(which));
    }

    private boolean windowAvailable(PickerWindow which) {
        if (grid != null && grid.carrying()) return false;
        if (which == PickerWindow.SETTINGS) return grid != null;
        if (which == PickerWindow.FOLDER) return chosenFolder() != null;
        if (chosenFolder() != null) return false;
        return installedId(game) != null;
    }

    /** Opens a window for the current game, its first line pointed at. */
    private void openWindow(PickerWindow which) {
        if (inputLocked() || showcase == null || moving || !windowAvailable(which)) return;
        closeWindow();
        finishExits();
        window = which;
        bPressedHere = false;
        selected = 0;
        if (which == PickerWindow.SETTINGS) sound(MenuSounds.Sound.SETTINGS);
        buildWindow();
    }

    private void buildWindow() {
        PickerWindow which = window;
        if (!windowAvailable(which)) { closeWindow(); return; }
        Context c = which == PickerWindow.SETTINGS ? grid.getContext() : showcase.getContext();
        Glass.Content box = new Glass.Content(c);
        box.setBackground(Glass.pane(c, look, Glass.PANEL_RADIUS));
        box.setPadding(dp(c, 18), dp(c, 14), dp(c, 18), dp(c, 12));
        String title = which == PickerWindow.SETTINGS ? "3comp"
                : which == PickerWindow.FOLDER ? chosenFolder().name()
                : (which == PickerWindow.OPTIONS ? "Options" : "Mods / Textures") + "  ·  " + EmblemGames.shortName(EmblemGames.ALL[game]);
        TextView heading = which == PickerWindow.SETTINGS ? Glass.brand(c, look) : Glass.label(c, look, title, 20, Glass.SEMIBOLD, look.ink);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        heading.setMaxLines(1);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(heading);
        windowCursor = new CursorFrame(c, look, Glass.ROW_RADIUS);
        int room = dp(c, 8);
        windowCursor.setPadding(room, room, room, room);
        listColumn = new LinearLayout(c);
        listColumn.setOrientation(LinearLayout.VERTICAL);
        windowScroll = new ScrollView(c);
        windowScroll.setFocusable(false); // as the top view's pane: the first D-pad press must reach the window
        windowScroll.setVerticalScrollBarEnabled(false);
        Glass.fadeEdges(windowScroll);
        windowScroll.addView(listColumn);
        windowCursor.addView(windowScroll, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1);
        lp.topMargin = dp(c, 4);
        box.addView(windowCursor, lp);
        LinearLayout footer = new LinearLayout(c);
        footer.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        footer.addView(Glass.label(c, look, "A  Choose", 13, Glass.MEDIUM, look.muted));
        TextView close = Glass.label(c, look, "B  Close", 13, Glass.MEDIUM, look.ink);
        close.setGravity(Gravity.CENTER);
        close.setBackground(Glass.control(c, look, Glass.CHIP_RADIUS, false));
        close.setMinHeight(dp(c, 48));
        close.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        close.setOnClickListener(v -> back());
        close.setFocusable(false);
        footer.addView(close);
        box.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        if (which == PickerWindow.SETTINGS) grid.showPage(box);
        else showcase.openWindow(box);
        Glass.open(box, which == PickerWindow.SETTINGS);
        if (grid != null) grid.setActive(false);
        fillWindow();
    }

    private void finishExits() {
        if (showcase != null) showcase.finishExit();
        if (grid != null) grid.finishExit();
    }

    private void closeWindow() {
        if (window == PickerWindow.NONE) return;
        window = PickerWindow.NONE;
        windowValues.clear();
        bPressedHere = false;
        confirmMove = null; note = null;
        deleteStep = 0; confirmMoveAll = null;
        rows.clear(); rowActions.clear();
        volumeBar = null;
        if (flashCursor == windowCursor) flashCursor = null;
        listColumn = null; noteText = null; windowScroll = null; windowCursor = null;
        menus.reset();
        if (showcase != null) showcase.closeWindow();
        if (grid != null) { grid.hidePage(); grid.setActive(true); }
    }

    /** The open window's lines as they are now, the pointed-at one kept. */
    private void fillWindow() {
        rows.clear();
        rowActions.clear();
        volumeRow = -1;
        volumeBar = null;
        if (listColumn == null) return;
        Context context = listColumn.getContext();
        listColumn.removeAllViews();
        noteText = Glass.label(context, look, note == null ? "" : note, 13, Glass.REGULAR, look.muted);
        noteText.setPadding(dp(context, 4), 0, dp(context, 4), dp(context, 4));
        listColumn.addView(noteText);
        if (window == PickerWindow.FOLDER) {
            PickerLayout.Entry folder = chosenFolder();
            action(context, "Rename folder", () -> { closeWindow(); nameFolder(folder); });
            action(context, "Remove folder (games stay)", () -> {
                closeWindow();
                game = ids.indexOf(folder.games().get(0));
                if (layout.dissolve(folder)) PickerLayout.save(this, layout);
                refreshGrid();
            });
        } else if (window == PickerWindow.OPTIONS) fillOptions(context);
        else if (window == PickerWindow.MODS) fillMods(context);
        else if (window == PickerWindow.SETTINGS) fillSettings(context);
        if (noteText.getText().length() == 0) noteText.setVisibility(View.GONE);
        showSelection();
    }

    /** The game's options: a move under way or to confirm, else what can be done with its files (the app's own are on the settings page). */
    private void fillOptions(Context context) {
        String id = installedId(game);
        if (moving) {
            noteText.setText(note);
            if (!unstoppable) action(context, "Stop", () -> { GameStorage.stop = true; noteText.setText("Stopping…"); });
            return;
        }
        if (deleteStep != 0 && id != null) {
            noteText.setText(note);
            if (deleteStep == 1) {
                action(context, "Cancel", () -> { deleteStep = 0; note = null; refill(); });
                action(context, "Delete the game, keep its saves", () -> runDelete(id, false));
                action(context, "Delete the game and its saves", () -> {
                    deleteStep = 2;
                    note = "Delete " + name(id) + "'s saves too? In-game saves, save states and its settings go for good and can't be brought back. "
                            + "To keep a copy first, cancel and use Saves, setup and settings > Export saves.";
                    refill();
                });
            } else {
                action(context, "Cancel", () -> { deleteStep = 0; note = null; refill(); });
                action(context, "Yes, delete the game and its saves", () -> runDelete(id, true));
            }
            return;
        }
        if (confirmMove != null) {
            boolean toCard = confirmMove;
            noteText.setText(note);
            action(context, toCard ? "Move to microSD card" : "Move to Internal Storage", () -> { if (moveReady) runMove(id, toCard); });
            action(context, "Cancel", () -> { confirmMove = null; note = null; refill(); });
            return;
        }
        if (id != null && menus.fillOptions(lines(context), id)) return;
        if (id != null) {
            heading(context, "Storage and setup", "picker/icon_storage.png");
            GameStorage.Place place = GameStorage.place(this, id);
            boolean card = GameStorage.card(this) != null;
            // no caption for a game that is ready: only why Play is missing or what happened last time
            String text = ((place == GameStorage.Place.CARD_MISSING ? GameStorage.CARD_OUT + " " : "")
                    + (EmblemGames.setupUnfinished(this, id) ? "Setup didn't finish." : EmblemGames.launchFailed(this, id) ? "It stopped last time." : "")).trim();
            noteText.setText(note == null ? text : text.isEmpty() ? note : note + "\n" + text);
            action(context, "Saves, setup and settings", () -> openPage(id));
            if (place == GameStorage.Place.INTERNAL && card) action(context, "Move to microSD card", () -> askMove(id, true));
            if (place == GameStorage.Place.CARD) action(context, "Move to Internal Storage", () -> askMove(id, false));
            action(context, "Add icon to launcher", () -> showNote(HomeShortcut.add(this, id)));
            action(context, "Delete game", () -> askDelete(id));
        }
    }

    /** Fork: the delete's question: what goes, how much it frees, and that the saves stay unless asked. */
    private void askDelete(String id) {
        deleteStep = 1;
        note = "Delete " + name(id) + "? Measuring its files…";
        refill();
        Context app = getApplicationContext();
        new Thread(() -> {
            long size = GameRemoval.size(app, id);
            boolean running = id.equals(runningGame(app));
            handler.post(() -> {
                if (isDestroyed() || isFinishing() || deleteStep != 1 || !id.equals(installedId(game))) return;
                note = String.format(java.util.Locale.ROOT, "Delete %s? Its game file, code, DLC, update, textures, HD movies, mods and shader cache go, "
                        + "which frees %.1f GB. Your own game files (the ones it was set up from) aren't touched.", name(id), size / 1e9)
                        + (running ? "\n\n" + name(id) + " is open: exit it to the game list first." : "");
                if (noteText != null) noteText.setText(note);
            });
        }, "emblem-measure").start();
    }

    private void runDelete(String id, boolean saves) {
        moving = true; unstoppable = true; deleteStep = 0;
        note = "Deleting " + name(id) + "…";
        refill();
        Context app = getApplicationContext();
        new Thread(() -> {
            String done;
            boolean gone = false;
            try {
                if (id.equals(runningGame(app))) throw new java.io.IOException(GameRemoval.RUNNING);
                done = GameRemoval.delete(app, id, saves);
                gone = true;
            } catch (Exception e) {
                done = e.getMessage() == null ? e.toString() : e.getMessage();
                Log.w(TAG, "Deleting " + id, e);
            }
            String result = done;
            boolean deleted = gone;
            handler.post(() -> {
                moving = false; unstoppable = false;
                if (isDestroyed()) return;
                if (!deleted) { note = result; refill(); return; }
                closeWindow();
                android.widget.Toast.makeText(this, result, android.widget.Toast.LENGTH_LONG).show();
                if (EmblemGames.installed(this).isEmpty()) { addGame(); return; }
                // the tile is gone: the first game still set up is the chosen one
                loadGames();
                inside = null;
                for (int i = 0; i < ids.size(); i++) if (ids.get(i) != null) { game = i; break; }
                refreshGrid();
            });
        }, "emblem-delete").start();
    }

    /** Fork: the games that would move (those on the other storage; a card that is out leaves its games out). */
    private static List<String> toMove(Context c, boolean toCard) {
        List<String> out = new ArrayList<>();
        for (String id : EmblemGames.installed(c))
            if (GameStorage.place(c, id) == (toCard ? GameStorage.Place.INTERNAL : GameStorage.Place.CARD)) out.add(id);
        return out;
    }

    /** Fork: the question before every game moves: how many, how much, and whether it fits. */
    private void askMoveAll(boolean toCard) {
        confirmMoveAll = toCard;
        moveAllReady = false;
        note = "Measuring the games' files…";
        refill();
        Context app = getApplicationContext();
        new Thread(() -> {
            String text;
            boolean ready = false;
            try {
                List<String> games = toMove(app, toCard);
                long size = 0, largest = 0;
                for (String id : games) {
                    long each;
                    try { each = GameStorage.size(app, id); } catch (java.io.IOException unreadable) { continue; }
                    size += each; largest = Math.max(largest, each);
                }
                long free = toCard ? GameStorage.cardFree(app) : GameStorage.internalFree(app);
                String where = toCard ? "the microSD card" : "internal storage";
                text = String.format(java.util.Locale.ROOT, "Moves %d %s (%.1f GB: game files, DLC, textures, HD movies and mods) to %s, which has %.1f GB free. "
                        + "Code and saves stay on internal storage. The games move one after another; keep 3comp open.",
                        games.size(), games.size() == 1 ? "game" : "games", size / 1e9, where, free / 1e9);
                if (size + GameImport.margin(largest) > free) text += "\n\nThey don't all fit: the ones that fit are moved, in the game list's order, and the rest are left where they are.";
                if (runningGame(app) != null) text += "\n\nA game is open: exit it to the game list first.";
                else ready = !games.isEmpty();
            } catch (RuntimeException e) {
                Log.w(TAG, "Measuring the games' files", e);
                text = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            String measured = text;
            boolean can = ready;
            handler.post(() -> {
                if (isDestroyed() || isFinishing() || confirmMoveAll == null) return;
                moveAllReady = can;
                note = measured;
                if (noteText != null) noteText.setText(measured);
            });
        }, "emblem-measure").start();
    }

    private void runMoveAll(boolean toCard) {
        moving = true; confirmMoveAll = null; stopMoveAll = false;
        note = "Starting…";
        refill();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Context app = getApplicationContext();
        new Thread(() -> {
            List<String> games = toMove(app, toCard), failed = new ArrayList<>();
            int moved = 0;
            String problem = null;
            if (runningGame(app) != null) { problem = "A game is open: exit it to the game list, then try again."; games.clear(); }
            for (int i = 0; i < games.size() && !stopMoveAll; i++) {
                String id = games.get(i), head = "Game " + (i + 1) + " of " + games.size() + "  ·  " + name(id) + "\n";
                handler.post(() -> { note = head + "Starting…"; if (noteText != null && moving) noteText.setText(note); });
                try {
                    GameStorage.move(app, id, toCard, (copied, total) -> handler.post(() -> {
                        note = head + String.format(java.util.Locale.ROOT, "Copying… %.1f of %.1f GB", copied / 1e9, total / 1e9);
                        if (noteText != null && moving) noteText.setText(note);
                    }));
                    moved++;
                } catch (Exception e) {
                    Log.w(TAG, "Moving " + id + (toCard ? " to the card" : " to internal storage"), e);
                    if (stopMoveAll || e instanceof java.io.InterruptedIOException || e.getCause() instanceof java.io.InterruptedIOException) break;
                    failed.add(name(id) + ": " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                }
            }
            String done = problem != null ? problem : moved + " of " + games.size() + (games.size() == 1 ? " game" : " games") + " moved to "
                    + (toCard ? "the microSD card" : "internal storage") + (stopMoveAll ? " (stopped; the rest are where they were)." : ".");
            if (!failed.isEmpty()) done += "\nNot moved:\n" + String.join("\n", failed);
            String result = done;
            handler.post(() -> {
                moving = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (isDestroyed()) return;
                note = result;
                refill();
                showGame();
            });
        }, "emblem-move").start();
    }

    /** The EmblemDS settings page (the gear): what belongs to the app, not to a game. */
    private void fillSettings(Context context) {
        // fork: every game moving, or the question before it, has the page to itself
        if (moving) {
            noteText.setText(note);
            action(context, "Stop", () -> { stopMoveAll = true; GameStorage.stop = true; noteText.setText("Stopping…"); });
            return;
        }
        if (confirmMoveAll != null) {
            boolean toCard = confirmMoveAll;
            noteText.setText(note);
            action(context, "Cancel", () -> { confirmMoveAll = null; note = null; refill(); });
            action(context, toCard ? "Move all to the microSD card" : "Move all to Internal Storage", () -> { if (moveAllReady) runMoveAll(toCard); });
            return;
        }
        heading(context, "Picker", "picker/icon_grid.png");
        Glass.Theme theme = Glass.theme(this);
        setting(context, "Look", theme == Glass.Theme.SYSTEM ? "follow the system" : theme == Glass.Theme.DARK ? "dark" : "light", this::stepTheme);
        setting(context, "Background animation", Ground.enabled(this) ? "On" : "Off", () -> {
            Ground.setEnabled(this, !Ground.enabled(this));
            fillWindow();
        });
        if (grid != null) setting(context, "Grid", grid.size() + "×" + grid.size(), () -> { grid.stepSize(); fillWindow(); });
        setting(context, "Screens: swap top and bottom", screensSwapped() ? "On" : "Off", () -> {
            Exalt.prefs(this).edit().putBoolean(SWAP_SCREENS_PREF, !screensSwapped()).apply();
            if (!placeList()) fillWindow();
        });
        if (menuMusic != null) fillMusic(context);
        if (ExaltUpdater.available(this)) {
            heading(context, "Updates", "picker/icon_update.png");
            action(context, "Check for updates", this::checkUpdate);
            // the only notes on this page are the update's: they belong by its line, not at the top of a long list
            listColumn.removeView(noteText);
            noteText.setPadding(dp(context, 4), dp(context, 14), dp(context, 4), dp(context, 4)); // clear of the cursor's glow
            listColumn.addView(noteText);
        }
        fillFork(context);
        heading(context, "Starting", "picker/icon_options.png");
        setting(context, "Automatically start the last game on boot", EmblemGames.autoStart(this) ? "On" : "Off", () -> {
            EmblemGames.setAutoStart(this, !EmblemGames.autoStart(this));
            fillWindow();
        });
    }

    /**
     * Fork: setting up a folder of games (BatchSetup), the settings changed for every game at once (GlobalSettings),
     * and whether mods and HD textures may be looked up online (ModSearch).
     */
    private void fillFork(Context context) {
        heading(context, "Games", "picker/icon_storage.png");
        BatchQueue.Saved left = BatchQueue.load(this);
        action(context, left == null ? "Set up a folder of games" : "Carry on setting up games (" + left.games.size() + " left)", () -> {
            if (menus.busy()) { showNote("Wait for the import or restore to finish."); return; }
            startActivity(new Intent(this, ExaltHome.class).putExtra(ExaltHome.EXTRA_BATCH, true));
            finish();
        });
        setting(context, "Look for mods and HD textures online", GlobalSettings.onlineLookup(this) ? "On" : "Off", () -> {
            GlobalSettings.setOnlineLookup(this, !GlobalSettings.onlineLookup(this));
            fillWindow();
        });

        boolean card = GameStorage.card(this) != null;
        setting(context, "New games go on", !card ? "Internal storage (no microSD card)" : GlobalSettings.newGamesToCard(this) ? "microSD card" : "Internal storage", () -> {
            if (!card) { showNote(GameStorage.NO_CARD); return; }
            GlobalSettings.setNewGamesToCard(this, !GlobalSettings.newGamesToCard(this));
            fillWindow();
        });
        int onInternal = toMove(this, true).size(), onCard = toMove(this, false).size();
        if (card && onInternal > 0) action(context, "Move all games to the microSD card (" + onInternal + ")", () -> askMoveAll(true));
        if (onCard > 0) action(context, "Move all games to Internal Storage (" + onCard + ")", () -> askMoveAll(false));

        heading(context, "All games", "picker/icon_options.png");
        GlobalSettings.Snapshot all = new GlobalSettings.Snapshot(this);
        TextView about = Glass.label(context, look, "A change here goes to every game that is set up (" + all.games() + ") and to games set up later. "
                + "It applies the next time a game starts; a game can still be changed by itself.", 13, Glass.REGULAR, look.muted);
        about.setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6));
        listColumn.addView(about);
        for (GlobalSettings.Toggle toggle : GlobalSettings.ALL) {
            setting(context, toggle.label, all.state(toggle), () -> {
                GlobalSettings.apply(this, toggle, all.next(toggle));
                fillWindow();
            });
        }
        if (GlobalSettings.anyChosen(this)) action(context, "New games: use 3comp's own settings again", () -> {
            GlobalSettings.forget(this);
            fillWindow();
        });
    }

    /** The settings page's menu music: on or off, its volume (left and right move the slider), and which track. */
    private void fillMusic(Context context) {
        heading(context, "Menu music", null);
        setting(context, "Music", MenuMusic.enabled(this) ? "On" : "Off", () -> {
            MenuMusic.setEnabled(this, !MenuMusic.enabled(this));
            menuMusic.refresh();
            fillWindow();
        });
        volumeLine(context);
        setting(context, "Track", MenuMusic.choiceName(MenuMusic.choice(this)), () -> {
            MenuMusic.setChoice(this, MenuMusic.nextChoice(MenuMusic.choice(this)));
            menuMusic.refresh();
            fillWindow();
        });
    }

    /** The volume slider's line: a drag or the D-pad changes the music at once and is kept. */
    private void volumeLine(Context context) {
        LinearLayout line = new LinearLayout(context);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10));
        line.addView(Glass.label(context, look, "Volume", 16, Glass.MEDIUM, look.ink));
        SeekBar bar = new SeekBar(context);
        bar.setContentDescription("Menu music volume");
        bar.setMax(100);
        bar.setProgress(MenuMusic.volume(this));
        bar.setFocusable(false); // the D-pad is read here, not by the view
        ColorStateList accent = ColorStateList.valueOf(look.cursor);
        bar.setProgressTintList(accent);
        bar.setThumbTintList(accent);
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(look.faint));
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(0, -2, 1);
        barParams.leftMargin = dp(context, 12);
        barParams.rightMargin = dp(context, 8);
        line.addView(bar, barParams);
        TextView percent = Glass.label(context, look, bar.getProgress() + "%", 15, Glass.SEMIBOLD, look.cursor);
        percent.setMinWidth(dp(context, 48));
        percent.setGravity(Gravity.END);
        line.addView(percent);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int value, boolean fromUser) {
                percent.setText(value + "%");
                MenuMusic.setVolume(GamePicker.this, value);
                menuMusic.refresh();
            }
            @Override public void onStartTrackingTouch(SeekBar b) { selected = volumeRow; showSelection(); }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        addRow(line, "Volume", () -> { });
        volumeRow = rows.size() - 1;
        volumeBar = bar;
    }

    /** The slider's line is the pointed-at one in the settings page. */
    private boolean volumeOnRow() {
        return window == PickerWindow.SETTINGS && volumeBar != null && selected == volumeRow;
    }

    /** Steps the saved theme and rebuilds the panes when the look changes. */
    private void stepTheme() {
        Glass.Theme[] all = Glass.Theme.values();
        Glass.setTheme(this, all[(Glass.theme(this).ordinal() + 1) % all.length]);
        if (Glass.look(this) == look || !placeList()) fillWindow();
    }

    /** The game's mods, its HD texture pack and (Fire Emblem) its HD movies (GameMenus). */
    private void fillMods(Context context) {
        String id = installedId(game);
        if (id == null) { noteText.setText("Set the game up first: its mods and textures come after."); return; }
        menus.fillMods(lines(context), id);
    }

    /** The window's lines as GameMenus writes them. */
    private GameMenus.Lines lines(Context context) {
        return new GameMenus.Lines() {
            @Override public void heading(String text, String icon) { GamePicker.this.heading(context, text, icon); }
            @Override public void action(String label, Runnable run) { GamePicker.this.action(context, label, run); }
            @Override public void setting(String label, String state, Runnable run) { GamePicker.this.setting(context, label, state, run); }
            @Override public void say(String text) {
                TextView line = Glass.label(context, look, text, 13, Glass.REGULAR, look.muted);
                // room below for the chosen row's glow, which reaches above the row
                line.setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6));
                listColumn.addView(line);
            }
        };
    }

    /** A section's name in a window: not a line to choose. */
    private void heading(Context context, String text, String icon) {
        LinearLayout line = new LinearLayout(context);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(context, 4), dp(context, 16), dp(context, 4), 0);
        Bitmap picture = icon == null ? null : Glass.icon(context, icon);
        if (picture != null) {
            android.widget.ImageView i = new android.widget.ImageView(context);
            i.setImageBitmap(picture);
            i.setColorFilter(look.muted, android.graphics.PorterDuff.Mode.SRC_IN);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(context, 14), dp(context, 14));
            ip.rightMargin = dp(context, 7);
            line.addView(i, ip);
        }
        TextView title = Glass.label(context, look, text.toUpperCase(java.util.Locale.ROOT), 12, Glass.SEMIBOLD, look.muted);
        title.setLetterSpacing(0.08f);
        line.addView(title);
        listColumn.addView(line);
    }

    /** A line with its state at the end (On, Off, a speed, a driver). */
    private void setting(Context context, String label, String state, Runnable run) {
        LinearLayout line = new LinearLayout(context);
        line.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(context, 14);
        line.setPadding(pad, pad, pad, pad);
        line.addView(Glass.label(context, look, label, 16, Glass.MEDIUM, look.ink), new LinearLayout.LayoutParams(0, -2, 1));
        String old = windowValues.put(label, state);
        boolean changed = old != null && !old.equals(state);
        if ("On".equals(state) || "Off".equals(state)) {
            Glass.Toggle toggle = new Glass.Toggle(context, look, "On".equals(state));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(context, 42), dp(context, 24));
            lp.leftMargin = dp(context, 8);
            line.addView(toggle, lp);
            toggle.describe(line, label, state);
            addRow(line, label, run);
            if (changed) toggle.travel();
        } else {
            TextView value = Glass.label(context, look, state, 15, Glass.SEMIBOLD, look.ink);
            value.setPadding(dp(context, 6), 0, 0, 0);
            value.setGravity(Gravity.END);
            line.addView(value, new LinearLayout.LayoutParams(0, -2, 1));
            addRow(line, label, run);
            if (changed) Glass.pop(value);
        }
    }

    /** Sets up a game from the player's own copy: whichever it is, the setup page finds out from the file. */
    private void addGame() {
        startActivity(new Intent(this, ExaltHome.class));
        finish();
    }

    private void checkUpdate() {
        UpdatePrompt.check(this, new UpdatePrompt.Window() {
            @Override public void say(String message) { showNote(message); }
            @Override public AlertDialog.Builder question() { return Palette.question(GamePicker.this, false); }
            @Override public void show(AlertDialog dialog) { dialog.show(); }
        });
    }

    private void action(Context context, String label, Runnable run) {
        TextView line = Glass.label(context, look, label, 16, Glass.MEDIUM, look.ink);
        int pad = dp(context, 14);
        line.setPadding(pad, pad, pad, pad);
        addRow(line, label, run);
    }

    /** Shows the window again as it is now, its first line pointed at. */
    private void refill() {
        selected = 0;
        fillWindow();
    }

    private void openPage(String id) {
        startActivity(new Intent(this, ExaltHome.class).putExtra(ExaltHome.EXTRA_GAME, id));
        finish();
    }

    /** The move's question: how much it copies, the free space, and that a running game ends. */
    private void askMove(String id, boolean toCard) {
        note = "Measuring the game's files…";
        measureMove(id, toCard);
        refill();
    }

    private void measureMove(String id, boolean toCard) {
        confirmMove = toCard;
        moveReady = false;
        int request = ++moveRequest;
        Context app = getApplicationContext();
        new Thread(() -> {
            String text;
            boolean ready = false, warned = false;
            try {
                long size = GameStorage.size(app, id);
                long free = toCard ? GameStorage.cardFree(app) : GameStorage.internalFree(app);
                text = String.format(java.util.Locale.ROOT, "Moves %.1f GB of the game's files (the game file, DLC, textures, HD movies and mods) to %s, which has %.1f GB free. "
                        + "Its code and saves stay on internal storage.", size / 1e9, toCard ? "the microSD card" : "internal storage", free / 1e9);
                String running = runningGame(app);
                warned = id.equals(running);
                if (warned) text += "\n\n" + name(id) + " is running: moving its files ends it. Unsaved progress will be lost; in-game saves and save states are kept.";
                ready = true;
            } catch (Exception e) {
                Log.w(TAG, "Measuring the files of " + id, e);
                text = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            String measured = text;
            boolean canMove = ready, warnedRunning = warned;
            handler.post(() -> {
                if (isDestroyed() || isFinishing() || request != moveRequest || confirmMove == null || !id.equals(installedId(game))) return;
                moveReady = canMove; moveWarnedRunning = warnedRunning;
                note = measured;
                if (noteText != null) noteText.setText(measured);
            });
        }, "emblem-measure").start();
    }

    private void runMove(String id, boolean toCard) {
        moving = true; confirmMove = null;
        note = "Starting…";
        refill();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Context app = getApplicationContext();
        new Thread(() -> {
            String done;
            try {
                if (id.equals(runningGame(app))) {
                    // it started after the warning was shown: the player hasn't been told it ends
                    if (!moveWarnedRunning) throw new java.io.IOException(name(id) + " is running now: moving its files ends it. Choose the move again to confirm.");
                    endGame(app);
                }
                GameStorage.move(app, id, toCard, (copied, total) -> handler.post(() -> {
                    String text = String.format(java.util.Locale.ROOT, "Copying… %.1f of %.1f GB", copied / 1e9, total / 1e9);
                    note = text;
                    if (noteText != null && moving) noteText.setText(text);
                }));
                done = toCard ? "Moved to the microSD card." : "Moved to internal storage.";
            } catch (Exception e) {
                done = e.getMessage() == null ? e.toString() : e.getMessage();
                Log.w(TAG, "Moving " + id + (toCard ? " to the card" : " to internal storage"), e);
            }
            String result = done;
            handler.post(() -> {
                moving = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (isDestroyed()) return;
                note = result;
                refill();
                showGame();
            });
        }, "emblem-move").start();
    }

    /** What an action said: in the open window's note, else (no window open) for a moment over the picker. */
    private void showNote(String text) {
        TextView line = noteText;
        if (line == null) { android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show(); return; }
        note = text;
        line.setText(text);
        line.setVisibility(View.VISIBLE);
        // once laid out: the list may be scrolled away from it
        line.post(() -> line.requestRectangleOnScreen(new Rect(0, 0, line.getWidth(), line.getHeight()), false));
    }

    private void addRow(View view, String label, Runnable run) {
        view.setBackground(Glass.row(view.getContext(), look));
        view.setMinimumHeight(dp(view.getContext(), 48));
        view.setTag(label);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(view.getContext(), 10);
        listColumn.addView(view, params);
        int index = rows.size();
        view.setOnClickListener(v -> {
            if (inputLocked() || index >= rows.size() || rows.get(index) != v) return;
            selected = index;
            showSelection();
            activate();
        });
        rows.add(view);
        rowActions.add(run);
    }

    private void showSelection() {
        if (windowCursor == null) return;
        if (rows.isEmpty()) { windowCursor.point(null); return; }
        selected = Math.max(0, Math.min(selected, rows.size() - 1));
        View row = rows.get(selected);
        windowCursor.point(row);
        row.post(() -> {
            if (windowCursor != null && windowCursor.target() == row)
                row.requestRectangleOnScreen(new Rect(0, 0, row.getWidth(), row.getHeight()), false);
        });
    }

    // --- choosing ---------------------------------------------------------------------------------

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        menus.result(request, result, data);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) playShortcut();
        else {
            if (grid != null) grid.releaseA(true);
            bPressedHere = false;
            stickScroll = 0f;
            handler.removeCallbacks(scrollStep);
        }
    }

    /**
     * The controller: the D-pad (and the left stick, which Android turns into D-pad keys) moves the grid's cursor, or
     * the open window's. L and R turn pages. Hold A to lift a cart, or use START to arrange with short presses.
     * X opens options for a game or folder and Y opens the
     * mods window; L3 or Select opens or closes the EmblemDS settings page; B closes a window, else the picker.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (naming != null && naming.isShowing()) return naming.dispatchKeyEvent(event);
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && event.getRepeatCount() == 0;
        boolean inWindow = window != PickerWindow.NONE;
        boolean locked = inputLocked();
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (!down || locked) return true;
                int dx = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                if (!inWindow) { if (grid != null) grid.move(dx, 0, first); }
                else if (volumeOnRow()) volumeBar.setProgress(volumeBar.getProgress() + dx * MenuMusic.VOLUME_STEP_PERCENT);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN:
                if (!down || locked) return true;
                int dy = code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1;
                if (inWindow) {
                    if (!rows.isEmpty()) {
                        int from = selected;
                        selected = (selected + dy + rows.size()) % rows.size();
                        showSelection();
                        if (selected != from) sound(MenuSounds.Sound.HOVER);
                    }
                } else if (grid != null) grid.move(0, dy, first);
                return true;
            case KeyEvent.KEYCODE_BUTTON_L1: case KeyEvent.KEYCODE_BUTTON_R1:
                if (down && !locked && !inWindow && grid != null) grid.turnPage(code == KeyEvent.KEYCODE_BUTTON_L1 ? -1 : 1);
                return true;
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
                if (first && !locked) {
                    if (inWindow) activate();
                    else if (grid != null) grid.pressA();
                    else play();
                } else if (!down && grid != null) grid.releaseA(locked || inWindow || event.isCanceled());
                return true;
            case KeyEvent.KEYCODE_BUTTON_START:
                if (first && !locked && !inWindow && grid != null) grid.toggleArrange();
                return true;
            case KeyEvent.KEYCODE_BUTTON_X:
                if (grid != null && grid.carrying()) {
                    if (first && !locked) grid.acceptOffer();
                } else if (first) chooseWindow(PickerWindow.OPTIONS);
                return true;
            case KeyEvent.KEYCODE_BUTTON_Y:
                if (first) chooseWindow(PickerWindow.MODS);
                return true;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: case KeyEvent.KEYCODE_BUTTON_SELECT:
                if (first) toggleWindow(PickerWindow.SETTINGS);
                return true;
            case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_BACK:
                // A release only acts on a press that began in this window.
                if (first) bPressedHere = !locked;
                else if (!down) {
                    boolean pressed = bPressedHere; bPressedHere = false;
                    if (pressed && !event.isCanceled()) back();
                }
                return true;
            default:
                return super.dispatchKeyEvent(event);
        }
    }

    @Override public void onBackPressed() { back(); }

    private void back() {
        if (inputLocked() || moving) return;
        sound(MenuSounds.Sound.BACK);
        if (confirmMove != null) { confirmMove = null; note = null; refill(); }
        else if (deleteStep != 0 || confirmMoveAll != null) { deleteStep = 0; confirmMoveAll = null; note = null; refill(); }
        else if (window != PickerWindow.NONE) {
            if (!menus.back()) closeWindow();
        } else if (!menus.busy() && (grid == null || !grid.back())) finish();
    }

    private boolean inputLocked() {
        return (grid != null && grid.zooming()) || naming != null || !resumed || starting || waitingForLaunchConsent || splash != null || flashCursor != null || isFinishing() || isDestroyed();
    }

    /** The right stick scrolls the open window or info pane, repeating while it is held over. */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK && event.getAction() == MotionEvent.ACTION_MOVE) {
            float rz = event.getAxisValue(MotionEvent.AXIS_RZ);
            float push = Math.abs(rz) < STICK_DEAD_ZONE ? 0f : rz;
            boolean held = stickScroll != 0f;
            stickScroll = push;
            if (push == 0f) handler.removeCallbacks(scrollStep);
            else if (!held) handler.post(scrollStep);
        }
        // the left stick and the hat go on: Android turns them into D-pad keys
        return super.dispatchGenericMotionEvent(event);
    }

    /** A or a tap on a window's line: the cursor flashes, then the line does what it does. */
    private void activate() {
        if (selected < 0 || selected >= rowActions.size() || windowCursor == null || volumeOnRow()) return;
        int row = selected;
        Object label = rows.get(row).getTag();
        flashChoice(windowCursor, () -> {
            if (row == selected && row < rows.size() && label.equals(rows.get(row).getTag())) rowActions.get(row).run();
        });
    }

    private void flashChoice(CursorFrame cursor, Runnable action) {
        if (inputLocked()) return;
        sound(MenuSounds.Sound.CLICK);
        PickerWindow opened = window;
        int chosen = game;
        String title = installedId(chosen);
        bPressedHere = false;
        flashCursor = cursor;
        cursor.flash(() -> {
            if (flashCursor != cursor) return;
            flashCursor = null;
            if (inputLocked() || window != opened || game != chosen
                    || (opened != PickerWindow.NONE && windowCursor != cursor)
                    || !java.util.Objects.equals(title, installedId(game))) return;
            action.run();
        });
    }

    /** The splash and the consent dialog can both outlast onResume. */
    private void playShortcut() {
        if (playWhenShown == null || inputLocked() || !hasWindowFocus()) return;
        String id = playWhenShown;
        playWhenShown = null;
        if (window == PickerWindow.NONE && id.equals(installedId(game))) play();
    }

    /** Play: the chosen game starts (after the switch warning when another game still runs). */
    private void play() {
        String id = installedId(game);
        if (id == null || inputLocked() || moving) return;
        if (menus.busy()) { showNote("Wait for the import or restore to finish."); return; }
        if (GameStorage.place(this, id) == GameStorage.Place.CARD_MISSING) { showNote(GameStorage.CARD_OUT); return; }
        if (EmblemGames.launchFailed(this, id) || EmblemGames.setupUnfinished(this, id)) { openPage(id); return; }
        String running = runningGame(this);
        if (running != null && !running.equals(id)) { confirmSwitch(this, running, () -> start(id)); return; }
        start(id);
    }

    /** The one warning before a game's process ending (to start another game) throws away its unsaved progress. */
    static void confirmSwitch(Context context, String running, Runnable proceed) {
        AlertDialog dialog = Palette.question(context, true).setTitle("Switch games?")
                .setMessage(name(running) + " is still running. Unsaved progress in it will be lost; in-game saves and save states are kept.")
                .setPositiveButton("Switch", (d, w) -> proceed.run())
                .setNegativeButton("Cancel", null).show();
        Palette.confirmKeys(dialog);
    }

    /**
     * Check the game's code, switch processes if needed, and get the game's files ready while the cart drops out
     * of sight. Warm the game's process once its files are ready.
     * The game opens once both are done.
     */
    private void start(String id) {
        if (inputLocked() || moving || menus.busy() || !id.equals(installedId(game))) return;
        starting = true;
        syncPlayback();
        EmblemGames.setCurrent(this, id);
        Intent[] prepared = {null};
        boolean[] cartGone = {false}, opened = {false};
        Runnable openWhenReady = () -> {
            if (isFinishing() || isDestroyed() || opened[0] || prepared[0] == null || !cartGone[0]) return;
            opened[0] = true;
            open(prepared[0], id, false);
        };
        Runnable gone = () -> { cartGone[0] = true; openWhenReady.run(); };
        Context app = getApplicationContext();
        new Thread(() -> {
            // code that no longer matches the app: the game's page offers the update, and another game stays open
            try { GameLaunch.checkCode(app, id); }
            catch (java.io.IOException e) {
                Log.w(TAG, "Checking the code of " + id, e);
                handler.post(() -> { opened[0] = true; startFailed(id, e.getMessage(), false); });
                return;
            }
            boolean fresh;
            try { fresh = endOtherGame(app, id); }
            catch (java.io.IOException e) {
                Log.w(TAG, "Ending the game's process to start " + id, e);
                handler.post(() -> {
                    opened[0] = true;
                    if (isFinishing() || isDestroyed()) return;
                    starting = false;
                    syncPlayback();
                    comeBack();
                    placeList();
                    showStartNote(e.getMessage());
                });
                return;
            }
            Intent intent;
            try { intent = prepare(app, id); }
            catch (Exception e) {
                Log.w(TAG, "Preparing " + id + " to start", e);
                handler.post(() -> { opened[0] = true; startFailed(id, e.getMessage(), false); });
                return;
            }
            if (fresh) intent.addFlags(GameLaunch.FRESH_TASK);
            // after endOtherGame, which would end a warmed process that holds no game yet
            GameWarmup.start(app);
            handler.post(() -> { prepared[0] = intent; openWhenReady.run(); });
        }, "emblem-start").start();
        // the panes slide off while the game's cart spins and slots into its tile
        closeWindow();
        finishExits();
        if (grid != null) grid.seat(gone);
        if (showcase != null) showcase.leave();
        if (Glass.motionScale() == 0f) gone.run();
        else handler.postDelayed(gone, SEAT_TIMEOUT_MS);
    }

    private void sound(MenuSounds.Sound which) { if (sounds != null) sounds.play(which); }

    /** The music and wallpaper play while the picker is on screen with nothing in the way: no splash, no launch under way. */
    private void syncPlayback() {
        boolean playing = resumed && !starting && !waitingForLaunchConsent && splash == null && !isFinishing();
        wallClock.play(playing);
        if (menuMusic != null) menuMusic.setPlaying(playing);
    }

    private static final long SPLASH_IN_MS = 500, SPLASH_HOLD_MS = 900, SPLASH_OUT_MS = 600;
    private static final float SPLASH_FROM_SCALE = 0.8f, SPLASH_OUT_SCALE = 1.2f, SPLASH_MARK_SHARE = 0.35f;

    /**
     * The splash, once for each start of the app: the mark and the name zoom and fade in over the ground with the
     * splash sound, then zoom and fade out onto the picker. It is not shown on the way straight into a game.
     */
    private void showSplash() {
        if (splashPlayed || splash != null) return;
        splashPlayed = true;
        FrameLayout cover = new FrameLayout(this);
        cover.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {look.groundTop, look.groundBottom}));
        cover.setClickable(true); // touches stop here
        LinearLayout logo = new LinearLayout(this);
        logo.setOrientation(LinearLayout.VERTICAL);
        logo.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView mark = new ImageView(this);
        mark.setImageDrawable(Glass.mark(this));
        int width = Math.round(Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels) * SPLASH_MARK_SHARE);
        Drawable markShape = mark.getDrawable();
        logo.addView(mark, new LinearLayout.LayoutParams(width, Math.round(width * (float) markShape.getIntrinsicHeight() / markShape.getIntrinsicWidth())));
        TextView name = Glass.label(this, look, Glass.APP_NAME, 28, Glass.SEMIBOLD, look.ink);
        name.setPadding(0, dp(this, 12), 0, 0);
        logo.addView(name);
        cover.addView(logo, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        logo.setAlpha(0f);
        logo.setScaleX(SPLASH_FROM_SCALE);
        logo.setScaleY(SPLASH_FROM_SCALE);
        ((ViewGroup) getWindow().getDecorView()).addView(cover, new FrameLayout.LayoutParams(-1, -1));
        // the grid's and the top view's GL surfaces sit above the window, so the cover cannot hide them: hide the content instead
        View content = findViewById(android.R.id.content);
        content.setVisibility(View.INVISIBLE);
        splash = cover;
        sound(MenuSounds.Sound.SPLASH);
        if (Glass.motionScale() == 0f) { endSplash(cover); return; }
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(SPLASH_IN_MS).setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> cover.animate().alpha(0f).setStartDelay(SPLASH_HOLD_MS).setDuration(SPLASH_OUT_MS).withStartAction(() -> {
                    logo.animate().alpha(0f).scaleX(SPLASH_OUT_SCALE).scaleY(SPLASH_OUT_SCALE).setDuration(SPLASH_OUT_MS).start();
                    content.setAlpha(0f);
                    content.setVisibility(View.VISIBLE);
                    content.animate().alpha(1f).setDuration(SPLASH_OUT_MS).start();
                }).withEndAction(() -> endSplash(cover)).start()).start();
    }

    private void endSplash(FrameLayout cover) {
        if (splash != cover) return;
        splash = null;
        cover.animate().cancel();
        cover.getChildAt(0).animate().cancel();
        View content = findViewById(android.R.id.content);
        content.animate().cancel();
        content.setVisibility(View.VISIBLE);
        content.setAlpha(1f);
        if (cover.getParent() instanceof ViewGroup) ((ViewGroup) cover.getParent()).removeView(cover);
        if (resumed && grid != null) grid.enter();
        syncPlayback();
        playShortcut();
    }

    /** Auto-start has no cart animation, but may still have layers to stage. */
    private void launchNow(String id) {
        if (isFinishing() || isDestroyed() || starting) return;
        waitingForLaunchConsent = false;
        starting = true;
        syncPlayback();
        Context app = getApplicationContext();
        new Thread(() -> {
            try {
                Intent intent = prepare(app, id);
                handler.post(() -> open(intent, id, true));
            } catch (Exception e) {
                Log.w(TAG, "Preparing " + id + " to start", e);
                handler.post(() -> { if (!isFinishing() && !isDestroyed()) startFailed(id, e.getMessage(), true); });
            }
        }, "emblem-start").start();
    }

    /**
     * Readies a game to open: a setup or move that was cut short is settled, then its files are checked and its
     * Intent made. This may re-stage mods, so run it on a worker.
     */
    private static Intent prepare(Context c, String id) throws Exception {
        GameImport.recoverBeforeLaunch(c, id);
        EmblemGames.setCurrent(c, id);
        return GameLaunch.intent(c, id);
    }

    /** Preparation or the cart timeout can finish after Home. Only launch from the foreground. */
    private void open(Intent game, String id, boolean auto) {
        if (isFinishing() || isDestroyed()) return;
        if (!resumed) { pendingOpen = () -> open(game, id, auto); return; }
        try { GameLaunch.start(this, game); }
        catch (RuntimeException e) { Log.w(TAG, "Starting " + id, e); startFailed(id, e.getMessage(), auto); return; }
        // the art goes in onDestroy, once the fade to the game is over: let go of it here and the fade starts from a
        // bare navy window
        finish();
    }

    /** A start that didn't happen: the cart, the panes and the grid are back. */
    private void comeBack() {
        if (grid != null) grid.unseat();
        if (showcase != null) showcase.comeBack();
    }

    /** A failed auto-start goes to the picker, where Play can open the game's setup page. */
    private void startFailed(String id, String reason, boolean auto) {
        if (isFinishing() || isDestroyed()) return;
        if (!resumed && !auto) { pendingOpen = () -> startFailed(id, reason, false); return; }
        starting = false;
        syncPlayback();
        comeBack();
        boolean cardOut = GameStorage.place(this, id) == GameStorage.Place.CARD_MISSING;
        if (!cardOut) EmblemGames.setLaunchFailed(this, id, true);
        if (cardOut || auto) {
            loadGames();
            game = Math.max(0, ids.indexOf(id));
            if (resumed) {
                loadArt();
                if (!placeList()) { fillGrid(); showGame(); }
                if (grid != null && splash == null) grid.enter();
            }
            showStartNote(cardOut ? GameStorage.CARD_OUT : reason == null ? "The game couldn't start." : reason);
            return;
        }
        if (reason != null) android.widget.Toast.makeText(this, reason, android.widget.Toast.LENGTH_LONG).show();
        openPage(id);
    }

    /** On the auto-start path the picker may not have a window until it resumes. */
    private void showStartNote(String text) {
        if (resumed) showNote(text);
        else pendingStartNote = text;
    }

    // --- the game's process -----------------------------------------------------------------------

    /** A title's name, or its ID where EmblemDS has no entry for it. */
    private static String name(String id) { EmblemGames.Entry e = EmblemGames.entry(id); return e != null ? e.name : id; }

    /**
     * The game open in the game's process, or null: the title whose save lock that process holds (Game takes it before
     * the game opens a save and keeps it until the game closes). Asked of the system and the lock, not a preference:
     * a preference the other process writes can be stale here. A game still starting has no lock yet and counts as none.
     */
    static String runningGame(Context c) {
        if (processId(c) == -1) return null;
        for (String id : EmblemGames.installed(c)) {
            try { if (SaveArchive.heldElsewhere(c.getFilesDir(), id)) return id; }
            // a lock that can't be checked: the launch that follows reports it (GameImport.recoverBeforeLaunch, Game)
            catch (java.io.IOException e) { Log.w(TAG, "Checking whether " + id + " is running", e); }
        }
        return null;
    }

    /** The game process's ID, or -1 when it isn't running. */
    static int processId(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> processes = am == null ? null : am.getRunningAppProcesses();
        if (processes == null) return -1;
        String name = c.getPackageName() + ":game";
        for (ActivityManager.RunningAppProcessInfo p : processes) if (name.equals(p.processName)) return p.pid;
        return -1;
    }

    /**
     * Ends the game's process unless it is running this very game (then the game just comes back to the front), so
     * that another game starts in a fresh process with nothing of the last one's code loaded. Blocking (up to
     * END_TIMEOUT_MS): a worker thread. The callers warned about unsaved progress where a game was open.
     * Returns whether the game starts anew (the caller then adds GameLaunch.FRESH_TASK).
     */
    static boolean endOtherGame(Context c, String id) throws java.io.IOException {
        GameLaunch.checkCode(c, id);
        if (processId(c) == -1) return true;
        String running = runningGame(c);
        if (id.equals(running)) return false;
        Log.i(TAG, "Ending the game's process (" + (running != null ? running : "no game open") + ") to start " + id);
        endGame(c);
        return true;
    }

    static final long END_TIMEOUT_MS = 5000;
    /** The game process endGame ended last: files/ended_pid holds its process ID. */
    private static final String ENDED_PID = "ended_pid";

    /** The process ID of the game process endGame ended last, or -1. */
    static int endedPid(Context c) {
        try {
            return Integer.parseInt(new String(java.nio.file.Files.readAllBytes(new java.io.File(c.getFilesDir(), ENDED_PID).toPath()),
                    java.nio.charset.StandardCharsets.US_ASCII).trim());
        } catch (java.nio.file.NoSuchFileException e) {
            return -1;
        } catch (java.io.IOException | NumberFormatException e) {
            Log.w(TAG, "Reading " + ENDED_PID, e);
            return -1;
        }
    }

    /**
     * Ends the game's process, whichever game it runs, and returns once it is gone. Blocking (up to END_TIMEOUT_MS): a
     * worker thread. Throws when it is still there then: what was to follow (a launch, a move) must not.
     */
    static void endGame(Context c) throws java.io.IOException {
        int pid = processId(c);
        if (pid == -1) return;
        String ended = runningGame(c);
        // recorded first, so the exit Android records for it is known as this app's own (LogExporter, FlightLog); if
        // it can't be, that exit is only reported as a kill
        try { java.nio.file.Files.write(new java.io.File(c.getFilesDir(), ENDED_PID).toPath(), Integer.toString(pid).getBytes(java.nio.charset.StandardCharsets.US_ASCII)); }
        catch (java.io.IOException e) { Log.w(TAG, "Recording the ended game process " + pid, e); }
        android.os.Process.killProcess(pid);
        long deadline = android.os.SystemClock.uptimeMillis() + END_TIMEOUT_MS;
        // Android has no wait for another process's end: look until the system no longer lists it
        while (processId(c) == pid) {
            if (android.os.SystemClock.uptimeMillis() >= deadline)
                throw new java.io.IOException("The open game didn't close (process " + pid + " still running after " + END_TIMEOUT_MS / 1000
                        + " s). Close 3comp from the recent apps, then try again.");
            try { Thread.sleep(50); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new java.io.IOException("Stopped waiting for the open game to close.", e); }
        }
        // ended on purpose: a start cut short here is not a failed one (once the process is gone and can't mark it again)
        if (ended != null) EmblemGames.setLaunchAttempt(c, ended, false);
    }

    /**
     * The second screen: the top view (the main display is the bottom one), or the grid (the main display is the top
     * one). Touchable, never focused: the D-pad and A go to the picker's window.
     */
    private final class SecondScreen extends Presentation {
        /** Whether it shows the top view (else the grid). */
        final boolean top;

        SecondScreen(Context context, Display display, boolean top) { super(context, display); this.top = top; }

        @Override
        protected void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            Window window = getWindow();
            if (window != null) window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
            View content = top ? topScreen(getContext()) : gridScreen(getContext());
            setContentView(withWallpaper(content));
            fullscreen(window, content);
        }
    }
}
