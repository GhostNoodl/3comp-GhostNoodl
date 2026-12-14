package io.github.zakuro.android;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.util.Log;
import java.io.IOException;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The picker's short sounds (FLAC files beside the music, android/exalt/encode-menu-audio.py). One SoundPool for the
 * whole process, so a sound that is still playing when the picker closes (a Back out of the app) is not cut off.
 * A build without the files plays nothing.
 */
final class MenuSounds {
    private static final String TAG = "MenuSounds";

    enum Sound {
        /** A or a tap chose something. */
        CLICK("ui_click"),
        /** B or Back stepped out of something. */
        BACK("ui_back_cxl"),
        /** The splash screen's. */
        SPLASH("splash"),
        /** The settings page (the gear) opened. */
        SETTINGS("sel_settings"),
        /** The cursor moved to another tile on the page, or to another line of a window. */
        HOVER("hover"),
        /** The grid turned to another page. */
        PAGE("change_page");

        final String file;
        Sound(String file) { this.file = file; }
    }

    private static final int MAX_STREAMS = 4;
    private static MenuSounds instance;

    static synchronized MenuSounds get(Context c) {
        if (instance == null) instance = new MenuSounds(c.getApplicationContext());
        return instance;
    }

    private final SoundPool pool = new SoundPool.Builder()
            .setMaxStreams(MAX_STREAMS)
            .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .build();
    /** The pool's id of each sound; the ones decoded; the ones asked for before they were. */
    private final Map<Sound, Integer> ids = new EnumMap<>(Sound.class);
    private final Set<Integer> loaded = new HashSet<>(), waiting = new HashSet<>();
    /** The last move's sound (the cursor's or a page's): the next move's replaces it, or a held button's would pile up and clip. */
    private int moveStream;

    private MenuSounds(Context app) {
        pool.setOnLoadCompleteListener((p, id, status) -> {
            boolean play;
            synchronized (this) {
                if (status != 0) { Log.w(TAG, "Sound " + id + " did not load, status " + status); return; }
                loaded.add(id);
                play = waiting.remove(id);
            }
            if (play) p.play(id, 1f, 1f, 1, 0, 1f);
        });
        for (Sound sound : Sound.values()) {
            if (!MenuMusic.hasAsset(app.getAssets(), sound.file)) continue;
            try (AssetFileDescriptor fd = app.getAssets().openFd(MenuMusic.assetPath(sound.file))) {
                synchronized (this) { ids.put(sound, pool.load(fd, 1)); }
            } catch (IOException e) {
                Log.w(TAG, "Loading " + sound.file, e);
            }
        }
    }

    /** Plays a sound now, or as soon as it has loaded (the splash's, at the first start). */
    void play(Sound sound) {
        Integer id;
        synchronized (this) {
            id = ids.get(sound);
            if (id == null) return;
            if (!loaded.contains(id)) { waiting.add(id); return; }
        }
        boolean move = sound == Sound.HOVER || sound == Sound.PAGE;
        if (move) pool.stop(moveStream);
        int stream = pool.play(id, 1f, 1f, 1, 0, 1f);
        if (move) moveStream = stream;
    }
}
