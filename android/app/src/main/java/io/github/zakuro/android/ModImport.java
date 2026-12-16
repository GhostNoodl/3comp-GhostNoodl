package io.github.zakuro.android;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Imports picked mod folders or archives (Exalt.pick), one after another: a texture pack split over several ZIPs adds
 * up. When a texture pack has pictures for textures the installed pack already has, the screen asks whether to overwrite
 * those or skip them. Shared by the in-game menu (Sidebar) and the picker's Mods window, which only show it.
 */
final class ModImport {
    /** What the screen shows, called on the main thread. */
    interface Ui {
        void status(String text);
        /** The question about a pack's clashing pictures: answer with overwrite or skip (true/false), or cancel. */
        void askClashes(String message, Answer answer);
        /** Every pick done: what each did ("Import failed…" for one that failed); imported: any added something. */
        void finished(List<String> messages, boolean imported, boolean failed);
    }

    interface Answer { void choose(boolean overwrite); void cancel(); }

    private final Context context;
    private final String id;
    private final List<Uri> uris;
    private final boolean zip;
    private final Ui ui;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<String> messages = new ArrayList<>();

    private ModImport(Context context, String id, List<Uri> uris, boolean zip, Ui ui) {
        this.context = context.getApplicationContext(); this.id = id; this.uris = uris; this.zip = zip; this.ui = ui;
    }

    /** Starts importing uris (zip: archives, else one folder each) for the game id. Call on the main thread. */
    static void start(Context context, String id, List<Uri> uris, boolean zip, Ui ui) {
        new ModImport(context, id, uris, zip, ui).next(0);
    }

    private void next(int at) {
        if (at >= uris.size()) { finish(); return; }
        String part = part(at);
        ui.status("Checking" + part + "…");
        new Thread(() -> {
            Exalt.Picked picked = null;
            try {
                picked = Exalt.pick(context, id, uris.get(at), zip, progress(part));
                if (picked.done != null) { messages.add(picked.done); after(at); return; }
                Exalt.Picked pack = picked; picked = null; // closed once added or cancelled
                if (pack.pack.clashing.isEmpty()) add(pack, false, at);
                else main.post(() -> ask(pack, at));
            } catch (ZipSource.NotZip e) {
                // picked along with the ZIPs (a pack's README or a loose picture beside them): not an import of its own
                String name = GameImport.documentName(context.getContentResolver(), uris.get(at));
                messages.add("Skipped " + (name.isEmpty() ? "a file" : name) + ": not a ZIP, 7z or RAR archive.");
                after(at);
            } catch (Exception e) {
                messages.add("Import failed" + part + ": " + e.getMessage());
                after(at);
            } finally { if (picked != null) picked.close(); }
        }, "exalt-import").start();
    }

    private void after(int at) { main.post(() -> next(at + 1)); }

    /** Adds a checked texture pack on a background thread, then goes on with the next pick. */
    private void add(Exalt.Picked picked, boolean overwrite, int at) {
        String part = part(at);
        main.post(() -> ui.status("Importing" + part + "…"));
        new Thread(() -> {
            try { messages.add(GameImport.addTextures(context, picked.pack, overwrite, progress(part))); }
            catch (Exception e) { messages.add("Import failed" + part + ": " + e.getMessage()); }
            finally { picked.close(); }
            after(at);
        }, "exalt-import").start();
    }

    private void ask(Exalt.Picked picked, int at) {
        GameImport.TextureImport pack = picked.pack;
        int clashes = pack.clashing.size(), total = pack.plan.files.size();
        String name = GameImport.documentName(context.getContentResolver(), uris.get(at));
        String what = name.isEmpty() ? "This texture pack" : "“" + name + "”";
        String message = what + " has " + clashes + (clashes == 1 ? " file" : " files") + " (of " + total
                + ") for textures the installed pack already covers. The game uses one picture per texture.\n\n"
                + "Overwrite: use this pack's pictures and remove the installed ones.\n"
                + "Skip: keep the installed pictures and add only the " + (total - clashes) + " new files.";
        ui.askClashes(message, new Answer() {
            @Override public void choose(boolean overwrite) { add(picked, overwrite, at); }
            @Override public void cancel() {
                picked.close();
                messages.add("Skipped " + (name.isEmpty() ? "the texture pack" : name) + ": cancelled.");
                next(at + 1);
            }
        });
    }

    /** A pack that came in is switched on (the player imported it to see it). */
    private void finish() {
        boolean imported = false, failed = false;
        for (String m : messages) {
            if (m.startsWith("Import failed")) failed = true;
            else if (!m.startsWith("Skipped") && !m.startsWith("Nothing")) imported = true;
        }
        if (imported) {
            try { showTextures(context, id); } catch (Exception e) { messages.add("Could not switch the texture pack on: " + e.getMessage()); }
        }
        ui.finished(messages, imported, failed);
    }

    /** Switches the game's texture pack on, when it has one. */
    static void showTextures(Context c, String id) throws java.io.IOException {
        GameSettings s = GameSettings.load(c, id);
        if (GameSettings.hasTextures(GameImport.active(c, id), id) && !s.textures) { s.textures = true; s.save(c); }
    }

    private String part(int at) { return uris.size() > 1 ? " (" + (at + 1) + " of " + uris.size() + ")" : ""; }

    private GameImport.Progress progress(String part) {
        return (bytes, files, name) -> main.post(() ->
                ui.status(String.format(Locale.ROOT, "Importing%s… %.1f MB, %d files", part, bytes / 1048576.0, files)));
    }
}
