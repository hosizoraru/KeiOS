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
    private static final String NOTES = "errors.log";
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
        writeFile(new File(context.getFilesDir(), FILE), text);
    }

    /** Swallowed errors land here instead of vanishing; the debug page shows them. */
    static void note(Context context, String what) {
        try {
            File file = new File(context.getFilesDir(), NOTES);
            String old = file.isFile() ? readFile(file) : "";
            String line = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date())
                    + "  " + what + "\n";
            String merged = old + line;
            if (merged.length() > MAX_CHARS) merged = merged.substring(merged.length() - MAX_CHARS);
            writeFile(file, merged);
        } catch (Throwable ignored) {
            // diagnostics must never break the caller
        }
    }

    private static void writeFile(File file, String text) throws Exception {
        FileOutputStream out = new FileOutputStream(file, false);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } finally {
            out.close();
        }
    }

    private static String readFile(File file) {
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
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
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

    /** The last crash plus the recent swallowed-error notes, or an empty string. */
    static String latest(Context context) {
        String crash = readFile(new File(context.getFilesDir(), FILE));
        String notes = readFile(new File(context.getFilesDir(), NOTES));
        StringBuilder text = new StringBuilder();
        if (!crash.isEmpty()) {
            text.append(crash.trim());
        }
        if (!notes.isEmpty()) {
            if (text.length() > 0) text.append("\n\n— 最近问题 —\n");
            text.append(notes.trim());
        }
        String result = text.toString();
        return result.length() > MAX_CHARS ? result.substring(0, MAX_CHARS) : result;
    }

    static void clear(Context context) {
        new File(context.getFilesDir(), FILE).delete();
        new File(context.getFilesDir(), NOTES).delete();
    }
}
