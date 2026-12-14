package io.github.zakuro.android;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * One game's saved states: slot 0 is the quick state, 1 to 9 the numbered ones. The native side writes them under the
 * same names (storage.rs), moving the screen picture with its state.
 */
final class StateFiles {
    static final String STATE = "state", PICTURE = "jpg";
    /** A picture taken for a save that has not happened yet; the save takes it. */
    static final String NEW_PICTURE = "new.jpg";
    /** What the last quick save wrote over. */
    private static final String PREVIOUS = "previous.";

    private final File dir;

    StateFiles(File data, String id) { dir = new File(new File(data, "states"), id); }

    File of(int slot, String kind) { return new File(dir, slot + "." + kind); }

    File previousQuick(String kind) { return of(0, PREVIOUS + kind); }

    /** Trades the quick state for the one it replaced, pictures with them; doing it again trades them back. */
    void swapQuick() throws IOException {
        for (String kind : new String[] {STATE, PICTURE}) swap(of(0, kind), previousQuick(kind));
    }

    /** Puts back what a swap the process died in set aside. Before the game runs: a quick save would take its place. */
    void settleQuick() throws IOException {
        for (String kind : new String[] {STATE, PICTURE}) settle(of(0, kind), previousQuick(kind));
    }

    void delete(int slot) throws IOException {
        // the state first: a picture left behind is not shown, a state left without one still loads
        for (String kind : new String[] {STATE, PICTURE}) Files.deleteIfExists(of(slot, kind).toPath());
    }

    private static File held(File a) { return new File(a.getPath() + ".swap"); }

    private static void settle(File a, File b) throws IOException {
        File held = held(a);
        if (!held.exists()) return; // else left by a swap the process died in: back where there is no file, or it is one too many
        if (!a.exists()) move(held, a);
        else if (!b.exists()) move(held, b);
        else Files.delete(held.toPath());
    }

    private static void swap(File a, File b) throws IOException {
        File held = held(a);
        settle(a, b);
        move(a, held);
        move(b, a);
        move(held, b);
    }

    private static void move(File from, File to) throws IOException {
        if (from.exists()) Files.move(from.toPath(), to.toPath());
    }
}
