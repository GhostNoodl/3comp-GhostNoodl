package io.github.zakuro.android;

import java.io.BufferedReader;
import java.io.File;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

/** Host checks of how the picker reads Zakuro's COMPATIBILITY.md (Compat.parse): the repository's own file, and edge rows. */
public final class CompatCheck {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("usage: CompatCheck <repository root>");
        File list = new File(args[0], "COMPATIBILITY.md");
        Map<String, Compat.Listing> real = Compat.parse(Files.newBufferedReader(list.toPath(), StandardCharsets.UTF_8));
        // rows of the real list, as it stands: a Playable game, an In-game one, and a game it doesn't list
        check("Playable".equals(status(real, "0004000000179800")), "Fates SE should be Playable: " + real.get("0004000000179800"));
        check("In-game".equals(status(real, "000400000008C300")), "Tomodachi Life should be In-game: " + real.get("000400000008C300"));
        check(!real.containsKey("00040000000A5E00"), "Paper Mario: Sticker Star isn't in the list");
        // 3comp's own rows, which an update of Zakuro's list could drop
        for (String id : new String[] {"00040000000A0500", "000400000009F100", "00040000001B4000", "0004000000175E00"})
            check("Playable".equals(status(real, id)), "Awakening (US, European), Echoes and Moon should be Playable: " + id + " " + real.get(id));
        check(real.size() >= 20, "too few games read: " + real.size());
        // the name as written, which the game's own title (a line break for the colon) doesn't give
        check(real.containsKey("00040000000EC300") && "The Legend of Zelda: A Link Between Worlds".equals(real.get("00040000000EC300").name),
                "A Link Between Worlds' name: " + real.get("00040000000EC300"));
        // the status legend's rows (no title ID, and their own header) are not games
        check(!real.containsKey("Playable") && real.values().stream().noneMatch(l -> l.status.startsWith("Can be played")), "legend read as games");

        String edge = "| Status | Meaning |\n|---|---|\n| Playable | Fine |\n\n"
                + "| Game | Title ID | Region | Status | Notes |\n|---|---|---|---|---|\n"
                + "| Lower case | 0004000000abcd00 | USA | In-game | |\n"
                + "| Not an ID | 12345 | USA | Playable | |\n"
                + "| Boots only | 0004000000111100 | JPN | Boots | x |\n"
                + "Prose after the table.\n| Stray | row |\n";
        Map<String, Compat.Listing> parsed = Compat.parse(new BufferedReader(new StringReader(edge)));
        check("In-game".equals(status(parsed, "0004000000ABCD00")), "title IDs are read in upper case: " + parsed);
        check("Boots".equals(status(parsed, "0004000000111100")), "other statuses are kept as written: " + parsed);
        check("Boots only".equals(parsed.get("0004000000111100").name), "names are the first cell: " + parsed);
        check(parsed.size() == 2, "only rows with a title ID: " + parsed);
        System.out.println("CompatCheck: " + real.size() + " games in COMPATIBILITY.md, edge rows ok");
    }

    private static String status(Map<String, Compat.Listing> listings, String titleId) {
        Compat.Listing listing = listings.get(titleId);
        return listing == null ? null : listing.status;
    }
}
