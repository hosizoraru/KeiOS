package com.gupdate.app;

import android.os.Build;

import java.util.Locale;

/**
 * Chooses the asset a phone should actually install. Previously this was "arm64 wins, else the
 * smallest file", which picks wrong on releases that publish universal, per-density or channel
 * builds. Here every asset is scored on what we can observe: format, ABI, name hints and size.
 */
final class AssetPicker {

    private AssetPicker() {
    }

    static int recommend(TrackedItem item, String packageName) {
        int best = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < item.assets.size(); i++) {
            TrackedItem.Asset asset = item.assets.get(i);
            int score = score(item, asset, packageName);
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    static TrackedItem.Asset pick(TrackedItem item, String packageName) {
        int index = recommend(item, packageName);
        return index < 0 || index >= item.assets.size() ? null : item.assets.get(index);
    }

    static int score(TrackedItem item, TrackedItem.Asset asset, String packageName) {
        String name = asset.name == null ? "" : asset.name.toLowerCase(Locale.ROOT);
        int score = 0;

        if (name.endsWith(".apk")) {
            score += 100;
        } else if (name.endsWith(".apks") || name.endsWith(".xapk")) {
            score += 55;
        } else {
            return -1000;
        }

        String abi = abiOf(name);
        String device = preferredAbi();
        if ("universal".equals(abi)) {
            score += 30;
        } else if (!abi.isEmpty()) {
            score += abi.equals(device) ? 45 : -40;
        } else {
            score += 12;
        }

        if (name.contains("armeabi") || name.contains("armv7")) {
            score -= 12;
        }
        if (name.contains("x86") && !"x86_64".equals(device)) {
            score -= 45;
        }

        if (name.contains("debug") || name.contains("signed-sha") || name.contains("test")) {
            score -= 8;
        }
        if (name.contains("foss") || name.contains("libre") || name.contains("fdroid")) {
            score -= 4;
        }

        String pkg = packageName == null ? "" : packageName.trim().toLowerCase(Locale.ROOT);
        if (!pkg.isEmpty()) {
            String tail = pkg.substring(pkg.lastIndexOf('.') + 1);
            if (tail.length() >= 3 && name.contains(tail)) {
                score += 22;
            }
        }
        String repo = item.repo == null ? "" : item.repo.toLowerCase(Locale.ROOT);
        if (repo.length() >= 3 && name.contains(repo)) {
            score += 10;
        }

        if (asset.size > 0) {
            score -= (int) Math.min(20, asset.size / (5L * 1024L * 1024L));
        }
        return score;
    }

    /** arm64 first when the device lists it, which every modern phone does. */
    static String preferredAbi() {
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis != null) {
            for (String abi : abis) {
                if (abi != null && !abi.isEmpty()) return abi;
            }
        }
        return "arm64-v8a";
    }

    static String abiOf(String name) {
        if (name == null) return "";
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("arm64") || lower.contains("aarch64")) return "arm64-v8a";
        if (lower.contains("armeabi") || lower.contains("armv7")) return "armeabi-v7a";
        if (lower.contains("x86_64") || lower.contains("x64")) return "x86_64";
        if (lower.contains("x86")) return "x86";
        if (lower.contains("universal") || lower.contains("all")) return "universal";
        return "";
    }

    /** Why this asset was picked, one short line for the row. */
    static String reason(TrackedItem.Asset asset) {
        String abi = abiOf(asset.name == null ? "" : asset.name.toLowerCase(Locale.ROOT));
        if ("universal".equals(abi)) return "通用包";
        if (!abi.isEmpty()) return abi;
        return "单包";
    }
}
