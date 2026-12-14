package io.github.zakuro.android;

import android.content.Context;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * How well a game runs, for the picker's rating, and its name: read from Zakuro's COMPATIBILITY.md (the repository's,
 * bundled unchanged as assets/compat/COMPATIBILITY.md), by title ID. The rows noted "Tested in 3comp" are 3comp's own
 * (owner, 2026-12-13): keep them when the list is updated from Zakuro. Its "Playable" is Green, "In-game" Yellow, and
 * every other status, or a game it doesn't list, Red (untested or not working). The owner chose this mapping
 * (2026-12-11). Its names are written out properly ("The Legend of Zelda: A Link Between Worlds", where the game's own
 * title has a line break), so a game 3comp doesn't list is shown by the list's name when it has one (owner, 2026-12-11).
 */
final class Compat {
    private Compat() { }

    static final String ASSET = "compat/COMPATIBILITY.md";

    enum Rating {
        GREEN("Playable", 0xFF2FBF71), YELLOW("In-game", 0xFFE8B931), RED("Untested", 0xFFE0524F);

        final String label;
        final int color;

        Rating(String label, int color) { this.label = label; this.color = color; }
    }

    /** A game's row in the list. */
    static final class Listing {
        final String name, status;

        Listing(String name, String status) { this.name = name; this.status = status; }

        @Override public String toString() { return name + " (" + status + ")"; }
    }

    private static Map<String, Listing> listings;

    private static synchronized Listing listing(Context c, String titleId) {
        if (listings == null) listings = load(c);
        return titleId == null ? null : listings.get(titleId.toUpperCase(Locale.ROOT));
    }

    /** The rating of a title (16 hex digits); Red when the list doesn't have it or the build has no list. */
    static Rating rating(Context c, String titleId) {
        Listing listing = listing(c, titleId);
        String status = listing == null ? null : listing.status;
        if ("Playable".equals(status)) return Rating.GREEN;
        if ("In-game".equals(status)) return Rating.YELLOW;
        return Rating.RED;
    }

    /** The list's name for a title, else fallback (the game's own). */
    static String name(Context c, String titleId, String fallback) {
        Listing listing = listing(c, titleId);
        return listing == null || listing.name.isEmpty() ? fallback : listing.name;
    }

    private static Map<String, Listing> load(Context c) {
        try (InputStream in = c.getAssets().open(ASSET)) {
            return parse(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)));
        } catch (java.io.FileNotFoundException e) {
            android.util.Log.i("EmblemDS", "No " + ASSET + " in this build: every game rates Red");
            return new HashMap<>();
        } catch (IOException e) {
            throw new IllegalStateException("Reading " + ASSET, e);
        }
    }

    /**
     * The name and status of each title ID in the list's games table: the rows whose second cell is a title ID, with
     * the name in the first cell and the status in the column headed "Status". A flat Markdown table, so a split on
     * '|' reads it.
     */
    static Map<String, Listing> parse(BufferedReader lines) throws IOException {
        Map<String, Listing> found = new HashMap<>();
        int statusColumn = -1;
        for (String line; (line = lines.readLine()) != null; ) {
            if (!line.startsWith("|")) { statusColumn = -1; continue; }
            String[] cells = line.split("\\|", -1);
            for (int i = 0; i < cells.length; i++) cells[i] = cells[i].trim();
            if (statusColumn < 0) {
                // a header row: where its Status column is (the legend's header has none)
                for (int i = 0; i < cells.length; i++) if (cells[i].equals("Status") && i > 1) statusColumn = i;
                continue;
            }
            if (cells.length > statusColumn && cells[2].matches("[0-9A-Fa-f]{16}"))
                found.put(cells[2].toUpperCase(Locale.ROOT), new Listing(cells[1], cells[statusColumn]));
        }
        return found;
    }
}
