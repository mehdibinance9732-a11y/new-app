package ir.harvest;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Minimal read-only file provider for the share sheet (no AndroidX). */
public class ShareProvider extends ContentProvider {
    public static Uri uri(File base, File f) {
        return new Uri.Builder().scheme("content").authority("ir.harvest.files").path(f.getPath().substring(base.getPath().length() + 1)).build();
    }

    private File file(Uri u) throws FileNotFoundException {
        try {
            File base = getContext().getFilesDir().getCanonicalFile();
            File f = new File(base, u.getPath()).getCanonicalFile();
            if (!f.getPath().startsWith(base.getPath() + "/") || !f.isFile()) throw new FileNotFoundException(u.toString());
            return f;
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
    }

    public static String mime(String name) {
        return name.endsWith(".xlsx") ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                : name.endsWith(".csv") ? "text/csv" : name.endsWith(".json") ? "application/json" : "text/plain";
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri u) { return mime(u.getPath()); }

    @Override
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri u, String[] projection, String selection, String[] args, String sort) {
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols);
        try {
            File f = file(u);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++)
                row[i] = OpenableColumns.DISPLAY_NAME.equals(cols[i]) ? f.getName() : OpenableColumns.SIZE.equals(cols[i]) ? Long.valueOf(f.length()) : null;
            c.addRow(row);
        } catch (FileNotFoundException e) {
            return c;
        }
        return c;
    }

    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
