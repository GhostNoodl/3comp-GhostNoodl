package io.github.zakuro.android;

import android.app.NativeActivity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.KeyEvent;
import android.content.DialogInterface;

/** Lifecycle and controller events remain owned by NativeActivity and the runtime. */
public final class Game extends NativeActivity {
    // Register bridge exports with ART as well as NativeActivity's native loader.
    static { System.loadLibrary("zakuro_android"); }
    // Shared with bridge.rs.
    static final int PAUSE=0, SAVE=1, LOAD=2, RESTART=3, RECALIBRATE=4, SWAP=5, RESUME=6, EXIT=7, RECALL=8, LOAD_ANYWAY=9, LAYOUT=10, FAST_FORWARD=11;
    /** LAYOUT's layouts, in bridge.rs's LAYOUTS order (the GameSettings "layout" values). */
    private static final java.util.List<String> NATIVE_LAYOUTS = java.util.Arrays.asList("stacked", "side_by_side", "top_only", "bottom_only", "large_top", "one_screen");
    private native void nativeCommand(int command);
    private native int nativeFrameTimes(int[] out);
    private native int nativeRecallTurns(int[] out);
    /** Recall Fate (Fire Emblem Awakening): the turns whose player phase can be gone back to, newest first */
    int[] recallTurns() { if (!Exalt.is(this)) return new int[0]; int[] out=new int[16]; int n=Math.min(nativeRecallTurns(out), out.length); return java.util.Arrays.copyOf(out, n); }
    void command(int command) { if ((command & 15) == RECALL && !Exalt.is(this)) return; nativeCommand(command); }
    Palette palette() { return palette; }
    // ExaltDS: the sidebar replaces the pause grid, and a performance monitor sits in the top-left corner
    private boolean exalt;
    private Sidebar sidebar;
    private PerfOverlay perf;
    /** the performance monitor inside the bottom screen's device HUD bar, shown in place of {@link #perf} while that bar is */
    private PerfOverlay dockedPerf;
    private int perfLevel;
    void setPerfLevel(int level) { perfLevel = level; placePerf(); }
    /** One performance monitor at a time: in the device HUD bar while the bottom screen shows it, else the top-left corner. */
    private void placePerf() {
        boolean inBar = dockedPerf != null && secondDisplay != null && hudBar != null && hudBar.getVisibility() == android.view.View.VISIBLE;
        setPerfLevel(perf, inBar ? 0 : perfLevel);
        setPerfLevel(dockedPerf, inBar ? perfLevel : 0);
    }
    private static void setPerfLevel(PerfOverlay overlay, int level) { if (overlay != null && overlay.level() != level) overlay.setLevel(level); }
    /** ExaltDS's sidebar switch for the device HUD: shown or hidden from the next tick. */
    void setDeviceHud(boolean on) { if (settings != null) settings.values.put("device_hud", on); }
    /** The sidebar's Fast Forward choices, from now on: the top level (2 or 3) in the argument's low 2 bits, 4 for hold (bridge.rs decode). */
    void setFastForward(int max, boolean hold) {
        // this copy is saved again by the layout button, so it has to carry the sidebar's choice
        if (settings != null) { settings.values.put("fast_forward_max", max); settings.values.put("fast_forward_mode", hold ? "hold" : "toggle"); }
        nativeCommand(FAST_FORWARD | ((max | (hold ? 4 : 0)) << 4));
    }
    /** The fast-forward level in the top right corner while it is above 1. */
    private android.widget.TextView fastForward;
    public void updateFastForward(int level) { runOnUiThread(() -> {
        if (fastForward == null) return;
        fastForward.setText("» " + level + "×");
        fastForward.setVisibility(level > 1 ? android.view.View.VISIBLE : android.view.View.GONE);
    }); }
    /** ExaltDS's device HUD on the bottom screen of the second display (the latest one made; see the clock tick). */
    private HudBar hudBar;
    private int batteryLevel = -1;
    private boolean batteryCharging;
    private ExaltTelemetry telemetry;
    /** ExaltDS's opt-in diagnostics, started or stopped when the player changes the switch. */
    void telemetry(boolean on) {
        if (!Exalt.is(this)) return;
        if (on) { if (telemetry == null) telemetry = new ExaltTelemetry(this, this::nativeFrameTimes); telemetry.start(); }
        else if (telemetry != null) telemetry.stop();
    }
    @Override protected void onPause() {
        super.onPause();
        if (telemetry != null) telemetry.pause();
        if (exalt) FlightLog.note("pause");
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (exalt) FlightLog.note("trim memory level " + level);
    }
    /** The flight log notes the device's thermal status, which throttling follows (registered in onCreate). */
    private android.os.PowerManager.OnThermalStatusChangedListener thermalListener;
    /**
     * The flight log (FlightLog): this session's header lines, then the ring takes the runtime's lines from the start.
     * Before super.onCreate, which starts the runtime.
     */
    private void startFlightLog() {
        android.content.Intent intent = getIntent();
        String id = intent.getStringExtra("game_id");
        if (id == null) return;
        StringBuilder header = new StringBuilder();
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            header.append("app ").append(Glass.APP_NAME).append(' ').append(info.versionName).append(" (").append(info.getLongVersionCode()).append(")\n");
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            header.append("app ").append(Glass.APP_NAME).append(" (version unreadable: ").append(e.getMessage()).append(")\n");
        }
        header.append("device ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
                .append(", SoC ").append(Diagnostics.soc())
                .append(", Android ").append(android.os.Build.VERSION.RELEASE).append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n")
                .append("build ").append(android.os.Build.FINGERPRINT).append('\n')
                .append("game ").append(id).append(' ').append(EmblemGames.entry(id) != null ? EmblemGames.entry(id).name : intent.getStringExtra("game_name")).append('\n')
                .append("launch resolution ").append(intent.getIntExtra("resolution", 0)).append("x, texture packs ").append(intent.getBooleanExtra("texture_packs", false))
                .append(", driver ").append(intent.getStringExtra("driver_name") != null ? intent.getStringExtra("driver_name") : "system").append('\n')
                .append("advanced ").append(intent.getStringExtra("advanced")).append('\n')
                .append("mods");
        java.util.List<Exalt.Layer> mods = Exalt.list(this, id);
        if (mods.isEmpty()) header.append(" none");
        for (Exalt.Layer layer : mods) header.append(' ').append(layer.name).append(layer.on ? " (on)" : " (off)").append(',');
        header.append('\n');
        // no display names: a wireless display's is its owner's name for it, and these logs are meant to be shared
        for (android.view.Display display : getSystemService(android.hardware.display.DisplayManager.class).getDisplays()) {
            android.view.Display.Mode mode = display.getMode();
            header.append("display ").append(display.getDisplayId()).append(' ').append(mode.getPhysicalWidth())
                    .append('x').append(mode.getPhysicalHeight()).append(" at ").append(mode.getRefreshRate()).append(" Hz\n");
        }
        FlightLog.start(this, id, header.toString());
        thermalListener = status -> FlightLog.note("thermal status " + status);
        getSystemService(android.os.PowerManager.class).addThermalStatusListener(getMainExecutor(), thermalListener);
    }
    @Override protected void onActivityResult(int request, int result, android.content.Intent data) {
        super.onActivityResult(request, result, data);
        if (sidebar != null) sidebar.result(request, result, data);
    }
    /** Starts the game again from its saved settings (the sidebar's Apply and restart). */
    void relaunch() {
        String id=getIntent().getStringExtra("game_id");
        android.content.Intent next=new android.content.Intent(getIntent());
        try { GameSettings.load(this,id).apply(next,GameImport.active(this,id)); pendingRestart=next; finish(); }
        catch(Exception e) { showNativeMessage(e.getMessage()); nativeCommand(RESUME); }
    }
    /**
     * EmblemDS: what opens once the game has closed: this game's page (ExaltHome: set it up again, saves) or the game
     * picker (GamePicker: switch or add a game). Null: nothing.
     */
    private android.content.Intent pendingHome;
    void confirmHome() {
        confirmHome("Set up the game again?", "The game closes and the setup screen opens. Unsaved progress is lost; in-game saves, save states, mods and textures are kept.");
    }
    /** Closes the game for its start screen, after asking: title and message say why. */
    void confirmHome(String title, String message) {
        String id = getIntent().getStringExtra("game_id");
        confirmLeave(title, message,
                new android.content.Intent(getApplicationContext(), ExaltHome.class).putExtra("home", true).putExtra(ExaltHome.EXTRA_GAME, id));
    }
    /** Closes the game for the game picker, after warning that unsaved progress is lost. */
    void confirmPicker() {
        confirmLeave("Switch or add a game?", "The game closes and the game picker opens. Unsaved progress will be lost; in-game saves, save states, mods and textures are kept.",
                new android.content.Intent(getApplicationContext(), GamePicker.class).putExtra(GamePicker.EXTRA_CHOOSE, true));
    }
    private void confirmLeave(String title, String message, android.content.Intent next) {
        confirm(new AlertDialog.Builder(this,palette.dialogTheme()).setTitle(title).setMessage(message)
                .setPositiveButton("Continue",(d,w) -> { pendingHome=next; finish(); }).setNegativeButton("Cancel",null)
                .setOnDismissListener(d -> { if (pendingHome == null) nativeCommand(RESUME); }));
    }
    void confirmQuit() {
        confirm(new AlertDialog.Builder(this,palette.dialogTheme()).setTitle("Quit 3comp?").setMessage("Unsaved progress is lost. In-game saves and save states are kept.")
                .setPositiveButton("Quit",(d,w) -> { nativeCommand(EXIT); finishAndRemoveTask(); }).setNegativeButton("Cancel",null)
                .setOnDismissListener(d -> nativeCommand(RESUME)));
    }
    /**
     * When the last edge swipe on the bottom screen was. Where the system has a back gesture there, it also sends Back for
     * the same swipe (to the game, while the game's screen has the keys): that Back is the same request and is ignored.
     */
    private long edgeSwiped = -SWIPE_BACK_MS;
    private static final long SWIPE_BACK_MS = 1000;
    private boolean backOfSwipe() { return android.os.SystemClock.uptimeMillis() - edgeSwiped < SWIPE_BACK_MS; }
    /** A swipe in from an edge of the bottom screen (Game's or the menu's): opens or closes the menu. */
    void edgeSwipe() { edgeSwiped = android.os.SystemClock.uptimeMillis(); toggleMenu(); }
    private void menu() { if (!backOfSwipe()) toggleMenu(); }
    private void toggleMenu() { if (touchEditor != null) return; if (exalt && sidebar != null) { if (sidebar.isOpen()) sidebar.swipedAway(); else if (!menuOpen && errorDialog==null) sidebar.open(); } else pauseMenu(); }
    private native void nativeButton(int keyCode, boolean pressed);
    private native void nativeStick(int stick, float x, float y);
    private native void nativeTouch(int mask, float x, float y);
    private native void nativeSecondSurface(android.view.Surface surface, int generation);
    private native void nativeSecondTouch(boolean pressed, float x, float y, int width, int height);
    private native void nativeKeyboard(String text, int button);
    private android.hardware.display.DisplayManager displays;
    private android.app.Presentation secondDisplay;
    /**
     * The bottom screen's display after a failure (a lost Vulkan surface on a custom driver can be transient): the
     * Presentation is made again a few times, further apart each time, while the game is on screen. A failure streak
     * ends with a new foreground session (onStart) or when displays are added, removed or the failed one changes state;
     * its message shows once. Each Presentation's surface has a generation, which native passes back with its failure,
     * so a late failure of a replaced surface can't close the new one. Apart from Game (no native library) so the
     * host's tests can check it. UI thread only.
     */
    static final class SecondDisplayRetry {
        static final int RETRIES = 5;
        static final long FIRST_DELAY_MS = 1000, MAX_DELAY_MS = 16000;
        private int generation, failures;
        private boolean told;
        /** A new Presentation: its surface's generation. */
        int next() { return ++generation; }
        /** Whether a failure is of a surface since replaced: then it is ignored. */
        boolean stale(int failed) { return failed != generation; }
        /** Counts a failure: the delay before trying again, or -1 once the streak has had its tries. */
        long failed() { failures++; return failures > RETRIES ? -1 : Math.min(MAX_DELAY_MS, FIRST_DELAY_MS << (failures - 1)); }
        /** Whether to tell the player: the first failure of a streak. */
        boolean tell() { boolean first = !told; told = true; return first; }
        boolean givenUp() { return failures > RETRIES; }
        void reset() { failures = 0; told = false; }
    }
    private final SecondDisplayRetry secondRetry = new SecondDisplayRetry();
    /** the display the latest Presentation went to, and the state the failed one was in (a change ends the streak) */
    private int secondTarget = -1, failedDisplay = -1, failedDisplayState;
    /** the generation of the surface native was given last: only its own end clears native's window */
    private int secondSurfaceGeneration;
    private boolean secondRetryPending;
    private final Runnable retrySecondDisplay = () -> { secondRetryPending = false; updateSecondDisplay(); };
    /** JNI signature (ILjava/lang/String;)V: native gave up on surface generation; reason is for the player. */
    public void closeSecondDisplay(int generation, String reason) { runOnUiThread(() -> secondDisplayFailed(generation, reason)); }
    private void secondDisplayFailed(int generation, String reason) {
        if (secondRetry.stale(generation)) { android.util.Log.i("Zakuro", "Ignored a failure of replaced second-display surface " + generation + ": " + reason); return; }
        dismissSecondDisplay();
        failedDisplay = secondTarget;
        android.view.Display failed = displays == null ? null : displays.getDisplay(failedDisplay);
        failedDisplayState = failed == null ? android.view.Display.STATE_UNKNOWN : failed.getState();
        long delay = secondRetry.failed();
        android.util.Log.w("Zakuro", "Second display " + failedDisplay + " closed after a failure (" + reason + "); "
                + (delay < 0 ? "not tried again until the game is on screen again or a display changes" : "trying again in " + delay + " ms"));
        if (secondRetry.tell()) showNativeMessage(reason);
        if (delay >= 0 && visible) { secondRetryPending = true; hud.postDelayed(retrySecondDisplay, delay); }
    }
    /** A new failure streak: what failed before is tried again now. */
    private void resetSecondDisplay() {
        secondRetry.reset();
        hud.removeCallbacks(retrySecondDisplay); secondRetryPending = false;
    }
    private final android.hardware.display.DisplayManager.DisplayListener displayListener = new android.hardware.display.DisplayManager.DisplayListener() {
        public void onDisplayAdded(int id) { if (exalt) FlightLog.note("display added " + id); resetSecondDisplay(); updateSecondDisplay(); }
        public void onDisplayRemoved(int id) { if (exalt) FlightLog.note("display removed " + id); resetSecondDisplay(); updateSecondDisplay(); }
        // changes come often (and from showing the bottom screen itself): only the failed display's state ends a streak
        public void onDisplayChanged(int id) {
            android.view.Display changed = displays.getDisplay(id);
            if (id == failedDisplay && changed != null && changed.getState() != failedDisplayState) resetSecondDisplay();
            updateSecondDisplay();
        }
    };
    /** True from onStart to onStop: the bottom screen only exists while the game is on screen, so Home frees that display. */
    private boolean visible;
    @Override protected void onStart() {
        super.onStart();
        visible = true;
        if (stats != null) hud.post(clock);
        resetSecondDisplay();
        updateSecondDisplay();
    }
    @Override protected void onStop() {
        visible = false;
        hud.removeCallbacks(clock);
        if (exalt) FlightLog.note("stop");
        if (exalt && getIntent().getStringExtra("game_id") != null) FlightLog.saveRunning(this, getIntent().getStringExtra("game_id"));
        hud.removeCallbacks(retrySecondDisplay); secondRetryPending = false;
        dismissSecondDisplay();
        super.onStop();
    }
    /** The display the bottom screen is shown on, or null when there is only one screen. */
    android.view.Display bottomDisplay() { return secondDisplay == null ? null : secondDisplay.getDisplay(); }
    private void dismissSecondDisplay() {
        if (secondDisplay != null) secondDisplay.dismiss();
        secondDisplay = null;
        hudBar = null;
        dockedPerf = null;
    }
    private void updateSecondDisplay() {
        if (displays == null || settings == null || isFinishing() || isDestroyed() || !visible) return;
        // Settings are read at launch and every change from the pause menu restarts the game, so this only matters
        // if a setting ever turns live; the presentation must still go with the switch.
        if (!settings.flag("dual_display")) { dismissSecondDisplay(); return; }
        android.view.Display[] available = displays.getDisplays(android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        int own=getDisplay()==null ? android.view.Display.DEFAULT_DISPLAY : getDisplay().getDisplayId();
        android.view.Display target=null;
        for(android.view.Display candidate:available) if(candidate.getDisplayId()!=own && candidate.isValid()) { target=candidate; break; }
        if(target==null) for(android.view.Display candidate:displays.getDisplays())
            if(candidate.getDisplayId()!=own && candidate.isValid()) { target=candidate; break; }
        if (secondDisplay != null && secondDisplay.isShowing() && target != null && secondDisplay.getDisplay().getDisplayId() == target.getDisplayId() && target.isValid()) return;
        dismissSecondDisplay();
        if (target == null || !target.isValid()) { android.util.Log.i("Zakuro", "No second display for the bottom screen"); return; }
        if (secondRetryPending || secondRetry.givenUp()) { android.util.Log.i("Zakuro", "Second display " + target.getDisplayId() + " failed; " + (secondRetryPending ? "tried again shortly" : "not tried again for now")); return; }
        android.util.Log.i("Zakuro", "Bottom screen goes to display " + target.getDisplayId());
        android.app.Presentation presentation = new android.app.Presentation(this,target);
        // its theme's white would flash before the game's first picture
        presentation.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK));
        int generation = secondRetry.next();
        secondTarget = target.getDisplayId();
        android.view.SurfaceView surface = new android.view.SurfaceView(presentation.getContext());
        surface.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
            public void surfaceCreated(android.view.SurfaceHolder holder) { secondSurfaceGeneration = generation; nativeSecondSurface(holder.getSurface(), generation); }
            public void surfaceChanged(android.view.SurfaceHolder holder,int format,int width,int height) { secondSurfaceGeneration = generation; nativeSecondSurface(holder.getSurface(), generation); }
            // a replaced Presentation's surface ending late must not take the new one's away
            public void surfaceDestroyed(android.view.SurfaceHolder holder) { if (generation == secondSurfaceGeneration) nativeSecondSurface(null, generation); }
        });
        // the bottom screen has no system back gesture of its own: a swipe in from either edge opens the menu
        EdgeSwipe back = new EdgeSwipe(surface.getResources().getDisplayMetrics().density, () -> runOnUiThread(this::edgeSwipe));
        surface.setOnTouchListener((v,event) -> {
            // before the focus check: touching the bottom screen can leave the top screen's window without focus
            if (back.onTouch(event, v.getWidth())) return true;
            if (!hasWindowFocus()) return true;
            int action=event.getActionMasked();
            boolean pressed=action != android.view.MotionEvent.ACTION_UP && action != android.view.MotionEvent.ACTION_CANCEL;
            nativeSecondTouch(pressed,event.getX(),event.getY(),v.getWidth(),v.getHeight());
            return true;
        });
        if (exalt) {
            // the device HUD over the space the bottom screen leaves free at the top (the picture is docked to the
            // bottom: geometry.rs), or along the bottom edge where the screen is 4:3 or the picture fills it
            android.widget.FrameLayout screen = new android.widget.FrameLayout(presentation.getContext());
            screen.addView(surface, new android.widget.FrameLayout.LayoutParams(-1, -1));
            HudBar bar = new HudBar(presentation.getContext());
            bar.setVisibility(android.view.View.GONE);
            screen.addView(bar, new android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM));
            PerfOverlay barPerf = new PerfOverlay(presentation.getContext(), this::nativeFrameTimes);
            screen.addView(barPerf, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM | android.view.Gravity.START));
            screen.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int width = r - l, height = b - t, free = settings.flag("external_stretch") ? 0 : height - width * 3 / 4;
                float barPx = bar.baseHeight();
                boolean room = free >= barPx;
                // where the screen leaves room above the picture (the AYN Thor), the bar is a little larger, up to 1.4×
                bar.setScale(room ? Math.min(1.4f, free / barPx) : 1f);
                android.widget.FrameLayout.LayoutParams params = (android.widget.FrameLayout.LayoutParams) bar.getLayoutParams();
                int gravity = room ? android.view.Gravity.TOP : android.view.Gravity.BOTTOM;
                if (params.gravity != gravity) { params.gravity = gravity; bar.post(() -> bar.setLayoutParams(params)); }
                // the performance monitor follows the bar and spans the room between its time and its icons
                barPerf.post(() -> {
                    int left = Math.round(bar.leftSide());
                    barPerf.dock(bar.scale(), width - left - Math.round(bar.rightSide()), bar.barHeight());
                    android.widget.FrameLayout.LayoutParams perfParams = (android.widget.FrameLayout.LayoutParams) barPerf.getLayoutParams();
                    if (perfParams.gravity != (gravity | android.view.Gravity.START) || perfParams.leftMargin != left) {
                        perfParams.gravity = gravity | android.view.Gravity.START; perfParams.leftMargin = left;
                        barPerf.setLayoutParams(perfParams);
                    }
                });
            });
            hudBar = bar;
            dockedPerf = barPerf;
            presentation.setContentView(screen);
        } else presentation.setContentView(surface);
        presentation.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        presentation.setOnDismissListener(d -> {
            if (secondDisplay != presentation) return;
            dismissSecondDisplay();
            updateSecondDisplay();
        });
        try { presentation.show(); secondDisplay=presentation; }
        catch (WindowManager.InvalidDisplayException e) {
            android.util.Log.w("Zakuro", "Second display " + target.getDisplayId() + " refused the bottom screen", e);
            presentation.dismiss(); secondDisplayFailed(generation, "The second display refused the bottom screen. Using the main display.");
        }
    }
    private android.content.Intent pendingRestart;
    private int touchMask;
    private android.hardware.input.InputManager inputManager;
    private String batteryText = "";
    private float batteryVolts;
    private boolean currentInMicroamps, hudWarned;
    /** the power the battery gives or takes now, or "" where the device doesn't say. */
    private String batteryPower() {
        android.os.BatteryManager manager=(android.os.BatteryManager)getSystemService(BATTERY_SERVICE);
        int micro=manager==null ? Integer.MIN_VALUE : manager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        if(micro==Integer.MIN_VALUE || micro==0 || batteryVolts<=0) return "";
        // ponytail: the unit is learned from the first reading of 20000 or more (that is µA; no phone draws 20 A),
        // and below that a reading could be µA or mA, so it shows no watts. A device that reports mA and never
        // reaches 20000 never shows watts; ask the device for its unit if one turns up that matters.
        if(Math.abs(micro)>=20000) currentInMicroamps=true;
        if(!currentInMicroamps) return "";
        return String.format(java.util.Locale.ROOT," %.1f W",Math.abs(micro)/1e6f*batteryVolts);
    }
    /** HUD windows of their own: NativeActivity takes this window's surface, so views added to it never draw. */
    private final java.util.List<android.view.View> panels = new java.util.ArrayList<>();
    private void panel(android.view.View view, int gravity, boolean touchable) { panel(view, gravity, touchable, -2, -2, dp(8), dp(8)); }
    private void panel(android.view.View view, int gravity, boolean touchable, int width, int height, int x, int y) {
        getWindow().getDecorView().post(() -> {
            if (isFinishing() || isDestroyed() || view instanceof TouchEditor && view != touchEditor) return;
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    // split touch: a finger on one window (the Circle Pad) leaves the next finger to another (A, or the game)
                    | (touchable ? WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_SPLIT_TOUCH : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
                android.graphics.PixelFormat.TRANSLUCENT);
            params.gravity = gravity; params.x = x; params.y = y;
            params.token = getWindow().getDecorView().getWindowToken();
            try { getWindowManager().addView(view, params); panels.add(view); }
            catch (RuntimeException e) {
                android.util.Log.w("Zakuro", "Could not show a HUD window", e);
                if (view == touchEditor) touchEditor.cancel();
                if (!hudWarned) { hudWarned = true; showNativeMessage("This device refused the on-screen controls and info. They will not be shown."); }
            }
            if (touchParts.contains(view)) updateTouchVisibility();
        });
    }
    private boolean touchShown = true;
    private boolean batteryRegistered;
    private final android.content.BroadcastReceiver batteryReceiver = new android.content.BroadcastReceiver() {
        public void onReceive(android.content.Context context, android.content.Intent battery) {
            int level=battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL,-1), scale=battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE,-1);
            int status=battery.getIntExtra(android.os.BatteryManager.EXTRA_STATUS,-1), tenths=battery.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
            batteryVolts=battery.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE,0)/1000f;
            batteryLevel=level>=0 && scale>0 ? Math.round(level*100f/scale) : -1;
            batteryCharging=status==android.os.BatteryManager.BATTERY_STATUS_CHARGING || status==android.os.BatteryManager.BATTERY_STATUS_FULL;
            batteryText=level>=0 && scale>0 ? Math.round(level*100f/scale)+"%" + ((status==android.os.BatteryManager.BATTERY_STATUS_CHARGING || status==android.os.BatteryManager.BATTERY_STATUS_FULL) ? " charging" : "")
                + (tenths!=Integer.MIN_VALUE ? String.format(java.util.Locale.ROOT," %.1f°C",tenths/10f) : "") : "";
        }
    };
    private final android.hardware.input.InputManager.InputDeviceListener inputListener = new android.hardware.input.InputManager.InputDeviceListener() {
        public void onInputDeviceAdded(int id) { updateTouchVisibility(); }
        public void onInputDeviceRemoved(int id) { updateTouchVisibility(); }
        public void onInputDeviceChanged(int id) { updateTouchVisibility(); }
    };
    private void updateTouchVisibility() {
        if(touchParts.isEmpty() || settings==null) return;
        boolean gamepad=false;
        if(inputManager!=null) for(int id:inputManager.getInputDeviceIds()) {
            android.view.InputDevice device=inputManager.getInputDevice(id);
            if(device!=null && !device.isVirtual() && (device.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) || device.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK))) { gamepad=true; break; }
        }
        boolean visible=touchEditor == null && !(settings.flag("touch_auto_hide") && gamepad);
        if(!visible && touchShown) releaseTouchControls();
        touchShown=visible;
        for(TouchControls.PartView view:touchParts) {
            boolean shown=visible && partShown(view.part);
            view.setVisibility(shown ? android.view.View.VISIBLE : android.view.View.GONE);
            if(!(view.getLayoutParams() instanceof WindowManager.LayoutParams) || !view.isAttachedToWindow()) continue;
            WindowManager.LayoutParams params=(WindowManager.LayoutParams)view.getLayoutParams();
            int before=params.flags;
            params.flags=shown ? params.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : params.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            if(params.flags!=before) getWindowManager().updateViewLayout(view,params);
        }
    }
    private AlertDialog pauseDialog;
    private Palette palette;
    private boolean menuOpen;
    private android.widget.TextView stats;
    private final android.os.Handler hud = new android.os.Handler(android.os.Looper.getMainLooper());
    private String nativeStats = "";
    private GameSettings settings;
    private final Runnable clock = new Runnable() {
        public void run() {
            if (stats != null && settings != null) {
                String now = android.text.format.DateFormat.getTimeFormat(Game.this).format(new java.util.Date());
                String text;
                if (exalt) {
                    // ExaltDS: the device HUD, in its bar on the bottom screen, or here (top right) on one screen
                    boolean on = settings.flag("device_hud");
                    HudBar bar = secondDisplay != null ? hudBar : null; // the bar of the bottom screen that is shown
                    if (bar != null) {
                        bar.setVisibility(on ? android.view.View.VISIBLE : android.view.View.GONE);
                        if (on) bar.update(now, batteryLevel, batteryCharging);
                    }
                    placePerf();
                    text = on && bar == null ? now + (batteryLevel >= 0 ? "  " + batteryLevel + "%" + (batteryCharging ? "+" : "") : "") : "";
                } else {
                    text = settings.flag("show_clock") ? now : "";
                    if (settings.flag("show_battery")) text += "  " + batteryText + batteryPower();
                }
                if ((settings.flag("show_fps") || settings.flag("warm_before_start")) && !nativeStats.isEmpty()) text += "\n" + nativeStats;
                stats.setText(text.trim());
                stats.setVisibility(text.trim().isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
            }
            hud.postDelayed(this, 1000);
        }
    };
    public void updateNativeStats(String text) { runOnUiThread(() -> nativeStats = text == null ? "" : text); }
    /** The game's software keyboard: buttons one per line, left to right, the last confirms. */
    public void showKeyboard(String hint, String text, int maxLength, String buttons, boolean refused) { runOnUiThread(() -> {
        if (isFinishing() || isDestroyed()) return;
        android.widget.EditText edit = new android.widget.EditText(this);
        edit.setSingleLine(); edit.setText(text); edit.setSelection(edit.length());
        if (maxLength > 0) edit.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(maxLength)});
        String[] labels = buttons.isEmpty() ? new String[]{"OK"} : buttons.split("\n", -1);
        int last = labels.length - 1;
        AlertDialog.Builder builder = new AlertDialog.Builder(this, palette.dialogTheme()).setCancelable(false).setView(edit)
                .setTitle(hint.isEmpty() ? "Enter text" : hint).setMessage(refused ? "That text isn't accepted. Try again." : null)
                .setPositiveButton(labels[last].isEmpty() ? "OK" : labels[last], (d, w) -> nativeKeyboard(edit.getText().toString(), last));
        // ponytail: a middle button (three-button keyboards) shows as neutral, Android has no fourth slot
        if (last >= 1) builder.setNegativeButton(labels[0], (d, w) -> nativeKeyboard(edit.getText().toString(), 0));
        if (last >= 2) builder.setNeutralButton(labels[1], (d, w) -> nativeKeyboard(edit.getText().toString(), 1));
        AlertDialog dialog = builder.create();
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        edit.requestFocus();
    }); }
    public void showNativeMessage(String text) { runOnUiThread(() -> android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()); }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private void overlays() {
        String id = getIntent().getStringExtra("game_id");
        if (id == null) return;
        settings = GameSettings.load(this, id);
        String orientation=(String)settings.values.get("orientation");
        setRequestedOrientation(orientation.equals("portrait") ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : orientation.equals("auto") ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        if(settings.flag("show_battery") || exalt) {
            registerReceiver(batteryReceiver,new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)); batteryRegistered=true;
        }
        android.widget.Button menu = new android.widget.Button(this); menu.setText("Pause");
        menu.setContentDescription("Open game pause menu"); menu.setOnClickListener(v -> pauseMenu());
        if (settings.flag("show_pause_button")) panel(menu, android.view.Gravity.TOP | android.view.Gravity.END, true);
        stats = new android.widget.TextView(this); stats.setTextColor(0xffffffff); stats.setBackgroundColor(0x99000000); stats.setTextSize(13); stats.setTypeface(android.graphics.Typeface.MONOSPACE);
        stats.setPadding(dp(6), dp(3), dp(6), dp(3)); stats.setVisibility(android.view.View.GONE);
        fastForward = new android.widget.TextView(this); fastForward.setTextColor(0xffffffff); fastForward.setBackgroundColor(0x99000000); fastForward.setTextSize(13);
        fastForward.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); fastForward.setPadding(dp(6), dp(3), dp(6), dp(3)); fastForward.setVisibility(android.view.View.GONE);
        if (exalt) {
            // ExaltDS keeps the top-left corner for its performance monitor, so the stats share the top right with the fast-forward mark, under it
            android.widget.LinearLayout corner = new android.widget.LinearLayout(this); corner.setOrientation(android.widget.LinearLayout.VERTICAL);
            corner.setGravity(android.view.Gravity.END);
            corner.addView(fastForward, new android.widget.LinearLayout.LayoutParams(-2, -2)); corner.addView(stats, new android.widget.LinearLayout.LayoutParams(-2, -2));
            panel(corner, android.view.Gravity.TOP | android.view.Gravity.END, false);
        } else {
            panel(stats, android.view.Gravity.TOP | android.view.Gravity.START, false);
            // under the Pause button when it has the corner
            panel(fastForward, android.view.Gravity.TOP | android.view.Gravity.END, false, -2, -2, dp(8), settings.flag("show_pause_button") ? dp(64) : dp(8));
        }
        if (exalt) {
            sidebar = new Sidebar(this, id);
            perf = new PerfOverlay(this, this::nativeFrameTimes);
            perfLevel = Exalt.perfLevel(this);
            placePerf();
            panel(perf, android.view.Gravity.TOP | android.view.Gravity.START, false, -2, -2, dp(6), dp(6));
            if (Exalt.is(this)) telemetry(ExaltTelemetry.enabled(this));
        }
        if (settings.flag("touch_controls") || settings.flag("touch_screen_button")) addTouchControls();
        inputManager=(android.hardware.input.InputManager)getSystemService(INPUT_SERVICE);
        inputManager.registerInputDeviceListener(inputListener,hud); updateTouchVisibility();
    }
    // --- touch controls (TouchControls) and, on a phone, the layout for each way it is held ---------------------
    /**
     * ExaltDS on one screen (a phone, or a handheld such as the RP6): a layout for each way it is held, and the touch
     * controls' rotate and layout buttons. Whether the game turns with it is the orientation setting's.
     */
    private boolean phone;
    private static final String[] PORTRAIT_LAYOUTS = {"stacked", "top_only", "bottom_only"},
            LANDSCAPE_LAYOUTS = {"large_top", "side_by_side", "top_only", "stacked"};
    /** Sideways, a Gen 6 Pokemon game also has its one-screen layout (EmblemGames.oneScreen). */
    private String[] landscapeLayouts() {
        EmblemGames.Entry entry = EmblemGames.entry(getIntent().getStringExtra("game_id"));
        if (entry == null || !EmblemGames.oneScreen(entry)) return LANDSCAPE_LAYOUTS;
        String[] out = java.util.Arrays.copyOf(LANDSCAPE_LAYOUTS, LANDSCAPE_LAYOUTS.length + 1);
        out[LANDSCAPE_LAYOUTS.length] = "one_screen";
        return out;
    }
    /** the touch controls' windows; hidden ones also stop taking touches, which then reach the game. */
    private final java.util.List<TouchControls.PartView> touchParts = new java.util.ArrayList<>();
    private TouchEditor touchEditor;
    /**
     * On a phone the launch settings get a layout for each way the phone is held, which the native side follows as the
     * window turns (settings.rs phone_layouts). Before super.onCreate: the native thread reads them as it starts.
     */
    private void phoneStart() {
        String id = getIntent().getStringExtra("game_id");
        phone = exalt && id != null && !GameSettings.hasSecondDisplay(this);
        if (!phone) return;
        settings = GameSettings.load(this, id);
        String json = getIntent().getStringExtra("advanced");
        try {
            org.json.JSONObject advanced = new org.json.JSONObject(json == null ? "{}" : json);
            advanced.put("phone_layouts", new org.json.JSONArray().put(phoneLayout(false)).put(phoneLayout(true)));
            getIntent().putExtra("advanced", advanced.toString());
        } catch (org.json.JSONException e) { throw new IllegalStateException("The launch settings of " + id + " are not JSON", e); }
    }
    private boolean upright() { return getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT; }
    /** Upright layouts have no game setting of their own: one for every game, Stacked until one is chosen. */
    private static final String PORTRAIT_LAYOUT_PREF = "phone_layout_portrait";
    /** The layout for a way of holding the phone: sideways the game's own Screen layout setting, upright PORTRAIT_LAYOUT_PREF. */
    private String phoneLayout(boolean upright) {
        if (!upright) return (String) settings.values.get("layout");
        String saved = Exalt.prefs(this).getString(PORTRAIT_LAYOUT_PREF, null);
        return saved != null && NATIVE_LAYOUTS.contains(saved) ? saved : "stacked";
    }
    /** The touch controls' layout button: the next layout for the way the phone is held now, kept for next time. */
    private void nextLayout() {
        boolean upright = upright();
        String[] cycle = upright ? PORTRAIT_LAYOUTS : landscapeLayouts();
        String next = cycle[(java.util.Arrays.asList(cycle).indexOf(phoneLayout(upright)) + 1) % cycle.length];
        if (upright) Exalt.prefs(this).edit().putString(PORTRAIT_LAYOUT_PREF, next).apply();
        else {
            settings.values.put("layout", next);
            try { settings.save(this); } catch (RuntimeException e) { showNativeMessage("The layout was not kept: " + e.getMessage()); }
        }
        nativeCommand(LAYOUT | ((NATIVE_LAYOUTS.indexOf(next) | (upright ? 8 : 0)) << 4));
        updateTouchVisibility();
    }
    /** The touch controls' rotate button: the other way round, held there until the game closes. */
    private void rotate() {
        setRequestedOrientation(upright() ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
    }
    private void addTouchControls() {
        TouchControls.Sink sink = new TouchControls.Sink() {
            public void button(int bit, boolean down) { touchMask = down ? touchMask | bit : touchMask & ~bit; nativeTouch(touchMask, -1, -1); }
            public void stick(int stick, float x, float y) { nativeStick(stick, x, y); }
            public void rotate() { Game.this.rotate(); }
            public void nextLayout() { Game.this.nextLayout(); }
            public void menu() { Game.this.menu(); }
            public void fastForward(boolean down) { nativeButton(TouchControls.FAST_FORWARD_KEY, down); }
            public void touchScreen() { nativeCommand(SWAP); }
        };
        java.util.Map<TouchControls.Part, TouchControls.Place> places = TouchControls.arrangement(this, upright());
        android.graphics.Rect window = getWindowManager().getCurrentWindowMetrics().getBounds();
        for (TouchControls.Part part : TouchControls.Part.values()) {
            // rotating and changing the layout are the phone's (one screen); the Touch screen button has a setting of its own
            if (part == TouchControls.Part.TOOLS && !phone) continue;
            boolean wanted = part == TouchControls.Part.TOUCH_SCREEN ? settings.flag("touch_screen_button") && oneScreenPossible() : settings.flag("touch_controls");
            if (!wanted) continue;
            TouchControls.PartView view = new TouchControls.PartView(this, part, sink, true);
            int[] f = TouchControls.frame(part, places.get(part), window.width(), window.height(), getResources().getDisplayMetrics().density);
            touchParts.add(view);
            panel(view, android.view.Gravity.TOP | android.view.Gravity.LEFT, true, f[2], f[3], f[0], f[1]);
        }
        // after the windows are added (panel posts): the phone may have turned since, with no configuration change left to place them
        getWindow().getDecorView().post(this::placeTouchControls);
    }
    /** The touch controls where the arrangement for the way the phone is held puts them (after a turn or the editor). */
    private void placeTouchControls() {
        java.util.Map<TouchControls.Part, TouchControls.Place> places = TouchControls.arrangement(this, upright());
        android.graphics.Rect window = getWindowManager().getCurrentWindowMetrics().getBounds();
        for (TouchControls.PartView view : touchParts) {
            if (!(view.getLayoutParams() instanceof WindowManager.LayoutParams) || !view.isAttachedToWindow()) continue;
            WindowManager.LayoutParams params = (WindowManager.LayoutParams) view.getLayoutParams();
            int[] f = TouchControls.frame(view.part, places.get(view.part), window.width(), window.height(), getResources().getDisplayMetrics().density);
            params.x = f[0]; params.y = f[1]; params.width = f[2]; params.height = f[3];
            getWindowManager().updateViewLayout(view, params);
        }
    }
    /** Whether the screens can be in the One screen layout: on a phone sideways where the game has it, elsewhere when it is the game's layout. */
    private boolean oneScreenPossible() {
        return phone ? java.util.Arrays.asList(landscapeLayouts()).contains("one_screen") : "one_screen".equals(settings.values.get("layout"));
    }
    /** Whether a group shows in the layout the screens have now: the Touch screen button only in One screen. */
    private boolean partShown(TouchControls.Part part) {
        return part != TouchControls.Part.TOUCH_SCREEN || "one_screen".equals(phone ? phoneLayout(upright()) : settings.values.get("layout"));
    }
    private void releaseTouchControls() {
        for (TouchControls.PartView view : touchParts) view.release();
        touchMask = 0; nativeTouch(0, -1, -1);
    }
    /** Whether the touch controls are on for this game (the sidebar offers the editor then). */
    boolean hasTouchControls() {
        for (TouchControls.PartView view : touchParts) if (partShown(view.part)) return true;
        return false;
    }
    /** The sidebar's Edit touch controls, with the game paused: the editor over it, for the way the phone is held now. */
    void editTouchControls() {
        if (touchEditor != null || !hasTouchControls()) return;
        int requested = getRequestedOrientation();
        // the editor arranges one orientation: the phone does not turn under it
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        // the editor draws its own copies: the live ones under it would show the old places
        java.util.Set<TouchControls.Part> arranged = java.util.EnumSet.noneOf(TouchControls.Part.class);
        for (TouchControls.PartView view : touchParts) if (partShown(view.part)) arranged.add(view.part);
        TouchEditor editor = new TouchEditor(this, upright(), arranged, saved -> {
            android.view.View shown = touchEditor; touchEditor = null;
            if (shown == null) return;
            if (panels.remove(shown)) getWindowManager().removeView(shown);
            updateTouchVisibility();
            setRequestedOrientation(requested);
            if (saved) placeTouchControls();
            nativeCommand(RESUME);
        });
        touchEditor = editor;
        updateTouchVisibility();
        panel(editor, android.view.Gravity.TOP | android.view.Gravity.LEFT, true, -1, -1, 0, 0);
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        palette = new Palette(this);
        placeTouchControls();
        // upright and sideways have layouts of their own (phoneLayout)
        updateTouchVisibility();
    }
    @Override public void onBackPressed() { if (touchEditor != null) touchEditor.cancel(); else menu(); }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (touchEditor != null && (event.getKeyCode() == KeyEvent.KEYCODE_BACK || event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B)) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) touchEditor.cancel();
            return true;
        }
        if (event.getKeyCode()==KeyEvent.KEYCODE_BACK && backOfSwipe()) return true;
        // the menu on the bottom screen takes no input focus: its keys come through here
        if (exalt && sidebar != null && sidebar.onKey(event)) return true;
        // R3 opens the menu from the game at any time (the Sidebar's own key handler closes it)
        if((event.getKeyCode()==KeyEvent.KEYCODE_BACK || event.getKeyCode()==KeyEvent.KEYCODE_BUTTON_MODE || (exalt && event.getKeyCode()==KeyEvent.KEYCODE_BUTTON_THUMBR)) && !menuOpen && errorDialog==null) {
            if(event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled()) menu(); return true;
        }
        return super.dispatchKeyEvent(event);
    }
    public void showPauseMenu() { runOnUiThread(this::menu); }
    /** The Quick save control (settings.rs Binding::QuickSave): the menu's Save state, from the running game. */
    public void quickSave() { runOnUiThread(() -> { if(!quickStateAllowed()) return; nativeCommand(PAUSE); saveState(0); }); }
    /** The Quick load control (settings.rs Binding::QuickLoad): the menu's Load state, which asks first. */
    public void quickLoad() { runOnUiThread(() -> { if(!quickStateAllowed()) return; nativeCommand(PAUSE); confirmLoad(); }); }
    private boolean quickStateAllowed() { return !menuOpen && errorDialog==null && !isFinishing() && !(sidebar!=null && sidebar.isOpen()); }
    private void pauseMenu() {
        if(menuOpen || errorDialog!=null || isFinishing()) return;
        menuOpen=true; nativeCommand(PAUSE);
        // Grid order (index = switch case below): Resume|Save, Load|Swap, Save slot|Load slot, Recalibrate|Settings, Restart|Exit.
        String[] entries={"Resume","Save state","Load state","Restart game","Swap screens","Recalibrate motion","Settings…","Exit to library","Save to slot…","Load from slot…"};
        int[] grid={0,1,2,4,8,9,5,6,3,7};
        Palette p=palette;
        android.widget.LinearLayout card=new android.widget.LinearLayout(this);
        card.setOrientation(android.widget.LinearLayout.VERTICAL); card.setPadding(p.dp(24),p.dp(22),p.dp(24),p.dp(22));
        android.widget.LinearLayout head=new android.widget.LinearLayout(this); head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.TextView title=new android.widget.TextView(this); title.setText("Paused"); title.setTextSize(24); title.setTextColor(p.ink);
        android.widget.TextView name=new android.widget.TextView(this); name.setText(getIntent().getStringExtra("game_name")); name.setTextSize(14); name.setTextColor(p.muted);
        name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END); name.setGravity(android.view.Gravity.END);
        head.addView(title); head.addView(name,new android.widget.LinearLayout.LayoutParams(0,android.view.ViewGroup.LayoutParams.WRAP_CONTENT,1));
        card.addView(head);
        android.widget.Button first=null;
        android.widget.LinearLayout line=null;
        pauseDialog=new AlertDialog.Builder(this,p.dialogTheme()).setView(card).create();
        for(int i=0;i<grid.length;i++) {
            final int which=grid[i];
            if(i%2==0) { line=new android.widget.LinearLayout(this); card.addView(line,new android.widget.LinearLayout.LayoutParams(-1,-2)); }
            android.widget.Button tile=new android.widget.Button(this);
            tile.setText(entries[which]); tile.setAllCaps(false); tile.setTextSize(17); tile.setStateListAnimator(null);
            tile.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            tile.setMinHeight(p.dp(66)); tile.setBackground(p.button(Palette.SECONDARY)); tile.setPadding(p.dp(23),0,p.dp(18),0); // after the background: its inset would replace the padding
            tile.setTextColor(p.label(which==3 || which==7 ? p.danger : p.ink));
            tile.setOnClickListener(v -> { pauseAction(which); pauseDialog.dismiss(); });
            line.addView(tile,new android.widget.LinearLayout.LayoutParams(0,-2,1));
            if(first==null) first=tile;
        }
        card.addView(p.legend("A Select · B Resume · ✚ Move"));
        pauseDialog.setOnDismissListener(d -> { pauseDialog=null; if(!menuOpen) return; menuOpen=false; nativeCommand(RESUME); });
        pauseDialog.setOnKeyListener((d,code,event) -> {
            if(code==KeyEvent.KEYCODE_BUTTON_B) { if(event.getAction()==KeyEvent.ACTION_UP) d.cancel(); return true; }
            if(code==KeyEvent.KEYCODE_BUTTON_A) {
                if(event.getAction()==KeyEvent.ACTION_UP) {
                    if(pauseDialog.getCurrentFocus()!=null) pauseDialog.getCurrentFocus().performClick();
                }
                return true;
            }
            return false;
        });
        pauseDialog.show();
        p.dialog(pauseDialog,false); pauseDialog.getWindow().setLayout(p.dp(560),-2); android.widget.Button focus=first; focus.setFocusableInTouchMode(true); focus.post(focus::requestFocus); // lit on open even in touch mode, once the window is shown
    }
    private void pauseAction(int which) {
        switch(which) {
            case 1: menuOpen=false; saveState(0); break; // the save resumes, not the menu's dismissal
            case 2: confirmLoad(); break;
            case 3: confirmRestart(); break;
            case 4: nativeCommand(SWAP); break;
            case 5: nativeCommand(RECALIBRATE); break;
            case 6: openSettings(); break;
            case 7: confirmExit(); break;
            case 8: slotMenu(true); break;
            case 9: slotMenu(false); break;
        }
    }
    /** The question before any restart, for a window of the caller's choosing. */
    AlertDialog.Builder restartQuestion(android.content.Context context) {
        return new AlertDialog.Builder(context,palette.dialogTheme()).setTitle("Restart game?").setMessage("Unsaved progress will be lost. Saved states and in-game saves are kept.");
    }
    void confirmRestart() {
        menuOpen=false;
        confirm(restartQuestion(this)
                // Relaunch from saved settings: a core-only restart would keep this launch's options (e.g. HD textures).
                .setPositiveButton("Restart",(d,w) -> {
                    String id=getIntent().getStringExtra("game_id");
                    android.content.Intent next=new android.content.Intent(getIntent());
                    try { GameSettings.load(this,id).apply(next,GameImport.active(this,id)); pendingRestart=next; finish(); }
                    catch(Exception e) { nativeCommand(RESTART); }
                }).setNegativeButton("Cancel",null)
                .setOnDismissListener(d -> nativeCommand(RESUME)));
    }
    private static final int PICTURE_WIDTH=320;

    private StateFiles states() { return new StateFiles(new java.io.File(getIntent().getStringExtra("data")),getIntent().getStringExtra("game_id")); }

    /**
     * Saves a state with a picture of the game screen, then resumes. The picture is written first and the native save
     * takes it, so the caller leaves the game paused: resuming is done here, once the save has been asked for.
     */
    void saveState(int slot) {
        java.io.File picture=states().of(slot,StateFiles.NEW_PICTURE);
        picture.delete(); // one left by a save that failed is not this one's
        Runnable save=() -> { nativeCommand(SAVE | slot<<4); nativeCommand(RESUME); };
        android.view.View window=getWindow().getDecorView();
        if(window.getWidth()<=0 || window.getHeight()<=0) { save.run(); return; }
        android.graphics.Bitmap shot=android.graphics.Bitmap.createBitmap(PICTURE_WIDTH,
                Math.max(1,PICTURE_WIDTH*window.getHeight()/window.getWidth()),android.graphics.Bitmap.Config.ARGB_8888);
        try {
            android.view.PixelCopy.request(getWindow(),shot,result -> {
                if(result==android.view.PixelCopy.SUCCESS) writePicture(shot,picture);
                else android.util.Log.w("Zakuro","No picture for the saved state: PixelCopy "+result);
                save.run();
            },new android.os.Handler(android.os.Looper.getMainLooper()));
        } catch(IllegalArgumentException e) { // the window has no surface to copy
            android.util.Log.w("Zakuro","No picture for the saved state",e);
            save.run();
        }
    }
    private static void writePicture(android.graphics.Bitmap shot,java.io.File picture) {
        picture.getParentFile().mkdirs();
        try(java.io.OutputStream out=new java.io.FileOutputStream(picture)) {
            shot.compress(android.graphics.Bitmap.CompressFormat.JPEG,80,out);
        } catch(java.io.IOException e) {
            android.util.Log.w("Zakuro","No picture for the saved state",e);
            picture.delete();
        }
    }
    private static String savedAt(java.io.File state) {
        return java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT).format(new java.util.Date(state.lastModified()));
    }
    /** Asks before the quick state is loaded, showing it; the one the last quick save wrote over can be taken instead. */
    void confirmLoad() { confirmLoad(false); }
    /** older: the one written over is shown. Nothing on disk changes unless it is loaded. */
    private void confirmLoad(boolean older) {
        menuOpen=false;
        StateFiles states=states();
        java.io.File quick=states.of(0,StateFiles.STATE), previous=states.previousQuick(StateFiles.STATE);
        if(!quick.isFile() && !previous.isFile()) { showNativeMessage("No quick save yet"); nativeCommand(RESUME); return; }
        boolean showOlder=previous.isFile() && (older || !quick.isFile());
        java.io.File shown=showOlder ? previous : quick, other=showOlder ? quick : previous;
        boolean[] chained={false};
        AlertDialog.Builder question=new AlertDialog.Builder(this,palette.dialogTheme()).setTitle("Load quick state?")
                .setMessage("Saved "+savedAt(shown)+". Progress since then is lost.")
                .setNegativeButton("Cancel",null)
                .setOnDismissListener(d -> { if(!chained[0]) nativeCommand(RESUME); })
                .setPositiveButton("Load",(d,w) -> {
                    // the game loads the quick state by name, so the older one takes that name first
                    if(showOlder) try { states.swapQuick(); }
                    catch(java.io.IOException e) { showNativeMessage("Could not switch quick saves: "+e.getMessage()); return; }
                    nativeCommand(LOAD);
                });
        if(other.isFile()) question.setNeutralButton("Use the one from "+savedAt(other),(d,w) -> {
            chained[0]=true;
            confirmLoad(!showOlder);
        });
        java.io.File shot=showOlder ? states.previousQuick(StateFiles.PICTURE) : states.of(0,StateFiles.PICTURE);
        android.graphics.Bitmap picture=android.graphics.BitmapFactory.decodeFile(shot.getPath());
        if(picture!=null) {
            android.widget.ImageView view=new android.widget.ImageView(this);
            view.setImageBitmap(picture); view.setAdjustViewBounds(true); view.setMaxHeight(palette.dp(180));
            view.setContentDescription("The game when it was saved");
            question.setView(view);
        }
        confirm(question);
    }
    /**
     * Native: a state of slot was not loaded only because the game, update, DLC or mod files it had open changed since it
     * was saved (why names one). The player may load it anyway; the game waits paused while they choose.
     */
    public void askLoadAnyway(int slot, String why) {
        runOnUiThread(() -> {
            nativeCommand(PAUSE);
            confirm(new AlertDialog.Builder(this,palette.dialogTheme()).setTitle((slot==0 ? "Quick state" : "Slot "+slot)+" was saved with other game files")
                .setMessage("The game, update, DLC or mods changed since this state was saved: "+why+".\n\n"
                    +"Loading it anyway may crash the game or make it act strangely until you load an in-game save. Your in-game saves are not changed unless you save.")
                .setPositiveButton("Load anyway",(d,w) -> nativeCommand(LOAD_ANYWAY | slot<<4)).setNegativeButton("Cancel",null)
                .setOnDismissListener(d -> nativeCommand(RESUME)));
        });
    }
    private void confirmDelete(int slot,String date) {
        confirm(new AlertDialog.Builder(this,palette.dialogTheme()).setTitle("Delete slot "+slot+"?")
                .setMessage("The state saved "+date+" is removed. This cannot be undone.")
                .setPositiveButton("Delete",(d,w) -> {
                    try { states().delete(slot); showNativeMessage("Slot "+slot+" deleted"); }
                    catch(java.io.IOException e) { showNativeMessage("Could not delete slot "+slot+": "+e.getMessage()); }
                })
                .setNegativeButton("Cancel",null)
                .setOnDismissListener(d -> nativeCommand(RESUME)));
    }
    /** Lists slots 1-9 with their picture and save time (load: only filled ones). D-pad moves, A picks, B closes. Overwrite and load ask first. */
    void slotMenu(boolean save) {
        menuOpen=false;
        StateFiles states=states();
        java.util.List<String> rows=new java.util.ArrayList<>(); java.util.List<Integer> slots=new java.util.ArrayList<>(); java.util.List<String> dates=new java.util.ArrayList<>();
        for(int n=1;n<=9;n++) {
            java.io.File f=states.of(n,StateFiles.STATE); boolean used=f.isFile();
            if(!save && !used) continue;
            String date=used ? savedAt(f) : null;
            rows.add("Slot "+n+"   "+(used ? date : "Empty")); slots.add(n); dates.add(date);
        }
        if(rows.isEmpty()) { showNativeMessage("No saved slots yet"); nativeCommand(RESUME); return; }
        boolean[] chained={false}; // a confirm took over: it resumes the game, not this list
        boolean[] taken={false}; // and a save or the delete question takes over from that one
        AlertDialog.Builder slotList=new AlertDialog.Builder(this,palette.dialogTheme()).setTitle(save ? "Save to slot" : "Load from slot");
        android.widget.ArrayAdapter<String> adapter=new android.widget.ArrayAdapter<String>(slotList.getContext(),android.R.layout.select_dialog_item,rows) {
            @Override public android.view.View getView(int at,android.view.View reused,android.view.ViewGroup parent) {
                android.widget.TextView row=(android.widget.TextView)super.getView(at,reused,parent);
                android.graphics.Bitmap picture=dates.get(at)==null ? null
                        : android.graphics.BitmapFactory.decodeFile(states.of(slots.get(at),StateFiles.PICTURE).getPath());
                android.graphics.drawable.Drawable shown=picture==null ? null : new android.graphics.drawable.BitmapDrawable(getResources(),picture);
                if(shown!=null) shown.setBounds(0,0,palette.dp(80),palette.dp(80)*picture.getHeight()/picture.getWidth());
                row.setCompoundDrawables(shown,null,null,null); row.setCompoundDrawablePadding(palette.dp(12));
                return row;
            }
        };
        AlertDialog d=slotList.setAdapter(adapter,(dd,i) -> {
                int n=slots.get(i); String date=dates.get(i);
                if(date==null) { chained[0]=true; saveState(n); return; }
                chained[0]=true;
                confirm(new AlertDialog.Builder(this,palette.dialogTheme()).setTitle((save ? "Overwrite slot " : "Load slot ")+n+"?")
                    .setMessage(save ? "It holds the state saved "+date+"." : "Progress since it was saved ("+date+") is lost.")
                    .setPositiveButton(save ? "Overwrite" : "Load",(c,w) -> {
                        if(save) { taken[0]=true; saveState(n); } else nativeCommand(LOAD | n<<4);
                    })
                    .setNeutralButton("Delete",(c,w) -> { taken[0]=true; confirmDelete(n,date); })
                    .setNegativeButton("Cancel",null)
                    .setOnDismissListener(c -> { if(!taken[0]) nativeCommand(RESUME); }));
            }).setNegativeButton("Cancel",null).create();
        d.setOnDismissListener(dd -> { if(!chained[0]) nativeCommand(RESUME); });
        d.setOnKeyListener((dd,code,event) -> {
            if(code!=KeyEvent.KEYCODE_BUTTON_A && code!=KeyEvent.KEYCODE_BUTTON_B) return false;
            if(event.getAction()==KeyEvent.ACTION_UP) {
                android.widget.ListView list=d.getListView(); int at=list.getSelectedItemPosition();
                if(code==KeyEvent.KEYCODE_BUTTON_B) d.cancel();
                else if(at>=0) list.performItemClick(list.getSelectedView(),at,list.getItemIdAtPosition(at));
            }
            return true;
        });
        d.show(); palette.dialog(d,false);
        android.widget.ListView list=d.getListView(); list.setItemsCanFocus(false); list.setFocusableInTouchMode(true); list.post(() -> { list.requestFocusFromTouch(); list.setSelection(0); }); // FromTouch: in touch mode a plain requestFocus leaves no row selected, so A did nothing until the D-pad moved
    }
    private void confirmExit() {
        menuOpen=false;
        confirm(new AlertDialog.Builder(this,palette.dialogTheme()).setTitle("Exit to library?").setMessage("Unsaved progress is lost. In-game saves are kept.")
                .setPositiveButton("Exit",(d,w) -> { nativeCommand(EXIT); finish(); }).setNegativeButton("Cancel",null)
                .setOnDismissListener(d -> nativeCommand(RESUME)));
    }
    /** Shows a confirmation with Cancel focused; A clicks the focused button, B cancels. */
    private void confirm(AlertDialog.Builder b) {
        AlertDialog d=b.create();
        d.show(); palette.dialog(d,true); Palette.confirmKeys(d);
    }
    @Override protected void onNewIntent(android.content.Intent next) {
        super.onNewIntent(next);
        if (java.util.Objects.equals(getIntent().getStringExtra("game_id"),next.getStringExtra("game_id"))) return;
        nativeCommand(PAUSE);
        confirm(new AlertDialog.Builder(this,palette.dialogTheme()).setTitle("Switch games?")
            .setMessage("Unsaved progress in the current game will be lost. In-game saves are kept.")
            .setPositiveButton("Switch",(d,w)->{ pendingRestart=next; finish(); })
            .setNegativeButton("Cancel",null).setOnDismissListener(d->nativeCommand(RESUME)));
    }
    void openSettings() {
        menuOpen=false;
        String id=getIntent().getStringExtra("game_id");
        try {
            SettingsDialog.show(this,id,GameImport.active(this,id),getIntent().getStringExtra("game_name"),true,
                () -> {
                    android.content.Intent next=new android.content.Intent(getIntent());
                    try { GameSettings.load(this,id).apply(next,GameImport.active(this,id)); }
                    catch(Exception e) { showNativeMessage(e.getMessage()); nativeCommand(RESUME); return; }
                    pendingRestart = next; finish();
                }, () -> nativeCommand(RESUME),null,null,null);
        } catch(Exception e) { showNativeMessage(e.getMessage()); nativeCommand(RESUME); }
    }
    /** Called by the native runtime at launch: Recall Fate saves battles only with this game's Naga's Tear layer on. */
    public boolean recallFate() {
        Exalt.Layer naga = Exalt.naga(this, getIntent().getStringExtra("game_id"));
        return naga != null && naga.on;
    }
    private String runtimeError;
    private volatile SaveArchive.Guard saveGuard;
    /** How long a game must keep running for its start to count as done (EmblemGames.setLaunchAttempt). */
    private static final long LAUNCH_SETTLE_MS = 20000;
    /** Called before the native runtime opens any save files. */
    public String prepareSaves() {
        try {
            String id = getIntent().getStringExtra("game_id");
            saveGuard = SaveArchive.lock(getFilesDir(), id);
            SaveArchive.recover(getFilesDir(), id);
            applyPendingSaves(id);
            if (exalt) {
                // a game process that dies in its start (a native crash reports nothing) leaves this set: the picker then
                // opens the game's page instead of starting it again on every open
                EmblemGames.setLaunchAttempt(this, id, true);
                hud.postDelayed(() -> EmblemGames.setLaunchAttempt(this, id, false), LAUNCH_SETTLE_MS);
            }
            return null;
        } catch (Exception e) {
            return "Cannot open saves. " + e.getMessage();
        }
    }
    /**
     * A saves ZIP the sidebar's Import saves confirmed; restored under the save lock before any save is opened. A refused
     * file leaves the saves as they were. Throws only when the request itself can't be read or taken.
     */
    private void applyPendingSaves(String id) throws java.io.IOException {
        // up to 0.1.6 the request was one file for every game, written before the player confirmed: never restore it
        new java.io.File(getFilesDir(), "pending-saves.zip").delete();
        String note = null;
        if (SaveArchive.dropInterruptedImport(getFilesDir(), id))
            note = "A save import was interrupted when the app closed. Check your saves; the copy from before it is kept as a recovery copy.";
        java.nio.file.Path taken = SaveArchive.takeImport(getFilesDir(), id);
        if (taken != null) {
            try (java.io.InputStream in = java.nio.file.Files.newInputStream(taken)) {
                SaveArchive.restoreZip(getFilesDir(), id, in);
                note = "Saves imported. Your previous saves are kept as a recovery copy.";
            } catch (Exception e) { note = "Saves were not imported: " + e.getMessage(); }
            java.nio.file.Files.deleteIfExists(taken);
        }
        if (note == null) return;
        String shown = note;
        runOnUiThread(() -> android.widget.Toast.makeText(this, shown, android.widget.Toast.LENGTH_LONG).show());
    }
    private AlertDialog errorDialog;
    @Override public void onCreate(Bundle state) {
        exalt=Exalt.is(this);
        if (exalt) EmblemGames.loadOthers(this);
        if (exalt) startFlightLog();
        phoneStart();
        if (getIntent().getStringExtra("game_id") != null) try { states().settleQuick(); }
        catch (java.io.IOException e) { android.util.Log.w("Zakuro", "Could not put back a quick save set aside", e); }
        super.onCreate(state);
        palette=new Palette(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        fullscreen();
        overlays();
        displays = (android.hardware.display.DisplayManager)getSystemService(DISPLAY_SERVICE);
        displays.registerDisplayListener(displayListener,hud); updateSecondDisplay();
        if (exalt) LogExporter.checkPreviousRun(this); // saves the log after a crash, ANR or kill last time
        if (state != null && state.getString("runtimeError") != null)
            showRuntimeError(state.getString("runtimeError"));
    }
    /** JNI signature: (Ljava/lang/String;)V. Finish only after acknowledgment. */
    public void showRuntimeError(String message) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || errorDialog != null) return;
            runtimeError = message == null || message.trim().isEmpty()
                    ? "The game could not start. Please check the imported build." : message;
            // After a failed launch, EmblemDS opens the game's page so the player can fix its files.
            if (exalt) EmblemGames.setLaunchFailed(this, getIntent().getStringExtra("game_id"), true);
            errorDialog = new AlertDialog.Builder(this, palette.dialogTheme())
                    .setTitle("Game stopped")
                    .setMessage(runtimeError)
                    .setCancelable(false)
                    .setPositiveButton(exalt ? "Close" : "Return to library", (dialog, which) -> finish())
                    .create();
            errorDialog.setCanceledOnTouchOutside(false);
            errorDialog.setOnKeyListener((dialog, code, event) -> {
                if (code != KeyEvent.KEYCODE_BUTTON_A && code != KeyEvent.KEYCODE_BUTTON_B) return false;
                if (event.getAction() == KeyEvent.ACTION_UP) finish();
                return true;
            });
            errorDialog.show(); palette.dialog(errorDialog, false);
            errorDialog.getButton(DialogInterface.BUTTON_POSITIVE).requestFocus();
        });
    }
    /** Compatibility with the current native report_error call site. */
    public void showNativeError(String message) { showRuntimeError(message); }
    @Override protected void onSaveInstanceState(Bundle state) {
        if (runtimeError != null) state.putString("runtimeError", runtimeError);
        super.onSaveInstanceState(state);
    }
    private volatile android.os.PerformanceHintManager.Session hintSession;
    /** The target follows the selected emulation speed; unlimited aims for 4x. */
    public void startPerformanceHints(int[] tids, long targetNanos) {
        if (android.os.Build.VERSION.SDK_INT < 31) return;
        try {
            if(hintSession != null) { hintSession.updateTargetWorkDuration(Math.max(1,targetNanos)); return; }
            android.os.PerformanceHintManager manager = getSystemService(android.os.PerformanceHintManager.class);
            if (manager != null) hintSession = manager.createHintSession(tids, Math.max(1, targetNanos));
        } catch (Throwable e) { android.util.Log.w("Zakuro", "PerformanceHintManager", e); }
    }
    public void reportFrame(long actualNanos) {
        android.os.PerformanceHintManager.Session session = hintSession;
        if (session == null) return;
        try { session.reportActualWorkDuration(actualNanos); }
        catch (Throwable e) { android.util.Log.w("Zakuro", "reportActualWorkDuration", e); closeHintSession(); }
    }
    private void closeHintSession() {
        if (hintSession != null) {
            try { hintSession.close(); } catch (Throwable e) { android.util.Log.w("Zakuro", "Closing hint session", e); }
            hintSession = null;
        }
    }
    @Override protected void onDestroy() {
        // closed by the player (or by the error dialog, which marks the failure itself) before the settle time
        if (exalt && isFinishing() && getIntent().getStringExtra("game_id") != null) EmblemGames.setLaunchAttempt(this, getIntent().getStringExtra("game_id"), false);
        if (inputManager != null) inputManager.unregisterInputDeviceListener(inputListener);
        if (batteryRegistered) { unregisterReceiver(batteryReceiver); batteryRegistered=false; }
        if (displays != null) displays.unregisterDisplayListener(displayListener);
        if (thermalListener != null) { getSystemService(android.os.PowerManager.class).removeThermalStatusListener(thermalListener); thermalListener = null; }
        dismissSecondDisplay();
        nativeSecondSurface(null, secondSurfaceGeneration);
        hud.removeCallbacksAndMessages(null);
        for (android.view.View view : panels) {
            try { getWindowManager().removeViewImmediate(view); } catch (RuntimeException e) { android.util.Log.w("Zakuro", "Removing a HUD window", e); }
        }
        panels.clear();
        if (pauseDialog != null) pauseDialog.dismiss();
        if (sidebar != null) sidebar.dismissNow();
        if (telemetry != null) telemetry.stop();
        if (errorDialog != null) { errorDialog.dismiss(); errorDialog = null; }
        // NativeActivity unload joins android_main before the UI thread closes its hint session.
        super.onDestroy();
        closeHintSession();
        // after the runtime stopped, so the saved log ends with its last lines
        if (exalt && isFinishing() && getIntent().getStringExtra("game_id") != null) FlightLog.close(this, getIntent().getStringExtra("game_id"));
        if (saveGuard != null) {
            try { saveGuard.close(); } catch (java.io.IOException e) { android.util.Log.w("Zakuro", "Closing save lock", e); }
            saveGuard = null;
        }
        if (pendingHome != null) {
            android.content.Intent home = pendingHome.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            pendingHome = null;
            android.content.Context application = getApplicationContext();
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> application.startActivity(home));
        }
        if (pendingRestart != null) {
            android.content.Intent next = pendingRestart;
            pendingRestart = null;
            next.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            android.content.Context application = getApplicationContext();
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> GameLaunch.start(application, next));
        }
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) fullscreen();
        else releaseTouchControls();
    }
    @Override protected void onResume() {
        super.onResume();
        if (exalt) FlightLog.note("resume");
        updateSecondDisplay();
        fullscreen();
    }
    private void fullscreen() {
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            controller.hide(WindowInsets.Type.systemBars());
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }
}
