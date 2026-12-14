package io.github.cia3ds.jni;

/**
 * The JNI surface of cia3ds-android's engine (android/third_party/cia3ds, MIT: Project_CTR's ctrtool and makerom),
 * libcia3ds.so. Its native functions are named for this class, so it keeps cia3ds-android's package and method names;
 * only what EmblemDS calls is declared. UpdateDecrypt uses it.
 */
public final class Cia3ds {
    /** Gets the engine's progress, 0 to 100, and what it is doing. */
    public interface ProgressCallback { void onProgress(int percent, String message); }
    /** Gets each line of the engine's log. */
    public interface LogCallback { void onLine(String line); }

    /** Return codes of nativeDecryptCia (cia3ds_jni.cpp). */
    public static final int DONE = 0, ALREADY_DECRYPTED_COPIED = 10, ALREADY_DECRYPTED = 11, CANCELLED = 13;

    private Cia3ds() { }

    /** Loads libcia3ds.so; an UnsatisfiedLinkError when the APK was built without it. */
    public static void load() { System.loadLibrary("cia3ds"); }

    /**
     * Decrypts the CIA read from inFd into a CIA written to outFd (wantCci false), working in tmpDir. seedDbPath must
     * name a seed database file ctrtool can read; seedFetcher null fetches no seeds. Gives one of the return codes.
     */
    public static native int nativeDecryptCia(int inFd, int outFd, String seedDbPath, String tmpDir, String originalName,
            boolean wantCci, ProgressCallback progress, LogCallback log, Object seedFetcher);

    /** Asks a running nativeDecryptCia to stop; it then returns CANCELLED. */
    public static native void nativeCancel();
}
