package io.github.zakuro.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The look of EmblemDS's front end, in a dark and a light version (Look, chosen by the Look setting or the system):
 * frosted glass over the look's wallpaper. Every panel is a tint with a sheen from the top,
 * a fine edge and the same corners; rows are lighter glass that turns the cursor's blue when chosen. The picker, a
 * game's page and the update download use it directly; dialogs, the settings and the in-game menu take its colours
 * through Palette, and its font through useFont.
 *
 * <p>The glass is not a live blur: the wallpaper behind it is soft already, so a panel over it only has to tint it. Only the moving ground needs regular redraws.
 */
final class Glass {
    private Glass() { }

    static final int PANEL_RADIUS = 22, ROW_RADIUS = 16, CHIP_RADIUS = 12;

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    /** For motion timed outside ValueAnimator. Before API 33 only the on/off state is public. */
    static float motionScale() {
        if (android.os.Build.VERSION.SDK_INT >= 33) return android.animation.ValueAnimator.getDurationScale();
        return android.animation.ValueAnimator.areAnimatorsEnabled() ? 1f : 0f;
    }

    private static GradientDrawable fill(Context c, int top, int bottom, int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        g.setCornerRadius(dp(c, radius));
        return g;
    }

    private static GradientDrawable edge(Context c, int color, float width, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0);
        g.setCornerRadius(dp(c, radius));
        g.setStroke(Math.max(1, dp(c, width)), color);
        return g;
    }

    private static GradientDrawable solid(Context c, int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radius));
        return g;
    }

    /** A row of a list on glass: a tile, tinted with the cursor's blue and edged with it when chosen or pressed. */
    static Drawable row(Context c, Look look) {
        return control(c, look, ROW_RADIUS, true);
    }

    /** Plain buttons keep the glass beneath them visible until pressed or focused. */
    static Drawable control(Context c, Look look, int radius, boolean tiled) {
        StateListDrawable states = new StateListDrawable();
        Drawable chosen = accent(c, look, radius, 2f);
        states.addState(new int[]{android.R.attr.state_activated}, chosen);
        states.addState(new int[]{android.R.attr.state_focused}, chosen);
        states.addState(new int[]{android.R.attr.state_pressed}, chosen);
        states.addState(new int[]{}, tiled ? tile(c, look, radius) : new android.graphics.drawable.ColorDrawable(0));
        return states;
    }

    static Drawable accent(Context c, Look look, int radius, float width) {
        return new LayerDrawable(new Drawable[]{solid(c, look.chosen(), radius), edge(c, look.cursor, width, radius)});
    }

    /** The main button of a page: solid blue, with a bright edge when focused or pressed. */
    static Drawable primary(Context c, Look look) {
        StateListDrawable states = new StateListDrawable();
        Drawable lit = new LayerDrawable(new Drawable[]{solid(c, look.cursor, ROW_RADIUS), edge(c, look.onAccent(), 2f, ROW_RADIUS)});
        states.addState(new int[]{android.R.attr.state_focused}, lit);
        states.addState(new int[]{android.R.attr.state_pressed}, lit);
        states.addState(new int[]{}, solid(c, look.cursor, ROW_RADIUS));
        return states;
    }

    /** The app's name as players see it. */
    static final String APP_NAME = "3comp";

    /** The version as shown after the app's name: the manifest's versionName and versionCode ("v1.0.0-12"). */
    static String shownVersion(Context c) {
        android.content.pm.PackageInfo app;
        try { app = c.getPackageManager().getPackageInfo(c.getPackageName(), 0); }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { throw new IllegalStateException("No package info for " + c.getPackageName(), e); }
        return "v" + app.versionName + "-" + app.getLongVersionCode();
    }

    /** The app's name, followed by its version, smaller and muted ("3comp  v1.0.0-12"). */
    static TextView brand(Context c, Look look) {
        TextView t = label(c, look, APP_NAME, 14, SEMIBOLD, look.ink);
        String name = t.getText().toString(), version = "  " + shownVersion(c);
        android.text.SpannableString s = new android.text.SpannableString(name + version);
        s.setSpan(new android.text.style.ForegroundColorSpan(look.muted), name.length(), s.length(), 0);
        t.setText(withMark(c, s));
        return t;
    }

    private static final String MARK_DRAWABLE = "exalt_mark";
    /** The gap between the mark and the text after it, in ems of that text. */
    private static final float MARK_GAP_EM = 0.35f;

    /** The app's mark. */
    static Drawable mark(Context c) {
        int id = c.getResources().getIdentifier(MARK_DRAWABLE, "drawable", c.getPackageName());
        if (id == 0) throw new IllegalStateException("No drawable " + MARK_DRAWABLE + " in " + c.getPackageName());
        return c.getDrawable(id);
    }

    /** The text with the app's mark ahead of it, in the line: the mark follows the text's size and alignment. */
    static CharSequence withMark(Context c, CharSequence text) {
        android.text.SpannableStringBuilder s = new android.text.SpannableStringBuilder("\uFFFC").append(text);
        s.setSpan(new MarkSpan(mark(c)), 0, 1, 0);
        return s;
    }

    /** Draws the mark as tall as the line of text it sits in, centred on that line, with a gap after it. */
    private static final class MarkSpan extends android.text.style.ReplacementSpan {
        private final Drawable mark;

        MarkSpan(Drawable mark) { this.mark = mark; }

        private static int height(Paint p) { Paint.FontMetricsInt m = p.getFontMetricsInt(); return m.descent - m.ascent; }

        private int width(Paint p) { return Math.round(height(p) * mark.getIntrinsicWidth() / (float) mark.getIntrinsicHeight()); }

        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            return width(p) + Math.round(p.getTextSize() * MARK_GAP_EM);
        }

        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int baseline, int bottom, Paint p) {
            Paint.FontMetricsInt m = p.getFontMetricsInt();
            mark.setBounds(0, 0, width(p), height(p));
            canvas.save();
            canvas.translate(x, baseline + m.ascent);
            mark.draw(canvas);
            canvas.restore();
        }
    }

    /** Bright marks (a white wordmark on clear ground) are the ones lost on the light look's glass. */
    private static final float WHITE_MARK_LIGHTNESS = 0.75f;
    private static final int MARK_SAMPLES = 32;
    private static final java.util.Map<Bitmap, Boolean> WHITE_MARKS = new java.util.WeakHashMap<>();

    /**
     * Whether a picture is a white mark on clear ground (most game wordmarks): its visible pixels are light on average,
     * so on the light look it has to be tinted to show. Coloured or dark marks, and opaque pictures, are not.
     */
    static synchronized boolean whiteMark(Bitmap b) {
        if (b == null || !b.hasAlpha() || b.isRecycled()) return false;
        Boolean cached = WHITE_MARKS.get(b);
        if (cached != null) return cached;
        int w = b.getWidth(), h = b.getHeight();
        int cols = Math.min(w, MARK_SAMPLES), rows = Math.min(h, MARK_SAMPLES);
        Bitmap sample = Bitmap.createScaledBitmap(b, cols, rows, false);
        int[] pixels = new int[cols * rows];
        sample.getPixels(pixels, 0, cols, 0, 0, cols, rows);
        if (sample != b) sample.recycle();
        double lightness = 0;
        int seen = 0;
        boolean clear = false;
        for (int p : pixels) {
            int alpha = Color.alpha(p);
            if (alpha == 0) clear = true;
            if (alpha < 128) continue;
            lightness += (Color.red(p) * 0.299 + Color.green(p) * 0.587 + Color.blue(p) * 0.114) / 255;
            seen++;
        }
        boolean white = clear && seen > 0 && lightness / seen > WHITE_MARK_LIGHTNESS;
        WHITE_MARKS.put(b, white);
        return white;
    }

    /** Shows a game's mark in an ImageView: a white mark takes the text's colour on the light look. */
    static void showMark(android.widget.ImageView view, Look look, Bitmap mark) {
        view.setImageBitmap(mark);
        if (!look.dark && whiteMark(mark)) view.setColorFilter(look.ink, android.graphics.PorterDuff.Mode.SRC_IN);
        else view.clearColorFilter();
    }

    /**
     * The front end's font on every text of a view tree built without it (dialogs, the settings, the in-game menu):
     * bold text takes the semibold weight. Text already in the font is left as it is.
     */
    static void useFont(View root) {
        if (root instanceof TextView) {
            TextView t = (TextView) root;
            Typeface now = t.getTypeface();
            boolean bold = now != null && (now.isBold() || now.getWeight() >= SEMIBOLD);
            Typeface font = font(root.getContext(), bold ? SEMIBOLD : REGULAR);
            if (now != font && !FONTS.containsValue(now)) t.setTypeface(font);
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) useFont(group.getChildAt(i));
        }
    }

    // --- the game picker's look: a home-menu style in a dark and a light version ----------------------------

    /**
     * The game picker's colours (its top view, grid and windows), in a dark and a light version. The picker's glass
     * is clear and rounded with a blue cursor; the gold above stays the brand's and the other screens' look.
     */
    static final class Look {
        final boolean dark;
        /** The splash gradient, top to bottom. */
        final int groundTop, groundBottom;
        /** A pane: its tint, its sheen from the top, its edge. */
        final int tint, sheenTop, sheenBottom, edge;
        /** A tile of the grid or a row of a window: its fill and edge. */
        final int tile, tileEdge;
        final int ink, muted, faint;
        /** The cursor's line and its glow. */
        final int cursor, cursorGlow;

        Look(boolean dark, int groundTop, int groundBottom, int tint, int sheenTop, int sheenBottom, int edge,
                int tile, int tileEdge, int ink, int muted, int faint, int cursor, int cursorGlow) {
            this.dark = dark; this.groundTop = groundTop; this.groundBottom = groundBottom;
            this.tint = tint; this.sheenTop = sheenTop; this.sheenBottom = sheenBottom; this.edge = edge; this.tile = tile; this.tileEdge = tileEdge;
            this.ink = ink; this.muted = muted; this.faint = faint; this.cursor = cursor; this.cursorGlow = cursorGlow;
        }

        /** The colour of text and marks on the cursor's blue. */
        int onAccent() { return 0xFFFFFFFF; }
        /** A chosen row's fill: the cursor's blue, faint. */
        int chosen() { return (cursor & 0x00FFFFFF) | 0x33000000; }
        int danger() { return dark ? 0xFFFF8A94 : 0xFFC62828; }
        /** Opaque surfaces for dialogs and the settings (Palette), and the in-game menu's panel, top to bottom. */
        int surface() { return dark ? 0xFF141C38 : 0xFFF4F7FC; }
        int raised() { return dark ? 0xFF1C2648 : 0xFFFFFFFF; }
        int border() { return dark ? 0xFF2E3B66 : 0xFFC9D4E6; }
        int soft() { return dark ? 0xFF1D3560 : 0xFFDCEBFD; }
        int panelTop() { return dark ? 0xF5131B3A : 0xF5F7F9FD; }
        int panelBottom() { return dark ? 0xF50A0F22 : 0xF5E3EAF5; }
    }

    static final Look DARK = new Look(true, 0xFF0B1330, 0xFF050916, 0x66101A3A, 0x2EFFFFFF, 0x0AFFFFFF, 0x47FFFFFF,
            0x1FFFFFFF, 0x2EFFFFFF, 0xFFFFFFFF, 0xFFAFB9D6, 0xFF7A829C, 0xFF3FA9FF, 0xB33FA9FF);
    static final Look LIGHT = new Look(false, 0xFFF4F7FC, 0xFFDCE6F3, 0xCCFFFFFF, 0x80FFFFFF, 0x1AFFFFFF, 0x33203A70,
            0xCCFFFFFF, 0x26203A70, 0xFF1B2540, 0xFF5A6785, 0xFF8A93AA, 0xFF2C8CF0, 0x992C8CF0);

    /** The picker's theme setting: follow the system, or always dark or light. */
    enum Theme { SYSTEM, DARK, LIGHT }

    private static final String THEME_PREF = "picker_theme";

    static Theme theme(Context c) {
        String saved = Exalt.prefs(c).getString(THEME_PREF, Theme.SYSTEM.name());
        for (Theme t : Theme.values()) if (t.name().equals(saved)) return t;
        return Theme.SYSTEM;
    }

    static void setTheme(Context c, Theme theme) { Exalt.prefs(c).edit().putString(THEME_PREF, theme.name()).apply(); }

    /** The picker's look now: the setting, or the system's night mode. */
    static Look look(Context c) {
        Theme t = theme(c);
        if (t == Theme.SYSTEM) {
            int night = c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            return night == android.content.res.Configuration.UI_MODE_NIGHT_NO ? LIGHT : DARK;
        }
        return t == Theme.LIGHT ? LIGHT : DARK;
    }

    static final int REGULAR = 400, MEDIUM = 500, SEMIBOLD = 600, BOLD = 700;
    private static final java.util.Map<Integer, Typeface> FONTS = new java.util.HashMap<>();

    /**
     * The picker's font, Cal Sans Text UI (assets/fonts, SIL OFL 1.1), at a weight; the system's sans-serif in a build
     * without it (the Zakuroishi flavor). Characters it lacks (Japanese) come from the system's fonts.
     */
    static synchronized Typeface font(Context c, int weight) {
        Typeface cached = FONTS.get(weight);
        if (cached != null) return cached;
        String name = weight >= BOLD ? "Bold" : weight >= SEMIBOLD ? "SemiBold" : weight >= MEDIUM ? "Medium" : "Regular";
        String path = "fonts/CalSansTextUI-" + name + ".ttf";
        Typeface font;
        if (assetExists(c, path)) font = Typeface.createFromAsset(c.getAssets(), path);
        else {
            android.util.Log.i("EmblemDS", "No " + path + " in this build: the picker uses the system font");
            font = Typeface.create(Typeface.SANS_SERIF, weight, false);
        }
        FONTS.put(weight, font);
        return font;
    }

    private static boolean assetExists(Context c, String path) {
        try (java.io.InputStream in = c.getAssets().open(path)) { return true; }
        catch (java.io.IOException e) { return false; }
    }

    /** A picture of the picker's (assets/picker: white icons), or null in a build without it. */
    static Bitmap picture(Context c, String path) {
        if (!assetExists(c, path)) return null;
        try (java.io.InputStream in = c.getAssets().open(path)) { return android.graphics.BitmapFactory.decodeStream(in); }
        catch (java.io.IOException e) { throw new IllegalStateException("Reading the picker's " + path, e); }
    }

    private static final java.util.Map<String, Bitmap> ICONS = new java.util.HashMap<>();

    /**
     * One of the picker's white icons (assets/picker, tinted where shown), read once and kept: they are small
     * (128 px) and shown again with every game. Null in a build without it.
     */
    static synchronized Bitmap icon(Context c, String path) {
        if (!ICONS.containsKey(path)) ICONS.put(path, picture(c, path));
        return ICONS.get(path);
    }

    /** A pane of the picker's glass in a look: tint, sheen, edge. */
    static Drawable pane(Context c, Look look, int radius) {
        GradientDrawable tint = new GradientDrawable();
        tint.setColor(look.tint);
        tint.setCornerRadius(dp(c, radius));
        return new LayerDrawable(new Drawable[]{tint, fill(c, look.sheenTop, look.sheenBottom, radius), edge(c, look.edge, 1.2f, radius)});
    }

    /** A tile or row of the picker in a look: lighter glass with a fine edge (the cursor marks the chosen one). */
    static Drawable tile(Context c, Look look, int radius) {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(look.tile);
        fill.setCornerRadius(dp(c, radius));
        return new LayerDrawable(new Drawable[]{fill, edge(c, look.tileEdge, 1f, radius)});
    }

    /** A scroll area's overflow fades at its edges, and ends there: a frame that lets its children draw outside (CursorFrame) showed it again below the fade. */
    static void fadeEdges(android.widget.ScrollView scroll) {
        scroll.setOutlineProvider(android.view.ViewOutlineProvider.BOUNDS);
        scroll.setClipToOutline(true);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(scroll.getContext(), 16));
    }

    /** Text of the picker's, in its font. */
    static TextView label(Context c, Look look, String text, float sp, int weight, int color) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(font(c, weight));
        t.setIncludeFontPadding(false);
        return t;
    }

    static final int GLIDE_MS = 180;
    static final int BUMP_MS = 160, FINISH_MS = 450;
    static final int SWING_MS = 400, RISE_MS = 200, QUICK_MS = 120;
    static final DecelerateInterpolator EASE = new DecelerateInterpolator();

    static boolean canAnimate(View v) {
        return v.isShown() && v.getWindowVisibility() == View.VISIBLE && android.animation.ValueAnimator.areAnimatorsEnabled();
    }

    static void rise(View v, int distance, int delay) {
        v.setTranslationY(distance);
        v.setAlpha(0f);
        v.animate().translationY(0f).alpha(1f).setStartDelay(delay).setDuration(RISE_MS).setInterpolator(EASE).start();
    }

    static void finishRise(View v) {
        v.animate().cancel();
        v.animate().setStartDelay(0);
        v.setTranslationY(0f);
        v.setAlpha(1f);
    }

    /** Settings comes down from the gear, other cards rise into place. */
    static void open(View v, boolean fromTop) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        v.setTranslationY(dp(v.getContext(), fromTop ? -10 : 10));
        v.setAlpha(0f); v.setScaleX(0.96f); v.setScaleY(0.96f);
        v.animate().translationY(0f).alpha(1f).scaleX(1f).scaleY(1f).setDuration(GLIDE_MS).setInterpolator(EASE).start();
        v.addOnAttachStateChangeListener(RESET_SCALE);
    }

    static void pop(View v) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        v.animate().cancel();
        v.setScaleX(0.78f); v.setScaleY(0.78f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(GLIDE_MS).setInterpolator(EASE).start();
        v.addOnAttachStateChangeListener(RESET_SCALE);
    }

    private static final View.OnAttachStateChangeListener RESET_SCALE = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View v) { }
        @Override public void onViewDetachedFromWindow(View v) {
            finishRise(v);
            v.setScaleX(1f); v.setScaleY(1f);
            v.removeOnAttachStateChangeListener(this);
        }
    };

    /** The whole row takes the press and announces the state. Only the knob moves. */
    static final class Toggle extends View {
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean on;
        private android.animation.ValueAnimator slide;

        Toggle(Context c, Look look, boolean on) {
            super(c);
            this.on = on;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setBackground(on ? solid(c, look.cursor, CHIP_RADIUS) : tile(c, look, CHIP_RADIUS));
            knob.setColor(on ? look.onAccent() : look.muted);
        }

        void describe(View row, String label, String state) {
            row.setContentDescription(label);
            row.setStateDescription(state);
            row.setAccessibilityDelegate(new AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.Switch.class.getName());
                    info.setCheckable(true);
                    info.setChecked(on);
                }
            });
        }

        void travel() {
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
            slide = android.animation.ValueAnimator.ofFloat(0f, 1f);
            slide.setDuration(GLIDE_MS);
            slide.setInterpolator(EASE);
            slide.addUpdateListener(a -> invalidate());
            slide.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            float r = getHeight() / 2f;
            float t = slide == null ? 1f : slide.getAnimatedFraction();
            canvas.drawCircle(r + (getWidth() - 2f * r) * (on ? t : 1f - t), r, r * 0.72f, knob);
        }

        @Override protected void onDetachedFromWindow() {
            if (slide != null) { slide.cancel(); slide = null; }
            super.onDetachedFromWindow();
        }
    }

    /** The parent keeps drawing the old card after its input host has gone. GL surfaces come back last. */
    static final class WindowHost extends android.widget.FrameLayout {
        private View outgoing;
        private Runnable restore;

        /** The picker moves its own cursor: with Android's focus here, the first D-pad press would light up the whole screen. */
        WindowHost(Context c) {
            super(c);
            setFocusable(false);
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        }

        boolean closing() { return outgoing != null; }

        void close(Runnable showSurface) {
            View card = getChildAt(0);
            boolean animate = card != null && card.isLaidOut() && Glass.canAnimate(card);
            // Detaching settles an entrance. Keep its current opacity and size for an immediate reversal.
            float alpha = animate ? card.getAlpha() : 1f, size = animate ? card.getScaleX() : 1f;
            float y = animate ? card.getTranslationY() : 0f;
            removeAllViews();
            setVisibility(GONE);
            if (!animate) { showSurface.run(); return; }
            outgoing = card;
            restore = showSurface;
            ((android.view.ViewGroup) getParent()).getOverlay().add(card);
            card.setTranslationY(y); card.setAlpha(alpha); card.setScaleX(size); card.setScaleY(size);
            card.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(QUICK_MS).setInterpolator(EASE)
                    .withEndAction(this::finishExit).start();
        }

        void finishExit() {
            if (outgoing == null) return;
            outgoing.animate().cancel();
            ((android.view.ViewGroup) getParent()).getOverlay().remove(outgoing);
            outgoing = null;
            restore.run();
            restore = null;
        }

        @Override protected void onDetachedFromWindow() { finishExit(); super.onDetachedFromWindow(); }
    }

    /** New words settle inside stationary glass. Repeated moves keep the text readable and never stack. */
    static final class Content extends LinearLayout {
        Content(Context c) { super(c); setOrientation(VERTICAL); }

        void enter(boolean forward) {
            if (!Glass.canAnimate(this)) { settle(); return; }
            if (getTranslationY() != 0f) return;
            setTranslationY(dp(getContext(), forward ? 6 : -6));
            animate().translationY(0f).setDuration(GLIDE_MS).setInterpolator(EASE).start();
        }

        void settle() {
            animate().cancel();
            setTranslationY(0f); setAlpha(1f); setScaleX(1f); setScaleY(1f);
        }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            if (!visible) settle();
        }

        @Override protected void onDetachedFromWindow() { settle(); super.onDetachedFromWindow(); }
    }
}
