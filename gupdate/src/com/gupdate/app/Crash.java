package com.gupdate.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Keeps the last crash on disk. Without a device to attach a debugger to, a stack trace the user
 * can copy out of the app is the only way to find out why it died.
 */
final class Crash {

    private static final String FILE = "crash-last.log";
    private static final int MAX_CHARS = 8 * 1024;

    private Crash() {
    }

    static void install(Context context) {
        final Context app = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                StringWriter buffer = new StringWriter();
                buffer.write("时间 ");
                buffer.write(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
                        .format(new Date()));
                buffer.write("\n线程 ");
                buffer.write(thread.getName());
                buffer.write("\n");
                error.printStackTrace(new PrintWriter(buffer));
                write(app, buffer.toString());
            } catch (Throwable ignored) {
                // the crash itself stays the priority: never mask it with a logging failure
            }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    private static void write(Context context, String text) throws Exception {
        FileOutputStream out = new FileOutputStream(new File(context.getFilesDir(), FILE), false);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } finally {
            out.close();
        }
    }

    /** The last recorded stack trace, or an empty string when nothing has crashed. */
    static String latest(Context context) {
        File file = new File(context.getFilesDir(), FILE);
        if (!file.isFile()) return "";
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
                if (buffer.size() > MAX_CHARS) break;
            }
            String text = new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            return text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) : text;
        } catch (Exception error) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    static void clear(Context context) {
        new File(context.getFilesDir(), FILE).delete();
    }
}
