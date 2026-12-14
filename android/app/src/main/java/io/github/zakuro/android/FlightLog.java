package io.github.zakuro.android;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.util.Log;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The flight log (flight.rs): each game keeps its log lines, a performance line each second, memory and battery every
 * 5 seconds and the app's events in files/flight/<title ID>.ring, which outlives any end of the game's process. The
 * session's first lines and its last five minutes are saved to Download/3comp_logs (LogExporter):
 * - 3comp_<game>_<title ID>_last5min.txt for a session that ended normally, replaced each time, so the game's newest
 *   session is always there to attach to a bug report;
 * - 3comp_<game>_<title ID>_<crash|hang|killed|ended>_<time>_last5min.txt for one that crashed, hung, was killed or
 *   ended with no record of how, kept beside it.
 * A session is saved as it leaves the screen and as it closes; one that ends any other way, when a game or the picker
 * next starts. The picker ending the game process (GamePicker.endGame) is not a fault.
 * files/flight/<title ID>.saved holds the newest line's time already saved, so a session is saved once, and
 * <title ID>.closed the newest line's time of a session that closed normally, so one whose save was cut short (the
 * picker ends the game's process to start another game) is still saved as closed, not as killed. Nothing is sent
 * anywhere.
 */
final class FlightLog {
    static { System.loadLibrary("zakuro_android"); }
    private static final String TAG = "Zakuro";
    private static final String FOLDER = "flight", RING = ".ring", SAVED = ".saved", CLOSED = ".closed";
    private static final String NAME_END = "_last5min.txt";
    private static final String CLOSED_REASON = "The game was closed (Quit, Switch game, a restart for new settings, or after an error message).";
    private static final String ENDED_REASON = "3comp ended the game to start another game or to change the game's files.";
    private static final String STOPPED_REASON = "Saved as the game left the screen (Home, the recent apps, the screen turning off, or closing the game).";
    /** An exit is recorded after the session's last line; this allows for the clock moving between the two. */
    private static final long EXIT_SLACK_MS = 1000;
    /** Exit records read when telling how a session ended: the newest few cover the sessions since the last start. */
    private static final int EXITS_READ = 16;
    /** One thread saves, in order, so a closing session's save and a later look for unsaved ones never overlap. */
    private static final ExecutorService saver = Executors.newSingleThreadExecutor(r -> new Thread(r, "3comp flight log"));
    /** The title whose session this process is logging (UI thread), null once it closed or before one started. */
    private static String openId;
    private FlightLog() {}

    private static native String nativeStart(String path, String header);
    private static native void nativeStop();
    private static native void nativeNote(String text);
    private static native String nativeRead(String path);
    private static native long nativeLastMs(String path);

    /** A session's text as saved (its first lines and last five minutes) and its newest line's time. */
    private static final class Session {
        final String text; final long lastMs;
        Session(String text, long lastMs) { this.text = text; this.lastMs = lastMs; }
    }

    /**
     * Game.onCreate, before the runtime starts: saves what earlier sessions left unsaved (this title's read at once,
     * before its ring takes new lines; the others' on the saver thread), then opens this title's ring and writes the
     * session's header lines into it.
     */
    static void start(Context context, String id, String header) {
        Context c = context.getApplicationContext();
        // the activity made again in this process (its session never closed): the same session goes on, not a left-over
        if (!id.equals(openId)) {
            Session left = unsaved(c, id);
            if (left != null) saver.execute(() -> saveLeftover(c, id, left));
        }
        saver.execute(() -> saveLeftovers(c, id));
        openId = id;
        String error = nativeStart(ring(c, id).getPath(), header);
        if (error != null) Log.e(TAG, "Flight log not kept: " + error);
    }

    /** An event from the app: lifecycle, memory trims, thermal status, displays. */
    static void note(String text) { nativeNote(text); }

    /**
     * Game.onDestroy when the game was closed, after the runtime stopped: stops the log, marks the session closed and
     * saves it as the title's newest log on the saver thread.
     */
    static void close(Context context, String id) {
        Context c = context.getApplicationContext();
        // the sampler would go on writing while the process stays cached: the session must end at its last line
        nativeStop();
        openId = null;
        Session session = unsaved(c, id);
        if (session == null) return;
        write(new File(folder(c), id + CLOSED), session.lastMs);
        saver.execute(() -> save(c, id, rollingName(id), CLOSED_REASON, session, true));
    }

    /**
     * Game.onStop: saves the session so far as the title's newest log, on the saver thread, for a game that is then
     * swiped away from the recent apps or ended by the system without closing.
     */
    static void saveRunning(Context context, String id) {
        Context c = context.getApplicationContext();
        saver.execute(() -> {
            Session session = unsaved(c, id);
            if (session != null) save(c, id, rollingName(id), STOPPED_REASON, session, true);
        });
    }

    /** The title's session as it would be saved now, for the sidebar's Save diagnostic log; null when there is none. */
    static String read(Context c, String id) { return nativeRead(ring(c, id).getPath()); }

    /** The picker's start: saves every title's unsaved session on the saver thread, unless a game is running now. */
    static void saveLeftovers(Context context) {
        Context c = context.getApplicationContext();
        saver.execute(() -> saveLeftovers(c, null));
    }

    /** Saves every title's unsaved session but exceptId's (null: none), unless a game is running in another process. */
    private static void saveLeftovers(Context c, String exceptId) {
        // a running game's ring is still taking lines: its session hasn't ended
        if (exceptId == null && GamePicker.processId(c) != -1) return;
        File[] rings = folder(c).listFiles((dir, name) -> name.endsWith(RING));
        if (rings == null) return;
        EmblemGames.loadOthers(c); // the names in rollingName
        for (File ring : rings) {
            String id = ring.getName().substring(0, ring.getName().length() - RING.length());
            if (id.equals(exceptId)) continue;
            Session left = unsaved(c, id);
            if (left != null) saveLeftover(c, id, left);
        }
    }

    /** The title's session when it has lines not saved yet, else null. */
    private static Session unsaved(Context c, String id) {
        File ring = ring(c, id);
        long lastMs = ring.isFile() ? nativeLastMs(ring.getPath()) : 0;
        if (lastMs <= 0 || lastMs <= readMs(new File(folder(c), id + SAVED))) return null;
        String text = nativeRead(ring.getPath());
        return text == null ? null : new Session(text, lastMs);
    }

    /** Saves a session that wasn't saved as it ended: as closed when it closed, else named for how Android says it ended. */
    private static void saveLeftover(Context c, String id, Session left) {
        if (readMs(new File(folder(c), id + CLOSED)) == left.lastMs) {
            save(c, id, rollingName(id), CLOSED_REASON, left, true);
            return;
        }
        ApplicationExitInfo exit = exitAfter(c, left.lastMs);
        if (exit != null && exit.getPid() == GamePicker.endedPid(c)) {
            save(c, id, rollingName(id), ENDED_REASON, left, true);
            return;
        }
        String kind = exit == null ? "ended" : LogExporter.faultKind(exit);
        String reason = exit == null
                ? "The game's session ended without closing, and Android kept no record of how."
                : "The game " + LogExporter.describe(exit.getReason()) + " at " + LogExporter.stamp(exit.getTimestamp(), "yyyy-MM-dd HH:mm:ss z")
                        + " (status " + exit.getStatus() + (exit.getDescription() != null ? ", " + exit.getDescription() : "") + ").";
        // not a fault (a swipe from the recent apps, an exit of its own): the newest session, like a closed one
        if (kind == null) save(c, id, rollingName(id), reason, left, true);
        else save(c, id, stem(id) + "_" + kind + "_" + LogExporter.stamp(left.lastMs, "yyyy-MM-dd_HHmmss") + NAME_END, reason, left, false);
    }

    /** The first exit of the game's process after a session's last line, or null when Android kept none. */
    private static ApplicationExitInfo exitAfter(Context c, long lastMs) {
        List<ApplicationExitInfo> exits = c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(c.getPackageName(), 0, EXITS_READ);
        String game = c.getPackageName() + ":game";
        ApplicationExitInfo first = null;
        for (ApplicationExitInfo e : exits)
            if (game.equals(e.getProcessName()) && e.getTimestamp() >= lastMs - EXIT_SLACK_MS && (first == null || e.getTimestamp() < first.getTimestamp())) first = e;
        return first;
    }

    /** Saves the session unless it already is, then records it saved. On the saver thread. */
    private static void save(Context c, String id, String name, String reason, Session session, boolean replace) {
        File saved = new File(folder(c), id + SAVED);
        if (readMs(saved) >= session.lastMs) return;
        try {
            String path = LogExporter.saveFlight(c, name, reason, session.text, replace);
            write(saved, session.lastMs);
            Log.i(TAG, "Flight log saved to " + path);
        } catch (Exception e) {
            Log.e(TAG, "Saving the flight log of " + id + " as " + name, e);
        }
    }

    /** 3comp_<game>_<title ID>: the game's short name in file-name letters, when 3comp knows the game. */
    private static String stem(String id) {
        EmblemGames.Entry entry = EmblemGames.entry(id);
        String name = entry == null ? "" : EmblemGames.shortName(entry).replaceAll("[^A-Za-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return "3comp_" + (name.isEmpty() ? "" : name + "_") + id;
    }

    private static String rollingName(String id) { return stem(id) + NAME_END; }

    private static File folder(Context c) { return new File(c.getFilesDir(), FOLDER); }

    private static File ring(Context c, String id) { return new File(folder(c), id + RING); }

    /** The time in a marker file, or 0 when there is none or it can't be read (then a session may be saved twice). */
    private static long readMs(File marker) {
        try { return Long.parseLong(new String(Files.readAllBytes(marker.toPath()), StandardCharsets.UTF_8).trim()); }
        catch (java.nio.file.NoSuchFileException e) { return 0; }
        catch (Exception e) { Log.w(TAG, "Reading " + marker, e); return 0; }
    }

    private static void write(File marker, long ms) {
        try { Files.write(marker.toPath(), Long.toString(ms).getBytes(StandardCharsets.UTF_8)); }
        catch (Exception e) { Log.e(TAG, "Writing " + marker, e); }
    }
}
