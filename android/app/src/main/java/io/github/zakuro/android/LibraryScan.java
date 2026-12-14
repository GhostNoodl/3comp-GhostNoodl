package io.github.zakuro.android;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fork: finds every game in a folder the player picked, for setting several up in one go (BatchSetup). The folder and
 * its subfolders are listed, each .3ds/.cci/.cxi/.cia is read where it is (ExaltSetup.identify, as the setup page reads
 * one file), and a .cia that turns out to be a game's update or DLC is put with its game. Nothing is copied or changed.
 *
 * <p>The part that needs no Android (which files to read, whose update or DLC a title is, one file per game) is apart,
 * so the host's tests can check it (LibraryScanCheck).
 */
final class LibraryScan {
    private LibraryScan() { }

    /** How far below the picked folder games are looked for, and how many files are read at most. */
    static final int MAX_DEPTH = 4, MAX_FILES = 300, MAX_LISTED = 20000;

    private static final String GAME_HIGH = "00040000", UPDATE_HIGH = "0004000E", DLC_HIGH = "0004008C";

    /** A file in the picked folder that may be a game. */
    static final class File {
        final Uri uri;
        final String name;
        /** its folder below the picked one ("" for the picked folder itself) */
        final String folder;
        final long size;
        File(Uri uri, String name, String folder, long size) { this.uri = uri; this.name = name; this.folder = folder; this.size = size; }
        String path() { return folder.isEmpty() ? name : folder + "/" + name; }
    }

    /** A game found, with the update and DLC found for it (null: none). */
    static final class Game {
        final EmblemGames.Entry entry;
        final File rom;
        File update, dlc;
        /** other files that are this same game, left out */
        final List<String> duplicates = new ArrayList<>();
        Game(EmblemGames.Entry entry, File rom) { this.entry = entry; this.rom = rom; }
    }

    /** What a folder holds: its games in the order found, and the files left out with why, a line each. */
    static final class Result {
        final List<Game> games = new ArrayList<>();
        final List<String> skipped = new ArrayList<>();
        /** more files than MAX_FILES: the rest were not read */
        boolean cut;
    }

    interface Progress {
        void say(String text);
        boolean cancelled();
    }

    // ---- what needs no Android ----

    /** Whether a file of this name may be a game, an update or DLC. */
    static boolean candidate(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".3ds") || lower.endsWith(".cci") || lower.endsWith(".cxi") || lower.endsWith(".cia");
    }

    private static final Pattern NOT_A_GAME = Pattern.compile("not a game \\(([0-9A-F]{16})");
    private static final Pattern NAMED_TITLE = Pattern.compile("(?i)(0004000E|0004008C)[0-9A-F]{8}");

    /**
     * The title ID of a file setup refused as "not a game" (setup_game.rs says the ID in its reason), else the update's
     * or DLC's ID its name carries (an encrypted update can't be read, but dumps are often named by title), else null.
     */
    static String otherTitle(String problem, String fileName) {
        if (problem != null) {
            Matcher m = NOT_A_GAME.matcher(problem);
            if (m.find()) return m.group(1);
        }
        Matcher named = NAMED_TITLE.matcher(fileName);
        return named.find() ? named.group().toUpperCase(Locale.ROOT) : null;
    }

    static boolean isUpdate(String title) { return title != null && title.startsWith(UPDATE_HIGH); }
    static boolean isDlc(String title) { return title != null && title.startsWith(DLC_HIGH); }

    /** The game an update is for: the game's high half, the update's low half (ExaltSetup.updateId, the other way). */
    static String gameOfUpdate(String update) { return GAME_HIGH + update.substring(8); }

    /**
     * Whether DLC may be this game's by its ID alone: the same unique ID (the low half without its last byte, the
     * variation). Only a first guess, as some games take another title's DLC: the files themselves say (identify).
     */
    static boolean dlcMayBe(String dlc, String game) { return dlc.regionMatches(8, game, 8, 6); }

    /** Which of two files that are the same game is kept: a cartridge dump before a .cia, then the larger. */
    static boolean better(String name, long size, String thanName, long thanSize) {
        boolean cia = name.toLowerCase(Locale.ROOT).endsWith(".cia"), thanCia = thanName.toLowerCase(Locale.ROOT).endsWith(".cia");
        if (cia != thanCia) return !cia;
        return size > thanSize;
    }

    // ---- the picked folder ----

    /** The files below tree that may be games, at most MAX_DEPTH folders down. */
    static List<File> walk(Context c, Uri tree, Progress progress) throws IOException {
        List<File> found = new ArrayList<>();
        int[] listed = {0};
        try { walk(c, tree, DocumentsContract.getTreeDocumentId(tree), "", 0, found, listed, progress); }
        catch (SecurityException | IllegalArgumentException e) { throw new IOException("The folder can't be read. Choose it again.", e); }
        return found;
    }

    private static void walk(Context c, Uri tree, String folderId, String path, int depth, List<File> found, int[] listed, Progress progress) throws IOException {
        if (progress.cancelled()) throw new IOException("Stopped.");
        List<String[]> folders = new ArrayList<>();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE};
        try (Cursor cursor = c.getContentResolver().query(children, columns, null, null, null)) {
            if (cursor == null) throw new IOException("The folder can't be listed.");
            while (cursor.moveToNext()) {
                if (++listed[0] > MAX_LISTED) return;
                String id = cursor.getString(0), name = cursor.isNull(1) ? "" : cursor.getString(1);
                if (id == null || name.isEmpty() || name.startsWith(".")) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))) folders.add(new String[]{id, name});
                else if (candidate(name)) found.add(new File(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, path, cursor.isNull(3) ? -1 : cursor.getLong(3)));
            }
        }
        if (depth >= MAX_DEPTH) return;
        for (String[] folder : folders) walk(c, tree, folder[0], path.isEmpty() ? folder[1] : path + "/" + folder[1], depth + 1, found, listed, progress);
    }

    /** Reads every candidate below tree and says which games they are. Blocking: a worker thread. */
    static Result scan(Context c, Uri tree, Progress progress) throws IOException {
        progress.say("Looking through the folder…");
        List<File> files = walk(c, tree, progress);
        Result result = new Result();
        if (files.size() > MAX_FILES) { result.cut = true; files = files.subList(0, MAX_FILES); }
        Map<String, Game> games = new LinkedHashMap<>();
        List<File> updates = new ArrayList<>(), dlcs = new ArrayList<>();
        List<String> updateIds = new ArrayList<>(), dlcIds = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            if (progress.cancelled()) throw new IOException("Stopped.");
            File file = files.get(i);
            progress.say("Reading " + (i + 1) + " of " + files.size() + "\n" + file.path());
            try {
                EmblemGames.Entry entry = ExaltSetup.identify(c, file.uri, null);
                Game had = games.get(entry.id);
                if (had == null) games.put(entry.id, new Game(entry, file));
                else if (better(file.name, file.size, had.rom.name, had.rom.size)) {
                    Game kept = new Game(entry, file);
                    kept.duplicates.addAll(had.duplicates); kept.duplicates.add(had.rom.path());
                    games.put(entry.id, kept);
                } else had.duplicates.add(file.path());
            } catch (IOException e) {
                String title = otherTitle(e.getMessage(), file.name);
                if (isUpdate(title)) { updates.add(file); updateIds.add(title); }
                else if (isDlc(title)) { dlcs.add(file); dlcIds.add(title); }
                else result.skipped.add(file.path() + ": " + e.getMessage());
            }
        }
        for (int i = 0; i < updates.size(); i++) {
            Game game = games.get(gameOfUpdate(updateIds.get(i)));
            if (game == null) result.skipped.add(updates.get(i).path() + ": an update for a game that isn't in this folder.");
            else if (game.update == null || updates.get(i).size > game.update.size) game.update = updates.get(i);
        }
        for (int i = 0; i < dlcs.size(); i++) {
            if (progress.cancelled()) throw new IOException("Stopped.");
            File dlc = dlcs.get(i);
            progress.say("Matching DLC\n" + dlc.path());
            Game owner = null;
            // the game with the DLC's unique ID first; then any other, as a game may take another title's DLC
            for (int pass = 0; pass < 2 && owner == null; pass++) for (Game game : games.values()) {
                if (dlcMayBe(dlcIds.get(i), game.entry.id) != (pass == 0)) continue;
                try { ExaltSetup.identify(c, game.rom.uri, dlc.uri); owner = game; break; }
                catch (IOException notThisGames) { /* the next game */ }
            }
            if (owner == null) result.skipped.add(dlc.path() + ": DLC that no game in this folder takes (it must be decrypted).");
            else if (owner.dlc == null) owner.dlc = dlc;
        }
        result.games.addAll(games.values());
        return result;
    }
}
