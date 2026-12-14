package io.github.zakuro.android;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import io.github.cia3ds.jni.Cia3ds;
import java.io.File;
import java.io.IOException;

/**
 * Decrypts the player's own encrypted update CIA, chosen in setup or on the game's page, into the decrypted CIA setup
 * builds from, with cia3ds-android's engine (Cia3ds). It runs in the app's main process, from ExaltSetup.stageUpdate. No seeds and no
 * seed download: a title whose update needs a seed fails with the engine's reason.
 */
final class UpdateDecrypt {
    /** About how much free space a decrypt needs, times the CIA's size: its contents taken out, then the new CIA. */
    static final long WORK_FACTOR = 3;
    private static final String TAG = "EmblemDS";
    /**
     * A seed database with no seeds: ctrtool refuses a missing or empty path, and a database shorter than its header
     * (16 bytes) and one 32-byte entry; a header saying 0 entries, all zero, is the smallest it takes.
     */
    private static final int EMPTY_SEED_DB_BYTES = 0x30;

    private UpdateDecrypt() { }

    /**
     * Decrypts the CIA in into out. refused: why the file wasn't taken as it is (ExaltSetup's check), the error when it
     * turns out to be decrypted already. ui says the progress, and its Stop stops the engine.
     */
    static void decrypt(Context c, File in, File out, String refused, ExaltSetup.Ui ui) throws IOException {
        try { Cia3ds.load(); }
        catch (UnsatisfiedLinkError e) { throw new IOException("This build of 3comp can't decrypt updates (its decryption library is missing).", e); }
        File work = new File(c.getCacheDir(), "cia3ds-work"), seeds = new File(work, "no-seeds.bin");
        StringBuilder last = new StringBuilder();
        int code;
        GameImport.mkdir(work);
        java.nio.file.Files.write(seeds.toPath(), new byte[EMPTY_SEED_DB_BYTES]);
        try (ParcelFileDescriptor input = ParcelFileDescriptor.open(in, ParcelFileDescriptor.MODE_READ_ONLY);
             ParcelFileDescriptor output = ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE
                     | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE)) {
            code = Cia3ds.nativeDecryptCia(input.getFd(), output.getFd(), seeds.getAbsolutePath(), work.getAbsolutePath(), in.getName(), false,
                    (percent, message) -> {
                        if (ui.cancelled()) Cia3ds.nativeCancel();
                        ui.say("Decrypting the update… " + percent + "%");
                    },
                    line -> {
                        Log.i(TAG, "cia3ds: " + line);
                        // the engine's own explanation of a failure is in its last lines
                        if (line.startsWith("ERR")) { last.setLength(0); last.append(line); }
                    },
                    null);
        } finally {
            GameImport.remove(work);
        }
        switch (code) {
            case Cia3ds.DONE: return;
            case Cia3ds.CANCELLED: throw new IOException("Stopped.");
            // ExaltSetup checked it first: a decrypted file it didn't take is not this game's update
            case Cia3ds.ALREADY_DECRYPTED_COPIED: case Cia3ds.ALREADY_DECRYPTED: throw new IOException(refused);
            default:
                throw new IOException("The update could not be decrypted (cia3ds error " + code + (last.length() > 0 ? ": " + last : "") + ").");
        }
    }
}
