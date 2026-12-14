package io.github.zakuro.android;

import java.util.Random;

/** Host checks of the menu music's pure parts (MenuMusic): the track roll, the setting order, the volume curve and the loop's wrap. */
public final class MenuMusicCheck {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    public static void main(String[] args) {
        // a track named by the setting is that track; Random keeps what is playing, else rolls fairly
        check(MenuMusic.trackFor(1, 2, new Random(1)) == 1, "Track 1 setting while 2 plays");
        check(MenuMusic.trackFor(2, 0, new Random(1)) == 2, "Track 2 setting");
        check(MenuMusic.trackFor(MenuMusic.RANDOM, 2, new Random(1)) == 2, "Random keeps the playing track");
        int[] rolled = new int[MenuMusic.TRACKS + 1];
        Random roll = new Random(12345);
        int rolls = 20000;
        for (int i = 0; i < rolls; i++) rolled[MenuMusic.trackFor(MenuMusic.RANDOM, 0, roll)]++;
        for (int track = 1; track <= MenuMusic.TRACKS; track++) {
            double share = rolled[track] / (double) rolls;
            check(Math.abs(share - 1.0 / MenuMusic.TRACKS) < 0.02, "Random rolled track " + track + " " + share + " of the time");
        }
        check(rolled[0] == 0, "Random rolled no track");

        // Random, Track 1, Track 2 and round again
        int setting = MenuMusic.RANDOM;
        String order = "";
        for (int i = 0; i <= MenuMusic.TRACKS + 1; i++) { order += MenuMusic.choiceName(setting) + ";"; setting = MenuMusic.nextChoice(setting); }
        check(order.equals("Random;Track 1;Track 2;Random;"), "setting order was " + order);

        // volume: silent at 0, full at 100, 50% default is a quarter of the amplitude, steady rise, clamped
        check(MenuMusic.gain(0) == 0f && MenuMusic.gain(100) == 1f, "gain ends");
        check(MenuMusic.gain(MenuMusic.DEFAULT_VOLUME_PERCENT) == 0.25f, "gain at the default");
        for (int p = 1; p <= 100; p++) check(MenuMusic.gain(p) > MenuMusic.gain(p - 1), "gain not rising at " + p);
        check(MenuMusic.gain(-5) == 0f && MenuMusic.gain(250) == 1f, "gain not clamped");

        // the loop goes from the last sample to the first with nothing between, in any chunk size
        short[] pcm = new short[10];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (i + 1);
        for (int chunk : new int[] {1, 3, 4, 10, 25}) {
            MenuMusic.Loop loop = new MenuMusic.Loop(pcm);
            short[] out = new short[chunk];
            int expected = 0;
            for (int read = 0; read < 70; read += chunk) {
                loop.read(out);
                for (short sample : out) {
                    check(sample == pcm[expected % pcm.length], "chunk " + chunk + ": sample " + sample + " where " + pcm[expected % pcm.length] + " belongs");
                    expected++;
                }
            }
        }
        boolean refused = false;
        try { new MenuMusic.Loop(new short[0]); } catch (IllegalArgumentException e) { refused = true; }
        check(refused, "an empty loop was accepted");
        System.out.println("MenuMusicCheck: all checks passed");
    }
}
