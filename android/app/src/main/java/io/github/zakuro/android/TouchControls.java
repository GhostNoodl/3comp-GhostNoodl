package io.github.zakuro.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The on-screen controls for playing on a phone with no controller: the 3DS's buttons and sticks in groups (Part), each
 * drawn by a view of its own that Game puts in a window of its own, so a touch beside them reaches the game (its
 * touch screen). Where each group sits depends on how the phone is held: a preset for each orientation (Classic,
 * Compact and Wide sideways, Upright held upright), or the player's own arrangement made in the editor. Places are
 * kept as fractions of the window (its centre) and a size, in Exalt.prefs: the same for every game, as they fit hands
 * rather than games.
 */
final class TouchControls {
    private static final String TAG = "EmblemDS";

    /** What a press does in the game. */
    interface Sink {
        /** A 3DS button (its bit, as nativeTouch's mask) went down or up. */
        void button(int bit, boolean down);
        /** A stick (0 the Circle Pad, 1 the C-stick) at x, y in -1..1 (y up); NaN: let go. */
        void stick(int stick, float x, float y);
        void rotate();
        void nextLayout();
        void menu();
        /** The fast-forward button went down or up. */
        void fastForward(boolean down);
        /** The Touch screen button was tapped: show or hide the bottom screen (the one-screen layout's Swap). */
        void touchScreen();
    }

    /** The 3DS's buttons, as nativeTouch's mask (settings.rs Binding::bits). */
    static final int A = 1, B = 2, SELECT = 4, START = 8, RIGHT = 16, LEFT = 32, UP = 64, DOWN = 128, R = 256, L = 512,
            X = 1024, Y = 2048, ZL = 1 << 14, ZR = 1 << 15;
    /** The fast-forward button, as nativeButton's key (settings.rs TOUCH_FAST_FORWARD_KEY). */
    static final int FAST_FORWARD_KEY = 1024;

    /** The groups, each with its size at scale 1, in dp. */
    enum Part {
        DPAD(150, 150), FACE(160, 160), CIRCLE(140, 140), CSTICK(92, 92), L(78, 44), ZL(78, 44), R(78, 44), ZR(78, 44),
        START_SELECT(140, 42), TOOLS(150, 44), FAST_FORWARD(78, 44), TOUCH_SCREEN(132, 44);
        final int widthDp, heightDp;
        Part(int widthDp, int heightDp) { this.widthDp = widthDp; this.heightDp = heightDp; }
    }

    /** A group's place: its centre as fractions of the window, and its size. */
    static final class Place {
        final float x, y, scale;
        Place(float x, float y, float scale) { this.x = x; this.y = y; this.scale = scale; }
    }

    static final String CUSTOM = "Custom";
    static final float MIN_SCALE = 0.6f, MAX_SCALE = 1.8f;

    /** The presets for a window held sideways, then the one held upright (the screens at the top, controls under them). */
    static final Map<String, Map<Part, Place>> LANDSCAPE = new LinkedHashMap<>(), PORTRAIT = new LinkedHashMap<>();
    static {
        LANDSCAPE.put("Classic", places(new Object[][] {
                {Part.L, .06f, .065f, 1f}, {Part.ZL, .18f, .065f, 1f}, {Part.R, .94f, .065f, 1f}, {Part.ZR, .82f, .065f, 1f},
                {Part.CIRCLE, .11f, .32f, 1f}, {Part.DPAD, .11f, .69f, 1f}, {Part.TOOLS, .11f, .945f, .8f},
                {Part.CSTICK, .8f, .26f, .9f}, {Part.FACE, .87f, .6f, 1f}, {Part.START_SELECT, .87f, .94f, .9f},
                {Part.FAST_FORWARD, .7f, .065f, .9f}, {Part.TOUCH_SCREEN, .5f, .065f, .9f}}));
        // smaller and lower: more of the screens shows between them
        LANDSCAPE.put("Compact", places(new Object[][] {
                {Part.L, .05f, .06f, .8f}, {Part.ZL, .15f, .06f, .8f}, {Part.R, .95f, .06f, .8f}, {Part.ZR, .85f, .06f, .8f},
                {Part.CIRCLE, .09f, .4f, .8f}, {Part.DPAD, .09f, .73f, .8f}, {Part.TOOLS, .09f, .95f, .7f},
                {Part.CSTICK, .81f, .33f, .7f}, {Part.FACE, .9f, .64f, .8f}, {Part.START_SELECT, .9f, .95f, .75f},
                {Part.FAST_FORWARD, .75f, .06f, .75f}, {Part.TOUCH_SCREEN, .5f, .06f, .75f}}));
        // the D-pad and C-stick further in, for a tablet or a wide phone held by its ends
        LANDSCAPE.put("Wide", places(new Object[][] {
                {Part.L, .06f, .07f, 1f}, {Part.ZL, .17f, .07f, 1f}, {Part.R, .94f, .07f, 1f}, {Part.ZR, .83f, .07f, 1f},
                {Part.CIRCLE, .1f, .37f, 1f}, {Part.DPAD, .25f, .74f, 1f}, {Part.TOOLS, .5f, .95f, .8f},
                {Part.CSTICK, .75f, .74f, .9f}, {Part.FACE, .88f, .37f, 1f}, {Part.START_SELECT, .92f, .94f, .75f},
                {Part.FAST_FORWARD, .72f, .07f, .9f}, {Part.TOUCH_SCREEN, .5f, .07f, .9f}}));
        // upright, y is a share of the space under the screens (area)
        PORTRAIT.put("Upright", places(new Object[][] {
                {Part.L, .09f, .065f, .8f}, {Part.ZL, .26f, .065f, .8f}, {Part.R, .91f, .065f, .8f}, {Part.ZR, .74f, .065f, .8f},
                {Part.TOOLS, .5f, .065f, .8f}, {Part.CIRCLE, .2f, .33f, .85f}, {Part.DPAD, .2f, .76f, .85f},
                {Part.FACE, .78f, .45f, .85f}, {Part.CSTICK, .79f, .84f, .8f}, {Part.START_SELECT, .5f, .9f, .7f},
                {Part.FAST_FORWARD, .5f, .2f, .8f}, {Part.TOUCH_SCREEN, .5f, .77f, .8f}}));
    }

    private static Map<Part, Place> places(Object[][] rows) {
        Map<Part, Place> out = new EnumMap<>(Part.class);
        for (Object[] r : rows) out.put((Part) r[0], new Place((Float) r[1], (Float) r[2], (Float) r[3]));
        return out;
    }

    // --- the arrangement kept for each orientation ------------------------------------------------------

    private static String key(boolean upright, String what) { return "touch_" + what + (upright ? "_portrait" : "_landscape"); }

    /** The presets for an orientation. */
    static Map<String, Map<Part, Place>> presets(boolean upright) { return upright ? PORTRAIT : LANDSCAPE; }

    /** The chosen arrangement's name: a preset's, or CUSTOM. */
    static String chosen(Context c, boolean upright) {
        String name = Exalt.prefs(c).getString(key(upright, "preset"), null);
        if (CUSTOM.equals(name) || presets(upright).containsKey(name)) return name;
        return presets(upright).keySet().iterator().next();
    }

    /** Where each group sits now, for an orientation. A custom arrangement missing a group takes the first preset's place. */
    static Map<Part, Place> arrangement(Context c, boolean upright) {
        Map<Part, Place> base = new EnumMap<>(presets(upright).values().iterator().next());
        String name = chosen(c, upright);
        if (!CUSTOM.equals(name)) { base.putAll(presets(upright).get(name)); return base; }
        String saved = Exalt.prefs(c).getString(key(upright, "custom"), null);
        if (saved == null) return base;
        try {
            JSONObject json = new JSONObject(saved);
            for (Part part : Part.values()) {
                JSONArray p = json.optJSONArray(part.name());
                if (p != null && p.length() == 3) base.put(part, new Place((float) p.getDouble(0), (float) p.getDouble(1), (float) p.getDouble(2)));
            }
        } catch (JSONException e) { Log.w(TAG, "The custom touch controls can't be read; the first preset is used", e); }
        return base;
    }

    static void choose(Context c, boolean upright, String name) { Exalt.prefs(c).edit().putString(key(upright, "preset"), name).apply(); }

    static void saveCustom(Context c, boolean upright, Map<Part, Place> places) {
        JSONObject json = new JSONObject();
        try {
            for (Map.Entry<Part, Place> e : places.entrySet()) {
                Place p = e.getValue();
                json.put(e.getKey().name(), new JSONArray().put(p.x).put(p.y).put(p.scale));
            }
        } catch (JSONException e) { throw new IllegalStateException("Touch controls to JSON", e); }
        SharedPreferences.Editor edit = Exalt.prefs(c).edit();
        edit.putString(key(upright, "custom"), json.toString()).putString(key(upright, "preset"), CUSTOM).apply();
    }

    /** Back to the first preset for both orientations (Settings' Reset touch controls). */
    static void reset(Context c) {
        SharedPreferences.Editor edit = Exalt.prefs(c).edit();
        for (boolean upright : new boolean[] {false, true}) edit.remove(key(upright, "preset")).remove(key(upright, "custom"));
        edit.apply();
    }

    /** Height over width of the two screens stacked (400 wide, 240 + 240 tall), which an upright window has at its top. */
    private static final float STACKED_TALL = 1.2f;
    /** Upright, the controls get at least this share of the window's height, under the screens or over their bottom. */
    private static final float MIN_CONTROLS_SHARE = 0.4f;

    /**
     * Where in a window of width x height the groups are placed, as its top and height in pixels: all of it sideways;
     * upright, what the screens at the top leave under them, so a preset fits phones of any shape.
     */
    static int[] area(int width, int height) {
        if (height <= width) return new int[] {0, height};
        int top = Math.round(Math.min(width * STACKED_TALL, height * (1f - MIN_CONTROLS_SHARE)));
        return new int[] {top, height - top};
    }

    /** A group's window in pixels for a window of width x height: left, top, width, height. */
    static int[] frame(Part part, Place place, int width, int height, float density) {
        int w = Math.round(part.widthDp * place.scale * density), h = Math.round(part.heightDp * place.scale * density);
        int[] area = area(width, height);
        int left = Math.round(place.x * width - w / 2f), top = Math.round(area[0] + place.y * area[1] - h / 2f);
        left = Math.max(0, Math.min(width - w, left));
        top = Math.max(0, Math.min(height - h, top));
        return new int[] {left, top, w, h};
    }

    // --- the groups' views ------------------------------------------------------------------------------

    /**
     * One group, drawn and pressed. Several fingers may press in one group (A and B at once); each event works out
     * every finger's press again and sends only what changed. In the editor it only draws (playing false).
     */
    @SuppressLint("ViewConstructor")
    static final class PartView extends View {
        final Part part;
        private final Sink sink;
        private final boolean playing;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG),
                pressedFill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        /** The buttons (bits) held now; a stick's knob, from -1 to 1 (x right, y down as drawn). */
        private int held;
        private float knobX, knobY;
        private int stickPointer = -1;
        /** Tools: which of its three a finger is on (-1: none). */
        private int tool = -1;
        private boolean fastForwardDown, touchScreenDown;

        PartView(Context c, Part part, Sink sink, boolean playing) {
            super(c);
            this.part = part; this.sink = sink; this.playing = playing;
            float density = c.getResources().getDisplayMetrics().density;
            fill.setColor(0x55000000);
            pressedFill.setColor(0x99FFFFFF);
            edge.setStyle(Paint.Style.STROKE); edge.setStrokeWidth(1.5f * density); edge.setColor(0xAAFFFFFF);
            text.setColor(0xEEFFFFFF); text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Glass.font(c, Glass.SEMIBOLD));
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            switch (part) {
                case DPAD: drawDpad(canvas, w, h); break;
                case FACE: drawFace(canvas, w, h); break;
                case CIRCLE: case CSTICK: drawStick(canvas, w, h); break;
                case START_SELECT: drawPair(canvas, w, h, "Select", "Start", held & SELECT, held & START); break;
                case TOOLS: drawTools(canvas, w, h); break;
                case FAST_FORWARD: drawPill(canvas, 0, 0, w, h, "»", fastForwardDown); break;
                case TOUCH_SCREEN: drawPill(canvas, 0, 0, w, h, "Touch screen", touchScreenDown); break;
                default: drawPill(canvas, 0, 0, w, h, part.name(), held != 0); break;
            }
        }

        private void drawPill(Canvas canvas, float left, float top, float right, float bottom, String label, boolean down) {
            float r = (bottom - top) / 2f;
            box.set(left + edge.getStrokeWidth(), top + edge.getStrokeWidth(), right - edge.getStrokeWidth(), bottom - edge.getStrokeWidth());
            canvas.drawRoundRect(box, r, r, down ? pressedFill : fill);
            canvas.drawRoundRect(box, r, r, edge);
            text.setTextSize((bottom - top) * 0.42f);
            canvas.drawText(label, (left + right) / 2f, (top + bottom) / 2f - (text.descent() + text.ascent()) / 2f, text);
        }

        private void drawCircle(Canvas canvas, float x, float y, float r, String label, boolean down) {
            canvas.drawCircle(x, y, r, down ? pressedFill : fill);
            canvas.drawCircle(x, y, r, edge);
            if (label == null) return;
            text.setTextSize(r * 0.9f);
            canvas.drawText(label, x, y - (text.descent() + text.ascent()) / 2f, text);
        }

        private void drawDpad(Canvas canvas, float w, float h) {
            float arm = Math.min(w, h) / 3f;
            float cx = w / 2f, cy = h / 2f;
            drawPill(canvas, cx - arm / 2f, cy - arm * 1.5f, cx + arm / 2f, cy - arm / 2f, "▲", (held & UP) != 0);
            drawPill(canvas, cx - arm / 2f, cy + arm / 2f, cx + arm / 2f, cy + arm * 1.5f, "▼", (held & DOWN) != 0);
            drawPill(canvas, cx - arm * 1.5f, cy - arm / 2f, cx - arm / 2f, cy + arm / 2f, "◀", (held & LEFT) != 0);
            drawPill(canvas, cx + arm / 2f, cy - arm / 2f, cx + arm * 1.5f, cy + arm / 2f, "▶", (held & RIGHT) != 0);
        }

        private void drawFace(Canvas canvas, float w, float h) {
            float step = Math.min(w, h) / 3f, r = step * 0.46f, cx = w / 2f, cy = h / 2f;
            drawCircle(canvas, cx, cy - step, r, "X", (held & TouchControls.X) != 0);
            drawCircle(canvas, cx - step, cy, r, "Y", (held & TouchControls.Y) != 0);
            drawCircle(canvas, cx + step, cy, r, "A", (held & A) != 0);
            drawCircle(canvas, cx, cy + step, r, "B", (held & B) != 0);
        }

        private void drawStick(Canvas canvas, float w, float h) {
            float r = Math.min(w, h) / 2f - edge.getStrokeWidth();
            drawCircle(canvas, w / 2f, h / 2f, r, null, false);
            drawCircle(canvas, w / 2f + knobX * r * 0.5f, h / 2f + knobY * r * 0.5f, r * 0.5f, part == Part.CSTICK ? "C" : null, stickPointer >= 0);
        }

        private void drawPair(Canvas canvas, float w, float h, String first, String second, int firstDown, int secondDown) {
            float gap = h * 0.25f;
            drawPill(canvas, 0, 0, (w - gap) / 2f, h, first, firstDown != 0);
            drawPill(canvas, (w + gap) / 2f, 0, w, h, second, secondDown != 0);
        }

        private static final String[] TOOL_LABELS = {"⟳", "▣", "☰"};

        private void drawTools(Canvas canvas, float w, float h) {
            float third = w / 3f, gap = h * 0.15f;
            for (int i = 0; i < 3; i++) drawPill(canvas, i * third + gap / 2f, 0, (i + 1) * third - gap / 2f, h, TOOL_LABELS[i], tool == i);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!playing) return false;
            int action = e.getActionMasked();
            if (part == Part.CIRCLE || part == Part.CSTICK) return stick(e, action);
            if (part == Part.TOOLS) return tools(e, action);
            if (part == Part.TOUCH_SCREEN) return touchScreen(action);
            if (part == Part.FAST_FORWARD) {
                if (action == MotionEvent.ACTION_DOWN) fastForward(true);
                else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) fastForward(false);
                return true;
            }
            int now = 0;
            for (int i = 0; i < e.getPointerCount(); i++) {
                boolean lifting = (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) && i == e.getActionIndex();
                if (action != MotionEvent.ACTION_CANCEL && !lifting) now |= pressAt(e.getX(i), e.getY(i));
            }
            int changed = now ^ held;
            for (int bit = 1; bit != 0 && bit <= ZR; bit <<= 1) if ((changed & bit) != 0) sink.button(bit, (now & bit) != 0);
            if (changed != 0) { held = now; invalidate(); }
            return true;
        }

        /** The buttons a finger at x, y presses. The D-pad takes diagonals: two directions near a corner. */
        private int pressAt(float x, float y) {
            float w = getWidth(), h = getHeight(), dx = x - w / 2f, dy = y - h / 2f;
            switch (part) {
                case DPAD: {
                    float dead = Math.min(w, h) / 10f, slope = 0.414f; // tan 22.5°: eight equal sectors
                    int out = 0;
                    if (Math.abs(dx) > dead && Math.abs(dy) < Math.abs(dx) / slope) out |= dx < 0 ? LEFT : RIGHT;
                    if (Math.abs(dy) > dead && Math.abs(dx) < Math.abs(dy) / slope) out |= dy < 0 ? UP : DOWN;
                    return out;
                }
                case FACE: {
                    // the nearest of the four buttons
                    if (Math.abs(dx) > Math.abs(dy)) return dx < 0 ? TouchControls.Y : A;
                    return dy < 0 ? TouchControls.X : B;
                }
                case START_SELECT: return x < w / 2f ? SELECT : START;
                case L: return TouchControls.L;
                case ZL: return TouchControls.ZL;
                case R: return TouchControls.R;
                case ZR: return TouchControls.ZR;
                default: return 0;
            }
        }

        private boolean stick(MotionEvent e, int action) {
            int index = stickPointer < 0 ? -1 : e.findPointerIndex(stickPointer);
            if (action == MotionEvent.ACTION_DOWN) { stickPointer = e.getPointerId(0); index = 0; }
            boolean ended = action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP
                    || (action == MotionEvent.ACTION_POINTER_UP && e.getActionIndex() == index);
            int which = part == Part.CIRCLE ? 0 : 1;
            if (ended || index < 0) {
                stickPointer = -1; knobX = knobY = 0f;
                sink.stick(which, Float.NaN, Float.NaN);
            } else {
                float r = Math.min(getWidth(), getHeight()) / 2f;
                float x = (e.getX(index) - getWidth() / 2f) / r, y = (e.getY(index) - getHeight() / 2f) / r;
                float length = (float) Math.hypot(x, y);
                if (length > 1f) { x /= length; y /= length; }
                knobX = x; knobY = y;
                sink.stick(which, x, -y);
            }
            invalidate();
            return true;
        }

        private boolean tools(MotionEvent e, int action) {
            if (action == MotionEvent.ACTION_DOWN) { tool = Math.max(0, Math.min(2, (int) (e.getX() * 3 / getWidth()))); invalidate(); }
            else if (action == MotionEvent.ACTION_UP && tool >= 0) {
                int was = tool; tool = -1; invalidate();
                if (was == 0) sink.rotate(); else if (was == 1) sink.nextLayout(); else sink.menu();
            } else if (action == MotionEvent.ACTION_CANCEL) { tool = -1; invalidate(); }
            return true;
        }

        /** As a tool: it acts when the finger lifts, and a cancelled touch does nothing. */
        private boolean touchScreen(int action) {
            if (action == MotionEvent.ACTION_DOWN) { touchScreenDown = true; invalidate(); }
            else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                boolean tapped = touchScreenDown && action == MotionEvent.ACTION_UP;
                touchScreenDown = false; invalidate();
                if (tapped) sink.touchScreen();
            }
            return true;
        }

        private void fastForward(boolean down) {
            if (down == fastForwardDown) return;
            fastForwardDown = down;
            sink.fastForward(down);
            invalidate();
        }

        /** Let go of everything (the controls were hidden while held). */
        void release() {
            fastForward(false);
            tool = -1;
            touchScreenDown = false;
            for (int bit = 1; bit != 0 && bit <= ZR; bit <<= 1) if ((held & bit) != 0) sink.button(bit, false);
            held = 0;
            if (stickPointer >= 0) { stickPointer = -1; knobX = knobY = 0f; sink.stick(part == Part.CIRCLE ? 0 : 1, Float.NaN, Float.NaN); }
            invalidate();
        }

        @Override public String toString() { return String.format(Locale.ROOT, "PartView(%s)", part); }
    }
}
