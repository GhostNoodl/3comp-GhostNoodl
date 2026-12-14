package io.github.zakuro.android;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * A game's in-game saves to and from the player's files (SaveArchive), for the game's page (ExaltHome) and the picker's
 * options: what to pick, and the work once picked. Each job holds the save lock and finishes an interrupted restore
 * first; each blocks (not on the UI thread) and returns what to tell the player, or throws with why it failed.
 */
final class SaveTransfer {
    private SaveTransfer() { }

    /** A new ZIP to export the saves to, named after the game. */
    static Intent exportPick(String id) {
        return new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                .putExtra(Intent.EXTRA_TITLE, EmblemGames.saveZipName(id));
    }

    /** An export to restore from (no type filter: file managers label ZIPs in many ways). */
    static Intent restorePick() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
    }

    /** Azahar's save is a folder: its sdmc folder, or anything down to title/<high>/<low>/data. */
    static Intent azaharPick() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    static String export(Context c, String id, Uri to) throws IOException {
        File files = c.getFilesDir();
        try (SaveArchive.Guard ignored = SaveArchive.lock(files, id)) {
            SaveArchive.recover(files, id);
            try (OutputStream out = c.getContentResolver().openOutputStream(to, "wt")) {
                if (out == null) throw new IOException("Cannot write the chosen file.");
                SaveArchive.exportZip(files, id, out);
            }
        }
        return "Saves exported.";
    }

    static String restore(Context c, String id, Uri from) throws IOException {
        File files = c.getFilesDir();
        try (SaveArchive.Guard ignored = SaveArchive.lock(files, id)) {
            SaveArchive.recover(files, id);
            try (InputStream in = c.getContentResolver().openInputStream(from)) {
                if (in == null) throw new IOException("Cannot read the chosen file.");
                SaveArchive.restoreZip(files, id, in);
            }
        }
        return "Saves restored. Your previous saves are kept as a recovery copy.";
    }

    static String importAzahar(Context c, String id, Uri tree) throws IOException {
        File files = c.getFilesDir();
        try (SaveArchive.Guard ignored = SaveArchive.lock(files, id)) {
            SaveArchive.recover(files, id);
            String extra = SaveArchive.restoreAzahar(files, id, new GameImport.DocumentsSource(c.getContentResolver(), tree),
                    android.provider.DocumentsContract.getTreeDocumentId(tree));
            return "Azahar saves imported. Your previous saves are kept as a recovery copy." + (extra == null ? "" : "\n" + extra);
        }
    }

    /** Whether the saves from before the last restore or import are still kept; when that can't be told, no. */
    static boolean canUndo(Context c, String id) {
        try { return SaveArchive.hasPrevious(c.getFilesDir(), id); }
        catch (IOException e) { return false; }
    }

    static String undo(Context c, String id) throws IOException {
        try (SaveArchive.Guard ignored = SaveArchive.lock(c.getFilesDir(), id)) { SaveArchive.undoRestore(c.getFilesDir(), id); }
        return "Your earlier saves are back. The saves you had are kept: undo again to bring them back.";
    }
}
