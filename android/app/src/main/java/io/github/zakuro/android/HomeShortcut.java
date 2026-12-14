package io.github.zakuro.android;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.util.Log;
import java.util.Collections;

/** An icon on the device's home screen that starts one game, from the picker's options and at the end of setup. */
final class HomeShortcut {
    private static final int ICON_PX = 192;

    private HomeShortcut() { }

    /**
     * Asks the launcher to pin an icon that starts the game straight away (GamePicker.EXTRA_LAUNCH), with the game's own
     * HOME Menu icon from the player's file and its name. The launcher shows its own confirmation. Says what happened.
     */
    static String add(Context c, String id) {
        ShortcutManager shortcuts = c.getSystemService(ShortcutManager.class);
        if (shortcuts == null || !shortcuts.isRequestPinShortcutSupported()) return "This device's launcher can't add icons for apps.";
        EmblemGames.Entry entry = EmblemGames.entry(id);
        Bitmap icon = CartArt.icon(c, id);
        Icon picture = icon != null ? Icon.createWithBitmap(Bitmap.createScaledBitmap(icon, ICON_PX, ICON_PX, true))
                : Icon.createWithResource(c, c.getApplicationInfo().icon);
        Intent launch = new Intent(Intent.ACTION_MAIN).setClass(c, GamePicker.class).putExtra(GamePicker.EXTRA_LAUNCH, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ShortcutInfo info = new ShortcutInfo.Builder(c, "game-" + id)
                .setShortLabel(entry.name).setLongLabel(entry.name).setIcon(picture).setIntent(launch).build();
        try {
            // an icon added before keeps its place; its picture and name are brought up to date
            for (ShortcutInfo pinned : shortcuts.getPinnedShortcuts()) if (pinned.getId().equals(info.getId())) {
                shortcuts.updateShortcuts(Collections.singletonList(info));
                return entry.name + " already has an icon on the home screen.";
            }
            return shortcuts.requestPinShortcut(info, null) ? "The launcher asks where to put the icon." : "The launcher didn't take the icon.";
        } catch (IllegalStateException | IllegalArgumentException e) {
            Log.w("EmblemDS", "Pinning a shortcut for " + id, e);
            return "The launcher didn't take the icon: " + e.getMessage();
        }
    }
}
