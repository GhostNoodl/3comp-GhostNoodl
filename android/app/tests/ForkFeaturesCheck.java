package io.github.zakuro.android;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Host-side checks of the fork's features, the parts that need no device: which files a folder scan reads and whose
 * update or DLC a title is (LibraryScan), reading GameBanana's answers and fitting its games' names to 3DS games'
 * (ModSearch), the settings changed for all games (GlobalSettings), the games a folder's setup has left
 * (BatchQueue), and which files deleting a game takes (GameRemoval). Run with the platform android.jar (or
 * Robolectric's android-all, which has org.json's code) on the classpath.
 */
public final class ForkFeaturesCheck {
    static int checks;

    static void require(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) throws Exception {
        scan();
        names();
        answers();
        settings();
        queue();
        clock();
        removal();
        parts();
        System.out.println("ForkFeatures: " + checks + " checks passed");
    }

    static void scan() {
        require(LibraryScan.candidate("Mario Kart 7.3ds") && LibraryScan.candidate("game.CCI") && LibraryScan.candidate("a.cia") && LibraryScan.candidate("b.cxi"), "game files are read");
        require(!LibraryScan.candidate("readme.txt") && !LibraryScan.candidate("pack.zip") && !LibraryScan.candidate("3ds"), "other files are not");
        String refused = "This file is not a game (0004000E0011C500, CTR-P-ECLA): 3comp sets up 3DS games, not updates, DLC, demos or system titles.";
        String update = LibraryScan.otherTitle(refused, "update.cia");
        require("0004000E0011C500".equals(update) && LibraryScan.isUpdate(update) && !LibraryScan.isDlc(update), "an update is known by the reason setup gives");
        require(EmblemGames.ALPHA_SAPPHIRE.id.equals(LibraryScan.gameOfUpdate(update)), "an update's game");
        // ExaltSetup.updateId, the other way (that class loads the native library, so it is not called here)
        require(("0004000E" + LibraryScan.gameOfUpdate(update).substring(8)).equals(update), "and back, as setup names a game's update");
        String named = LibraryScan.otherTitle("The game file can't be read: encrypted.", "Fire Emblem Awakening Update v1.1 (0004000e000a0500).cia");
        require("0004000E000A0500".equals(named), "an encrypted update is known by the title in its name: " + named);
        require(LibraryScan.otherTitle("The game file can't be read.", "something.cia") == null, "an unreadable file with no title is left out");
        require(LibraryScan.otherTitle(null, "00040000000A0500.cia") == null, "a game's own title in a name says nothing");
        String dlc = "0004008C000A0500";
        require(LibraryScan.isDlc(dlc) && LibraryScan.dlcMayBe(dlc, EmblemGames.AWAKENING.id) && !LibraryScan.dlcMayBe(dlc, EmblemGames.FATES.id), "DLC is tried first with the game of its unique ID");
        require(LibraryScan.better("a.3ds", 10, "a.cia", 99) && !LibraryScan.better("a.cia", 99, "a.3ds", 10), "a cartridge dump is kept before a .cia");
        require(LibraryScan.better("a.3ds", 20, "b.3ds", 10) && !LibraryScan.better("a.3ds", 10, "b.3ds", 10), "then the larger; the first found stays on a tie");
    }

    static ModSearch.Site site(int id, String name) { return new ModSearch.Site(id, name); }

    static void names() {
        require(ModSearch.plain("Pokémon  Omega Ruby™").equals("Pokemon Omega Ruby"), "accents and marks go: " + ModSearch.plain("Pokémon  Omega Ruby™"));
        List<ModSearch.Site> pokemon = new ArrayList<>();
        Collections.addAll(pokemon, site(7790, "Pokemon Ruby and Sapphire"), site(5877, "Pokemon Omega Ruby and Alpha Sapphire"), site(19666, "Pokemon masters EX"), site(6437, "Mental Omega"));
        require(ModSearch.best("Pokémon Omega Ruby", pokemon).id == 5877, "Omega Ruby's page");
        require(ModSearch.best("Pokémon Alpha Sapphire", pokemon).id == 5877, "Alpha Sapphire shares it");
        List<ModSearch.Site> kart = new ArrayList<>();
        Collections.addAll(kart, site(5709, "Mario Kart 8"), site(6084, "Mario Party 7"), site(5718, "Mario Kart DS"), site(5955, "Mario Kart 7"));
        require(ModSearch.best("Mario Kart 7", kart).id == 5955, "the exact name wins");
        kart.remove(3);
        require(ModSearch.best("Mario Kart 7", kart) == null, "another game of the series is not taken for it");
        List<ModSearch.Site> emblem = new ArrayList<>();
        Collections.addAll(emblem, site(8601, "Fire Emblem Warriors"), site(17832, "Fire Emblem Engage"), site(6285, "Fire Emblem Fates"));
        require(ModSearch.best("Fire Emblem Echoes: Shadows of Valentia", emblem) == null, "nor a longer name's start");
        require(ModSearch.best("Fire Emblem Fates", emblem).id == 6285, "Fates");
        List<String> queries = ModSearch.queries("Fire Emblem Echoes: Shadows of Valentia");
        require(queries.get(0).equals("Fire Emblem Echoes: Shadows of Valentia") && queries.get(1).equals("Fire Emblem Echoes"), "searches get shorter: " + queries);
        require(queries.get(queries.size() - 1).split(" ").length >= 2, "down to two words");
        require(ModSearch.looksHd("Amateur Awakening HD") && ModSearch.looksHd("FE Echoes: SoV HD Texture Pack") && ModSearch.looksHd("4K upscale"), "HD packs by name");
        require(!ModSearch.looksHd("Sully Hair Edit") && !ModSearch.looksHd("Shadow dragon") && !ModSearch.looksHd("Chrom's method"), "other mods are not");
        require(ModSearch.fileName("../../evil/pack name (v2).zip").equals("pack name (v2).zip"), "a download's name is only a name: " + ModSearch.fileName("../../evil/pack name (v2).zip"));
        require(ModSearch.fileName("..").equals("download") && ModSearch.fileName("a\\b\\c.7z").equals("c.7z") && !ModSearch.fileName(".hidden.zip").startsWith("."), "no dots or folders");
        require(ModSearch.shown("two\nlines\u0007 here", 40).equals("two lines here") && ModSearch.shown("abcdefghij", 5).length() <= 5, "site text is one bounded line");
    }

    static void answers() throws Exception {
        String sites = "{\"_aMetadata\":{\"_nRecordCount\":1},\"_aRecords\":[{\"_idRow\":7800,\"_sName\":\"Fire Emblem Awakening\"},{\"_idRow\":0,\"_sName\":\"x\"},"
                + "{\"_idRow\":5,\"_sModelName\":\"Mod\",\"_sName\":\"not a game\"}]}";
        List<ModSearch.Site> found = ModSearch.parseSites(sites);
        require(found.size() == 1 && found.get(0).id == 7800 && found.get(0).name.equals("Fire Emblem Awakening"), "games of a name match");
        require(ModSearch.parseSites("{}").isEmpty(), "no records is no games");
        String mods = "{\"_aMetadata\":{\"_nRecordCount\":204,\"_nPerpage\":15,\"_bIsComplete\":false},\"_aRecords\":["
                + "{\"_idRow\":400809,\"_sModelName\":\"Mod\",\"_sName\":\"Amateur Awakening HD\",\"_bHasFiles\":true,\"_aSubmitter\":{\"_sName\":\"L498\"},"
                + "\"_aRootCategory\":{\"_sName\":\"Skins\"},\"_bIsObsolete\":false,\"_bHasContentRatings\":false,\"_nLikeCount\":122},"
                + "{\"_idRow\":2,\"_sModelName\":\"Mod\",\"_sName\":\"Old\",\"_bHasFiles\":true,\"_bIsObsolete\":true},"
                + "{\"_idRow\":3,\"_sModelName\":\"Mod\",\"_sName\":\"Adults\",\"_bHasFiles\":true,\"_bHasContentRatings\":true},"
                + "{\"_idRow\":4,\"_sModelName\":\"Mod\",\"_sName\":\"Empty\",\"_bHasFiles\":false},"
                + "{\"_idRow\":5,\"_sModelName\":\"Sound\",\"_sName\":\"A sound\",\"_bHasFiles\":true},"
                + "{\"_idRow\":416482,\"_sModelName\":\"Mod\",\"_sName\":\"Sully Hair Edit\",\"_bHasFiles\":true}]}";
        ModSearch.Page page = ModSearch.parseMods(mods);
        require(page.more && page.mods.size() == 2, "mods with files, not withdrawn or for adults: " + page.mods.size());
        ModSearch.Mod pack = page.mods.get(0);
        require(pack.id == 400809 && pack.hd && pack.author.equals("L498") && pack.likes == 122 && pack.line().startsWith("HD"), "a pack's line: " + pack.line());
        require(!page.mods.get(1).hd && page.mods.get(1).author.isEmpty(), "a mod with no maker named");
        String files = "{\"_aFiles\":[{\"_idRow\":1388289,\"_sFile\":\"aahd_optional_files.zip\",\"_nFilesize\":167371866,\"_sDownloadUrl\":\"https://gamebanana.com/dl/1388289\","
                + "\"_sMd5Checksum\":\"FADDD7280B86CD1DC9A8B9F07C46AE68\",\"_sAvResult\":\"clean\",\"_bIsArchived\":false,\"_sDescription\":\"Optional\"},"
                + "{\"_idRow\":2,\"_sFile\":\"pack.rar\",\"_nFilesize\":5,\"_sDownloadUrl\":\"https://gamebanana.com/dl/2\",\"_sAvResult\":\"infected\"},"
                + "{\"_idRow\":3,\"_sFile\":\"elsewhere.zip\",\"_nFilesize\":5,\"_sDownloadUrl\":\"https://example.com/dl/3\"},"
                + "{\"_idRow\":4,\"_sFile\":\"old.zip\",\"_nFilesize\":5,\"_sDownloadUrl\":\"https://gamebanana.com/dl/4\",\"_bIsArchived\":true}]}";
        List<ModSearch.Download> downloads = ModSearch.parseFiles(files);
        require(downloads.size() == 2, "only GameBanana's own current downloads: " + downloads.size());
        ModSearch.Download first = downloads.get(0), second = downloads.get(1);
        require(first.supported() && first.clean && first.size == 167371866L && first.md5.equals("faddd7280b86cd1dc9a8b9f07c46ae68"), "a ZIP with its size and checksum");
        require(second.supported() && !second.clean && second.md5.isEmpty(), "a flagged .rar is listed as it is, flagged");
        try { ModSearch.parseMods("<html>"); require(false, "a page that is no answer was read"); }
        catch (java.io.IOException e) { require(e.getMessage().contains("can't be read"), "a page that is no answer is refused"); }
    }

    static GlobalSettings.Toggle toggle(String key) {
        for (GlobalSettings.Toggle t : GlobalSettings.ALL) if (t.key.equals(key)) return t;
        throw new AssertionError("no toggle " + key);
    }

    static void settings() {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (GlobalSettings.Toggle t : GlobalSettings.ALL) require(keys.add(t.key) && t.states.length >= 2, "each toggle once, with states: " + t.key);
        EmblemGames.Entry awakening = EmblemGames.AWAKENING, kart = EmblemGames.MARIO_KART, ruby = EmblemGames.OMEGA_RUBY;
        // every toggle round its states on a game that has it, and saved settings read back the same
        for (EmblemGames.Entry game : new EmblemGames.Entry[]{awakening, kart, ruby}) {
            for (GlobalSettings.Toggle t : GlobalSettings.ALL) {
                GameSettings s = GameSettings.from(Collections.emptyMap(), game.id);
                if (t.get(s, game) < 0) continue;
                for (int state = 0; state < t.states.length; state++) {
                    t.set(s, game, state);
                    require(t.get(s, game) == state, t.key + " keeps state " + state + " for " + game.name);
                    require(t.get(s.copy(), game) == state, t.key + " is part of the settings that are saved");
                }
            }
        }
        GameSettings fe = GameSettings.from(Collections.emptyMap(), awakening.id), mk = GameSettings.from(Collections.emptyMap(), kart.id);
        require(toggle("wide").get(mk, kart) == -1 && toggle("combat").get(mk, kart) == -1 && toggle("no_glow").get(mk, kart) == -1, "a game without 16:9, combat speeds or No glow has no such lines");
        toggle("wide").set(fe, awakening, 1);
        require(Exalt.wide(fe, awakening) && fe.number("top_width") == Exalt.WIDE_TOP, "16:9 as the game's own switch sets it");
        Exalt.setCombat(fe, awakening, 2);
        toggle("combat").set(fe, awakening, 1);
        require(Exalt.combat(fe, awakening) == 2, "a game at its faster 60 fps keeps it");
        toggle("combat").set(fe, awakening, 0);
        require(Exalt.combat(fe, awakening) == 0, "and goes back to 30");
        fe.values.put("frame_generation", true);
        toggle("interpolate").set(fe, awakening, 1);
        require(fe.flag("interpolate") && !fe.flag("frame_generation"), "interpolation and frame generation are not on together");
        toggle("resolution").set(fe, awakening, 3);
        require(fe.resolution == 4, "4x");
    }

    static void queue() {
        BatchQueue.Saved s = new BatchQueue.Saved();
        s.folder = "content://com.android.externalstorage.documents/tree/1234-5678%3AROMs%2Fn3ds";
        s.updates = true; s.toCard = true; s.shaders = true;
        s.games.add(new BatchQueue.Game("00040000000A0500", "CTR-P-AFEE", "Fire Emblem Awakening",
                new BatchQueue.File("content://x/document/a.3ds", "a.3ds", "", 1234567890123L),
                new BatchQueue.File("content://x/document/u.cia", "u\tpdate.cia", "updates", -1), null));
        s.games.add(new BatchQueue.Game("0004000000030800", "CTR-P-AMKE", "Mario Kart 7", new BatchQueue.File("content://x/document/b.cia", "b.cia", "sub/dir", 5), null,
                new BatchQueue.File("content://x/document/d.cia", "d.cia", "sub", 9)));
        String text = BatchQueue.encode(s);
        BatchQueue.Saved back = BatchQueue.decode(text);
        require(back != null && back.games.size() == 2, "the games left are read back");
        require(back.folder.equals(s.folder) && back.updates && !back.dlc && back.toCard && back.shaders, "with the run's choices");
        BatchQueue.Game a = back.games.get(0), b = back.games.get(1);
        require(a.id.equals("00040000000A0500") && a.code.equals("CTR-P-AFEE") && a.name.equals("Fire Emblem Awakening"), "a game's identity");
        require(a.rom.uri.equals("content://x/document/a.3ds") && a.rom.size == 1234567890123L && a.rom.folder.isEmpty(), "its file");
        require(a.update != null && a.update.name.equals("u pdate.cia") && a.update.size == -1 && a.dlc == null, "its update, a tab in a name made a space, and no DLC");
        require(b.update == null && b.dlc != null && b.dlc.folder.equals("sub") && b.rom.folder.equals("sub/dir"), "the second game's files");
        require(BatchQueue.encode(back).equals(text), "written the same again");
        String one = BatchQueue.without(text, "00040000000A0500");
        require(one != null && BatchQueue.decode(one).games.size() == 1 && BatchQueue.decode(one).games.get(0).id.equals("0004000000030800"), "a finished game is taken out");
        require(BatchQueue.decode(one).toCard, "the choices stay");
        require(BatchQueue.without(one, "0004000000030800") == null, "the last one out leaves nothing");
        require(BatchQueue.without(text, "0004000000055D00").equals(text), "a game not in it changes nothing");
        require(BatchQueue.decode(null) == null && BatchQueue.decode("") == null && BatchQueue.decode("junk") == null && BatchQueue.decode("q0\ta\t1\t1\t1\t1\n") == null, "nothing kept, or unreadable: no run left");
        require(BatchQueue.decode(text + "not a game line\n").games.size() == 2, "a damaged line is left out");
        require(BatchQueue.names(back, 4).equals("Fire Emblem Awakening, Mario Kart 7") && BatchQueue.names(back, 1).equals("Fire Emblem Awakening and 1 more"), "the names shown");
    }

    static void clock() {
        require(BatchSetup.clockWords(1000, 0, 0, 0).isEmpty(), "no run, no clock");
        require(BatchSetup.clockWords(95_000, 5_000, 0, 0).equals("Working for 1 min 30 s"), "the run's time");
        String early = BatchSetup.clockWords(4_000_000, 1000, 3_970_000, 3_990_000);
        require(early.equals("Working for 1 h 6 min  ·  this game for 30 s"), "a step that just changed isn't counted: " + early);
        String slow = BatchSetup.clockWords(4_000_000, 1000, 2_000_000, 2_800_000);
        require(slow.startsWith("Working for 1 h 6 min  ·  this game for 33 min 20 s  ·  this step for 20 min 0 s") && slow.contains("Still working"), "a slow step says it is still working: " + slow);
    }

    static void removal() throws Exception {
        java.io.File files = java.nio.file.Files.createTempDirectory("removal").toFile(), imports = new java.io.File(files, "imports");
        String id = "00040000000A0500", other = "0004000000030800";
        String v1 = "11111111-1111-1111-1111-111111111111", v2 = "22222222-2222-2222-2222-222222222222", v3 = "33333333-3333-3333-3333-333333333333";
        for (String v : new String[] {v1, v2, v3}) new java.io.File(imports, v + "/game").mkdirs();
        java.nio.file.Files.write(new java.io.File(imports, id + ".active").toPath(), v1.getBytes());
        java.nio.file.Files.write(new java.io.File(imports, other + ".active").toPath(), v3.getBytes());
        List<java.io.File> versions = GameRemoval.versions(imports, id);
        require(versions.size() == 1 && versions.get(0).getName().equals(v1), "a game's version is the one its pointer names");
        // a setup cut short: the old version and the new one both belong to the game
        java.nio.file.Files.write(new java.io.File(imports, id + ".setup").toPath(), (v1 + "\n" + v2 + "\n").getBytes());
        versions = GameRemoval.versions(imports, id);
        require(versions.size() == 2 && versions.contains(new java.io.File(imports, v2)), "with the one a setup was making");
        require(!versions.contains(new java.io.File(imports, v3)), "never another game's");
        java.nio.file.Files.write(new java.io.File(imports, id + ".active").toPath(), "../savedata".getBytes());
        java.nio.file.Files.write(new java.io.File(imports, id + ".setup").toPath(), ("\n" + "44444444-4444-4444-4444-444444444444" + "\n").getBytes());
        require(GameRemoval.versions(imports, id).isEmpty(), "a pointer that names no version folder, or a folder that isn't there, names nothing");
        for (java.io.File extra : GameRemoval.extras(files, id)) {
            String path = extra.getPath().substring(files.getPath().length());
            require(path.contains(id) && !path.contains("savedata") && !path.contains(other), "what goes with a game is the game's own, not its saves: " + path);
        }
        require(GameRemoval.extras(files, id).size() == 8, "its mods, build files, shader cache, logo and backdrop");
        GameImport.remove(files);
    }

    static void parts() {
        for (String name : new String[] {"pack.zip", "Mod.7Z", "textures.rar", "OLD.RAR"})
            require(new ModSearch.Download(name, "https://gamebanana.com/dl/1", "", "", 10, true).supported(), name + " can be downloaded and added");
        for (String name : new String[] {"mod.exe", "pack.rar.txt", "notes.pdf", "part.r00"})
            require(!new ModSearch.Download(name, "https://gamebanana.com/dl/1", "", "", 10, true).supported(), name + " can't");
        long size = 3L * ModSearch.PART + 5;
        require(ModSearch.partCount(size) == 4 && ModSearch.partCount(ModSearch.PART) == 1 && ModSearch.partCount(1) == 1, "a file's parts");
        require(ModSearch.partStart(0) == 0 && ModSearch.partEnd(0, size) == ModSearch.PART - 1, "the first part");
        require(ModSearch.partStart(3) == 3L * ModSearch.PART && ModSearch.partEnd(3, size) == size - 1, "the last part ends with the file");
        long covered = 0;
        for (int i = 0; i < ModSearch.partCount(size); i++) covered += ModSearch.partEnd(i, size) - ModSearch.partStart(i) + 1;
        require(covered == size, "the parts are the whole file, once");
        require(ModSearch.totalOf("bytes 0-0/98765432") == 98765432L && ModSearch.totalOf("bytes 5-9/10") == 10, "the length a part's answer names");
        require(ModSearch.totalOf(null) == -1 && ModSearch.totalOf("bytes 0-0/*") == -1 && ModSearch.totalOf("items 0-0/5") == -1 && ModSearch.totalOf("bytes 0-0/0") == -1, "or none");
        boolean[] done = {true, false, true, false};
        String text = ModSearch.partsText("abc file.7z", size, "\"e1\"", done);
        boolean[] back = ModSearch.parseParts(text, "abc file.7z", size, "\"e1\"");
        require(back != null && back.length == 4 && back[0] && !back[1] && back[2] && !back[3], "the parts fetched are read back");
        require(ModSearch.parseParts(text, "other file.7z", size, "\"e1\"") == null, "not for another file");
        require(ModSearch.parseParts(text, "abc file.7z", size + 1, "\"e1\"") == null, "nor one of another size");
        require(ModSearch.parseParts(text, "abc file.7z", size, "\"e2\"") == null && ModSearch.parseParts(text, "abc file.7z", size, null) == null, "nor one that changed on the server");
        require(ModSearch.parseParts(text.replace("1010", "101"), "abc file.7z", size, "\"e1\"") == null && ModSearch.parseParts("junk", "abc file.7z", size, "\"e1\"") == null
                && ModSearch.parseParts(null, "abc file.7z", size, "\"e1\"") == null, "nor a damaged record");
        boolean[] plain = ModSearch.parseParts(ModSearch.partsText("k", size, null, done), "k", size, null);
        require(plain != null && plain[2], "a server without ETags still carries on");
        require(ModSearch.progressLine("a.7z", 52428800, 104857600, 1572864, false).equals("Downloading a.7z… 50% of 100.0 MB  ·  1.5 MB/s"), "the progress line");
        require(ModSearch.progressLine("a.7z", 1048576, 0, -1, true).equals("Downloading a.7z… 1.0 MB  ·  reconnecting…"), "with no size and a connection made again");
    }
}
