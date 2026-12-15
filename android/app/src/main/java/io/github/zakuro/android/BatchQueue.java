package io.github.zakuro.android;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;

/**
 * Fork: the games a folder's setup (BatchSetup) still has to do, kept in the app's settings so that a run the player
 * stopped, or one the app was closed in, can carry on where it was. Written when a run starts, a game taken out as it
 * ends (set up or failed), and gone once none is left. A game the app closed in the middle of is still in it.
 *
 * <p>Text only (the files as their URIs' text), so it is read and written the same on a host.
 */
final class BatchQueue {
    private BatchQueue() { }

    private static final String PREF = "batch_queue", VERSION = "q1";

    /** A file of a game left: its URI's text, its name and folder, its size (-1 unknown). */
    static final class File {
        final String uri, name, folder; final long size;
        File(String uri, String name, String folder, long size) { this.uri = uri; this.name = name; this.folder = folder; this.size = size; }
    }

    /** A game left: what its file said it is, and its files (update, dlc: null for none). */
    static final class Game {
        final String id, code, name; final File rom, update, dlc;
        Game(String id, String code, String name, File rom, File update, File dlc) {
            this.id = id; this.code = code; this.name = name; this.rom = rom; this.update = update; this.dlc = dlc;
        }
    }

    /** A run left unfinished: its folder, the choices made for all its games, and the games left. */
    static final class Saved {
        String folder = "";
        boolean updates, dlc, toCard, shaders;
        final List<Game> games = new ArrayList<>();
    }

    // one field of a line: tabs and line ends part the fields, so none stays inside one
    private static String field(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }

    private static void file(StringBuilder out, File f) {
        out.append('\t').append(f == null ? "" : field(f.uri)).append('\t').append(f == null ? "" : field(f.name))
                .append('\t').append(f == null ? "" : field(f.folder)).append('\t').append(f == null ? -1 : f.size);
    }

    static String encode(Saved s) {
        StringBuilder out = new StringBuilder(VERSION).append('\t').append(field(s.folder)).append('\t').append(s.updates ? 1 : 0).append('\t')
                .append(s.dlc ? 1 : 0).append('\t').append(s.toCard ? 1 : 0).append('\t').append(s.shaders ? 1 : 0).append('\n');
        for (Game g : s.games) {
            out.append(field(g.id)).append('\t').append(field(g.code)).append('\t').append(field(g.name));
            file(out, g.rom); file(out, g.update); file(out, g.dlc);
            out.append('\n');
        }
        return out.toString();
    }

    private static File file(String[] f, int at) {
        if (f[at].isEmpty()) return null;
        long size;
        try { size = Long.parseLong(f[at + 3]); } catch (NumberFormatException e) { size = -1; }
        return new File(f[at], f[at + 1], f[at + 2], size);
    }

    /** What was kept, or null when nothing is or it can't be read (then it is as if no run was left). */
    static Saved decode(String text) {
        if (text == null || text.isEmpty()) return null;
        String[] lines = text.split("\n");
        String[] head = lines[0].split("\t", -1);
        if (head.length != 6 || !head[0].equals(VERSION)) return null;
        Saved s = new Saved();
        s.folder = head[1]; s.updates = head[2].equals("1"); s.dlc = head[3].equals("1"); s.toCard = head[4].equals("1"); s.shaders = head[5].equals("1");
        for (int i = 1; i < lines.length; i++) {
            String[] f = lines[i].split("\t", -1);
            if (f.length != 15 || !f[0].matches("[0-9A-F]{16}") || f[3].isEmpty()) continue;
            s.games.add(new Game(f[0], f[1], f[2], file(f, 3), file(f, 7), file(f, 11)));
        }
        return s.games.isEmpty() ? null : s;
    }

    /** The same without one game (null when it was the last). */
    static String without(String text, String id) {
        Saved s = decode(text);
        if (s == null) return null;
        for (int i = s.games.size() - 1; i >= 0; i--) if (s.games.get(i).id.equals(id)) s.games.remove(i);
        return s.games.isEmpty() ? null : encode(s);
    }

    /** The names of the games left, the first few and how many more. */
    static String names(Saved s, int most) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.games.size() && i < most; i++) out.append(i == 0 ? "" : ", ").append(s.games.get(i).name);
        if (s.games.size() > most) out.append(" and ").append(s.games.size() - most).append(" more");
        return out.toString();
    }

    // ---- kept in the app's settings ----

    private static final Object LOCK = new Object();

    static Saved load(Context c) { return decode(Exalt.prefs(c).getString(PREF, null)); }

    static void save(Context c, Saved s) {
        synchronized (LOCK) {
            if (s == null || s.games.isEmpty()) Exalt.prefs(c).edit().remove(PREF).commit();
            else Exalt.prefs(c).edit().putString(PREF, encode(s)).commit();
        }
    }

    /** A game of the run ended: it is no longer left. */
    static void done(Context c, String id) {
        synchronized (LOCK) {
            String left = without(Exalt.prefs(c).getString(PREF, null), id);
            if (left == null) Exalt.prefs(c).edit().remove(PREF).commit();
            else Exalt.prefs(c).edit().putString(PREF, left).commit();
        }
    }

    static void clear(Context c) { save(c, null); }
}
