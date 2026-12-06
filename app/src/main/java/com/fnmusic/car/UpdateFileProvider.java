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
 * Exposes update APKs and local downloads over permission-granted content:// URIs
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

    static Uri downloadUri(Context context, File root, File file) {
        Uri.Builder uri = new Uri.Builder().scheme("content")
                .authority(context.getPackageName() + ".update_provider").appendPath("downloads");
        String relative = file.getPath().substring(root.getPath().length() + 1);
        for (String segment : relative.split("/")) uri.appendPath(segment);
        return uri.build();
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        File file = resolve(uri);
        if (file == null) return null;
        return "updates".equals(uri.getPathSegments().get(0)) ? APK_MIME : FilesActivity.mimeType(file.getName());
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("Read-only provider");
        File file = resolve(uri);
        if (file == null || !file.isFile()) throw new FileNotFoundException("File not found");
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
        if (segments.size() < 2) return null;
        if ("downloads".equals(segments.get(0))) {
            try {
                File root = FilesActivity.downloads(context).getCanonicalFile();
                File target = root;
                for (String segment : segments.subList(1, segments.size())) {
                    if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)
                            || segment.indexOf('/') >= 0 || segment.indexOf(0) >= 0) return null;
                    target = new File(target, segment);
                }
                FilesActivity.checkPath(root, target);
                return target;
            } catch (IOException error) {
                return null;
            }
        }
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
