package com.gupdate.app;

import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;

import java.io.File;

/** Hands release assets to DownloadManager so a download survives leaving the app. */
final class DownloadHelper {

    static final String FOLDER = "G-Update";
    static final long NOT_OURS = -1L;

    private DownloadHelper() {
    }

    static long enqueue(Context context, TrackedItem.Asset asset, String label) {
        if (asset == null || asset.url == null || asset.url.isEmpty()) return NOT_OURS;
        DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return NOT_OURS;
        String name = safeName(asset.name);
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(asset.url));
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

    private static String safeName(String name) {
        String value = name == null || name.trim().isEmpty() ? "download.apk" : name.trim();
        return value.replace('/', '_').replace('\\', '_').replace(':', '_');
    }
}
