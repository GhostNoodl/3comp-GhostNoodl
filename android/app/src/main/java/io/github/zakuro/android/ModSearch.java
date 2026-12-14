package io.github.zakuro.android;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Fork: looks a game's mods and HD texture packs up on GameBanana (its public read-only API, no account), where the
 * packs 3comp's README points to are kept, and downloads the archive the player chooses into the app's cache, for the
 * usual import (ModImport) to check and add. Nothing is installed by itself: the player picks the mod and the file.
 *
 * <p>What is sent: the game's name (to find GameBanana's page for it), then that page's number and the search words.
 * Nothing about the device or the player. Switched off as a whole by GlobalSettings.onlineLookup.
 *
 * <p>Everything here blocks: call it from a worker thread. What GameBanana answers is untrusted: sizes are bounded,
 * names are only shown, a download is checked against the size and MD5 the API gave and then goes through the same
 * checks as an archive the player picked.
 */
final class ModSearch {
    private ModSearch() { }

    private static final String API = "https://gamebanana.com/apiv11/";
    private static final String AGENT = "3comp-fork (Android; mod lookup)";
    private static final int MAX_JSON = 4 << 20;
    /** No pack is near this; a larger file is not downloaded here (the player can still get it in a browser). */
    static final long MAX_DOWNLOAD = 6L << 30;

    /** GameBanana's page for a game. */
    static final class Site {
        final int id;
        final String name;
        Site(int id, String name) { this.id = id; this.name = name; }
    }

    static final class Mod {
        final int id;
        final String name, author, category;
        final int likes;
        /** by its name or category: an HD texture pack, listed first */
        final boolean hd;
        Mod(int id, String name, String author, String category, int likes) {
            this.id = id; this.name = name; this.author = author; this.category = category; this.likes = likes;
            hd = looksHd(name) || looksHd(category);
        }
        String url() { return "https://gamebanana.com/mods/" + id; }
        /** One line for a list. */
        String line() {
            return (hd ? "HD  ·  " : "") + name + (author.isEmpty() ? "" : "  ·  " + author) + (likes > 0 ? "  ·  ♥ " + likes : "");
        }
    }

    /** A page of a mod list; more: another page follows. */
    static final class Page {
        final List<Mod> mods = new ArrayList<>();
        boolean more;
    }

    static final class Download {
        final String file, url, md5, description;
        final long size;
        /** GameBanana's own virus scan found nothing */
        final boolean clean;
        Download(String file, String url, String md5, String description, long size, boolean clean) {
            this.file = file; this.url = url; this.md5 = md5; this.description = description; this.size = size; this.clean = clean;
        }
        /** An archive the import reads (Exalt.pick): ZIP or 7z. */
        boolean supported() {
            String lower = file.toLowerCase(Locale.ROOT);
            return lower.endsWith(".zip") || lower.endsWith(".7z");
        }
        String line() {
            return file + String.format(Locale.ROOT, "  ·  %.1f MB", size / 1048576.0) + (supported() ? "" : "  ·  not a ZIP or 7z");
        }
    }

    interface Progress {
        void say(String text);
        boolean cancelled();
    }

    // ---- names (no Android: checked by ModSearchCheck) ----

    private static final Pattern HD = Pattern.compile("(?i)(?<![a-z0-9])(hd|uhd|4k|2k|hi-?res|high[- ]res(olution)?|upscaled?|upscaling|upscale|retextured?|retexture|texture ?packs?)(?![a-z0-9])");

    static boolean looksHd(String text) { return text != null && HD.matcher(text).find(); }

    /** A game's name as GameBanana writes names: no accents or marks, one space between words. */
    static String plain(String name) {
        String stripped = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return stripped.replaceAll("[™®©]", " ").replaceAll("\\s+", " ").trim();
    }

    private static final Set<String> SMALL_WORDS = new LinkedHashSet<>(Arrays.asList("the", "of", "and", "for", "a", "an", "to", "in", "on"));

    private static List<String> words(String name) {
        List<String> out = new ArrayList<>();
        for (String word : plain(name).toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) if (!word.isEmpty()) out.add(word);
        return out;
    }

    /**
     * How well a GameBanana game's name fits a 3DS game's: the share of the game's words (small ones aside) the name
     * has, less a little for each word it has besides. "Pokemon Omega Ruby and Alpha Sapphire" fits "Pokémon Omega
     * Ruby"; "Mario Kart 8" does not fit "Mario Kart 7".
     */
    static double fit(String game, String candidate) {
        List<String> wanted = words(game), has = words(candidate);
        wanted.removeAll(SMALL_WORDS);
        if (wanted.isEmpty()) return 0;
        int found = 0;
        for (String word : wanted) if (has.contains(word)) found++;
        int extra = 0;
        for (String word : has) if (!SMALL_WORDS.contains(word) && !wanted.contains(word)) extra++;
        return (double) found / wanted.size() - 0.04 * extra;
    }

    /** The candidate that is the game (every word of the game's name, or nearly), or null when none fits well enough. */
    static Site best(String game, List<Site> candidates) {
        Site best = null;
        double bestFit = 0.84;
        for (Site site : candidates) {
            double fit = fit(game, site.name);
            if (fit > bestFit) { best = site; bestFit = fit; }
        }
        return best;
    }

    /** The searches tried for a game's page, each shorter: the whole name, then without what follows a colon or dash. */
    static List<String> queries(String game) {
        String name = plain(game);
        Set<String> out = new LinkedHashSet<>();
        out.add(name);
        String head = name.split("\\s*[:\\-–]\\s+", 2)[0].trim();
        if (head.length() >= 4) out.add(head);
        List<String> parts = new ArrayList<>(Arrays.asList(name.split(" ")));
        while (parts.size() > 2) {
            parts.remove(parts.size() - 1);
            out.add(String.join(" ", parts));
        }
        return new ArrayList<>(out);
    }

    // ---- GameBanana's answers ----

    static List<Site> parseSites(String json) throws IOException {
        List<Site> out = new ArrayList<>();
        try {
            JSONArray records = records(json);
            for (int i = 0; i < records.length() && out.size() < 30; i++) {
                JSONObject r = records.getJSONObject(i);
                String model = r.optString("_sModelName", "Game");
                if (!model.equals("Game") || r.optInt("_idRow") <= 0) continue;
                out.add(new Site(r.getInt("_idRow"), shown(r.optString("_sName"), 120)));
            }
        } catch (JSONException e) { throw new IOException("GameBanana's answer can't be read.", e); }
        return out;
    }

    static Page parseMods(String json) throws IOException {
        Page page = new Page();
        try {
            JSONObject all = new JSONObject(json);
            JSONObject meta = all.optJSONObject("_aMetadata");
            page.more = meta != null && !meta.optBoolean("_bIsComplete", true);
            JSONArray records = all.optJSONArray("_aRecords");
            for (int i = 0; records != null && i < records.length() && page.mods.size() < 60; i++) {
                JSONObject r = records.getJSONObject(i);
                if (!"Mod".equals(r.optString("_sModelName")) || r.optInt("_idRow") <= 0) continue;
                // nothing to download, withdrawn by its maker, or marked for adults
                if (!r.optBoolean("_bHasFiles", true) || r.optBoolean("_bIsObsolete") || r.optBoolean("_bHasContentRatings")) continue;
                JSONObject by = r.optJSONObject("_aSubmitter"), category = r.optJSONObject("_aRootCategory");
                page.mods.add(new Mod(r.getInt("_idRow"), shown(r.optString("_sName"), 120), by == null ? "" : shown(by.optString("_sName"), 40),
                        category == null ? "" : shown(category.optString("_sName"), 40), r.optInt("_nLikeCount")));
            }
        } catch (JSONException e) { throw new IOException("GameBanana's answer can't be read.", e); }
        return page;
    }

    static List<Download> parseFiles(String json) throws IOException {
        List<Download> out = new ArrayList<>();
        try {
            JSONArray files = new JSONObject(json).optJSONArray("_aFiles");
            for (int i = 0; files != null && i < files.length() && out.size() < 40; i++) {
                JSONObject f = files.getJSONObject(i);
                String url = f.optString("_sDownloadUrl"), md5 = f.optString("_sMd5Checksum").toLowerCase(Locale.ROOT);
                if (!url.startsWith("https://gamebanana.com/dl/") || f.optBoolean("_bIsArchived")) continue;
                String av = f.optString("_sAvResult", "clean");
                out.add(new Download(fileName(f.optString("_sFile")), url, md5.matches("[0-9a-f]{32}") ? md5 : "", shown(f.optString("_sDescription"), 160),
                        f.optLong("_nFilesize", -1), av.isEmpty() || av.equals("clean")));
            }
        } catch (JSONException e) { throw new IOException("GameBanana's answer can't be read.", e); }
        return out;
    }

    private static JSONArray records(String json) throws JSONException {
        JSONArray records = new JSONObject(json).optJSONArray("_aRecords");
        return records == null ? new JSONArray() : records;
    }

    /** Text from the site, for a line of a list: no line breaks or control characters, not too long. */
    static String shown(String text, int max) {
        String clean = text == null ? "" : text.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max - 1).trim() + "…";
    }

    /** A download's name as a file name in the cache: its last part, only plain characters, its extension kept. */
    static String fileName(String name) {
        String last = name == null ? "" : name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        String safe = last.replaceAll("[^A-Za-z0-9._ ()\\[\\]+-]", "_").replaceAll("^\\.+", "").trim();
        if (safe.length() > 100) safe = safe.substring(safe.length() - 100);
        return safe.isEmpty() ? "download" : safe;
    }

    // ---- asking GameBanana ----

    private static String encode(String text) {
        try { return URLEncoder.encode(text, "UTF-8"); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        http.setConnectTimeout(15000);
        http.setReadTimeout(30000);
        http.setRequestProperty("User-Agent", AGENT);
        http.setRequestProperty("Accept", "application/json, */*");
        return http;
    }

    private static String get(String path) throws IOException {
        HttpURLConnection http = open(API + path);
        try {
            int status = http.getResponseCode();
            if (status == 404) return "{}";
            if (status != 200) throw new IOException("GameBanana answered with an error (" + status + "). Try again later.");
            try (InputStream in = http.getInputStream()) {
                byte[] body = Streams.readUpTo(in, MAX_JSON + 1);
                if (body.length > MAX_JSON) throw new IOException("GameBanana's answer is too long.");
                return new String(body, StandardCharsets.UTF_8);
            }
        } catch (java.net.UnknownHostException | java.net.SocketTimeoutException | java.net.ConnectException e) {
            throw new IOException("GameBanana can't be reached. Check the connection and try again.", e);
        } finally { http.disconnect(); }
    }

    /** GameBanana's games a search for these words finds. */
    static List<Site> searchSites(String words) throws IOException {
        String query = plain(words);
        if (query.length() < 2) return new ArrayList<>();
        List<Site> out = parseSites(get("Util/Game/NameMatch?_sName=" + encode(query)));
        if (out.isEmpty()) out = parseSites(get("Util/Search/Results?_sModelName=Game&_sOrder=best_match&_sSearchString=" + encode(query)));
        return out;
    }

    /** The pages of games whose numbers were checked by hand, so their lookup needs no search. */
    private static final Map<String, Site> KNOWN = new LinkedHashMap<>();
    static {
        Site awakening = new Site(7800, "Fire Emblem Awakening"), fates = new Site(6285, "Fire Emblem Fates");
        Site oras = new Site(5877, "Pokemon Omega Ruby and Alpha Sapphire");
        KNOWN.put(EmblemGames.AWAKENING.id, awakening); KNOWN.put(EmblemGames.AWAKENING_EUR.id, awakening);
        KNOWN.put(EmblemGames.FATES.id, fates);
        KNOWN.put(EmblemGames.OMEGA_RUBY.id, oras); KNOWN.put(EmblemGames.ALPHA_SAPPHIRE.id, oras);
        KNOWN.put(EmblemGames.MARIO_KART.id, new Site(5955, "Mario Kart 7"));
    }

    private static SharedPreferences prefs(Context c) { return Exalt.prefs(c); }

    /** The page the player chose or the search found for the game, kept so it is asked for once. */
    static void remember(Context c, String titleId, Site site) {
        prefs(c).edit().putString("gamebanana_" + titleId, site == null ? "0" : site.id + "\t" + site.name).apply();
    }

    private static Site remembered(Context c, String titleId) {
        String kept = prefs(c).getString("gamebanana_" + titleId, null);
        if (kept == null) return null;
        String[] parts = kept.split("\t", 2);
        try { return new Site(Integer.parseInt(parts[0]), parts.length > 1 ? parts[1] : ""); }
        catch (NumberFormatException e) { return null; }
    }

    /**
     * GameBanana's page for an installed game, or null when it has none that fits its name (the player can then search
     * for it by other words: searchSites, remember).
     */
    static Site site(Context c, String titleId) throws IOException {
        Site kept = remembered(c, titleId);
        if (kept != null) return kept.id > 0 ? kept : null;
        Site known = KNOWN.get(titleId);
        if (known != null) return known;
        EmblemGames.Entry game = EmblemGames.entry(titleId);
        if (game == null) return null;
        Site found = null;
        int asked = 0;
        for (String query : queries(game.name)) {
            if (asked++ == 4) break;
            found = best(game.name, searchSites(query));
            if (found != null) break;
        }
        remember(c, titleId, found);
        return found;
    }

    /** Forgets the page kept for the game, so the next lookup searches again. */
    static void forget(Context c, String titleId) { prefs(c).edit().remove("gamebanana_" + titleId).apply(); }

    /** A page (from 1) of the game's mods that match the words. */
    static Page search(Site site, String words, int page) throws IOException {
        return parseMods(get("Util/Search/Results?_sModelName=Mod&_sOrder=best_match&_idGameRow=" + site.id
                + "&_sSearchString=" + encode(plain(words)) + "&_nPage=" + page));
    }

    /** A page (from 1) of all the game's mods, as GameBanana orders them. */
    static Page browse(Site site, int page) throws IOException {
        return parseMods(get("Game/" + site.id + "/Subfeed?_nPage=" + page + "&_sSort=default&_csvModelInclusions=Mod"));
    }

    /** The game's HD texture packs: what searches for the usual words find, each mod once, those that look like packs. */
    static List<Mod> texturePacks(Site site) throws IOException {
        Map<Integer, Mod> found = new LinkedHashMap<>();
        for (String words : new String[]{"HD", "texture pack", "upscale"}) {
            for (Mod mod : search(site, words, 1).mods) if (mod.hd) found.putIfAbsent(mod.id, mod);
        }
        List<Mod> out = new ArrayList<>(found.values());
        out.sort((a, b) -> b.likes - a.likes);
        return out;
    }

    static List<Download> files(Mod mod) throws IOException { return parseFiles(get("Mod/" + mod.id + "/DownloadPage")); }

    /**
     * What a lookup after setup says about a game, a line for the page that shows the setup's result; null when
     * lookups are off, the game has no page, or it has nothing. A failure (no connection) is only logged.
     */
    static String summary(Context c, String titleId) {
        if (!GlobalSettings.onlineLookup(c)) return null;
        try {
            Site site = site(c, titleId);
            if (site == null) return null;
            int packs = texturePacks(site).size();
            Page mods = browse(site, 1);
            if (packs == 0 && mods.mods.isEmpty()) return null;
            String has = packs > 0 ? packs + (packs == 1 ? " HD texture pack" : " HD texture packs") + (mods.mods.isEmpty() ? "" : " and other mods") : "mods";
            return "GameBanana has " + has + " for it: see Find online under Mods / Textures (Y) in the game list.";
        } catch (IOException e) {
            android.util.Log.w("EmblemDS", "Mod lookup for " + titleId, e);
            return null;
        }
    }

    // ---- downloading ----

    private static File folder(Context c) { return new File(c.getCacheDir(), "mod-downloads"); }

    /** Deletes what was downloaded (once it is imported, or when the import is given up). */
    static void clear(Context c) { GameImport.remove(folder(c)); }

    /**
     * Downloads the file into the cache, replacing any earlier download, and checks its size and MD5 against what
     * GameBanana's API said. The file it returns is for the import; clear deletes it.
     */
    static File download(Context c, Download file, Progress progress) throws IOException {
        if (!file.supported()) throw new IOException("Only ZIP and 7z archives can be imported.");
        if (file.size > MAX_DOWNLOAD) throw new IOException("This file is too large to download here.");
        File folder = folder(c);
        GameImport.remove(folder);
        GameImport.mkdir(folder);
        long free = folder.getUsableSpace();
        // the archive, and about as much again once its pictures are added to the game
        if (file.size > 0 && free < 2 * file.size + (64L << 20))
            throw new IOException(String.format(Locale.ROOT, "Downloading and adding this needs about %.1f GB free; this device has %.1f GB.", (2 * file.size) / 1e9, free / 1e9));
        File target = new File(folder, file.file);
        boolean ok = false;
        HttpURLConnection http = open(file.url);
        try {
            int status = http.getResponseCode();
            if (status != 200) throw new IOException("The download failed (" + status + ").");
            String host = http.getURL().getHost();
            if (!host.equals("gamebanana.com") && !host.endsWith(".gamebanana.com")) throw new IOException("The download led away from GameBanana (" + host + ").");
            MessageDigest md5;
            try { md5 = MessageDigest.getInstance("MD5"); } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
            long done = 0, shown = 0, limit = file.size > 0 ? file.size : MAX_DOWNLOAD;
            try (InputStream in = http.getInputStream(); OutputStream out = Files.newOutputStream(target.toPath())) {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) >= 0; ) {
                    if (progress.cancelled()) throw new IOException("Stopped.");
                    done += n;
                    if (done > limit) throw new IOException("The download is larger than GameBanana said.");
                    out.write(buffer, 0, n);
                    md5.update(buffer, 0, n);
                    long now = System.currentTimeMillis();
                    if (now - shown > 300) {
                        shown = now;
                        progress.say(file.size > 0 ? String.format(Locale.ROOT, "Downloading %s… %d%% of %.1f MB", file.file, done * 100 / file.size, file.size / 1048576.0)
                                : String.format(Locale.ROOT, "Downloading %s… %.1f MB", file.file, done / 1048576.0));
                    }
                }
            }
            if (file.size > 0 && done != file.size) throw new IOException("The download was cut short. Try again.");
            if (!file.md5.isEmpty()) {
                StringBuilder hex = new StringBuilder();
                for (byte b : md5.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
                if (!hex.toString().equals(file.md5)) throw new IOException("The download doesn't match GameBanana's checksum. Try again.");
            }
            ok = true;
            return target;
        } catch (java.net.UnknownHostException | java.net.SocketTimeoutException | java.net.ConnectException e) {
            throw new IOException("GameBanana can't be reached. Check the connection and try again.", e);
        } catch (IOException e) {
            if (GameImport.outOfSpace(e)) throw new IOException("The device ran out of space while downloading.");
            throw e;
        } finally {
            http.disconnect();
            if (!ok) GameImport.remove(folder);
        }
    }
}
