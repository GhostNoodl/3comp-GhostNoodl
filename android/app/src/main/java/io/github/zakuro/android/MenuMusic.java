package io.github.zakuro.android;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.Log;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Random;

/**
 * The picker's background music: one of two tracks, looped without a gap. A track is a FLAC file (lossless, so its
 * length is exact: both are whole bars, 192 and 256 beats at 130 BPM) decoded once to PCM and written to one
 * AudioTrack that wraps from the last sample to the first. The files are in android/exalt/assets/menu_music (made
 * by android/exalt/encode-menu-audio.py); the Zakuroishi flavor does not bundle them and has no music and no
 * settings for it.
 *
 * Used from the main thread. One instance per picker: it rolls the track once, so the music stays the same through
 * a file picker or a pause and changes the next time the picker is loaded.
 */
final class MenuMusic {
    private static final String TAG = "MenuMusic";
    static final String ASSET_FOLDER = "menu_music";
    static final int TRACKS = 2;
    /** The track setting: 0 rolls one for each picker, 1..TRACKS is that track. */
    static final int RANDOM = 0;

    private static final String ENABLED_PREF = "menu_music_on", VOLUME_PREF = "menu_music_volume", TRACK_PREF = "menu_music_track";
    static final int DEFAULT_VOLUME_PERCENT = 50, VOLUME_STEP_PERCENT = 5;
    private static final int CHUNK_FRAMES = 4096, BUFFER_MS = 400;
    private static final long CODEC_TIMEOUT_US = 10_000, DECODE_LIMIT_MS = 30_000;

    // ---- settings ----

    static boolean enabled(Context c) { return Exalt.prefs(c).getBoolean(ENABLED_PREF, true); }
    static void setEnabled(Context c, boolean on) { Exalt.prefs(c).edit().putBoolean(ENABLED_PREF, on).apply(); }

    static int volume(Context c) { return Math.max(0, Math.min(100, Exalt.prefs(c).getInt(VOLUME_PREF, DEFAULT_VOLUME_PERCENT))); }
    static void setVolume(Context c, int percent) { Exalt.prefs(c).edit().putInt(VOLUME_PREF, Math.max(0, Math.min(100, percent))).apply(); }

    static int choice(Context c) {
        int stored = Exalt.prefs(c).getInt(TRACK_PREF, RANDOM);
        return stored >= RANDOM && stored <= TRACKS ? stored : RANDOM;
    }
    static void setChoice(Context c, int choice) { Exalt.prefs(c).edit().putInt(TRACK_PREF, choice).apply(); }

    /** The setting after this one, in the order Random, Track 1, Track 2. */
    static int nextChoice(int choice) { return (choice + 1) % (TRACKS + 1); }

    static String choiceName(int choice) { return choice == RANDOM ? "Random" : "Track " + choice; }

    /** The track to play: the one the setting names; on Random the one already playing, else a fair roll. */
    static int trackFor(int choice, int playing, Random roll) {
        if (choice != RANDOM) return choice;
        return playing != 0 ? playing : 1 + roll.nextInt(TRACKS);
    }

    /** The slider's percent as the player's gain: squared, since loudness is heard on a curve. */
    static float gain(int percent) {
        float linear = Math.max(0, Math.min(100, percent)) / 100f;
        return linear * linear;
    }

    static String assetPath(String name) { return ASSET_FOLDER + "/" + name + ".flac"; }

    static boolean hasAsset(AssetManager assets, String name) {
        try { return Arrays.asList(assets.list(ASSET_FOLDER)).contains(name + ".flac"); }
        catch (IOException e) {
            Log.w(TAG, "Listing the bundled " + ASSET_FOLDER + " folder", e);
            return false;
        }
    }

    /** Whether this flavor carries the music: the settings for it show only then. */
    static boolean available(Context c) {
        for (int track = 1; track <= TRACKS; track++) if (!hasAsset(c.getAssets(), "track" + track)) return false;
        return true;
    }

    // ---- the loop ----

    /** Reads samples from the start of a PCM array on, wrapping from its last sample to its first. */
    static final class Loop {
        private final short[] pcm;
        private int position;

        Loop(short[] pcm) {
            if (pcm.length == 0) throw new IllegalArgumentException("A loop needs samples");
            this.pcm = pcm;
        }

        void read(short[] out) {
            int done = 0;
            while (done < out.length) {
                int n = Math.min(out.length - done, pcm.length - position);
                System.arraycopy(pcm, position, out, done, n);
                done += n;
                position = (position + n) % pcm.length;
            }
        }
    }

    // ---- the player ----

    private final Context app;
    private final Random roll = new Random();
    private int track;
    private boolean playing;
    private Playback playback;
    private boolean released;

    MenuMusic(Context c) {
        app = c.getApplicationContext();
        track = trackFor(choice(app), 0, roll);
    }

    /** Whether the music should sound now: the picker is on screen and no splash or launch is in the way. */
    void setPlaying(boolean on) {
        playing = on;
        refresh();
    }

    /** Takes the settings as they are: on or off, the volume, and a track the setting now names. */
    void refresh() {
        if (released) return;
        int named = choice(app);
        if (named != RANDOM) track = named;
        if (!enabled(app)) { halt(); return; }
        if (playback != null && playback.track != track) halt();
        if (playback == null) {
            if (!playing) return;
            playback = new Playback(app.getAssets(), track, gain(volume(app)));
            playback.start();
        }
        playback.setGain(gain(volume(app)));
        playback.setPaused(!playing);
    }

    void release() {
        halt();
        released = true;
    }

    private void halt() {
        if (playback != null) playback.halt();
        playback = null;
    }

    /** One track playing: a thread that decodes it, then feeds the AudioTrack for as long as it lives. */
    private static final class Playback extends Thread {
        private final AssetManager assets;
        final int track;
        private AudioTrack audio;
        private boolean paused, halted;
        private float gain;

        Playback(AssetManager assets, int track, float gain) {
            super("menu-music");
            this.assets = assets;
            this.track = track;
            this.gain = gain;
        }

        synchronized void setGain(float value) {
            gain = value;
            if (audio != null) audio.setVolume(value);
        }

        synchronized void setPaused(boolean pause) {
            paused = pause;
            if (audio == null || halted) return;
            if (pause) audio.pause(); else audio.play();
        }

        /** Stops the sound at once; the thread then lets go of the AudioTrack. */
        synchronized void halt() {
            halted = true;
            if (audio == null) return;
            // a paused, flushed track has room again, which frees a write that was waiting for it
            audio.pause();
            audio.flush();
        }

        @Override public void run() {
            Pcm pcm;
            try { pcm = decode(assets, assetPath("track" + track)); }
            catch (IOException | RuntimeException e) {
                Log.w(TAG, "Decoding track " + track + ": no music", e);
                return;
            }
            AudioTrack out;
            try { out = open(pcm); }
            catch (UnsupportedOperationException e) {
                // the device can't make the track (no output, or too many tracks): the picker goes on without music
                Log.w(TAG, "Opening track " + track + ": no music", e);
                return;
            }
            synchronized (this) {
                if (halted) { out.release(); return; }
                audio = out;
                out.setVolume(gain);
                if (!paused) out.play();
            }
            Log.i(TAG, "Track " + track + ": " + pcm.frames() + " frames at " + pcm.rate + " Hz looping");
            Loop loop = new Loop(pcm.samples);
            short[] chunk = new short[CHUNK_FRAMES * pcm.channels];
            while (true) {
                synchronized (this) { if (halted) break; }
                loop.read(chunk);
                for (int written = 0; written < chunk.length; ) {
                    int n = out.write(chunk, written, chunk.length - written, AudioTrack.WRITE_BLOCKING);
                    if (n < 0) {
                        Log.w(TAG, "Writing track " + track + " failed with " + n + ": the music stops");
                        letGo(out);
                        return;
                    }
                    written += n;
                    synchronized (this) { if (halted) break; }
                }
            }
            Log.i(TAG, "Track " + track + " stopped, underruns " + out.getUnderrunCount());
            letGo(out);
        }

        /** The thread owns the AudioTrack's end: nothing may touch it once it is released. */
        private synchronized void letGo(AudioTrack out) {
            audio = null;
            out.release();
        }
    }

    private static AudioTrack open(Pcm pcm) {
        int mask = pcm.channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int bytesPerFrame = 2 * pcm.channels;
        int bufferBytes = Math.max(AudioTrack.getMinBufferSize(pcm.rate, mask, AudioFormat.ENCODING_PCM_16BIT),
                pcm.rate * BUFFER_MS / 1000 * bytesPerFrame);
        return new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(pcm.rate).setChannelMask(mask).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferBytes)
                .build();
    }

    // ---- decoding ----

    /** A decoded track: interleaved 16-bit samples. */
    private static final class Pcm {
        short[] samples = new short[0];
        int length, rate, channels;
        int frames() { return samples.length / channels; }
    }

    private static Pcm decode(AssetManager assets, String path) throws IOException {
        Pcm pcm = new Pcm();
        long deadline = System.currentTimeMillis() + DECODE_LIMIT_MS;
        try (AssetFileDescriptor fd = assets.openFd(path)) {
            MediaExtractor extractor = new MediaExtractor();
            try {
                extractor.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                if (extractor.getTrackCount() != 1) throw new IOException(path + " has " + extractor.getTrackCount() + " audio tracks, expected 1");
                MediaFormat format = extractor.getTrackFormat(0);
                extractor.selectTrack(0);
                MediaCodec codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
                try {
                    codec.configure(format, null, null, 0);
                    codec.start();
                    drain(extractor, codec, pcm, deadline, path);
                } finally { codec.release(); }
            } finally { extractor.release(); }
        }
        if (pcm.rate <= 0 || pcm.channels < 1 || pcm.channels > 2 || pcm.length == 0 || pcm.length % pcm.channels != 0)
            throw new IOException(path + " decoded to " + pcm.length + " samples in " + pcm.channels + " channels at " + pcm.rate + " Hz");
        pcm.samples = Arrays.copyOf(pcm.samples, pcm.length);
        return pcm;
    }

    private static void drain(MediaExtractor extractor, MediaCodec codec, Pcm pcm, long deadline, String path) throws IOException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputDone = false;
        while (true) {
            if (System.currentTimeMillis() > deadline) throw new IOException("Decoding " + path + " took over " + DECODE_LIMIT_MS + " ms");
            if (!inputDone) {
                int slot = codec.dequeueInputBuffer(CODEC_TIMEOUT_US);
                if (slot >= 0) {
                    int size = extractor.readSampleData(codec.getInputBuffer(slot), 0);
                    if (size < 0) {
                        codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        codec.queueInputBuffer(slot, 0, size, extractor.getSampleTime(), 0);
                        extractor.advance();
                    }
                }
            }
            int slot = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US);
            if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat out = codec.getOutputFormat();
                if (out.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) != AudioFormat.ENCODING_PCM_16BIT)
                    throw new IOException(path + " decodes to PCM encoding " + out.getInteger(MediaFormat.KEY_PCM_ENCODING) + ", expected 16-bit");
                pcm.rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                pcm.channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            } else if (slot >= 0) {
                if (info.size > 0) {
                    ByteBuffer bytes = codec.getOutputBuffer(slot);
                    bytes.position(info.offset).limit(info.offset + info.size);
                    int count = info.size / 2;
                    if (pcm.length + count > pcm.samples.length)
                        pcm.samples = Arrays.copyOf(pcm.samples, Math.max(pcm.samples.length * 2, pcm.length + count));
                    bytes.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm.samples, pcm.length, count);
                    pcm.length += count;
                }
                codec.releaseOutputBuffer(slot, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            }
        }
    }
}
