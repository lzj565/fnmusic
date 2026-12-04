package com.fnmusic.car;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Exposes verified update APK files over content:// URIs for Android 7.0+ (API 24+)
 * without pulling in AndroidX dependencies.
 */
public final class UpdateFileProvider extends ContentProvider {
    private static final String APK_MIME = "application/vnd.android.package-archive";

    static Uri uriFor(Context context, File file) {
        return new Uri.Builder()
                .scheme("content")
                .authority(context.getPackageName() + ".update_provider")
                .appendPath("updates")
                .appendPath(file.getName())
                .build();
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        return resolve(uri) != null ? APK_MIME : null;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("Read-only provider");
        File file = resolve(uri);
        if (file == null || !file.isFile()) throw new FileNotFoundException("Update APK not found");
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        File file = resolve(uri);
        if (file == null || !file.isFile()) return null;
        String[] columns = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = file.getName();
            else if (OpenableColumns.SIZE.equals(columns[i])) row[i] = file.length();
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    private File resolve(Uri uri) {
        Context context = getContext();
        if (context == null || uri == null) return null;
        java.util.List<String> segments = uri.getPathSegments();
        if (segments.size() != 2 || !"updates".equals(segments.get(0))) return null;
        String name = segments.get(1);
        if (!name.endsWith(".apk") || name.contains("/") || name.contains("\\")) return null;
        File dir = AppUpdate.updateDirectory(context);
        if (dir == null) return null;
        try {
            File root = dir.getCanonicalFile();
            File target = new File(root, name).getCanonicalFile();
            if (!target.getPath().startsWith(root.getPath() + File.separator)) return null;
            return target;
        } catch (IOException e) {
            return null;
        }
    }
}
