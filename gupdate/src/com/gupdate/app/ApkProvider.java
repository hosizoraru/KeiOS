package com.gupdate.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Hands the APK we downloaded to the system installer.
 *
 * <p>The file lives in the app's own external directory, which no other process can read, so a
 * {@code file://} URI is refused outright on API 24+ and the installer would open on nothing. A
 * granted {@code content://} URI is the only way across, and it keeps the file private to us.
 */
public final class ApkProvider extends ContentProvider {

    static final String AUTHORITY = "com.gupdate.app.apk";

    static Uri uriFor(String name) {
        return Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(name));
    }

    /** Where token downloads land — private to the app, so no storage permission is ever needed. */
    static File dirFor(android.content.Context context) {
        return context.getExternalFilesDir("apk");
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        android.content.Context context = getContext();
        File dir = context == null ? null : dirFor(context);
        if (dir == null) throw new FileNotFoundException("外部目录不可用");
        String name = uri.getLastPathSegment();
        if (name == null || name.isEmpty()) throw new FileNotFoundException("缺少文件名");
        File file = new File(dir, name);
        if (!file.isFile()) throw new FileNotFoundException(name);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
                        String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}