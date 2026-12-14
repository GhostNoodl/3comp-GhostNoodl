package io.github.zakuro.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Toast;
import java.util.Locale;

/** "Check for updates", from the in-game menu and the game picker: ask, then download and install (ExaltUpdater). */
final class UpdatePrompt {
    /** The caller's window: where the messages and the question go. All called on the UI thread. */
    interface Window {
        void say(String message);
        AlertDialog.Builder question();
        void show(AlertDialog dialog);
    }

    private static final int NOTES_SHOWN = 600;

    private UpdatePrompt() { }

    static void check(Activity activity, Window window) {
        window.say("Checking for updates…");
        new Thread(() -> {
            String error = null;
            ExaltUpdater.Release r = null;
            try { r = ExaltUpdater.latest(activity); } catch (Exception e) { error = e.getMessage(); }
            ExaltUpdater.Release release = r;
            String failed = error;
            activity.runOnUiThread(() -> {
                if (gone(activity)) return;
                if (failed != null) { window.say("Could not check: " + failed); return; }
                String current = ExaltUpdater.currentVersion(activity);
                if (!ExaltUpdater.newer(release.tag, current)) { window.say(Glass.APP_NAME + " " + Glass.shownVersion(activity) + " is the latest version."); return; }
                String notes = release.notes == null ? "" : release.notes.trim();
                if (notes.length() > NOTES_SHOWN) notes = notes.substring(0, NOTES_SHOWN) + "…";
                window.show(window.question().setTitle("3comp " + release.tag + " is available")
                        .setMessage((notes.isEmpty() ? "" : notes + "\n\n") + String.format(Locale.ROOT,
                                "Download %.0f MB and install it? The app closes to install, so save in a running game first. Games, saves and settings stay.",
                                release.size / 1048576.0))
                        .setPositiveButton("Update", (x, w) -> update(activity, window, release)).setNegativeButton("Not now", null).create());
            });
        }, "exalt-update-check").start();
    }

    private static void update(Activity activity, Window window, ExaltUpdater.Release release) {
        if (!ExaltUpdater.canInstall(activity)) {
            window.say("Allow 3comp to install apps, then choose Check for updates again.");
            ExaltUpdater.openInstallSettings(activity);
            return;
        }
        new Thread(() -> {
            try {
                java.io.File apk = ExaltUpdater.download(activity, release, m -> activity.runOnUiThread(() -> window.say(m)));
                // the player went on to something else: installing now would close it under them
                if (gone(activity)) {
                    activity.runOnUiThread(() -> Toast.makeText(activity.getApplicationContext(),
                            "Update not installed. Choose Check for updates again.", Toast.LENGTH_LONG).show());
                    return;
                }
                activity.runOnUiThread(() -> window.say("Installing " + release.tag + "… 3comp closes when it is done."));
                ExaltUpdater.install(activity, apk, error -> activity.runOnUiThread(() -> { if (error != null) window.say("The update was not installed: " + error); }));
            } catch (Exception e) {
                activity.runOnUiThread(() -> window.say("The update failed: " + e.getMessage()));
            }
        }, "exalt-update").start();
    }

    private static boolean gone(Activity activity) { return activity.isFinishing() || activity.isDestroyed(); }
}
