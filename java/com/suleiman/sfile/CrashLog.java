package com.suleiman.sfile;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Date;

/**
 * Keeps the last crash on disk (app-private files dir, e.g.
 * /sdcard/Android/data/com.suleiman.sfile/files/last-crash.txt) so a crash seen
 * only on the phone can still be read back and fixed.
 */
final class CrashLog {

    private CrashLog() { }

    static void install(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try { write(app, Thread.currentThread().getName(), e); } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    static File file(Context ctx) {
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) dir = ctx.getFilesDir();
        if (dir == null) return null;
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "last-crash.txt");
    }

    private static void write(Context ctx, String thread, Throwable e) {
        File f = file(ctx);
        if (f == null) return;
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("time: " + new Date());
        pw.println("thread: " + thread);
        pw.println("app: com.suleiman.sfile");
        e.printStackTrace(pw);
        pw.flush();
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f);
            out.write(sw.toString().getBytes("UTF-8"));
            out.flush();
        } catch (Throwable ignored) {
        } finally {
            try { if (out != null) out.close(); } catch (Throwable ignored) { }
        }
    }
}
