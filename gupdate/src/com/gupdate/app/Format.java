package com.gupdate.app;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Small formatting helpers shared by the list and the activity. */
final class Format {

    private Format() {
    }

    static String relative(long timestamp) {
        if (timestamp <= 0) return "从未";
        long delta = System.currentTimeMillis() - timestamp;
        if (delta < 60_000L) return "刚刚";
        if (delta < 3_600_000L) return (delta / 60_000L) + " 分钟前";
        if (delta < 86_400_000L) return (delta / 3_600_000L) + " 小时前";
        if (delta < 7 * 86_400_000L) return (delta / 86_400_000L) + " 天前";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(timestamp));
    }

    static String clock(long timestamp) {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(timestamp));
    }

    static String size(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }
}