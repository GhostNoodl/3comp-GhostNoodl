package io.github.zakuro.android;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;

/**
 * A frame that draws the game picker's cursor round one of its descendants: a blue rounded line with a soft bloom
 * (a blurred copy of the line), breathing slowly. It glides to a new target. On a choice it flashes twice (off, on,
 * off, on), as a menu item does on a Mac, and then the choice runs.
 *
 * <p>The cursor is drawn after the frame's children, round the target's bounds in this frame's coordinates (read at
 * each frame, so it follows scrolling and layout), and may stand out of the target by its glow: give the frame room
 * (padding or margins) where a target touches its edge.
 */
final class CursorFrame extends FrameLayout {
    /** One breath of the glow, and how far the glow fades between breaths. */
    private static final long BREATH_MS = 1600;
    private static final float BREATH_LOW = 0.55f;
    /** The glide to a new target. */
    private static final long GLIDE_MS = 120;
    /** The double flash: four steps of this length (off, on, off, on), then the choice. */
    private static final long FLASH_STEP_MS = 60;
    private static final int FLASH_STEPS = 4;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float stroke, gap, radius;
    private View target;
    /** Where the cursor is drawn (gliding) and where it was when the glide began. */
    private final RectF shown = new RectF(), from = new RectF(), goal = new RectF();
    /** The glow's own alpha in the look (the breath scales it). */
    private int glowAlpha;
    private final Rect scratch = new Rect();
    private long glideStartMs;
    private long flashStartMs;
    private Runnable afterFlash;
    private long flashStepMs;
    private final Runnable finishFlash = () -> {
        Runnable run = afterFlash;
        afterFlash = null;
        invalidate();
        if (run != null) run.run();
    };
    private final ValueAnimator breath = ValueAnimator.ofFloat(0f, 1f);
    /** The target is marked only while it flashes (a button chosen), not while it is merely pointed at. */
    private boolean onlyWhileFlashing, offer;
    private final ValueAnimator bump = ValueAnimator.ofFloat(0f, 1f);
    private float bumpX, bumpY;
    private int dx, dy;
    private CartStage carts;

    CursorFrame(Context c, Glass.Look look, float radiusDp) {
        super(c);
        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);
        stroke = Glass.dp(c, 3);
        gap = Glass.dp(c, 3);
        radius = Glass.dp(c, radiusDp) + gap;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(stroke);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeWidth(stroke * 2.5f);
        glow.setMaskFilter(new BlurMaskFilter(Glass.dp(c, 9), BlurMaskFilter.Blur.NORMAL));
        setLook(look);
        breath.setDuration(BREATH_MS);
        breath.setRepeatCount(ValueAnimator.INFINITE);
        breath.setRepeatMode(ValueAnimator.REVERSE);
        breath.addUpdateListener(a -> invalidate());
        bump.setDuration(Glass.BUMP_MS);
        bump.setInterpolator(Glass.EASE);
        bump.addUpdateListener(a -> {
            float t = a.getAnimatedFraction();
            float offset = t >= 1f ? 0f : 2f * gap * (float) Math.sin(t * Math.PI);
            offsetBump(dx * offset, dy * offset);
        });
    }

    void bump(int x, int y, CartStage stage) {
        if (!Glass.canAnimate(this)) return;
        stopBump();
        dx = x; dy = y; carts = stage;
        bump.start();
    }

    private void offsetBump(float x, float y) {
        bumpX = x; bumpY = y;
        if (carts != null) carts.bump(x, y);
        invalidate();
    }

    void stopBump() {
        bump.cancel();
        if (bumpX != 0f || bumpY != 0f) offsetBump(0f, 0f);
        carts = null;
    }

    /** Before the frame is shown: no cursor at rest (and no breathing to draw), only the flash. */
    void markOnlyWhileFlashing() { onlyWhileFlashing = true; }

    void setLook(Glass.Look look) {
        line.setColor(look.cursor);
        glow.setColor(look.cursorGlow);
        glowAlpha = look.cursorGlow >>> 24;
        invalidate();
    }

    /** The view the cursor marks (a descendant of this frame), or null for none. */
    void point(View next) {
        if (next != target || offer) follow(next, false);
    }

    /** While arranging, the same tile can move to a new slot. A second ring marks a folder offer. */
    void follow(View next, boolean offered) {
        offer = offered;
        stopBump();
        boolean had = target != null && !shown.isEmpty();
        target = next;
        updateBreath();
        if (had && !onlyWhileFlashing && Glass.canAnimate(this)) { from.set(shown); glideStartMs = SystemClock.uptimeMillis(); }
        else glideStartMs = 0;
        invalidate();
    }

    View target() { return target; }

    /** The double flash on the target, then then (on the main thread). A second choice during a flash is dropped. */
    void flash(Runnable then) {
        if (afterFlash != null) return;
        stopBump();
        flashStepMs = Math.round(FLASH_STEP_MS * Math.min(1f, Glass.motionScale()));
        if (target == null || flashStepMs == 0) { then.run(); return; }
        afterFlash = then;
        flashStartMs = SystemClock.uptimeMillis();
        postDelayed(finishFlash, flashStepMs * FLASH_STEPS);
        invalidate();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) updateBreath();
        else { breath.cancel(); stopBump(); }
    }

    private void updateBreath() {
        if (active && target != null && !onlyWhileFlashing && isShown() && getWindowVisibility() == VISIBLE && ValueAnimator.areAnimatorsEnabled()) {
            if (!breath.isStarted()) breath.start();
        } else breath.cancel();
    }

    @Override protected void onDetachedFromWindow() {
        stopBump();
        breath.cancel();
        cancelFlash();
        super.onDetachedFromWindow();
    }

    void cancelFlash() {
        removeCallbacks(finishFlash);
        afterFlash = null;
        invalidate();
    }

    /** Whether the cursor is drawn: not while another one (a window's) has the controller. */
    private boolean active = true;

    void setActive(boolean on) {
        if (active == on) return;
        active = on;
        if (!on) stopBump();
        updateBreath();
        invalidate();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        View t = target;
        if (!active || t == null || !t.isShown() || t.getWidth() == 0 || (onlyWhileFlashing && afterFlash == null)) return;
        t.getDrawingRect(scratch);
        offsetDescendantRectToMyCoords(t, scratch);
        goal.set(scratch.left - gap, scratch.top - gap, scratch.right + gap, scratch.bottom + gap);
        long now = SystemClock.uptimeMillis();
        float duration = GLIDE_MS * Glass.motionScale();
        float glide = glideStartMs == 0 || duration == 0f ? 1f : Math.min(1f, (now - glideStartMs) / duration);
        float eased = 1f - (1f - glide) * (1f - glide);
        shown.set(from.left + (goal.left - from.left) * eased, from.top + (goal.top - from.top) * eased,
                from.right + (goal.right - from.right) * eased, from.bottom + (goal.bottom - from.bottom) * eased);
        if (glide < 1f) postInvalidateOnAnimation();
        if (afterFlash != null) {
            long step = (now - flashStartMs) / flashStepMs;
            postInvalidateOnAnimation();
            if (step % 2 == 0) return; // off
        }
        float level = onlyWhileFlashing || !breath.isStarted() ? 1f : BREATH_LOW + (1f - BREATH_LOW) * breath.getAnimatedFraction();
        glow.setAlpha(Math.round(glowAlpha * level));
        shown.offset(bumpX, bumpY);
        canvas.drawRoundRect(shown, radius, radius, glow);
        canvas.drawRoundRect(shown, radius, radius, line);
        if (offer) {
            goal.set(shown);
            goal.inset(2 * gap, 2 * gap);
            canvas.drawRoundRect(goal, radius, radius, line);
        }
        shown.offset(-bumpX, -bumpY);
    }
}
