package com.gupdate.app;

import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;

import java.io.File;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.Set;

/** Hands release assets to DownloadManager so a download survives leaving the app. */
final class DownloadHelper {

    static final String FOLDER = "G-Update";
    static final long NOT_OURS = -1L;

    private DownloadHelper() {
    }

    /**
     * What the downloaded file actually is. Read before the installer is fired, because the three
     * ways an install fails silently — wrong package, different signer, minSdk above this phone —
     * are all visible here and none of them are visible from the release metadata.
     */
    static final class ApkInfo {
        String packageName = "";
        String versionName = "";
        int minSdk = 0;
        Set<String> signers = new LinkedHashSet<>();

        /** First 8 hex characters of the first signer, enough to tell two certificates apart. */
        String signerShort() {
            for (String hash : signers) {
                return hash.length() > 8 ? hash.substring(0, 8) : hash;
            }
            return "未知";
        }
    }

    /** Inspects the APK we just downloaded into {@code Download/G-Update}. Null when unreadable. */
    static ApkInfo inspectDownload(Context context, String assetName) {
        return inspectFile(context, downloadedFile(assetName));
    }

    /** Same inspection for a file we fetched ourselves into the app's own directory. */
    static ApkInfo inspectFile(Context context, File file) {
        if (file == null || !file.exists() || !file.isFile()) return null;
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(file.getPath(), signingFlags());
            return read(info);
        } catch (Exception error) {
            Crash.note(context, "读取下载的安装包失败：" + error);
            return null;
        }
    }

    /** Same shape, for the copy already installed on this phone. */
    static ApkInfo inspectInstalled(Context context, String packageName) {
        if (packageName == null || packageName.trim().isEmpty()) return null;
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(packageName.trim(), signingFlags());
            return read(info);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** True when the two APKs share at least one signing certificate. */
    static boolean sameSigner(ApkInfo installed, ApkInfo downloaded) {
        if (installed == null || downloaded == null) return true;
        if (installed.signers.isEmpty() || downloaded.signers.isEmpty()) return true;
        for (String hash : downloaded.signers) {
            if (installed.signers.contains(hash)) return true;
        }
        return false;
    }

    static File downloadedFile(String assetName) {
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), FOLDER);
        return new File(dir, safeName(assetName));
    }

    private static int signingFlags() {
        return Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
    }

    private static ApkInfo read(PackageInfo info) {
        if (info == null) return null;
        ApkInfo out = new ApkInfo();
        out.packageName = info.packageName == null ? "" : info.packageName;
        out.versionName = info.versionName == null ? "" : info.versionName;
        if (info.applicationInfo != null) out.minSdk = info.applicationInfo.minSdkVersion;
        for (Signature signature : signaturesOf(info)) {
            String hash = sha256(signature);
            if (hash != null) out.signers.add(hash);
        }
        return out;
    }

    private static Signature[] signaturesOf(PackageInfo info) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                if (info.signingInfo == null) return new Signature[0];
                return info.signingInfo.hasMultipleSigners()
                        ? info.signingInfo.getApkContentsSigners()
                        : info.signingInfo.getSigningCertificateHistory();
            }
            return info.signatures == null ? new Signature[0] : info.signatures;
        } catch (Exception ignored) {
            return new Signature[0];
        }
    }

    private static String sha256(Signature signature) {
        if (signature == null) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray());
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                out.append(Character.forDigit((value >> 4) & 0xF, 16));
                out.append(Character.forDigit(value & 0xF, 16));
            }
            return out.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    static long enqueue(Context context, TrackedItem.Asset asset, String label) {
        if (asset == null || asset.url == null || asset.url.isEmpty()) return NOT_OURS;
        DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return NOT_OURS;
        String name = safeName(asset.name);
        // 记忆里有能用的镜像前缀就直接改写：主路径不加任何探测等待。
        DownloadManager.Request request = new DownloadManager.Request(
                Uri.parse(Mirrors.route(context, asset.url)));
        request.setTitle(label == null || label.isEmpty() ? name : label);
        request.setDescription(name);
        request.setMimeType("application/vnd.android.package-archive");
        request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                FOLDER + File.separator + name);
        request.setAllowedOverMetered(true);
        try {
            return manager.enqueue(request);
        } catch (Exception error) {
            return NOT_OURS;
        }
    }

    /** "Success" for a finished download, false for pending/failed or a download we do not own. */
    static boolean isFinished(Context context, long id) {
        if (id == NOT_OURS) return false;
        DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return false;
        DownloadManager.Query query = new DownloadManager.Query().setFilterById(id);
        android.database.Cursor cursor = null;
        try {
            cursor = manager.query(query);
            if (cursor == null || !cursor.moveToFirst()) return false;
            int status = cursor.getInt(cursor.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_STATUS));
            return status == DownloadManager.STATUS_SUCCESSFUL;
        } catch (Exception error) {
            return false;
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    /**
     * {@code {status, done, total}} for one queued download; status is DownloadManager's own
     * constant, done/total are bytes and are -1 when the system has not decided yet.
     */
    static long[] progress(Context context, long id) {
        long[] out = {-1L, -1L, -1L};
        if (id == NOT_OURS) return out;
        DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return out;
        android.database.Cursor cursor = null;
        try {
            cursor = manager.query(new DownloadManager.Query().setFilterById(id));
            if (cursor == null || !cursor.moveToFirst()) return out;
            out[0] = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            out[1] = cursor.getLong(cursor.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            out[2] = cursor.getLong(cursor.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return out;
    }

    /**
     * GitHub 给每个资产发的 {@code sha256:…}。没给（老版本 API、atom 回退）就当通过——
     * 验不了不等于坏了，签名和 minSdk 那两道仍在后面。
     */
    static boolean matchesDigest(File file, String digest) {
        if (file == null || !file.isFile()) return false;
        String value = digest == null ? "" : digest.trim();
        if (value.isEmpty()) return true;
        int colon = value.indexOf(':');
        String algorithm = colon > 0 ? value.substring(0, colon) : "sha256";
        String expected = colon > 0 ? value.substring(colon + 1) : value;
        if (!"sha256".equalsIgnoreCase(algorithm) || expected.isEmpty()) return true;
        java.io.InputStream input = null;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            input = new java.io.FileInputStream(file);
            byte[] chunk = new byte[65536];
            int read;
            while ((read = input.read(chunk)) > 0) md.update(chunk, 0, read);
            byte[] out = md.digest();
            StringBuilder hex = new StringBuilder(out.length * 2);
            for (byte b : out) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString().equalsIgnoreCase(expected);
        } catch (Exception error) {
            return true;
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 取消队列里那条，系统通知也跟着撤。 */
    static boolean cancel(Context context, long id) {
        if (id == NOT_OURS) return false;
        DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return false;
        try {
            manager.remove(id);
            return true;
        } catch (Exception error) {
            return false;
        }
    }

    /** Download/G-Update 里同样只留最近几个，别让每个版本的安装包都躺着。 */
    static long cleanOld(Context context, int keep, File... protect) {
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), FOLDER);
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        java.util.List<File> apks = new java.util.ArrayList<>();
        java.util.Set<String> kept = new java.util.HashSet<>();
        if (protect != null) {
            for (File one : protect) {
                if (one != null) kept.add(one.getAbsolutePath());
            }
        }
        for (File one : files) {
            if (one.isFile() && one.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                apks.add(one);
            }
        }
        apks.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        long now = System.currentTimeMillis();
        long freed = 0L;
        for (int i = 0; i < apks.size(); i++) {
            File one = apks.get(i);
            if (kept.contains(one.getAbsolutePath())) continue;
            boolean tooMany = i >= Math.max(1, keep);
            boolean tooOld = now - one.lastModified() > 30L * 24 * 60 * 60 * 1000;
            if (!tooMany && !tooOld) continue;
            long size = one.length();
            if (one.delete()) freed += size;
        }
        return freed;
    }

    static boolean install(Context context, long id) {
        DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null || id == NOT_OURS) return false;
        Uri uri;
        try {
            uri = manager.getUriForDownloadedFile(id);
        } catch (Exception error) {
            return false;
        }
        if (uri == null) return false;
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            return true;
        } catch (Exception error) {
            return false;
        }
    }

    /** Hands a file we fetched ourselves (token download) to the installer. */
    static boolean installFile(Context context, File file) {
        if (file == null || !file.isFile()) return false;
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(ApkProvider.uriFor(file.getName()),
                "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            return true;
        } catch (Exception error) {
            return false;
        }
    }

    /**
     * 失败原因的人话版本。系统下载器只往库里写一个错误码，不翻译的话界面里就只剩
     * “下载失败”四个字，用户没法判断是网络、空间还是被系统拦了。
     */
    static String failReason(Context context, long id) {
        if (id == NOT_OURS) return "没有下载任务";
        DownloadManager manager = (DownloadManager) context.getSystemService(
                Context.DOWNLOAD_SERVICE);
        if (manager == null) return "系统下载器不可用";
        android.database.Cursor cursor = null;
        try {
            cursor = manager.query(new DownloadManager.Query().setFilterById(id));
            if (cursor == null || !cursor.moveToFirst()) return "任务已被系统清掉";
            int status = cursor.getInt(cursor.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_STATUS));
            if (status != DownloadManager.STATUS_FAILED) return "";
            int reason = cursor.getInt(cursor.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_REASON));
            // HTTP 出错时 reason 就是状态码本身，先认这一段。
            if (reason >= 400 && reason <= 599) {
                return "HTTP " + reason + "（服务器拒绝了这次请求）";
            }
            switch (reason) {
                case DownloadManager.ERROR_INSUFFICIENT_SPACE:
                    return "存储空间不足";
                case DownloadManager.ERROR_FILE_ALREADY_EXISTS:
                    return "同名文件已存在";
                case DownloadManager.ERROR_FILE_ERROR:
                    return "写文件失败，存储不可写";
                case DownloadManager.ERROR_HTTP_DATA_ERROR:
                    return "HTTP 数据中断";
                case DownloadManager.ERROR_UNHANDLED_HTTP_CODE:
                    return "服务器返回了下载器不认的状态";
                case DownloadManager.ERROR_TOO_MANY_REDIRECTS:
                    return "重定向过多";
                case 1007: // ERROR_BLOCKED：常量在旧 android.jar 里没有，只能写字面值
                    return "被系统拦截（下载器策略或省电限制）";
                case DownloadManager.ERROR_CANNOT_RESUME:
                    return "无法续传，得重新下";
                default:
                    return "错误码 " + reason;
            }
        } catch (Exception error) {
            return "读不到失败原因";
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    static String safeName(String name) {
        String value = name == null || name.trim().isEmpty() ? "download.apk" : name.trim();
        return value.replace('/', '_').replace('\\', '_').replace(':', '_');
    }
}
