package com.gupdate.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Tolerant version comparison for release tags such as {@code v1.2.3}, {@code 2.0.0-rc1},
 * {@code 1.4.2+build7}. Numeric segments compare numerically, the rest lexicographically, and a
 * pre-release suffix never makes an otherwise equal version look newer.
 *
 * <p>Tags frequently carry extra leading or trailing numbers that the installed app does not have:
 * {@code 16-2.6.0} for an app reporting {@code 2.6.0}, or {@code v2.6.0-20240101}. When one side's
 * numeric segments are a tail of the other's, both are treated as the same version so a project is
 * not stuck on a permanent "update available" badge.
 */
final class VersionCompare {

    private VersionCompare() {
    }

    static boolean isNewer(String candidate, String baseline) {
        if (candidate == null || baseline == null) return false;
        if (sameVersion(candidate, baseline)) return false;
        return compare(candidate, baseline) > 0;
    }

    /** True when the two strings describe the same released version despite prefix/suffix noise. */
    static boolean sameVersion(String left, String right) {
        if (left == null || right == null) return false;
        if (compare(left, right) == 0) return true;
        return tailEquivalent(left, right);
    }

    /**
     * Compares only the numeric segments and accepts one side being a suffix of the other, which is
     * what happens with {@code 16-2.6.0} vs {@code 2.6.0} or {@code 2.6.0} vs {@code 2.6.0-20240101}.
     */
    private static boolean tailEquivalent(String left, String right) {
        List<Long> a = numericSegments(left);
        List<Long> b = numericSegments(right);
        if (a.size() < 2 || b.size() < 2) return false;
        if (a.size() == b.size()) return a.equals(b);
        List<Long> longer = a.size() > b.size() ? a : b;
        List<Long> shorter = a.size() > b.size() ? b : a;
        if (longer.size() - shorter.size() > 2) return false;
        int offset = longer.size() - shorter.size();
        for (int i = 0; i < shorter.size(); i++) {
            if (!longer.get(offset + i).equals(shorter.get(i))) return false;
        }
        return true;
    }

    private static List<Long> numericSegments(String version) {
        List<Long> numbers = new ArrayList<>();
        for (String token : tokenize(version)) {
            if (!token.isEmpty() && isNumeric(token)) {
                numbers.add(parseLong(token));
            }
        }
        return numbers;
    }

    static int compare(String left, String right) {
        List<String> a = tokenize(left);
        List<String> b = tokenize(right);
        int size = Math.max(a.size(), b.size());
        for (int i = 0; i < size; i++) {
            String partA = i < a.size() ? a.get(i) : "";
            String partB = i < b.size() ? b.get(i) : "";
            int compared = comparePart(partA, partB);
            if (compared != 0) {
                return compared;
            }
        }
        return 0;
    }

    private static int comparePart(String left, String right) {
        boolean leftEmpty = left.isEmpty();
        boolean rightEmpty = right.isEmpty();
        if (leftEmpty && rightEmpty) return 0;
        // A missing segment is treated as zero so "1.2" equals "1.2.0".
        boolean leftNumeric = !leftEmpty && isNumeric(left);
        boolean rightNumeric = !rightEmpty && isNumeric(right);
        if (leftEmpty && rightNumeric) return -compareLong(0L, parseLong(right));
        if (rightEmpty && leftNumeric) return compareLong(parseLong(left), 0L);
        if (leftNumeric && rightNumeric) return compareLong(parseLong(left), parseLong(right));
        // Only one side is textual: a suffix on an otherwise equal core is a different build, not
        // a newer version, so it must not raise an update badge.
        if (leftEmpty || rightEmpty) return 0;
        return left.compareTo(right);
    }

    private static int compareLong(long left, long right) {
        return left < right ? -1 : (left > right ? 1 : 0);
    }

    private static boolean isNumeric(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) return false;
        }
        return true;
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            return Long.MAX_VALUE;
        }
    }

    private static List<String> tokenize(String version) {
        List<String> tokens = new ArrayList<>();
        if (version == null) {
            return tokens;
        }
        String text = version.trim().toLowerCase(Locale.ROOT);
        while (!text.isEmpty() && (text.charAt(0) == 'v' || text.charAt(0) == 'V')) {
            text = text.substring(1);
        }
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean separator = c == '.' || c == '-' || c == '_' || c == '+' || c == '/' || c == ' ';
            if (separator) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) {
            tokens.add(current.toString());
        }
        return tokens;
    }
}