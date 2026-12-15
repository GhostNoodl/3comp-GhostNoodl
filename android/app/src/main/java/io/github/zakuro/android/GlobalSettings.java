package io.github.zakuro.android;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Fork: settings changed for every game at once, from the picker's settings page ("All games"). Each one is a setting
 * the games already have of their own (GameSettings, Exalt's enhancements): choosing a state here writes it to every
 * set-up game that has the setting, and keeps it as the state a game set up later starts with (Exalt.firstSetup). A game
 * can still be changed by itself afterwards; the line then says "Mixed" until a state is chosen for all again.
 *
 * <p>Nothing here is read by the running game: as with a game's own settings, a change applies the next time it starts.
 */
final class GlobalSettings {
    private GlobalSettings() { }

    /** What the line says when the games differ, and when no set-up game has the setting. */
    static final String MIXED = "Mixed", NONE = "No game has it";

    /** One setting of the "All games" section: its states in the order a press steps through them. */
    abstract static class Toggle {
        final String key, label;
        final String[] states;
        Toggle(String key, String label, String... states) { this.key = key; this.label = label; this.states = states; }
        /** The state the game is in (an index into states), or -1 when the game has no such setting. */
        abstract int get(GameSettings s, EmblemGames.Entry game);
        abstract void set(GameSettings s, EmblemGames.Entry game, int state);
    }

    private static final String[] OFF_ON = {"Off", "On"};

    /** One of GameSettings.ALL's switches, as it is. */
    private static Toggle flag(String key, String label) {
        return new Toggle(key, label, OFF_ON) {
            @Override int get(GameSettings s, EmblemGames.Entry game) { return s.flag(key) ? 1 : 0; }
            @Override void set(GameSettings s, EmblemGames.Entry game, int state) { s.values.put(key, state == 1); }
        };
    }

    /** One of GameSettings.ALL's choices: values as the settings keep them, shown as states. */
    private static Toggle choice(String key, String label, String[] values, String[] states) {
        return new Toggle(key, label, states) {
            @Override int get(GameSettings s, EmblemGames.Entry game) { return Math.max(0, Arrays.asList(values).indexOf(String.valueOf(s.values.get(key)))); }
            @Override void set(GameSettings s, EmblemGames.Entry game, int state) { s.values.put(key, values[state]); }
        };
    }

    private static final String NO_GLOW = "No glow";

    static final Toggle[] ALL = {
        new Toggle("resolution", "Resolution", "1×", "2×", "3×", "4×") {
            @Override int get(GameSettings s, EmblemGames.Entry game) { return s.resolution - 1; }
            @Override void set(GameSettings s, EmblemGames.Entry game, int state) { s.resolution = state + 1; }
        },
        new Toggle("wide", "16:9 widescreen", OFF_ON) {
            @Override int get(GameSettings s, EmblemGames.Entry game) { return game.wide == null ? -1 : Exalt.wide(s, game) ? 1 : 0; }
            @Override void set(GameSettings s, EmblemGames.Entry game, int state) { Exalt.setWide(s, game, state == 1); }
        },
        new Toggle("textures", "HD textures", OFF_ON) {
            @Override int get(GameSettings s, EmblemGames.Entry game) { return s.textures ? 1 : 0; }
            @Override void set(GameSettings s, EmblemGames.Entry game, int state) { s.textures = state == 1; }
        },
        new Toggle("combat", "Combat at 60 fps (Fire Emblem)", OFF_ON) {
            @Override int get(GameSettings s, EmblemGames.Entry game) { return game.combat.length == 0 ? -1 : Exalt.combat(s, game) > 0 ? 1 : 0; }
            // a game already at one of its 60 fps speeds keeps the one it has
            @Override void set(GameSettings s, EmblemGames.Entry game, int state) {
                if (state == 0) Exalt.setCombat(s, game, 0);
                else if (Exalt.combat(s, game) == 0) Exalt.setCombat(s, game, 1);
            }
        },
        new Toggle("no_glow", "No glow (Fire Emblem)", OFF_ON) {
            @Override int get(GameSettings s, EmblemGames.Entry game) { return !game.noGlow ? -1 : s.enhancements.contains(NO_GLOW) ? 1 : 0; }
            @Override void set(GameSettings s, EmblemGames.Entry game, int state) {
                if (state == 1) s.enhancements.add(NO_GLOW); else s.enhancements.remove(NO_GLOW);
            }
        },
        choice("filter", "Picture filter", new String[]{"smooth", "sharp", "pixels"}, new String[]{"Smooth", "Sharp", "Pixels"}),
        new Toggle("interpolate", "Frame interpolation", OFF_ON) {
            @Override int get(GameSettings s, EmblemGames.Entry game) { return s.flag("interpolate") ? 1 : 0; }
            // as the game's own switch does: interpolation and frame generation are not on together
            @Override void set(GameSettings s, EmblemGames.Entry game, int state) {
                s.values.put("interpolate", state == 1);
                if (state == 1) s.values.put("frame_generation", false);
            }
        },
        flag("half_res_bottom", "Half-res bottom screen"),
        flag("show_fps", "Show FPS"),
        flag("device_hud", "Device HUD (time, battery)"),
        flag("touch_controls", "Touch controls"),
        choice("button_mapping", "Buttons", new String[]{"nintendo", "xbox"}, new String[]{"Nintendo layout", "Xbox layout (A/B, X/Y swapped)"}),
        choice("fast_forward_mode", "Fast forward trigger", new String[]{"toggle", "hold"}, new String[]{"Toggle", "Hold"}),
        flag("mute", "Mute game audio"),
    };

    private static SharedPreferences prefs(Context c) { return Exalt.prefs(c); }

    private static String pref(Toggle t) { return "global." + t.key; }

    /** The state chosen for all games (an index into the toggle's states), or -1 when none was chosen yet. */
    static int chosen(Context c, Toggle t) {
        int state = prefs(c).getInt(pref(t), -1);
        return state >= 0 && state < t.states.length ? state : -1;
    }

    /** The set-up games' settings, read once for a whole page of lines. */
    static final class Snapshot {
        private final Context context;
        private final List<GameSettings> settings = new ArrayList<>();
        private final List<EmblemGames.Entry> games = new ArrayList<>();

        Snapshot(Context c) {
            context = c;
            for (String id : EmblemGames.installed(c)) {
                EmblemGames.Entry game = EmblemGames.entry(id);
                if (game == null) continue;
                games.add(game);
                settings.add(GameSettings.load(c, id));
            }
        }

        int games() { return games.size(); }

        /** The state every game that has the setting is in, -2 when they differ, -1 when no game has it. */
        int common(Toggle t) {
            int common = -1;
            for (int i = 0; i < games.size(); i++) {
                int state = t.get(settings.get(i), games.get(i));
                if (state < 0) continue;
                if (common >= 0 && common != state) return -2;
                common = state;
            }
            return common;
        }

        /** What the toggle's line says. */
        String state(Toggle t) {
            int common = common(t);
            if (common >= 0) return t.states[common];
            if (common == -2) return MIXED;
            int chosen = chosen(context, t);
            return chosen >= 0 ? t.states[chosen] : NONE;
        }

        /** The state a press goes to: the one after what the games have in common, or after the one chosen last. */
        int next(Toggle t) {
            int common = common(t);
            int from = common >= 0 ? common : chosen(context, t);
            return (from + 1) % t.states.length;
        }
    }

    /**
     * Puts every set-up game that has the setting into state and keeps it for games set up later. Returns how many
     * games were changed. On the main thread, as a game's own settings are saved (GameMenus.setting).
     */
    static int apply(Context c, Toggle t, int state) {
        int changed = 0;
        for (String id : EmblemGames.installed(c)) {
            EmblemGames.Entry game = EmblemGames.entry(id);
            if (game == null) continue;
            GameSettings s = GameSettings.load(c, id);
            int had = t.get(s, game);
            if (had < 0 || had == state) continue;
            t.set(s, game, state);
            s.save(c);
            changed++;
        }
        prefs(c).edit().putInt(pref(t), state).apply();
        return changed;
    }

    /**
     * A game being set up for the first time starts with what was chosen for all games, over 3comp's own recommended
     * settings (Exalt.firstSetup, which saves s).
     */
    static void applyChosen(Context c, GameSettings s, EmblemGames.Entry game) {
        for (Toggle t : ALL) {
            int state = chosen(c, t);
            if (state >= 0 && t.get(s, game) >= 0) t.set(s, game, state);
        }
    }

    /** Forgets what was chosen for all games: games set up later start with 3comp's own settings again. */
    static void forget(Context c) {
        SharedPreferences.Editor edit = prefs(c).edit();
        for (Toggle t : ALL) edit.remove(pref(t));
        edit.apply();
    }

    static boolean anyChosen(Context c) {
        for (Toggle t : ALL) if (chosen(c, t) >= 0) return true;
        return false;
    }

    // ---- the app's own switches for this fork's features ----

    /** Whether 3comp may ask GameBanana which mods and HD texture packs a game has (ModSearch). On unless switched off. */
    static boolean onlineLookup(Context c) { return prefs(c).getBoolean("online_mod_lookup", true); }
    static void setOnlineLookup(Context c, boolean on) { prefs(c).edit().putBoolean("online_mod_lookup", on).apply(); }

    /**
     * Where a new game's files go unless its setup is told otherwise: the microSD card (when one is in) or internal
     * storage. The setup of one game and of a folder of games both start from it.
     */
    static boolean newGamesToCard(Context c) { return prefs(c).getBoolean("new_games_to_card", false) && GameStorage.card(c) != null; }
    static void setNewGamesToCard(Context c, boolean card) { prefs(c).edit().putBoolean("new_games_to_card", card).apply(); }
}
