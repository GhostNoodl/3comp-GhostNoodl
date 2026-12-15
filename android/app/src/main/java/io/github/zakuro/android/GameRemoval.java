package io.github.zakuro.android;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Fork: deleting a set-up game. What goes is everything setup made for it: its version folder (the game file, its
 * code, DLC, update, texture pack, HD movies, mods in use and save states), its folder on the microSD card, the mods
 * 3comp keeps for it, its kept build files and its shader cache. Its saves stay unless the player asks for them to go
 * too, and so do its settings, so the game set up again is as it was.
 *
 * <p>The game's pointer goes first: from then on it is not set up, and whatever the app is closed before deleting is
 * only space (an unused import and loose folders), never a half-deleted game that still starts.
 */
final class GameRemoval {
    private GameRemoval() { }

    static final String RUNNING = "This game is open. Exit it to the game list (not just Home), then try again.";
    static final String SETTING_UP = "A game is being set up. Wait for it to finish, then try again.";

    /** The files in the app's own folder that belong to one game besides its version, card folder and saves. */
    static List<File> extras(File files, String id) {
        List<File> out = new ArrayList<>();
        out.add(new File(files, "exalt/mods/" + id)); // Exalt.layers
        out.add(new File(files, "code-cache/" + id)); // ExaltSetup.codeCache
        // the shader cache: compiled pipelines, what they were precompiled for, the pipelines used, the vertex programs
        for (String name : new String[] {"pipelines/" + id + ".bin", "pipelines/" + id + ".precompiled", "pipelines/" + id + ".keys", "programs/" + id + ".bin"})
            out.add(new File(files, "cache/zakuro/" + name));
        out.add(new File(files, "exalt/title-logo-" + id + ".bin")); // Logo
        out.add(new File(files, "emblem/backdrop/" + id)); // Backdrop
        return out;
    }

    /** The version folders a title's pointer and its record of a setup cut short name (those that are there). */
    static List<File> versions(File imports, String id) {
        List<File> out = new ArrayList<>();
        for (String pointer : new String[] {id + ".active", id + ".active.bak", id + ".active.new"}) add(out, imports, read(new File(imports, pointer)));
        String record = read(new File(imports, id + ".setup"));
        if (record != null) for (String name : record.split("\n")) add(out, imports, name);
        return out;
    }

    private static String read(File f) {
        try { return f.isFile() && f.length() <= 256 ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null; }
        catch (IOException e) { return null; }
    }

    private static void add(List<File> out, File imports, String name) {
        if (name == null) return;
        name = name.trim();
        // only ever a folder setup made, directly in imports
        if (!name.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) return;
        File dir = new File(imports, name);
        if (dir.isDirectory() && !Files.isSymbolicLink(dir.toPath()) && !out.contains(dir)) out.add(dir);
    }

    private static long size(File f) {
        if (Files.isSymbolicLink(f.toPath())) return 0;
        if (f.isDirectory()) {
            long total = 0;
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) total += size(k);
            return total;
        }
        return f.isFile() ? f.length() : 0;
    }

    /** The game's folder on the card it is on, and the one it would have on the card that is in (the same, as a rule). */
    private static List<File> cardFolders(Context c, String id, List<File> versions) {
        List<File> out = new ArrayList<>();
        for (File version : versions) {
            File on = GameStorage.cardFolder(version);
            // a game's own folder: named for it, in a games folder
            if (on != null && on.getName().equals(id) && !out.contains(on)) out.add(on);
        }
        File card = GameStorage.card(c);
        if (card != null && !out.contains(new File(card, id))) out.add(new File(card, id));
        return out;
    }

    /** How much deleting the game frees, in bytes (its saves not counted). Blocking: a worker thread. */
    static long size(Context c, String id) {
        File files = c.getFilesDir();
        List<File> versions = versions(new File(files, "imports"), id);
        long total = 0;
        for (File v : versions) total += size(v);
        for (File f : cardFolders(c, id, versions)) total += size(f);
        for (File f : extras(files, id)) total += size(f);
        return total;
    }

    /**
     * Deletes the game, and its saves and settings too when saves is set. The game must not be running, and no setup
     * may be (the callers say so first; both are checked again here). Returns what to tell the player. Blocking: a
     * worker thread.
     */
    static String delete(Context c, String id, boolean saves) throws IOException {
        if (!id.matches("[0-9A-F]{16}")) throw new IOException("Not a game: " + id);
        if (ExaltSetup.Workspace.busy()) throw new IOException(SETTING_UP);
        File files = c.getFilesDir(), imports = new File(files, "imports");
        EmblemGames.Entry entry = EmblemGames.entry(id);
        String name = entry != null ? entry.name : id;
        boolean cardOut = false;
        // the save lock: the game's process holds it while the game runs, so an open game stops the delete here
        SaveArchive.Guard lock;
        try { lock = SaveArchive.lock(files, id); }
        catch (IOException e) { throw new IOException(SaveArchive.IN_USE.equals(e.getMessage()) ? RUNNING : e.getMessage(), e); }
        try {
            List<File> versions = versions(imports, id);
            List<File> card = cardFolders(c, id, versions);
            for (File version : versions) if (GameStorage.cardOut(version)) cardOut = true;
            synchronized (GameImport.POINTER_LOCK) {
                for (String gone : new String[] {id + ".active", id + ".active.bak", id + ".active.new", id + ".setup", id + ".setup.new"})
                    Files.deleteIfExists(new File(imports, gone).toPath());
                if (GameImport.importedIds(files).contains(id)) throw new IOException(name + " couldn't be deleted: its entry can't be removed.");
            }
            // links in a version (to the saves, to the card) go as links: what they point to is dealt with by itself
            for (File version : versions) GameImport.remove(version);
            for (File folder : card) GameImport.remove(folder);
            for (File extra : extras(files, id)) GameImport.remove(extra);
            forget(Exalt.prefs(c), id, saves);
            if (saves) forget(c.getSharedPreferences("games", Context.MODE_MULTI_PROCESS), id, true);
        } finally { lock.close(); }
        // the lock's own file is in the saves folder, so the saves go once it is released
        if (saves) GameImport.remove(new File(files, "savedata/" + id));
        return name + " was deleted" + (saves ? ", with its saves and settings." : ". Its saves and settings are kept, should you set it up again.")
                + (cardOut ? " Its files on the microSD card that isn't in the device are still there: they go when the game is set up and deleted with the card in." : "");
    }

    /** What the app remembers of the game: how its last setup and start went always; everything (all) with its saves. */
    private static void forget(SharedPreferences prefs, String id, boolean all) {
        SharedPreferences.Editor edit = prefs.edit();
        for (String key : new String[] {"setup_unfinished_" + id, "launch_failed_" + id, "launch_attempt_" + id, id + ".code_built", id + ".mods_off"}) edit.remove(key);
        if (all) {
            for (String key : prefs.getAll().keySet()) if (key.startsWith(id + ".") || key.endsWith("_" + id)) edit.remove(key);
        }
        if (id.equals(prefs.getString("last_game", null))) edit.remove("last_game");
        edit.commit();
    }
}
