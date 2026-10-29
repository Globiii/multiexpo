package com.multiexpo;

import android.os.Environment;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;

/**
 * Logs to logcat and to MULTIEXP/LOG.TXT on the memory card (8.3 names only on the card).
 * The card copy is what we debug from: Tweak's Wi-Fi ADB drops as soon as Tweak is left, so logcat
 * cannot follow the app. Lines carry seconds since boot, because the Android clock is not set on the camera.
 *
 * Card writes are slow, so callers only queue lines; a background thread writes them in batches.
 * The same message repeated back to back is counted, not written again, so a chatty camera callback
 * cannot flood the card.
 */
public final class Logger {
    private static final String TAG = BaseActivity.TAG;
    private static final long MAX_BYTES = 1024 * 1024;
    private static final long BATCH_MS = 1000;
    private static final int MAX_QUEUE = 500;
    /** Card copy on/off. Back on in 0.2.5: the 0.2.0 baseline, which never writes the card, hung the camera too. */
    private static final boolean CARD = true;

    private static final ArrayList<String> queue = new ArrayList<String>();
    private static String lastMsg;
    private static int repeats;
    private static int dropped;
    private static Thread writer;

    private Logger() {}

    public static void d(String msg) { Log.d(TAG, msg); add("D", msg); }
    public static void i(String msg) { Log.i(TAG, msg); add("I", msg); }
    public static void w(String msg) { Log.w(TAG, msg); add("W", msg); }
    public static void w(String msg, Throwable t) { Log.w(TAG, msg, t); add("W", msg + "\n" + stack(t)); }
    public static void e(String msg, Throwable t) { Log.e(TAG, msg, t); add("E", msg + "\n" + stack(t)); }

    public static File file() {
        return new File(Environment.getExternalStorageDirectory(), "MULTIEXP/LOG.TXT");
    }

    private static synchronized void add(String level, String msg) {
        if (!CARD)
            return;
        String key = level + msg;
        if (key.equals(lastMsg)) {
            repeats++;
            return;
        }
        if (repeats > 0)
            enqueue("   (previous line repeated " + repeats + " more times)");
        lastMsg = key;
        repeats = 0;
        long ms = SystemClock.elapsedRealtime();
        enqueue(String.format("%d.%03d %s %s", ms / 1000, ms % 1000, level, msg));
        if (writer == null) {
            writer = new Thread(new Runnable() {
                public void run() { writeLoop(); }
            }, "MultiExpoLog");
            writer.setDaemon(true);
            writer.setPriority(Thread.MIN_PRIORITY);
            writer.start();
        }
    }

    private static void enqueue(String line) {
        if (queue.size() >= MAX_QUEUE) {
            dropped++;
            return;
        }
        queue.add(line);
    }

    private static void writeLoop() {
        while (true) {
            try {
                Thread.sleep(BATCH_MS);
            } catch (InterruptedException e) {
                // flush now
            }
            flushQueue();
        }
    }

    /** Asks the writer thread to write now instead of at the next batch; never blocks the caller. */
    public static synchronized void flushSoon() {
        if (writer != null)
            writer.interrupt();
    }

    /** Writes whatever is queued. Also called from the crash handler, which cannot wait for the next batch. */
    public static void flushQueue() {
        ArrayList<String> lines;
        int lost;
        synchronized (Logger.class) {
            if (queue.isEmpty() && dropped == 0)
                return;
            lines = new ArrayList<String>(queue);
            queue.clear();
            lost = dropped;
            dropped = 0;
        }
        try {
            File f = file();
            f.getParentFile().mkdirs();
            if (f.length() > MAX_BYTES) {
                File old = new File(f.getParentFile(), "LOG1.TXT");
                old.delete();
                f.renameTo(old);
            }
            FileWriter w = new FileWriter(f, true);
            StringBuilder b = new StringBuilder();
            for (String line : lines)
                b.append(line).append('\n');
            if (lost > 0)
                b.append("   (log queue full: ").append(lost).append(" lines dropped)\n");
            w.write(b.toString());
            w.close();
        } catch (IOException e) {
            Log.w(TAG, "card log write failed: " + e);
        }
    }

    private static String stack(Throwable t) {
        StringWriter s = new StringWriter();
        t.printStackTrace(new PrintWriter(s));
        return s.toString();
    }

    /** Puts crashes in the card log too, then lets Android handle them as usual. */
    public static void installCrashHandler() {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        if (previous instanceof CrashHandler)
            return;
        Thread.setDefaultUncaughtExceptionHandler(new CrashHandler(previous));
    }

    private static final class CrashHandler implements Thread.UncaughtExceptionHandler {
        private final Thread.UncaughtExceptionHandler previous;

        CrashHandler(Thread.UncaughtExceptionHandler previous) {
            this.previous = previous;
        }

        public void uncaughtException(Thread thread, Throwable t) {
            e("CRASH in thread " + thread.getName(), t);
            try { AutoPowerOff.restoreAfterCrash(); } catch (Throwable ignored) {}
            flushQueue();
            if (previous != null)
                previous.uncaughtException(thread, t);
        }
    }
}
