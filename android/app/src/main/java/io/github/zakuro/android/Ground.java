package io.github.zakuro.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;

import java.util.ArrayList;
import java.util.Random;

/** One centre-cropped wall for the whole front end. Only the lights move, never the colour wash. */
final class Ground extends Drawable implements View.OnAttachStateChangeListener {
    private static final String ENABLED_PREF = "picker_background_animation";

    static boolean enabled(Context c) { return Exalt.prefs(c).getBoolean(ENABLED_PREF, true); }
    static void setEnabled(Context c, boolean on) { Exalt.prefs(c).edit().putBoolean(ENABLED_PREF, on).apply(); }

    /** One tick for both windows. The activity gates playback, each window supplies its own visibility. */
    static final class Clock implements Runnable, SharedPreferences.OnSharedPreferenceChangeListener {
        private static final int FRAME_MS = 34; // At most 30 redraws per second.
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final ArrayList<Ground> walls = new ArrayList<>();
        private final ContentObserver scale = new ContentObserver(handler) {
            @Override public void onChange(boolean selfChange) { refresh(); }
        };
        private boolean playing, allowed;
        private long elapsed, lastTick;
        private float seconds;

        void cover(View view, Glass.Look look) {
            if (view.getBackground() instanceof Ground) {
                Ground old = (Ground) view.getBackground();
                if (old.clock == this && old.dark == look.dark) return;
                view.removeOnAttachStateChangeListener(old);
                old.onViewDetachedFromWindow(view);
            }
            Ground wall = new Ground(this, view, look.dark);
            view.setBackground(wall);
            view.addOnAttachStateChangeListener(wall);
            if (view.isAttachedToWindow()) wall.onViewAttachedToWindow(view);
        }

        void play(boolean active) {
            playing = active;
            refresh();
        }

        @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
            if (ENABLED_PREF.equals(key)) refresh();
        }

        private void refresh() {
            handler.removeCallbacks(this);
            allowed = !walls.isEmpty() && enabled(walls.get(0).host.getContext());
            lastTick = 0;
            // Stilled, the wall shows time zero; motion picks up from that picture instead of jumping ahead.
            if (!walls.isEmpty() && !allowed || Glass.motionScale() == 0f) elapsed = 0;
            if (playing) run();
            else seconds = elapsed / 1000f;
        }

        @Override public void run() {
            boolean moving = allowed && Glass.motionScale() > 0f;
            long now = SystemClock.uptimeMillis();
            if (moving && lastTick != 0) elapsed += now - lastTick;
            seconds = moving ? elapsed / 1000f : 0f;
            boolean visible = false;
            for (int i = 0; i < walls.size(); i++) {
                Ground wall = walls.get(i);
                if (wall.isVisible() && wall.getCallback() == wall.host && wall.host.isShown()
                        && wall.host.getWindowVisibility() == View.VISIBLE) {
                    if (!moving && wall.hasParallax) wall.host.setTranslationX(0);
                    wall.invalidateSelf();
                    visible = true;
                }
            }
            if (moving && visible) {
                lastTick = now;
                handler.postDelayed(this, FRAME_MS);
            }
        }
    }

    @Override public void onViewAttachedToWindow(View view) {
        if (clock.walls.isEmpty()) {
            Exalt.prefs(view.getContext()).registerOnSharedPreferenceChangeListener(clock);
            view.getContext().getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, clock.scale);
        }
        clock.walls.add(this);
        clock.refresh();
    }

    @Override public void onViewDetachedFromWindow(View view) {
        if (!clock.walls.remove(this)) return;
        if (clock.walls.isEmpty()) {
            Exalt.prefs(view.getContext()).unregisterOnSharedPreferenceChangeListener(clock);
            view.getContext().getContentResolver().unregisterContentObserver(clock.scale);
        }
        clock.refresh();
    }

    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (changed) clock.refresh();
        return changed;
    }

    // Coordinates are in the original art's 1280 x 720 space. Grid samples lie on the edges and quarters.
    private static final int WIDTH = 1280, HEIGHT = 720, GRID = 5;
    private static final int[] NIGHT = {
        0xff0a162f, 0xff091934, 0xff112044, 0xff1d1b47, 0xff1c173f,
        0xff0c1832, 0xff102443, 0xff172951, 0xff1e1d4f, 0xff1c173f,
        0xff121637, 0xff1c204c, 0xff192f5e, 0xff1a2453, 0xff16193e,
        0xff16153a, 0xff1d1b47, 0xff182650, 0xff102440, 0xff0d1632,
        0xff1d193d, 0xff1e1a42, 0xff141e46, 0xff0b1c34, 0xff0b172e
    };
    private static final int[] DAY = {
        0xffe4edfc, 0xffe3ecfd, 0xffe4eafc, 0xffe5e9fc, 0xffe8e9fd,
        0xffdee9fc, 0xffdce7f9, 0xffdce6f8, 0xffdfe3f8, 0xffe3e6fc,
        0xffdbe3f9, 0xffd6e1f4, 0xffd4e1f4, 0xffd6e0f6, 0xffdbe3f9,
        0xffd6ddf9, 0xffd4ddf5, 0xffd2dff3, 0xffcfe0f3, 0xffd4e1f8,
        0xffd3daf5, 0xffd1dbf3, 0xffcdd9f3, 0xffcedff4, 0xffcedef6
    };

    private static final int SEED = 6228, POSITION_JITTER = 6;
    private static final int SWAY = 48, SWAY_SECONDS = 51, FADE_SECONDS = 24;
    private static final int FLARE_X = 48, FLARE_Y = 19, STREAK_RADIUS = 6, TILT = 2;
    private static final int CORE_RADIUS = 34, NEAR_RADIUS = 13, FAR_RADIUS = 23;
    private static final float NEAR_GHOST = 0.36f, FAR_GHOST = 0.58f;
    private static final int[] NIGHT_ALPHA = {15, 17, 19, 6, 16, 10};
    private static final int[] DAY_ALPHA = {34, 46, 49, 28, 40, 26};
    private static final int RIBBON = 0, HALO = 1, STREAK = 2, CORE = 3, NEAR = 4, FAR = 5;

    private static final int X = 0, Y = 1, RADIUS = 2;
    // Signed rise in pixels/second, peak alpha per look, tint and direction of the sideways drift.
    private static final int RISE = 3, NIGHT_PEAK = 4, DAY_PEAK = 5, BLUE = 6, DIRECTION = 7;
    private static final int[][] DISCS = {
        {167, 139, 42, 7, 30, 56, 1, 1}, {373, 326, 35, 6, 19, 49, 0, -1}, {178, 464, 13, 11, 16, 36, 0, -1},
        {154, 598, 69, 4, 17, 33, 0, 1}, {311, 508, 47, -6, 24, 62, 0, 1}, {346, 534, 20, 9, 15, 43, 0, -1},
        {470, 487, 25, 7, 9, 28, 0, -1}, {793, 282, 31, -7, 19, 42, 0, 1}, {980, 224, 23, 9, 45, 88, 1, 1},
        {1026, 275, 14, -10, 17, 36, 0, -1}, {1114, 165, 48, 5, 17, 47, 0, -1}, {870, 566, 29, 8, 13, 33, 1, 1},
        {1057, 505, 42, -5, 14, 25, 0, -1}, {1130, 550, 70, 4, 26, 48, 1, 1}
    };

    // Centre, half-length, half-width, angle, vertical travel and oscillation period in seconds.
    private static final int LENGTH = 2, BREADTH = 3, ANGLE = 4, TRAVEL = 5, BAND_PERIOD = 6;
    private static final int[][] BANDS = {
        {260, 203, 488, 91, -20, 28, 39}, {442, 260, 574, 89, -22, 36, 51},
        {895, 465, 493, 84, -17, 25, 46}, {952, 518, 475, 93, -22, 32, 57}
    };

    // Centre, glow radius and period in seconds.
    private static final int FLARE_PERIOD = 3;
    private static final int[][] FLARES = {{272, 232, 146, 43}, {920, 464, 166, 53}};
    private static final double TURN = 2 * Math.PI;
    private static final int SOFT_BLUE = 0x78bfff, LILAC = 0x938eff, ICE = 0xffffff;
    private static final int WASH_WIDTH = 160, WASH_HEIGHT = 90;
    private static final int WAVE_WIDTH = 256, WAVE_HEIGHT = 64, SPRITE_SIZE = 96;

    /** Small, filtered textures shared across sizes and displays. Bake the feathering once on the CPU. */
    private static final class Art {
        final Bitmap wash, wave, blue, lilac, glow;

        Art(boolean dark) {
            wash = wash(dark ? NIGHT : DAY);
            wave = texture(dark ? SOFT_BLUE : ICE, true, 0);
            blue = texture(dark ? SOFT_BLUE : ICE, false, 0.68);
            lilac = texture(dark ? LILAC : ICE, false, 0.52);
            glow = texture(dark ? SOFT_BLUE : ICE, false, 0);
        }

        // Smooth the slope at sample boundaries and stagger 8-bit rounding with a Bayer matrix.
        private static final int[] BAYER = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};

        private static Bitmap wash(int[] samples) {
            int[] pixels = new int[WASH_WIDTH * WASH_HEIGHT];
            for (int y = 0; y < WASH_HEIGHT; y++) {
                double v = (y + 0.5) * (GRID - 1) / WASH_HEIGHT;
                double fy = smooth(v - (int) v);
                for (int x = 0; x < WASH_WIDTH; x++) {
                    double u = (x + 0.5) * (GRID - 1) / WASH_WIDTH;
                    double fx = smooth(u - (int) u);
                    int index = (int) v * GRID + (int) u;
                    double threshold = (BAYER[(y % 4) * 4 + x % 4] + 0.5) / BAYER.length;
                    int color = 0xff000000;
                    for (int shift = 0; shift < 24; shift += 8) {
                        double top = mix(samples, index, shift, fx);
                        double bottom = mix(samples, index + GRID, shift, fx);
                        color |= (int) (top + (bottom - top) * fy + threshold) << shift;
                    }
                    pixels[y * WASH_WIDTH + x] = color;
                }
            }
            return Bitmap.createBitmap(pixels, WASH_WIDTH, WASH_HEIGHT, Bitmap.Config.ARGB_8888);
        }

        private static double mix(int[] samples, int index, int shift, double fraction) {
            int a = (samples[index] >> shift) & 255, b = (samples[index + 1] >> shift) & 255;
            return a + (b - a) * fraction;
        }

        private static Bitmap texture(int rgb, boolean band, double core) {
            int w = band ? WAVE_WIDTH : SPRITE_SIZE, h = band ? WAVE_HEIGHT : SPRITE_SIZE;
            int[] pixels = new int[w * h];
            for (int j = 0; j < h; j++) {
                double y = 2 * (j + 0.5) / h - 1;
                for (int i = 0; i < w; i++) {
                    double x = 2 * (i + 0.5) / w - 1;
                    double a;
                    if (band) {
                        // A short feather on the leading edge, a long falloff on the other side.
                        double d = y + 0.32 * Math.sin(Math.PI * x);
                        a = smooth(1 - x * x) * smooth(1 - Math.abs(d) / (d < 0 ? 0.74 : 0.08));
                    } else {
                        double r = Math.sqrt(x * x + y * y);
                        a = smooth((1 - r) / (1 - core));
                        if (core == 0) a *= a;
                    }
                    pixels[j * w + i] = ((int) Math.round(255 * a) << 24) | rgb;
                }
            }
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
        }

        private static double smooth(double t) {
            t = Math.max(0, Math.min(1, t));
            return t * t * (3 - 2 * t);
        }
    }

    private static Art night, day;
    private final Clock clock;
    private final View host;
    private final boolean dark;
    private boolean hasParallax;

    private final Art art;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final RectF target = new RectF();
    private final float[] flareX = new float[FLARES.length], flareY = new float[FLARES.length];
    private final float[] offset = new float[DISCS.length], phase = new float[DISCS.length];

    private Ground(Clock clock, View host, boolean dark) {
        this.clock = clock;
        this.host = host;
        this.dark = dark;
        if (dark && night == null) night = new Art(true);
        if (!dark && day == null) day = new Art(false);
        art = dark ? night : day;
        Random random = new Random(SEED);
        for (int i = 0; i < DISCS.length; i++) {
            offset[i] = (2 * random.nextFloat() - 1) * POSITION_JITTER;
            phase[i] = (float) (random.nextFloat() * TURN);
        }
    }

    /** The grid also nudges its wall during page turns. Still mode keeps the crop centred. */
    void parallax(float translation) {
        hasParallax = true;
        host.setTranslationX(clock.allowed && Glass.motionScale() > 0f ? translation : 0);
    }

    private void stamp(Canvas canvas, Bitmap sprite, float x, float y, float rx, float ry, int alpha) {
        target.set(x - rx, y - ry, x + rx, y + ry);
        paint.setAlpha(alpha);
        canvas.drawBitmap(sprite, null, target, paint);
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        int[] opacity = dark ? NIGHT_ALPHA : DAY_ALPHA;
        float t = clock.seconds;
        float scale = Math.max((float) b.width() / WIDTH, (float) b.height() / HEIGHT);
        canvas.save();
        canvas.clipRect(b);
        canvas.translate(b.exactCenterX(), b.exactCenterY());
        canvas.scale(scale, scale);
        stamp(canvas, art.wash, 0, 0, WIDTH / 2f, HEIGHT / 2f, 255);
        canvas.translate(-WIDTH / 2f, -HEIGHT / 2f);
        for (int[] band : BANDS) {
            float drift = (float) Math.sin(TURN * t / band[BAND_PERIOD]);
            canvas.save();
            canvas.translate(band[X], band[Y] + band[TRAVEL] * drift);
            canvas.rotate(band[ANGLE] + TILT * drift);
            stamp(canvas, art.wave, 0, 0, band[LENGTH], band[BREADTH], opacity[RIBBON]);
            canvas.restore();
        }
        for (int i = 0; i < FLARES.length; i++) {
            int[] flare = FLARES[i];
            double angle = TURN * t / flare[FLARE_PERIOD];
            float x = flare[X] + FLARE_X * (float) Math.sin(angle);
            float y = flare[Y] + FLARE_Y * (float) Math.sin(2 * angle);
            flareX[i] = x;
            flareY[i] = y;
            int radius = flare[RADIUS];
            stamp(canvas, art.glow, x, y, radius, radius, opacity[HALO]);
            stamp(canvas, art.glow, x, y, CORE_RADIUS, CORE_RADIUS, opacity[CORE]);
            stamp(canvas, art.glow, x, y, radius, STREAK_RADIUS, opacity[STREAK]);
            // Lens ghosts follow the light along the axis through the optical centre.
            float dx = WIDTH / 2f - x, dy = HEIGHT / 2f - y;
            stamp(canvas, art.blue, x + dx * NEAR_GHOST, y + dy * NEAR_GHOST, NEAR_RADIUS, NEAR_RADIUS, opacity[NEAR]);
            stamp(canvas, art.lilac, x + dx * FAR_GHOST, y + dy * FAR_GHOST, FAR_RADIUS, FAR_RADIUS, opacity[FAR]);
        }
        for (int i = 0; i < DISCS.length; i++) {
            int[] disc = DISCS[i];
            int r = disc[RADIUS], span = HEIGHT + 2 * r;
            double angle = phase[i] + TURN * t / (FADE_SECONDS + Math.abs(disc[RISE]));
            float x = disc[X] + offset[i] + disc[DIRECTION] * SWAY * (float) Math.sin(TURN * t / (SWAY_SECONDS + i));
            // Wrap only when the entire feather is outside the picture.
            float y = (disc[Y] + r + span - t * disc[RISE] % span) % span - r;
            int alpha = (int) Math.round(disc[dark ? NIGHT_PEAK : DAY_PEAK] * (0.65 + 0.35 * Math.cos(angle)));
            // Fade into a halo instead of stacking two highlights behind light text.
            if (dark) {
                for (int j = 0; j < FLARES.length; j++) {
                    double distance = Math.hypot(x - flareX[j], y - flareY[j]);
                    alpha = (int) Math.round(alpha * Art.smooth((distance - r) / FLARES[j][RADIUS]));
                }
            }
            stamp(canvas, disc[BLUE] == 1 ? art.blue : art.lilac, x, y, r, r, alpha);
        }
        canvas.restore();
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(android.graphics.ColorFilter f) { }
    @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
}
