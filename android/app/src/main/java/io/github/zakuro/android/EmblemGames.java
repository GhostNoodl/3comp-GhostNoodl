package io.github.zakuro.android;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedSet;

/**
 * The games EmblemDS plays, in the picker's order, and which of them is the current one. Setup's native side
 * (crates/zakuro-android/src/setup_game.rs, enum Game) recognises the same games; this adds what the picker and the menu
 * show and which of EmblemDS's own mods a game has.
 *
 * <p>Setup takes any game: one 3comp doesn't know gets an entry of its own from its file (identified), kept once it is
 * set up (register), so every installed title has an entry.
 */
final class EmblemGames {
    private EmblemGames() { }

    static final class Entry {
        /** The title ID (16 uppercase hex digits). */
        final String id;
        final String name;
        /** The few words the picker writes under it before it is set up. */
        final String note;
        /** The cartridge's code, printed on the back of its cart in the picker. */
        final String code;
        /** EmblemDS's Awakening-only mods: the feet, Naga's Tear and Recall Fate, Bonus Box. */
        final boolean awakeningMods;
        /**
         * The features each game has its own version of, made at its own addresses (enhancements.txt by title): the
         * 16:9 enhancement's name, or null; the combat speeds beyond the game's own 30 fps, as {menu label, enhancement
         * name}; whether HD movies know the game's movies; whether it has a "No glow" enhancement. A game shows the rows
         * it has, and its first setup turns on what it has (Exalt.firstSetup).
         */
        final String wide;
        final String[][] combat;
        final boolean hdMovies;
        final boolean noGlow;
        /** A Pokémon game: its own first-run defaults, and none of Fire Emblem's rows. */
        final boolean pokemon;
        /** Omega Ruby or Alpha Sapphire: revision 3's setup text. */
        final boolean oras;

        Entry(String id, String name, String note, String code, boolean awakeningMods, String wide, String[][] combat, boolean hdMovies,
                boolean noGlow, boolean pokemon, boolean oras) {
            this.id = id; this.name = name; this.note = note; this.code = code; this.awakeningMods = awakeningMods;
            this.wide = wide; this.combat = combat; this.hdMovies = hdMovies; this.noGlow = noGlow; this.pokemon = pokemon; this.oras = oras;
        }

        /**
         * The region the release is for ("USA", "EUR"), from the last letter of its cart code. "A" is a cart that isn't
         * made for one region; the known games with one are the US releases.
         */
        String region() {
            switch (code.isEmpty() ? ' ' : code.charAt(code.length() - 1)) {
                case 'E': return "USA";
                case 'J': return "JPN";
                case 'K': return "KOR";
                case 'P': case 'D': case 'F': case 'I': case 'S': case 'H': case 'U': case 'X': case 'Y': case 'Z': return "EUR";
                default: return known() ? "USA" : "World";
            }
        }
        /** Whether 3comp has this game in its own list, not only from the player's file. */
        boolean known() { return java.util.Arrays.asList(KNOWN).contains(this); }

        /** The release's badge in the showcase: "NA", "EUR", "JPN". */
        String regionBadge() { String r = region(); return r.equals("USA") ? "NA" : r; }
    }

    private static final String[][] AWAKENING_COMBAT =
            {{"60 fps, original speed", "Combat 60 fps (original speed)"}, {"60 fps, faster", "Combat 60 fps (faster)"}};
    static final Entry AWAKENING = new Entry("00040000000A0500", "Fire Emblem Awakening", "US release", "CTR-P-AFEE", true,
            "16:9", AWAKENING_COMBAT, true, true, false, false);
    // the European release: the same mods and enhancements at its own addresses (exalt-mods' awakening_eur.txt,
    // enhancements.txt), its own cart so both releases can be set up side by side
    static final Entry AWAKENING_EUR = new Entry("000400000009F100", "Fire Emblem Awakening", "European release", "CTR-P-AFEP", true,
            "16:9", AWAKENING_COMBAT, true, true, false, false);
    static final Entry ECHOES = new Entry("00040000001B4000", "Fire Emblem Echoes: Shadows of Valentia", "US release", "CTR-P-AJJE", false,
            "16:9", new String[][]{{"60 fps", "Combat 60 fps"}}, true, true, false, false);
    // Fates Special Edition: a "No glow" is still to be made for its own code (PLAN.MD)
    static final Entry FATES = new Entry("0004000000179800", "Fire Emblem Fates", "Special Edition (US): all three paths", "CTR-P-BFZE", false,
            "16:9", new String[][]{{"60 fps", "Combat 60 fps"}}, true, false, false, false);
    static final Entry POKEMON_X = pokemon("0004000000055D00", "Pokémon X", "CTR-P-EKJA", "16:9");
    static final Entry POKEMON_Y = pokemon("0004000000055E00", "Pokémon Y", "CTR-P-EK2A", "16:9");
    // setup_game.rs's ROM_HACK_TITLES: X's and Y's code rewritten under titles of their own, so none of X's or Y's rows
    static final Entry X_LEGACY = romHack("000400000E4C3100", "Pokémon X Legacy", "CTR-P-EKJA");
    static final Entry Y_LEGACY = romHack("000400000E4C3200", "Pokémon Y Legacy", "CTR-P-EK2A");
    static final Entry OMEGA_RUBY = new Entry("000400000011C400", "Pokémon Omega Ruby", "US release", "CTR-P-ECRA", false,
            "16:9", new String[0][], false, false, true, true);
    static final Entry ALPHA_SAPPHIRE = new Entry("000400000011C500", "Pokémon Alpha Sapphire", "US release", "CTR-P-ECLA", false,
            "16:9", new String[0][], false, false, true, true);
    static final Entry SUN = pokemon("0004000000164800", "Pokémon Sun", "CTR-P-BNDA", "16:9");
    static final Entry MOON = pokemon("0004000000175E00", "Pokémon Moon", "CTR-P-BNEA", "16:9");
    static final Entry ULTRA_SUN = pokemon("00040000001B5000", "Pokémon Ultra Sun", "CTR-P-A2AA", "16:9");
    static final Entry ULTRA_MOON = pokemon("00040000001B5100", "Pokémon Ultra Moon", "CTR-P-A2BA", "16:9");
    // setup_game.rs's PLAIN_TITLES: no mods of their own, only enhancements (wide: its 16:9 one, or null)
    static final Entry SMASH = plain("00040000000EDF00", "Super Smash Bros. for Nintendo 3DS", "CTR-P-AXCE", "16:9");
    static final Entry KIRBY_ROBOBOT = plain("0004000000183600", "Kirby Planet Robobot", "CTR-P-AT3A", "16:9");
    static final Entry KIRBY_TRIPLE = plain("000400000010BF00", "Kirby Triple Deluxe", "CTR-P-BALE", "16:9");
    static final Entry NSMB2 = plain("000400000007AE00", "New Super Mario Bros. 2", "CTR-P-ABEE", null);
    static final Entry PAPER_MARIO = plain("00040000000A5E00", "Paper Mario: Sticker Star", "CTR-P-AG5E", "16:9");
    static final Entry MARIO_KART = plain("0004000000030800", "Mario Kart 7", "CTR-P-AMKE", null);
    static final Entry PERSONA_Q = plain("0004000000123400", "Persona Q: Shadow of the Labyrinth", "CTR-P-AQQE", null);
    static final Entry PERSONA_Q2 = plain("00040000001D7100", "Persona Q2: New Cinema Labyrinth", "CTR-P-AQ2E", null);
    static final Entry MH_GENERATIONS = plain("0004000000187000", "Monster Hunter Generations", "CTR-P-BXXE", null);
    /**
     * Titles that read the C-stick only when the console says it is a New 3DS: Smash asks for its Circle Pad Pro-style
     * link (ir:USER) only then, so with the Old 3DS model the right stick never reaches it. They start with "New 3DS Mode"
     * on (GameSettings.newConsoleOnce). A title is added here after a run shows it opens ir:USER or
     * ir:rst only as a New 3DS.
     */
    static final java.util.Set<String> NEEDS_NEW_3DS_FOR_C_STICK = java.util.Collections.singleton(SMASH.id);
    private static final Entry[] KNOWN = {AWAKENING, AWAKENING_EUR, ECHOES, FATES, POKEMON_X, X_LEGACY, POKEMON_Y, Y_LEGACY, OMEGA_RUBY, ALPHA_SAPPHIRE, SUN, MOON,
            ULTRA_SUN, ULTRA_MOON, SMASH, KIRBY_ROBOBOT, KIRBY_TRIPLE, NSMB2, PAPER_MARIO, MARIO_KART,
            PERSONA_Q, PERSONA_Q2, MH_GENERATIONS};
    /** The known games, then the others the player set up, in the order they came (so a game's index stays). */
    static volatile Entry[] ALL = KNOWN;
    /** Where the others are kept: a line each, its title ID, cart code and name apart by tabs. */
    private static final String OTHERS_PREF = "other_games";

    /** The entry of the game a file turned out to be: the known one, or one made from what the file says. */
    static Entry identified(String id, String code, String name) {
        Entry e = entry(id);
        if (e != null) return e;
        String shown = name.isEmpty() ? code.isEmpty() ? id : code : name;
        return new Entry(id, shown, "Not in 3comp's list", code, false, null, new String[0][], false, false, false, false);
    }

    /** Keeps the entry of a game being set up that 3comp doesn't know. */
    static synchronized void register(Context c, Entry e) {
        loadOthers(c);
        if (entry(e.id) != null) return;
        String line = e.id + "\t" + e.code + "\t" + e.name + "\n";
        if (!prefs(c).edit().putString(OTHERS_PREF, prefs(c).getString(OTHERS_PREF, "") + line).commit())
            throw new IllegalStateException("Could not save the entry of " + e.name + ".");
        loadOthers(c);
    }

    /**
     * Gives a game set up that 3comp doesn't know the name it has now (Compat.name, else its file's long title): an
     * update can name it better than the setup that recorded it did. Known games keep their own names. The version's
     * display-name.txt, which the launcher, saves and exports show, gets the name too.
     */
    static synchronized void rename(Context c, String id, String name) {
        if (name == null || name.isEmpty()) return;
        StringBuilder lines = new StringBuilder();
        boolean changed = false;
        for (String[] parts : others(c)) {
            if (parts[0].equalsIgnoreCase(id) && !parts[2].equals(name)) {
                parts[2] = name;
                changed = true;
            }
            lines.append(String.join("\t", parts)).append('\n');
        }
        if (!changed) return;
        if (!prefs(c).edit().putString(OTHERS_PREF, lines.toString()).commit())
            throw new IllegalStateException("Could not save the new name of " + id + ", " + name + ".");
        loadOthers(c);
        File version = version(c, id);
        if (version == null) return;
        try { GameMetadata.store(version, name); }
        catch (java.io.IOException e) { throw new IllegalStateException("Could not save the new name of " + id + " in " + version, e); }
    }

    /**
     * The stored lines of the games 3comp doesn't know: title ID, cart code and name. Once the app has restarted, the
     * settings file gives the lines after the first back with spaces in front of them (seen on the Thor), which would
     * make the title ID match no game; so those go.
     */
    private static List<String[]> others(Context c) {
        List<String[]> found = new ArrayList<>();
        for (String line : prefs(c).getString(OTHERS_PREF, "").split("\n")) {
            String[] parts = line.replaceFirst("^\\s+", "").split("\t", 3);
            if (parts.length == 3) found.add(parts);
        }
        return found;
    }

    /** Reads the games set up that 3comp doesn't know: before a page or the game uses the entries. */
    static synchronized void loadOthers(Context c) {
        List<Entry> all = new ArrayList<>(java.util.Arrays.asList(KNOWN));
        for (String[] parts : others(c)) all.add(identified(parts[0], parts[1], parts[2]));
        ALL = all.toArray(new Entry[0]);
        // a game set up whose entry is gone has no place in the picker: say so rather than hide it silently
        for (String id : installed(c)) if (entry(id) == null)
            android.util.Log.w("EmblemDS", "Game " + id + " is set up but not in the game list; other games: "
                    + prefs(c).getString(OTHERS_PREF, "").replace("\n", " | "));
    }

    /** A Gen 6 or Gen 7 Pokémon game besides ORAS: the US cartridge release; wide is its 16:9 enhancement or null. */
    private static Entry pokemon(String id, String name, String code, String wide) {
        return new Entry(id, name, "US release", code, false, wide, new String[0][], false, false, true, false);
    }

    /**
     * A Pokémon ROM hack with a title of its own, set up from the file its patcher builds from the player's cartridge:
     * Pokémon's first-run defaults, no enhancements.
     */
    private static Entry romHack(String id, String name, String code) {
        return new Entry(id, name, "ROM hack: patch your own cartridge with its patcher", code, false, null, new String[0][], false, false, true, false);
    }

    /** A US release EmblemDS sets up as it is, with none of its own rows; wide is its 16:9 enhancement or null. */
    private static Entry plain(String id, String name, String code, String wide) {
        return new Entry(id, name, "US release", code, false, wide, new String[0][], false, false, false, false);
    }

    /** The game's name without its series or subtitle, for where there is little room. */
    static String shortName(Entry e) {
        String name = e.name;
        for (String series : new String[]{"Fire Emblem ", "Pokémon "}) {
            if (name.startsWith(series)) { name = name.substring(series.length()); break; }
        }
        int colon = name.indexOf(':');
        return colon > 0 ? name.substring(0, colon) : name;
    }

    /** Whether a title is Awakening, either release (the only one with EmblemDS's own mods). */
    static boolean isAwakening(String id) { Entry e = entry(id); return e != null && e.awakeningMods; }

    static boolean hasHdMovies(String id) { Entry e = entry(id); return e != null && e.hdMovies; }

    /**
     * The games the one-screen layout follows from scene to scene (oras-mods' one_screen::game, each at its own
     * addresses): Gen 6 and its ROM hacks with titles of their own, the Gen 7 games read on a run (not Moon yet), and
     * Fates: Special Edition.
     */
    static boolean oneScreen(Entry e) {
        return e == POKEMON_X || e == POKEMON_Y || e == X_LEGACY || e == Y_LEGACY || e == OMEGA_RUBY || e == ALPHA_SAPPHIRE
                || e == SUN || e == ULTRA_SUN || e == ULTRA_MOON || e == FATES;
    }

    /**
     * The update a Pokémon game's native 60 fps and enhancements are also made for (oras-mods' update_overrides and
     * enhancements.txt, by the update's number), or null: its last one.
     */
    static String supportedUpdate(Entry e) {
        if (e == POKEMON_X || e == POKEMON_Y) return "1.5";
        if (e == OMEGA_RUBY || e == ALPHA_SAPPHIRE) return "1.4";
        return e == SUN || e == MOON || e == ULTRA_SUN || e == ULTRA_MOON ? "1.2" : null;
    }

    static boolean isPokemon(String id) { Entry e = entry(id); return e != null && e.pokemon; }
    /** Sun, Moon, Ultra Sun and Ultra Moon: the games with Start-to-skip cutscenes. */
    static boolean isGen7(String id) { Entry e = entry(id); return e == SUN || e == MOON || e == ULTRA_SUN || e == ULTRA_MOON; }

    /** The installed games' title IDs. */
    static SortedSet<String> installed(Context c) { return GameImport.importedIds(c.getFilesDir()); }

    /** The entry a title ID belongs to, or null for a title EmblemDS doesn't play. */
    /** The name a game's saves are exported under: the game and the time, so one export never replaces another. */
    static String saveZipName(String id) {
        Entry entry = entry(id);
        return "3comp-" + (entry == null ? id : entry.code.replace("CTR-P-", "")) + "-saves-"
                + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(new java.util.Date()) + ".zip";
    }

    static Entry entry(String id) {
        if (id == null) return null;
        for (Entry e : ALL) if (id.equalsIgnoreCase(e.id)) return e;
        return null;
    }

    /**
     * Whether setup may take the game found in the player's file (identified). expected: the title ID of the game being
     * set up again, which the file must be; null for a first setup, which takes whichever game the file is.
     */
    static void checkSetup(Entry e, String expected) throws java.io.IOException {
        String found = e.id;
        Entry wanted = entry(expected);
        if (expected != null && wanted != null && wanted != e && wanted.name.equals(e.name)) throw new java.io.IOException("This file is the "
                + e.region() + " release of " + e.name + " (" + found + "), not the " + wanted.region() + " release (" + expected + ") being set up"
                + " again. Choose that release's file, or set up the " + e.region() + " release from its own cart in the game list. Nothing was changed.");
        if (expected != null && !found.equalsIgnoreCase(expected)) throw new java.io.IOException("This file is " + e.name + " (" + found + "), not "
                + (wanted != null ? wanted.name + " (" + expected + ")" : expected) + ". Choose that game's file to set it up again, or set up "
                + e.name + " from the game list. Nothing was changed.");
    }

    /** The installed title of an entry, or null when it isn't set up. */
    static String installedId(Context c, Entry e) {
        for (String id : installed(c)) if (entry(id) == e) return id;
        return null;
    }

    /** The games in the default order PickerLayout starts from, each with its installed title ID (null when not set up). */
    static List<String> installedIds(Context c) {
        List<String> ids = new ArrayList<>();
        for (Entry e : ALL) ids.add(installedId(c, e));
        return ids;
    }

    // ---- the current game: the one played last ----

    private static SharedPreferences prefs(Context c) { return Exalt.prefs(c); }

    /** The game played last if it is still installed, else the first installed one, else null. */
    static String current(Context c) {
        SortedSet<String> ids = installed(c);
        String last = prefs(c).getString("last_game", null);
        if (last != null && ids.contains(last)) return last;
        for (Entry e : ALL) { String id = installedId(c, e); if (id != null) return id; }
        return null;
    }

    static void setCurrent(Context c, String id) { prefs(c).edit().putString("last_game", id).commit(); }

    /** Whether opening the app starts the game played last instead of the picker (with one game it always does). */
    static boolean autoStart(Context c) { return prefs(c).getBoolean("auto_start_last", false); }
    static void setAutoStart(Context c, boolean on) { prefs(c).edit().putBoolean("auto_start_last", on).apply(); }

    // ---- a setup that was cut short (per game) ----

    /**
     * Set before a setup can make its new version active and cleared after its last step (layers, mods, the move to a
     * card). Still set when the player returns means the app was closed or failed in between: the game's layers or
     * files may be incomplete, so the game page offers only setting it up again.
     */
    static boolean setupUnfinished(Context c, String id) { return prefs(c).getBoolean("setup_unfinished_" + id, false); }
    static void setSetupUnfinished(Context c, String id, boolean unfinished) { prefs(c).edit().putBoolean("setup_unfinished_" + id, unfinished).commit(); }

    // ---- a game's start failed last time (per game) ----

    /**
     * Whether the game's start failed last time: it reported an error, or it began starting (setLaunchAttempt) and the
     * app's game process went away before the start was done, as a native crash does without reporting anything.
     */
    static boolean launchFailed(Context c, String id) {
        return prefs(c).getBoolean("launch_failed_" + id, false) || prefs(c).getBoolean("launch_attempt_" + id, false);
    }
    static void setLaunchFailed(Context c, String id, boolean failed) {
        android.content.SharedPreferences.Editor edit = prefs(c).edit().putBoolean("launch_failed_" + id, failed);
        if (!failed) edit.putBoolean("launch_attempt_" + id, false);
        edit.commit();
    }
    /** The game began starting (set) or got far enough to count as started, or ended on purpose (cleared). */
    static void setLaunchAttempt(Context c, String id, boolean attempting) { prefs(c).edit().putBoolean("launch_attempt_" + id, attempting).commit(); }

    /**
     * Carries settings from ExaltDS (one game, Awakening) over: its "launch_failed" becomes Awakening's own. Once; any
     * time before the first use of the per-game value is fine.
     */
    static void migrate(Context c) {
        loadOthers(c);
        SharedPreferences p = prefs(c);
        if (!p.contains("launch_failed")) return;
        p.edit().putBoolean("launch_failed_" + AWAKENING.id, p.getBoolean("launch_failed", false)).remove("launch_failed").commit();
    }

    /** The installed game's folder, or null. */
    static File version(Context c, String id) {
        try { return GameImport.active(c, id); } catch (Exception e) { return null; }
    }
}
