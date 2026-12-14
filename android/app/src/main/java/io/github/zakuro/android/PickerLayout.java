package io.github.zakuro.android;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The player's carts. The picker supplies the trailing Add tile separately. */
final class PickerLayout {
    static final int MAX_NAME_LENGTH = 24;
    private static final String PREF = "picker_layout", VERSION = "1;";
    private final List<Entry> top = new ArrayList<>();

    /** Keep the folder itself as the cursor's key: names can change or be shared. */
    static final class Entry {
        final String id;
        private String name;
        private final List<String> games = new ArrayList<>();

        private Entry(String id) { this.id = id; }

        boolean isFolder() { return id == null; }
        String name() { return name; }
        List<String> games() { return Collections.unmodifiableList(games); }
    }

    List<Entry> entries() { return Collections.unmodifiableList(top); }

    Entry folderOf(String id) {
        for (Entry e : top) if (e.games.contains(id)) return e;
        return null;
    }

    private Entry game(String id) {
        if (id != null) for (Entry e : top) if (id.equals(e.id)) return e;
        return null;
    }

    private boolean hasFolder(Entry e) { return e != null && e.isFolder() && top.contains(e); }

    /** Use EmblemGames.installedIds, including games whose card is out. Null slots aren't carts. */
    boolean reconcile(List<String> installedIdsInDefaultOrder) {
        Set<String> missing = new LinkedHashSet<>();
        for (String id : installedIdsInDefaultOrder) if (id != null && !id.isEmpty()) missing.add(id);
        boolean changed = false;
        for (java.util.Iterator<Entry> it = top.iterator(); it.hasNext();) {
            Entry e = it.next();
            if (e.isFolder()) {
                changed |= e.games.removeIf(id -> !missing.remove(id));
                if (!e.games.isEmpty()) continue;
            } else if (missing.remove(e.id)) continue;
            it.remove();
            changed = true;
        }
        for (String id : missing) top.add(new Entry(id));
        return changed || !missing.isEmpty();
    }

    // Positions are final indexes, clamped after lifting the cart (which can also remove its folder).
    private static int position(int index, int last) { return Math.max(0, Math.min(index, last)); }

    boolean move(Entry entry, int index) {
        int from = top.indexOf(entry), to = position(index, top.size() - 1);
        if (from < 0 || from == to) return false;
        top.add(to, top.remove(from));
        return true;
    }

    private void take(Entry source, String id) {
        source.games.remove(id);
        if (source.games.isEmpty()) top.remove(source);
    }

    boolean moveInto(String id, Entry destination, int index) {
        if (!hasFolder(destination)) return false;
        Entry source = folderOf(id);
        List<String> games = destination.games;
        if (source == destination) {
            int from = games.indexOf(id), to = position(index, games.size() - 1);
            if (from == to) return false;
            games.add(to, games.remove(from));
        } else {
            if (source != null) take(source, id);
            else if (!top.remove(game(id))) return false;
            games.add(position(index, games.size()), id);
        }
        return true;
    }

    boolean add(String id, Entry destination) {
        return hasFolder(destination) && !destination.games.contains(id) && moveInto(id, destination, destination.games.size());
    }

    boolean moveOut(String id, int index) {
        Entry source = folderOf(id);
        if (source == null) return false;
        take(source, id);
        top.add(position(index, top.size()), new Entry(id));
        return true;
    }

    boolean makeFolder(String carried, String target, String name) {
        Entry a = game(carried), b = game(target);
        Entry source = folderOf(carried);
        if (b == null || a == b || (a == null && source == null)) return false;
        Entry folder = new Entry(null);
        folder.name = folderName(name);
        folder.games.add(target);
        folder.games.add(carried);
        top.set(top.indexOf(b), folder);
        if (source != null) take(source, carried);
        else top.remove(a);
        return true;
    }

    private String folderName(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.codePointCount(0, trimmed.length()) > MAX_NAME_LENGTH)
            trimmed = trimmed.substring(0, trimmed.offsetByCodePoints(0, MAX_NAME_LENGTH)).trim();
        if (!trimmed.isEmpty()) return trimmed;
        Set<String> used = new HashSet<>();
        for (Entry e : top) if (e.isFolder()) used.add(e.name);
        int n = 1;
        while (used.contains("Folder " + n)) n++;
        return "Folder " + n;
    }

    boolean rename(Entry folder, String name) {
        if (!hasFolder(folder)) return false;
        String next = folderName(name);
        if (next.equals(folder.name)) return false;
        folder.name = next;
        return true;
    }

    boolean dissolve(Entry folder) {
        if (!hasFolder(folder)) return false;
        int index = top.indexOf(folder);
        top.remove(index);
        for (String id : folder.games) top.add(index++, new Entry(id));
        return true;
    }

    // Lengths count Java char units so even separators and line breaks in names are literal.
    private static void field(StringBuilder out, String value) {
        out.append(value.length()).append(':').append(value);
    }

    String encode() {
        StringBuilder out = new StringBuilder(VERSION);
        for (Entry e : top) {
            if (e.isFolder()) {
                out.append('F');
                field(out, e.name);
                for (String id : e.games) field(out, id);
            } else {
                out.append('G');
                field(out, e.id);
            }
            out.append(';');
        }
        return out.toString();
    }

    private static final class Reader {
        final String text;
        int at = VERSION.length();

        Reader(String text) { this.text = text; }

        String field() {
            int start = at;
            while (at < text.length() && text.charAt(at) >= '0' && text.charAt(at) <= '9') at++;
            if (!eat(':')) throw new IllegalArgumentException();
            int length = Integer.parseInt(text.substring(start, at - 1));
            if (length == 0 || length > text.length() - at) throw new IllegalArgumentException();
            start = at;
            at += length;
            return text.substring(start, at);
        }

        boolean eat(char token) {
            if (at >= text.length() || text.charAt(at) != token) return false;
            at++;
            return true;
        }
    }

    /** Null means no usable save. Keep the first occurrence of each cart in reading order. */
    static PickerLayout decode(String saved) {
        if (saved == null || !saved.startsWith(VERSION)) return null;
        PickerLayout layout = new PickerLayout();
        Reader in = new Reader(saved);
        Set<String> seen = new HashSet<>();
        try {
            while (in.at < saved.length()) {
                if (in.eat('G')) {
                    String id = in.field();
                    if (!in.eat(';')) return null;
                    if (seen.add(id)) layout.top.add(new Entry(id));
                } else if (in.eat('F')) {
                    Entry folder = new Entry(null);
                    folder.name = layout.folderName(in.field());
                    do {
                        String id = in.field();
                        if (seen.add(id)) folder.games.add(id);
                    } while (!in.eat(';'));
                    if (!folder.games.isEmpty()) layout.top.add(folder);
                } else return null;
            }
            return layout;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    static PickerLayout load(android.content.Context c) {
        try {
            String saved = Exalt.prefs(c).getString(PREF, null);
            if (saved == null) return new PickerLayout();
            PickerLayout layout = decode(saved);
            if (layout != null) return layout;
            android.util.Log.w("PickerLayout", "Invalid or unsupported picker layout, using default order");
        } catch (ClassCastException e) {
            android.util.Log.w("PickerLayout", "Wrong picker layout preference type, using default order", e);
        }
        return new PickerLayout();
    }

    static void save(android.content.Context c, PickerLayout layout) {
        Exalt.prefs(c).edit().putString(PREF, layout.encode()).apply();
    }
}
