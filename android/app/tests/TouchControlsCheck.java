package io.github.zakuro.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Host checks of the touch controls' presets (TouchControls): on phone-shaped windows each preset has every group,
 * inside the window, none over another, and upright none over the screens at the top.
 */
public final class TouchControlsCheck {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    /** width, height, density: a 20:9 and a 16:9 phone, and a 4:3 tablet. */
    private static final float[][] WINDOWS = {{2400, 1080, 2.75f}, {1920, 1080, 2.625f}, {2048, 1536, 2f}};

    public static void main(String[] args) {
        int checked = 0;
        for (float[] w : WINDOWS) for (boolean upright : new boolean[] {false, true}) {
            int width = (int) (upright ? w[1] : w[0]), height = (int) (upright ? w[0] : w[1]);
            int screensBottom = upright ? TouchControls.area(width, height)[0] : 0;
            for (Map.Entry<String, Map<TouchControls.Part, TouchControls.Place>> preset : TouchControls.presets(upright).entrySet()) {
                String where = preset.getKey() + " on " + width + "x" + height;
                List<int[]> frames = new ArrayList<>();
                List<TouchControls.Part> parts = new ArrayList<>();
                for (TouchControls.Part part : TouchControls.Part.values()) {
                    TouchControls.Place place = preset.getValue().get(part);
                    check(place != null, where + " has no place for " + part);
                    int[] f = TouchControls.frame(part, place, width, height, w[2]);
                    check(f[0] >= 0 && f[1] >= 0 && f[0] + f[2] <= width && f[1] + f[3] <= height, where + ": " + part + " outside the window");
                    // on a tablet held upright the screens leave too little room: the controls may sit over the bottom screen
                    if (upright && w[0] / w[1] > 1.5f) check(f[1] >= screensBottom, where + ": " + part + " over the screens");
                    for (int i = 0; i < frames.size(); i++) {
                        int[] o = frames.get(i);
                        boolean apart = f[0] >= o[0] + o[2] || o[0] >= f[0] + f[2] || f[1] >= o[1] + o[3] || o[1] >= f[1] + f[3];
                        check(apart, where + ": " + part + " over " + parts.get(i));
                    }
                    frames.add(f); parts.add(part);
                }
                checked++;
            }
        }
        System.out.println("Touch control presets ok: " + checked + " arrangements, no group over another");
    }
}
