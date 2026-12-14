package io.github.zakuro.android;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class StateFilesCheck {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    private static void write(File file, String text) throws Exception {
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File file) throws Exception {
        return file.exists() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : null;
    }

    public static void main(String[] args) throws Exception {
        File data = Files.createTempDirectory("states").toFile();
        StateFiles states = new StateFiles(data, "0004000000030800");
        check(states.of(0, StateFiles.STATE).equals(new File(data, "states/0004000000030800/0.state")), "the native path");
        check(states.previousQuick(StateFiles.STATE).getName().equals("0.previous.state"), "the native previous name");

        write(states.of(0, StateFiles.STATE), "new");
        write(states.previousQuick(StateFiles.STATE), "old");
        write(states.previousQuick(StateFiles.PICTURE), "old picture");
        states.swapQuick();
        check("old".equals(read(states.of(0, StateFiles.STATE))), "the older state is the quick state");
        check("new".equals(read(states.previousQuick(StateFiles.STATE))), "the newer one is kept");
        check("old picture".equals(read(states.of(0, StateFiles.PICTURE))), "its picture came with it");
        check(read(states.previousQuick(StateFiles.PICTURE)) == null, "no picture for the newer one");
        states.swapQuick();
        check("new".equals(read(states.of(0, StateFiles.STATE))), "traded back");
        check("old picture".equals(read(states.previousQuick(StateFiles.PICTURE))), "picture traded back");

        // the process died part way through a swap: the state set aside is put back, and swapping works again
        File held = new File(states.of(0, StateFiles.STATE).getPath() + ".swap");
        check(states.of(0, StateFiles.STATE).renameTo(held), "set aside");
        states.settleQuick();
        check("new".equals(read(states.of(0, StateFiles.STATE))) && "old".equals(read(states.previousQuick(StateFiles.STATE))), "put back at the start");
        check(states.of(0, StateFiles.STATE).renameTo(held), "set aside");
        states.swapQuick();
        check("old".equals(read(states.of(0, StateFiles.STATE))), "recovered, then traded");
        check("new".equals(read(states.previousQuick(StateFiles.STATE))), "nothing lost");
        check(!held.exists(), "no leftover");

        write(states.of(3, StateFiles.STATE), "three");
        write(states.of(3, StateFiles.PICTURE), "three picture");
        states.delete(3);
        check(!states.of(3, StateFiles.STATE).exists() && !states.of(3, StateFiles.PICTURE).exists(), "slot deleted");
        check(states.of(0, StateFiles.STATE).exists(), "other slots stay");

        states.delete(0);
        states.previousQuick(StateFiles.STATE).delete();
        states.previousQuick(StateFiles.PICTURE).delete();
        states.of(0, StateFiles.STATE).getParentFile().delete();
        new File(data, "states").delete();
        data.delete();
        System.out.println("StateFilesCheck: all passed");
    }
}
