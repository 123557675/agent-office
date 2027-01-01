package com.agentoffice.app;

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

/** Read-only content:// provider exposing the downloaded update APK to the installer. */
public final class UpdateApkProvider extends ContentProvider {
    static final String AUTHORITY = "com.agentoffice.app.updatefiles";

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        if (uri == null || !UpdateManager.APK_NAME.equals(uri.getLastPathSegment())) {
            throw new FileNotFoundException("unknown uri");
        }
        Context ctx = getContext();
        if (ctx == null) throw new FileNotFoundException("no context");
        File cache = ctx.getCacheDir();
        if (cache == null) throw new FileNotFoundException("no cache");
        File file = new File(new File(cache, UpdateManager.UPDATE_DIR), UpdateManager.APK_NAME);
        if (!file.isFile() || file.length() <= 0) throw new FileNotFoundException("no apk");
        return file;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && mode.contains("w")) throw new FileNotFoundException("read only");
        File file = resolve(uri);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        try {
            resolve(uri);
            return "application/vnd.android.package-archive";
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        File file;
        try {
            file = resolve(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        if (projection == null) {
            projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        }
        Object[] row = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
            String col = projection[i];
            if (OpenableColumns.DISPLAY_NAME.equals(col)) row[i] = UpdateManager.APK_NAME;
            else if (OpenableColumns.SIZE.equals(col)) row[i] = file.length();
            else row[i] = null;
        }
        MatrixCursor cursor = new MatrixCursor(projection, 1);
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }
}
