package app.jam.music;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;

/**
 * Jam's settings, sign-ins and waiting plays: one JSON file in Apple Music's private storage, outside of backups. Apple
 * Music may run its player in a process of its own, so every read notices what another process wrote.
 */
final class Store {
    private static File file;
    private static JSONObject data = new JSONObject();
    private static long stamp = -1;

    private Store() {}

    static synchronized void open(Context context) {
        if (file == null) file = new File(context.getNoBackupFilesDir(), "jam.json");
    }

    static synchronized String text(String key, String fallback) {
        return refresh().optString(key, fallback);
    }

    static synchronized boolean flag(String key, boolean fallback) {
        return refresh().optBoolean(key, fallback);
    }

    static synchronized long number(String key, long fallback) {
        return refresh().optLong(key, fallback);
    }

    /** A copy: changing it changes nothing here. Null when there is none. */
    static synchronized JSONObject object(String key) {
        JSONObject value = refresh().optJSONObject(key);
        try {
            return value == null ? null : new JSONObject(value.toString());
        } catch (JSONException e) {
            return null;
        }
    }

    /** A copy, empty when there is none. */
    static synchronized JSONArray array(String key) {
        JSONArray value = refresh().optJSONArray(key);
        try {
            return value == null ? new JSONArray() : new JSONArray(value.toString());
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    /** Keeps {@code value}; null forgets the key. */
    static synchronized void set(String key, Object value) {
        if (file == null) return;
        try (RandomAccessFile lockFile = new RandomAccessFile(new File(file.getPath() + ".lock"), "rw");
             FileLock ignored = lockFile.getChannel().lock()) {
            refresh();
            if (value == null) data.remove(key);
            else data.put(key, value);
            File next = new File(file.getPath() + ".new");
            try (FileOutputStream out = new FileOutputStream(next)) {
                out.write(data.toString().getBytes("UTF-8"));
                out.getFD().sync();
            }
            if (!next.renameTo(file)) throw new IOException("the new file could not take the old one's place");
            stamp = stampOf(file);
        } catch (IOException | JSONException e) {
            Log.w(Jam.TAG, "settings not saved: " + e);
        }
    }

    private static long stampOf(File file) {
        return file.lastModified() * 31 + file.length();
    }

    private static JSONObject refresh() {
        if (file == null || !file.exists() || stampOf(file) == stamp) return data;
        try (InputStream in = new FileInputStream(file)) {
            long read = stampOf(file);
            data = new JSONObject(new String(Http.all(in, 8 << 20), "UTF-8"));
            stamp = read;
        } catch (IOException | JSONException e) {
            Log.w(Jam.TAG, "settings not read: " + e);
        }
        return data;
    }
}
