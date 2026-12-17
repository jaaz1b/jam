package app.jam.music;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.util.Log;

/** Android makes an app's providers first thing in each of its processes: that is all this one is for. It provides nothing. */
public final class JamStart extends ContentProvider {
    @Override
    public boolean onCreate() {
        try {
            Jam.start(getContext());
        } catch (RuntimeException e) {
            Log.w(Jam.TAG, "not started", e);
        }
        return true;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
