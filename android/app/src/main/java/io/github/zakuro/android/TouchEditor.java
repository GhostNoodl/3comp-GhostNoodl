package io.github.zakuro.android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Arranging the touch controls for the way the phone is held now: drag a group to move it, tap one and use Smaller and
 * Bigger to size it, or step through the presets. Save keeps a preset as chosen, or the arrangement as Custom
 * (TouchControls). Shown over the paused game in a window of its own; done says it closed (saved: whether to show the
 * controls again from what was kept).
 */
@SuppressLint("ViewConstructor")
final class TouchEditor extends FrameLayout {
    interface Done { void closed(boolean saved); }

    private final boolean upright;
    private final Done done;
    private final float density;
    private final Map<TouchControls.Part, TouchControls.Place> places = new EnumMap<>(TouchControls.Part.class);
    private final List<TouchControls.PartView> views = new ArrayList<>();
    private final TextView presetButton;
    /** The chosen preset's name, or CUSTOM once a group was moved or sized. */
    private String preset;
    private TouchControls.Part selected;
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final float SCALE_STEP = 0.1f;

    /** parts: the groups Game shows now, which are the ones arranged. */
    TouchEditor(Context c, boolean upright, java.util.Set<TouchControls.Part> parts, Done done) {
        super(c);
        this.upright = upright; this.done = done;
        density = c.getResources().getDisplayMetrics().density;
        setBackgroundColor(0x99000000);
        setWillNotDraw(false);
        outline.setStyle(Paint.Style.STROKE); outline.setStrokeWidth(3 * density);
        Glass.Look look = Glass.look(c);
        outline.setColor(look.cursor);
        preset = TouchControls.chosen(c, upright);
        places.putAll(TouchControls.arrangement(c, upright));
        for (TouchControls.Part part : parts) {
            TouchControls.PartView view = new TouchControls.PartView(c, part, null, false);
            view.setOnTouchListener(dragger(part));
            views.add(view);
            addView(view, new LayoutParams(0, 0));
        }

        LinearLayout bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER);
        // solid under the glass: a control dragged beneath the bar must not show through its words
        android.graphics.drawable.GradientDrawable base = new android.graphics.drawable.GradientDrawable();
        base.setColor(look.raised());
        base.setCornerRadius(Glass.dp(c, Glass.ROW_RADIUS));
        bar.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{base, Glass.pane(c, look, Glass.ROW_RADIUS)}));
        int pad = Math.round(6 * density);
        bar.setPadding(pad, pad, pad, pad);
        presetButton = button(c, look, "", () -> nextPreset());
        bar.addView(presetButton);
        bar.addView(button(c, look, "Smaller", () -> resize(-SCALE_STEP)));
        bar.addView(button(c, look, "Bigger", () -> resize(SCALE_STEP)));
        bar.addView(button(c, look, "Cancel", this::cancel));
        bar.addView(button(c, look, "Save", this::save));
        android.widget.HorizontalScrollView tools = new android.widget.HorizontalScrollView(c);
        tools.addView(bar);
        addView(tools, new LayoutParams(-2, -2, Gravity.CENTER));
        showPreset();
    }

    private TextView button(Context c, Glass.Look look, String label, Runnable run) {
        TextView b = Glass.label(c, look, label, 15, Glass.SEMIBOLD, look.ink);
        int h = Math.round(14 * density), v = Math.round(10 * density);
        b.setBackground(Glass.control(c, look, Glass.CHIP_RADIUS, false));
        b.setGravity(Gravity.CENTER);
        b.setPadding(h, v, h, v);
        b.setMinimumHeight(Glass.dp(c, 48));
        b.setOnClickListener(x -> { if (isAttachedToWindow()) run.run(); });
        return b;
    }

    private void showPreset() { presetButton.setText("Preset: " + preset + "  ▸"); }

    private void nextPreset() {
        List<String> names = new ArrayList<>(TouchControls.presets(upright).keySet());
        int at = names.indexOf(preset);
        preset = names.get((at + 1) % names.size());
        places.putAll(TouchControls.presets(upright).get(preset));
        showPreset();
        requestLayout();
    }

    private void resize(float by) {
        if (selected == null) return;
        TouchControls.Place p = places.get(selected);
        float scale = Math.max(TouchControls.MIN_SCALE, Math.min(TouchControls.MAX_SCALE, p.scale + by));
        places.put(selected, new TouchControls.Place(p.x, p.y, scale));
        custom();
        requestLayout();
    }

    private void custom() { preset = TouchControls.CUSTOM; showPreset(); }

    void cancel() { done.closed(false); }

    private void save() {
        Context c = getContext();
        if (TouchControls.CUSTOM.equals(preset)) TouchControls.saveCustom(c, upright, places);
        else TouchControls.choose(c, upright, preset);
        done.closed(true);
    }

    /** Dragging a group moves its centre with the finger; a touch also selects it for Smaller and Bigger. */
    private View.OnTouchListener dragger(TouchControls.Part part) {
        float[] grab = new float[2];
        return (v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    selected = part; invalidate();
                    grab[0] = e.getRawX(); grab[1] = e.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    TouchControls.Place p = places.get(part);
                    float dx = (e.getRawX() - grab[0]) / getWidth(), dy = (e.getRawY() - grab[1]) / TouchControls.area(getWidth(), getHeight())[1];
                    grab[0] = e.getRawX(); grab[1] = e.getRawY();
                    places.put(part, new TouchControls.Place(clamp(p.x + dx), clamp(p.y + dy), p.scale));
                    custom();
                    requestLayout();
                    return true;
                }
                default: return true;
            }
        };
    }

    private static float clamp(float f) { return Math.max(0f, Math.min(1f, f)); }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        for (TouchControls.PartView view : views) {
            int[] f = TouchControls.frame(view.part, places.get(view.part), getWidth(), getHeight(), density);
            view.layout(f[0], f[1], f[0] + f[2], f[1] + f[3]);
        }
        invalidate();
    }

    @Override protected boolean drawChild(Canvas canvas, View child, long time) {
        boolean more = super.drawChild(canvas, child, time);
        // Keep the whole stroke on screen, underneath the toolbar like the group it surrounds.
        if (child instanceof TouchControls.PartView && ((TouchControls.PartView) child).part == selected) {
            float gap = 4 * density, inset = outline.getStrokeWidth() / 2;
            canvas.drawRoundRect(Math.max(inset, child.getLeft() - gap), Math.max(inset, child.getTop() - gap),
                    Math.min(getWidth() - inset, child.getRight() + gap), Math.min(getHeight() - inset, child.getBottom() + gap),
                    12 * density, 12 * density, outline);
        }
        return more;
    }
}
