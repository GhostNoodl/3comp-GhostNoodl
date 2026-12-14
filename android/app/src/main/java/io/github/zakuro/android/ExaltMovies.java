package io.github.zakuro.android;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.IOException;

/**
 * ExaltDS's HD movie import: from a video of the game's anime movies the player has (a disc rip or an upload, any
 * size, frame rate or framing), the native side (crates/zakuro-android/src/hd_import.rs) finds each movie in it by the
 * game's own movies in the player's ROM, matches it picture by picture, and encodes the HD movies the game then draws
 * in place of its own (mods/<id>/movies). The video is read where it is, through the picker's file descriptor; no
 * video ships with the app. Decoding uses FFmpeg (LGPL), built into libexalt_ffmpeg.so and its libraries.
 */
final class ExaltMovies {
    static { System.loadLibrary("zakuro_android"); }

    /** video: a descriptor, open until this returns, that the video is read through (never by a path). */
    private static native String nativeImport(String rom, int video, String out, String cache);
    private static native String nativeStatus();
    private static native void nativeSetCancel(boolean stop);
    private static native String nativeAvailable();

    private ExaltMovies() { }

    private static void requireSupported(String id) {
        if (!EmblemGames.hasHdMovies(id)) throw new IllegalArgumentException("HD movies are not available for this game.");
    }

    /** Null when this build can import HD movies, else why not. */
    static String unavailable() {
        try { return nativeAvailable(); }
        catch (UnsatisfiedLinkError e) { return "This build can't import HD movies."; }
    }

    /** What the import is doing, for a status line. */
    static String status() { return nativeStatus(); }

    /** Before an import's thread starts: forgets a Stop left from an earlier one. */
    static void begin() { nativeSetCancel(false); }

    static void cancel() { nativeSetCancel(true); }

    /**
     * Imports HD movies from the picked video into the game's mods folder, replacing any there. Takes many minutes;
     * call it off the main thread. Returns a summary; throws with what went wrong.
     */
    static String importFrom(Context c, String id, Uri video) throws Exception {
        requireSupported(id);
        try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(video, "r")) {
            if (fd == null) throw new java.io.IOException("The video can't be opened.");
            return importFrom(c, id, fd);
        }
    }

    /** What a background import (importInBackground) tells its screen, from its own threads. */
    interface Listener {
        /** The native side's progress, about twice a second. */
        void status(String text);
        /** The import ended: its summary, or the failure (a Stop is one, with its message). */
        void done(String summary, Exception failure);
    }

    private static final long STATUS_MS = 500;

    /** importFrom on a worker of its own, its progress read while it runs. Call on the main thread (a Stop from now on counts). */
    static void importInBackground(Context c, String id, Uri video, Listener listener) {
        Context app = c.getApplicationContext();
        begin();
        Thread worker = new Thread(() -> {
            String summary = null; Exception failure = null;
            try { summary = importFrom(app, id, video); } catch (Exception e) { failure = e; }
            listener.done(summary, failure);
        }, "exalt-hd-movies");
        worker.start();
        new Thread(() -> {
            while (worker.isAlive()) {
                String now = status();
                if (now != null && !now.isEmpty()) listener.status(now);
                try { Thread.sleep(STATUS_MS); } catch (InterruptedException e) { return; }
            }
        }, "exalt-hd-movies-status").start();
    }

    /** The same from a file the app can read by its path (DebugSettings: one in its transfer folder). */
    static String importPath(Context c, String id, String video) throws Exception {
        requireSupported(id);
        begin();
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(new File(video), ParcelFileDescriptor.MODE_READ_ONLY)) {
            return importFrom(c, id, fd);
        }
    }

    /**
     * Both read the video through its descriptor: the picker's grant is to that descriptor only, and reopening it by a
     * path (/proc/self/fd) is refused for another app's or a cloud provider's file (the likely cause of GitHub #4).
     */
    private static String importFrom(Context c, String id, ParcelFileDescriptor video) throws Exception {
        File version = GameImport.active(c, id);
        File rom = new File(version, "game/game.3ds");
        if (!rom.isFile()) throw new java.io.IOException("The game isn't set up.");
        File parent = GameImport.modsDir(version, id);
        GameImport.mkdir(parent);
        File stage = new File(parent, "movies.exalt-new"), cacheRoot = c.getCacheDir(), cache = new File(cacheRoot, "hd-movies");
        GameImport.remove(stage);
        GameImport.remove(cache);
        try {
            boolean sameVolume = android.system.Os.stat(parent.getPath()).st_dev == android.system.Os.stat(cacheRoot.getPath()).st_dev;
            Exalt.checkMovieEncodeSpace(parent.getUsableSpace(), cacheRoot.getUsableSpace(), sameVolume);
            String result = nativeImport(rom.getPath(), video.getFd(), stage.getPath(), cache.getPath());
            if (result == null || !result.startsWith("ok:")) throw new java.io.IOException(result == null ? "The import failed." : result.substring(result.indexOf(':') + 1));
            Exalt.replaceMovies(parent, stage);
            return result.substring(3);
        } finally {
            GameImport.remove(stage);
            GameImport.remove(cache);
        }
    }

    /** Removes the game's HD movies. */
    static boolean remove(Context c, String id) throws IOException {
        requireSupported(id);
        synchronized (GameImport.POINTER_LOCK) {
            File parent = GameImport.modsDir(GameImport.active(c, id), id);
            Exalt.recoverMovies(parent);
            File movies = new File(parent, "movies");
            if (!movies.exists()) return false;
            GameImport.remove(movies);
            if (movies.exists()) throw new IOException("Could not remove the HD movies.");
            return true;
        }
    }

    static boolean installed(Context c, String id) {
        try { return new File(GameImport.modsDir(GameImport.active(c, id), id), "movies/movies.json").isFile(); }
        catch (java.io.IOException e) { return false; }
    }
}
