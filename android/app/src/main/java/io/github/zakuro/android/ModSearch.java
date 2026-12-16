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
        /** An archive the import reads (Exalt.pick): ZIP, 7z or RAR. */
        boolean supported() {
            String lower = file.toLowerCase(Locale.ROOT);
            return lower.endsWith(".zip") || lower.endsWith(".7z") || lower.endsWith(".rar");
        }
        String line() {
            return file + String.format(Locale.ROOT, "  ·  %.1f MB", size / 1048576.0) + (supported() ? "" : "  ·  not a ZIP, 7z or RAR");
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
     * GameBanana's file servers give one connection about 1 MB/s at best and at times far less, and now and then one
     * stops sending. So a file is fetched in parts over a few connections at once; a part whose connection fails or
     * crawls is asked for again from where it got to; and what was fetched is kept, so a download that failed or was
     * stopped carries on when the same file is chosen again.
     */
    static final int PART = 4 << 20, CONNECTIONS = 4;
    /** A connection that brought less than SLOW_BYTES in SLOW_MS is dropped for a new one, at most MAX_SLOW times a download. */
    private static final long SLOW_MS = 6000, SLOW_BYTES = 600_000;
    private static final int MAX_SLOW = 12, MAX_TRIES = 5, MAX_RECONNECTS = 80;

    /** The whole length a Content-Range header names ("bytes 0-0/1234"), or -1. */
    static long totalOf(String contentRange) {
        if (contentRange == null) return -1;
        int slash = contentRange.lastIndexOf('/');
        if (!contentRange.trim().startsWith("bytes") || slash < 0) return -1;
        try { long n = Long.parseLong(contentRange.substring(slash + 1).trim()); return n > 0 ? n : -1; }
        catch (NumberFormatException e) { return -1; }
    }

    static int partCount(long size) { return (int) ((size + PART - 1) / PART); }
    /** The first byte of a part and its last (inclusive). */
    static long partStart(int part) { return (long) part * PART; }
    static long partEnd(int part, long size) { return Math.min(size, partStart(part) + PART) - 1; }

    /**
     * Which parts of a file are fetched, kept beside it: "p1", what the file is (key), its size, its ETag, then a
     * character per part (1: fetched). Null from parse when it is for another file or can't be read.
     */
    static String partsText(String key, long size, String etag, boolean[] done) {
        StringBuilder out = new StringBuilder("p1\n").append(key).append('\n').append(size).append('\n').append(etag == null ? "" : etag).append('\n');
        for (boolean d : done) out.append(d ? '1' : '0');
        return out.append('\n').toString();
    }

    static boolean[] parseParts(String text, String key, long size, String etag) {
        if (text == null) return null;
        String[] lines = text.split("\n", -1);
        if (lines.length != 6 || !lines[0].equals("p1") || !lines[1].equals(key) || !lines[2].equals(Long.toString(size))
                || !lines[3].equals(etag == null ? "" : etag) || lines[4].length() != partCount(size) || !lines[4].matches("[01]*")) return null;
        boolean[] done = new boolean[lines[4].length()];
        for (int i = 0; i < done.length; i++) done[i] = lines[4].charAt(i) == '1';
        return done;
    }

    /** The progress line: how far, how fast, and that a connection is being made again. */
    static String progressLine(String name, long done, long size, long bytesPerSecond, boolean reconnecting) {
        String line = size > 0 ? String.format(Locale.ROOT, "Downloading %s… %d%% of %.1f MB", name, done * 100 / size, size / 1048576.0)
                : String.format(Locale.ROOT, "Downloading %s… %.1f MB", name, done / 1048576.0);
        if (bytesPerSecond >= 0) line += String.format(Locale.ROOT, "  ·  %.1f MB/s", bytesPerSecond / 1048576.0);
        if (reconnecting) line += "  ·  reconnecting…";
        return line;
    }

    private static void checkHost(HttpURLConnection http) throws IOException {
        String host = http.getURL().getHost();
        if (!host.equals("gamebanana.com") && !host.endsWith(".gamebanana.com")) throw new IOException("The download led away from GameBanana (" + host + ").");
    }

    /** Where a file really is (its link leads there by redirects), and whether that server gives parts of it. */
    static final class Source { String url, etag; long size = -1; boolean parts; }

    static Source resolve(Download file) throws IOException {
        HttpURLConnection http = open(file.url);
        http.setRequestProperty("Range", "bytes=0-0");
        http.setRequestProperty("Accept-Encoding", "identity");
        try {
            int status = http.getResponseCode();
            if (status != 200 && status != 206) throw new IOException("The download failed (" + status + ").");
            checkHost(http);
            Source s = new Source();
            s.url = http.getURL().toString();
            String etag = http.getHeaderField("ETag");
            // only a strong ETag may go with a part's request (If-Range)
            s.etag = etag != null && etag.startsWith("\"") && etag.indexOf('\n') < 0 ? etag : null;
            if (status == 206) s.size = totalOf(http.getHeaderField("Content-Range"));
            s.parts = s.size > 0;
            return s;
        } finally { http.disconnect(); }
    }

    /** What the connections of one download share. */
    private static final class Shared {
        final java.util.concurrent.atomic.AtomicLong bytes = new java.util.concurrent.atomic.AtomicLong();
        final java.util.concurrent.atomic.AtomicInteger slow = new java.util.concurrent.atomic.AtomicInteger(), reconnects = new java.util.concurrent.atomic.AtomicInteger();
        volatile boolean stop;
        volatile long reconnectedAt;
        volatile IOException failure;
        int next; // guarded by this
    }

    private static final String STOPPED = "Stopped.";

    /** Fetches bytes from..to (inclusive) into the file at their place, asking again from where it got to as often as it takes. */
    private static void fetch(Source src, java.nio.channels.FileChannel out, long from, long to, Shared sh) throws IOException {
        long at = from;
        int failures = 0;
        byte[] buffer = new byte[1 << 16];
        while (at <= to) {
            if (sh.stop) throw new IOException(STOPPED);
            long before = at;
            HttpURLConnection http = open(src.url);
            http.setReadTimeout(12000);
            http.setRequestProperty("Range", "bytes=" + at + "-" + to);
            http.setRequestProperty("Accept-Encoding", "identity");
            if (src.etag != null) http.setRequestProperty("If-Range", src.etag);
            try {
                int status = http.getResponseCode();
                // 200: the file changed since the download began (If-Range), or the server stopped giving parts
                if (status == 200) throw new java.io.FileNotFoundException("The file changed on GameBanana while it was downloading. Try again.");
                if (status != 206) throw new IOException("The download failed (" + status + ").");
                checkHost(http);
                long windowStart = System.nanoTime(), windowBytes = 0;
                try (InputStream in = http.getInputStream()) {
                    while (at <= to) {
                        int n = in.read(buffer, 0, (int) Math.min(buffer.length, to - at + 1));
                        if (n < 0) throw new IOException("The download was cut short.");
                        if (sh.stop) throw new IOException(STOPPED);
                        java.nio.ByteBuffer chunk = java.nio.ByteBuffer.wrap(buffer, 0, n);
                        for (long pos = at; chunk.hasRemaining(); ) pos += out.write(chunk, pos);
                        at += n;
                        sh.bytes.addAndGet(n);
                        windowBytes += n;
                        long now = System.nanoTime();
                        if (now - windowStart >= SLOW_MS * 1_000_000L) {
                            // crawling: a new connection is often quick again
                            if (windowBytes < SLOW_BYTES && at <= to && sh.slow.incrementAndGet() <= MAX_SLOW) { sh.reconnectedAt = System.currentTimeMillis(); break; }
                            windowStart = now; windowBytes = 0;
                        }
                    }
                }
            } catch (java.io.FileNotFoundException changed) {
                throw changed;
            } catch (IOException e) {
                if (sh.stop) throw new IOException(STOPPED);
                // one that brought something starts the count again: only a connection that keeps bringing nothing gives up
                failures = at > before ? 1 : failures + 1;
                if (failures > MAX_TRIES || sh.reconnects.incrementAndGet() > MAX_RECONNECTS) throw e;
                sh.reconnectedAt = System.currentTimeMillis();
                try { Thread.sleep(700L * failures); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); throw new IOException(STOPPED); }
            } finally { http.disconnect(); }
        }
    }

    private static String md5Of(File file, Progress progress) throws IOException {
        MessageDigest md5;
        try { md5 = MessageDigest.getInstance("MD5"); } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
        try (InputStream in = Files.newInputStream(file.toPath())) {
            byte[] buffer = new byte[1 << 16];
            for (int n; (n = in.read(buffer)) >= 0; ) {
                if (progress.cancelled()) throw new IOException(STOPPED);
                md5.update(buffer, 0, n);
            }
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : md5.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
        return hex.toString();
    }

    /**
     * Downloads the file into the cache and checks its size and MD5 against what GameBanana's API said. What an
     * earlier try of the same file fetched is used; anything else there is replaced. The file it returns is for the
     * import; clear deletes it.
     */
    static File download(Context c, Download file, Progress progress) throws IOException {
        if (!file.supported()) throw new IOException("Only ZIP, 7z and RAR archives can be imported.");
        if (file.size > MAX_DOWNLOAD) throw new IOException("This file is too large to download here.");
        File folder = folder(c), target = new File(folder, file.file), record = new File(folder, file.file + ".parts");
        boolean keep = false, ok = false;
        try {
            progress.say("Asking GameBanana for " + file.file + "…");
            Source src = resolve(file);
            if (src.parts && file.size > 0 && src.size != file.size) throw new IOException("The file isn't the size GameBanana said. Try again later.");
            if (src.parts && src.size > MAX_DOWNLOAD) throw new IOException("This file is too large to download here.");
            long size = src.parts ? src.size : file.size;
            String key = (file.md5.isEmpty() ? file.url : file.md5) + " " + file.file;

            // what an earlier try left, when it is this same file
            boolean[] done = null;
            if (src.parts && target.isFile() && target.length() == size && record.isFile() && record.length() < 65536)
                done = parseParts(new String(Files.readAllBytes(record.toPath()), StandardCharsets.UTF_8), key, size, src.etag);
            if (done == null) { GameImport.remove(folder); GameImport.mkdir(folder); }
            long have = 0;
            if (done != null) for (int i = 0; i < done.length; i++) if (done[i]) have += partEnd(i, size) - partStart(i) + 1;
            long free = folder.getUsableSpace();
            // the rest of the archive, and about as much as all of it again once its pictures are added to the game
            if (size > 0 && free < (size - have) + size + (64L << 20))
                throw new IOException(String.format(Locale.ROOT, "Downloading and adding this needs about %.1f GB free; this device has %.1f GB.", (2 * size - have) / 1e9, free / 1e9));

            if (src.parts) {
                keep = true; // from here what is fetched is worth keeping
                if (done == null) done = new boolean[partCount(size)];
                fetchParts(src, target, record, key, size, done, have, file.file, progress);
            } else fetchWhole(file, target, progress);

            if (size > 0 && target.length() != size) { keep = false; throw new IOException("The download was cut short. Try again."); }
            if (!file.md5.isEmpty()) {
                progress.say("Checking " + file.file + "…");
                if (!md5Of(target, progress).equals(file.md5)) { keep = false; throw new IOException("The download doesn't match GameBanana's checksum. Try again."); }
            }
            Files.deleteIfExists(record.toPath());
            ok = true;
            return target;
        } catch (java.io.FileNotFoundException changed) {
            keep = false;
            throw changed;
        } catch (java.net.UnknownHostException | java.net.SocketTimeoutException | java.net.ConnectException e) {
            throw new IOException("GameBanana can't be reached. Check the connection and try again" + (keep ? "; the download carries on from where it got to." : "."), e);
        } catch (IOException e) {
            if (GameImport.outOfSpace(e)) { keep = false; throw new IOException("The device ran out of space while downloading."); }
            if (keep && !STOPPED.equals(e.getMessage())) throw new IOException(e.getMessage() + " Choose the file again to carry on from where it got to.", e);
            throw e;
        } finally {
            if (!ok && !keep) GameImport.remove(folder);
        }
    }

    /** The file in parts over CONNECTIONS connections, each finished part written down in the record. */
    static void fetchParts(Source src, File target, File record, String key, long size, boolean[] done, long have, String name, Progress progress) throws IOException {
        Shared sh = new Shared();
        sh.bytes.set(have);
        try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(target, "rw")) {
            if (file.length() != size) file.setLength(size);
            java.nio.channels.FileChannel out = file.getChannel();
            Runnable worker = () -> {
                try {
                    while (!sh.stop) {
                        int part;
                        synchronized (sh) {
                            while (sh.next < done.length && done[sh.next]) sh.next++;
                            if (sh.next >= done.length) return;
                            part = sh.next++;
                        }
                        fetch(src, out, partStart(part), partEnd(part, size), sh);
                        synchronized (sh) {
                            done[part] = true;
                            out.force(false);
                            // the record only ever says fetched of a part that is on the storage
                            File fresh = new File(record.getPath() + ".new");
                            Files.write(fresh.toPath(), partsText(key, size, src.etag, done).getBytes(StandardCharsets.UTF_8));
                            Files.move(fresh.toPath(), record.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                } catch (IOException e) {
                    synchronized (sh) { if (sh.failure == null) sh.failure = e; }
                    sh.stop = true;
                } catch (RuntimeException e) {
                    synchronized (sh) { if (sh.failure == null) sh.failure = new IOException("The download failed: " + e, e); }
                    sh.stop = true;
                }
            };
            int left = 0;
            for (boolean d : done) if (!d) left++;
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < Math.min(CONNECTIONS, left); i++) { Thread t = new Thread(worker, "emblem-mod-part-" + i); threads.add(t); t.start(); }
            // this thread tells how it goes, and passes the player's Stop on
            long lastBytes = have, lastAt = System.nanoTime(), speed = -1;
            boolean stopped = false;
            for (boolean running = !threads.isEmpty(); running; ) {
                running = false;
                for (Thread t : threads) {
                    try { t.join(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); sh.stop = true; stopped = true; }
                    if (t.isAlive()) running = true;
                }
                if (!stopped && progress.cancelled()) { stopped = true; sh.stop = true; }
                long now = System.nanoTime(), bytes = sh.bytes.get();
                if (now - lastAt >= 1_500_000_000L) {
                    long rate = (bytes - lastBytes) * 1_000_000_000L / (now - lastAt);
                    speed = speed < 0 ? rate : (speed + rate) / 2; // evened out a little
                    lastBytes = bytes; lastAt = now;
                }
                if (running && !stopped) progress.say(progressLine(name, bytes, size, speed, System.currentTimeMillis() - sh.reconnectedAt < 2500));
            }
            if (stopped) throw new IOException(STOPPED);
            if (sh.failure != null) throw sh.failure;
        }
    }

    /** The whole file over one connection: for a server that gives no parts. */
    private static void fetchWhole(Download file, File target, Progress progress) throws IOException {
        HttpURLConnection http = open(file.url);
        try {
            int status = http.getResponseCode();
            if (status != 200) throw new IOException("The download failed (" + status + ").");
            checkHost(http);
            long done = 0, shown = 0, limit = file.size > 0 ? file.size : MAX_DOWNLOAD;
            try (InputStream in = http.getInputStream(); OutputStream out = Files.newOutputStream(target.toPath())) {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) >= 0; ) {
                    if (progress.cancelled()) throw new IOException(STOPPED);
                    done += n;
                    if (done > limit) throw new IOException("The download is larger than GameBanana said.");
                    out.write(buffer, 0, n);
                    long now = System.currentTimeMillis();
                    if (now - shown > 300) { shown = now; progress.say(progressLine(file.file, done, file.size, -1, false)); }
                }
            }
        } finally { http.disconnect(); }
    }
}
