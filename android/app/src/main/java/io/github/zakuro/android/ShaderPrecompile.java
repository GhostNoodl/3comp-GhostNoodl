package io.github.zakuro.android;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Precompiles an installed game's shaders (crates/zakuro-android/src/precompile.rs, zakuro_gpu::precompile) with the
 * graphics driver and settings the game runs with, into the pipeline cache the game reads on internal storage. It
 * makes the pipelines every game uses and those the game's earlier runs recorded; a scene never played still compiles
 * its own the first time it appears. A run loads the game's Vulkan driver, so it runs in a process of its own
 * (Worker, ":shaders" in the manifest), which a driver crash takes down without the app.
 */
final class ShaderPrecompile {
    static { System.loadLibrary("zakuro_android"); }

    /** One sentence for the player; throws IOException with one. Blocking. */
    private static native String nativeRun(String files, String id, String advanced, String driverDir, String driverName, String hooks) throws IOException;
    /** Whether a run would have nothing to do; loads no driver. */
    private static native boolean nativeCurrent(String files, String id, String advanced, String driverDir, String driverName, String hooks) throws IOException;
    /** [pipelines made, of how many] */
    private static native int[] nativeProgress();
    private static native void nativeCancel();

    private static final int MSG_RUN = 1, MSG_CANCEL = 2, MSG_PROGRESS = 3, MSG_DONE = 4, MSG_FAILED = 5;
    private static final String FILES = "files", ID = "id", ADVANCED = "advanced", DRIVER_DIR = "driver_dir",
            DRIVER_NAME = "driver_name", HOOKS = "hooks", TEXT = "text";
    /** How often the run's progress is passed on, and the player's Stop looked for. */
    private static final long POLL_MS = 250;
    /** Starting the worker's process and loading the native library takes a moment, not this long. */
    private static final long CONNECT_TIMEOUT_MS = 30_000;
    /** The worker's process ended without an answer: almost always the graphics driver. */
    private static final String DIED = "The shader compiler stopped unexpectedly, which is usually the graphics driver. "
            + "The shaders made before it stopped are kept, and the game runs as before.";

    private ShaderPrecompile() { }

    /** Blocking; worker thread only. Progress through ui.say, stops when ui.cancelled(). Returns one plain sentence for the player saying what was done. Throws IOException with a player-readable message on failure. */
    static String run(Context c, String id, ExaltSetup.Ui ui) throws Exception {
        Bundle request = request(c, id);
        Context app = c.getApplicationContext();
        LinkedBlockingQueue<Message> answers = new LinkedBlockingQueue<>();
        HandlerThread replies = new HandlerThread("ShaderPrecompile");
        replies.start();
        Messenger replyTo = new Messenger(new Handler(replies.getLooper(), message -> {
            answers.add(Message.obtain(message));
            return true;
        }));
        // null for "not connected yet"; the end of the worker's process comes as a message with no reply
        LinkedBlockingQueue<Object> connection = new LinkedBlockingQueue<>();
        Message died = Message.obtain(null, MSG_FAILED);
        ServiceConnection link = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) { connection.add(binder); }
            @Override public void onServiceDisconnected(ComponentName name) { answers.add(died); }
            @Override public void onBindingDied(ComponentName name) { answers.add(died); }
            @Override public void onNullBinding(ComponentName name) { answers.add(died); }
        };
        if (!app.bindService(new Intent(app, Worker.class), link, Context.BIND_AUTO_CREATE)) {
            replies.quit();
            throw new IOException("Could not start the shader compiler.");
        }
        try {
            Object binder = connection.poll(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (binder == null) throw new IOException("The shader compiler did not start.");
            Messenger worker = new Messenger((IBinder) binder);
            Message start = Message.obtain(null, MSG_RUN);
            start.setData(request);
            start.replyTo = replyTo;
            worker.send(start);
            boolean cancelSent = false;
            String said = null;
            while (true) {
                if (!cancelSent && ui.cancelled()) {
                    worker.send(Message.obtain(null, MSG_CANCEL));
                    cancelSent = true;
                }
                Message answer = answers.poll(POLL_MS, TimeUnit.MILLISECONDS);
                if (answer == null) continue;
                switch (answer.what) {
                    case MSG_PROGRESS:
                        String progress = answer.arg2 > 0 ? "Compiling shaders… " + answer.arg1 + " of " + answer.arg2 : "Starting the graphics driver…";
                        if (!progress.equals(said)) ui.say(said = progress);
                        break;
                    case MSG_DONE:
                        return answer.getData().getString(TEXT);
                    case MSG_FAILED:
                        throw new IOException(answer == died ? DIED : answer.getData().getString(TEXT));
                    default:
                        throw new IOException("The shader compiler answered " + answer.what + ".");
                }
            }
        } catch (RemoteException e) {
            throw new IOException(DIED, e);
        } finally {
            // the worker's process ends when the last binding goes (Worker.onDestroy)
            app.unbindService(link);
            replies.quit();
        }
    }

    /** Whether a run now would have nothing to do. May read files: not on the UI thread. */
    static boolean current(Context c, String id) throws IOException {
        Bundle request = request(c, id);
        return nativeCurrent(request.getString(FILES), request.getString(ID), request.getString(ADVANCED),
                request.getString(DRIVER_DIR), request.getString(DRIVER_NAME), request.getString(HOOKS));
    }

    /** What the game's process would get (GameSettings.apply): its settings and custom driver, and the app's folders. */
    private static Bundle request(Context c, String id) throws IOException {
        Intent game = new Intent();
        try {
            GameSettings.load(c, id).apply(game, GameImport.active(c, id));
        } catch (IllegalStateException e) {
            // the custom driver chosen is gone or broken: the game would not start either
            throw new IOException(e.getMessage(), e);
        }
        Bundle request = new Bundle();
        request.putString(FILES, c.getFilesDir().getAbsolutePath());
        request.putString(ID, id);
        request.putString(ADVANCED, game.getStringExtra("advanced"));
        request.putString(DRIVER_DIR, game.getStringExtra("driver_dir"));
        request.putString(DRIVER_NAME, game.getStringExtra("driver_name"));
        request.putString(HOOKS, c.getApplicationInfo().nativeLibraryDir);
        return request;
    }

    /**
     * The process a run loads the game's driver in. One run per process: the process ends with the service, so the
     * next run loads its driver, maybe another, into a clean one. Needs, in the manifest:
     * {@code <service android:name=".ShaderPrecompile$Worker" android:process=":shaders" android:exported="false"/>}
     */
    public static final class Worker extends Service {
        private Thread running;

        @Override
        public IBinder onBind(Intent intent) {
            return new Messenger(new Handler(Looper.getMainLooper(), this::handle)).getBinder();
        }

        private boolean handle(Message message) {
            if (message.what == MSG_CANCEL) {
                nativeCancel();
            } else if (message.what == MSG_RUN && running == null) {
                Bundle request = message.getData();
                Messenger caller = message.replyTo;
                running = new Thread(() -> work(request, caller), "ShaderPrecompile");
                running.start();
            }
            return true;
        }

        private static void work(Bundle request, Messenger caller) {
            Thread compiling = Thread.currentThread();
            Thread reporter = new Thread(() -> {
                while (compiling.isAlive()) {
                    int[] progress = nativeProgress();
                    if (progress != null) reply(caller, MSG_PROGRESS, progress[0], progress[1], null);
                    try { Thread.sleep(POLL_MS); } catch (InterruptedException e) { return; }
                }
            }, "ShaderPrecompile progress");
            reporter.start();
            try {
                String said = nativeRun(request.getString(FILES), request.getString(ID), request.getString(ADVANCED),
                        request.getString(DRIVER_DIR), request.getString(DRIVER_NAME), request.getString(HOOKS));
                reporter.interrupt();
                reply(caller, MSG_DONE, 0, 0, said);
            } catch (IOException e) {
                reporter.interrupt();
                reply(caller, MSG_FAILED, 0, 0, e.getMessage());
            }
        }

        private static void reply(Messenger caller, int what, int arg1, int arg2, String text) {
            Message message = Message.obtain(null, what, arg1, arg2);
            if (text != null) {
                Bundle data = new Bundle();
                data.putString(TEXT, text);
                message.setData(data);
            }
            // the caller unbound and went: nobody is left to tell
            try { caller.send(message); } catch (RemoteException ignored) { }
        }

        @Override
        public void onDestroy() {
            super.onDestroy();
            // the driver loaded into this process stays loaded until the process ends; the next run gets a fresh one
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }
}
