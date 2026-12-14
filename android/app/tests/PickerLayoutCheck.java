package io.github.zakuro.android;

import java.util.Arrays;
import io.github.zakuro.android.PickerLayout.Entry;

/** Host checks of the saved picker order, independent of the grid and preferences. */
public final class PickerLayoutCheck {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    private static void order(PickerLayout layout, String... expected) {
        String[] actual = new String[layout.entries().size()];
        for (int i = 0; i < actual.length; i++) {
            Entry e = layout.entries().get(i);
            actual[i] = e.isFolder() ? e.games().toString() : e.id;
        }
        check(Arrays.equals(actual, expected), "order was " + Arrays.toString(actual));
    }

    public static void main(String[] args) {
        PickerLayout p = new PickerLayout();
        check(p.reconcile(Arrays.asList("C", null, "A", "B", "C", "D", "E")), "first install");
        order(p, "C", "A", "B", "D", "E");
        Entry c = p.entries().get(0);
        check(p.move(c, 99) && !p.move(c, 99), "clamp at end");
        order(p, "A", "B", "D", "E", "C");
        check(p.move(c, -1) && !p.move(null, 0), "clamp at start or refuse missing");
        check(!p.makeFolder("A", "A", "") && !p.makeFolder("X", "A", ""), "need two carts");
        check(p.makeFolder("C", "B", "  "), "carried before target");
        order(p, "A", "[B, C]", "D", "E");
        Entry first = p.folderOf("C");
        check(first == p.folderOf("B") && first.name().equals("Folder 1"), "default name");
        check(!p.move(c, 1) && !p.makeFolder("A", "B", "nested"), "only top-level entries");
        check(p.makeFolder("E", "D", null), "carried after target");
        Entry second = p.folderOf("D");
        check(second.name().equals("Folder 2"), "free number");
        check(!p.add(first.id, second) && !p.moveInto(second.id, first, 0), "folders have no cart ID");
        Entry a = p.entries().get(0);
        check(!p.add("D", a) && !p.moveInto("X", first, 0), "invalid destination or cart");
        check(p.move(second, 0) && p.add("A", first) && !p.add("B", first), "append only once");
        order(p, "[D, E]", "[B, C, A]");
        check(p.moveInto("A", first, -1) && !p.moveInto("A", first, 0), "clamp within folder");
        check(p.moveInto("B", first, 99), "to end within folder");
        order(p, "[D, E]", "[A, C, B]");
        check(p.moveInto("E", first, 1), "between folders");
        order(p, "[D]", "[A, E, C, B]");
        check(p.moveOut("D", 99) && !p.moveOut("D", 0), "last cart out");
        order(p, "[A, E, C, B]", "D");
        check(!p.rename(second, "gone") && !p.add("D", second) && !p.dissolve(second), "stale folder");
        check(p.moveOut("C", -5) && p.moveInto("D", first, 1), "out and in");
        order(p, "C", "[A, D, E, B]");
        check(p.folderOf("C") == null && p.folderOf("B") == first, "cursor identity");

        String name = "a:;|,\"\\\n\uD83C\uDFAE";
        check(p.rename(first, " " + name + " ") && !p.rename(first, name), "trim and unchanged");
        PickerLayout copy = PickerLayout.decode(p.encode());
        check(copy.encode().equals(p.encode()) && copy.folderOf("A").name().equals(name), "literal name");
        String limit = "x".repeat(PickerLayout.MAX_NAME_LENGTH - 1) + "\uD83C\uDFAE";
        check(p.rename(first, limit + "extra") && first.name().equals(limit), "code point limit");
        check(PickerLayout.decode(p.encode()).folderOf("B").name().equals(limit), "limit round trip");
        check(p.rename(first, "\t") && first.name().equals("Folder 1"), "blank rename");
        check(p.dissolve(first) && !p.dissolve(first) && !p.dissolve(a), "dissolve once");
        order(p, "C", "A", "D", "E", "B");

        check(copy.reconcile(Arrays.asList("Z", "B", "A", "Y", "Y")), "installs and removals");
        order(copy, "[A, B]", "Z", "Y");
        check(!copy.reconcile(Arrays.asList("A", "Y", "B", "Z")), "keep saved order");
        check(copy.reconcile(Arrays.asList("Y", "Z")), "last game uninstalled");
        order(copy, "Z", "Y");

        check(copy.makeFolder("Y", "Z", null), "new pair");
        check(copy.reconcile(Arrays.asList("Y", "Z", "X", "W")), "two targets");
        check(copy.makeFolder("Z", "X", null), "lift straight into new folder");
        order(copy, "[Y]", "[X, Z]", "W");
        check(copy.makeFolder("Y", "W", null), "lift last into new folder");
        order(copy, "[X, Z]", "[W, Y]");

        PickerLayout duplicates = PickerLayout.decode("1;G1:A;F1:x1:A1:B1:B;G1:B;F1:y1:A;F1:x1:C;");
        order(duplicates, "A", "[B]", "[C]");
        Entry other = duplicates.folderOf("C");
        check(other.name().equals(duplicates.folderOf("B").name()), "duplicate names");
        check(duplicates.add("B", other), "transfer last cart");
        order(duplicates, "A", "[C, B]");
        order(PickerLayout.decode(new PickerLayout().encode()));
        for (String bad : new String[] {null, "", "2;G1:A;", "1;G1:A;?", "1;G1:A", "1;F1:x;", "1;G0:;",
                "1;G:;", "1;G-1:A;", "1;G999999999999:A;", "1;F9:short", "1;G1:A;F1:x1:B"})
            check(PickerLayout.decode(bad) == null, "accepted " + bad);
        System.out.println("PickerLayoutCheck: all checks passed");
    }
}
