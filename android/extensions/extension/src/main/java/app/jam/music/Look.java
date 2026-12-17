package app.jam.music;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.jam.music.look.ColourTable;
import app.jam.music.look.Palette;
import app.jam.music.look.Recolour;

/**
 * The theme, changed inside Apple Music. The patch notes in assets/jam/colors.json which of Apple Music's colours a theme
 * changes and puts its own theme in their place; from Android 11 on, a table with the colours of the theme picked here is
 * laid over them. Before Android 11 the patch's theme stays.
 */
final class Look {
    /** Apple Music's own colours. */
    static final String APPLE = "Apple Music";

    private static final List<Recolour.Found> colours = new ArrayList<>();
    private static final List<Activity> open = new ArrayList<>();
    private static String patched = "";
    private static String shown = "";
    private static Object layer;  // a ResourcesLoader, unknown to older Androids

    private Look() {}

    static boolean canChange() {
        return Build.VERSION.SDK_INT >= 30 && !colours.isEmpty();
    }

    /** The theme's name; the patch's own until another is picked. */
    static String chosen() {
        return Store.text("theme", patched);
    }

    static Palette palette() {
        Palette palette = Palette.named(chosen());
        return palette != null ? palette : Palette.named("Jam");
    }

    static void start(Context context) {
        try (InputStream in = context.getAssets().open("jam/colors.json")) {
            JSONObject noted = new JSONObject(new String(Http.all(in, 4 << 20), "UTF-8"));
            patched = noted.getString("theme");
            JSONArray list = noted.getJSONArray("colors");
            for (int i = 0; i < list.length(); i++) {
                JSONArray one = list.getJSONArray(i);
                colours.add(new Recolour.Found(one.getString(0), one.getString(1), (int) Long.parseLong(one.getString(2), 16), one.getInt(3) == 1));
            }
        } catch (IOException | JSONException | RuntimeException e) {
            Log.i(Jam.TAG, "no theme was patched in: " + e);
            return;
        }
        shown = patched;
        if (!canChange()) return;
        layer = new ResourcesLoader();
        fill();
        cover(context.getResources());
        Application application = Jam.application(context);
        if (application == null) return;
        application.registerActivityLifecycleCallbacks(new Jam.Screens() {
            @Override public void onActivityPreCreated(Activity activity, Bundle state) { cover(activity.getResources()); }
            @Override public void onActivityCreated(Activity activity, Bundle state) { open.add(activity); }
            @Override public void onActivityDestroyed(Activity activity) { open.remove(activity); }
        });
    }

    private static void cover(Resources resources) {
        try {
            resources.addLoaders((ResourcesLoader) layer);
        } catch (RuntimeException e) {
            Log.w(Jam.TAG, "theme: " + e);
        }
    }

    /** Puts the chosen theme's colours in the layer. */
    private static void fill() {
        String theme = chosen();
        shown = theme;
        ResourcesLoader loader = (ResourcesLoader) layer;
        if (theme.equals(patched)) {
            loader.clearProviders();
            return;
        }
        Palette palette = theme.equals(APPLE) ? null : Palette.named(theme);
        Resources resources = Jam.app.getResources();
        ColourTable table = new ColourTable(Jam.app.getPackageName());
        for (Recolour.Found colour : colours) {
            int id = resources.getIdentifier(colour.name, "color", Jam.app.getPackageName());
            if (id != 0) table.put(id, colour.folder, Recolour.of(colour.argb, colour.dark, palette));
        }
        if (table.isEmpty()) return;
        try {
            FileDescriptor memory = Os.memfd_create("jam.arsc", 0);
            try (FileOutputStream out = new FileOutputStream(memory)) {
                out.write(table.bytes());
                try (ParcelFileDescriptor copy = ParcelFileDescriptor.dup(memory)) {
                    loader.setProviders(Collections.singletonList(ResourcesProvider.loadFromTable(copy, null)));
                }
            }
            Log.i(Jam.TAG, "theme: " + theme);
        } catch (ErrnoException | IOException | RuntimeException e) {
            Log.w(Jam.TAG, "theme not applied", e);
        }
    }

    /** After a change of settings: the open screens are made again in the new colours. On the main thread. */
    static void refresh() {
        if (layer == null || chosen().equals(shown)) return;
        fill();
        for (Activity activity : new ArrayList<>(open)) {
            if (!(activity instanceof JamSettings)) activity.recreate();  // that one draws itself again, where it stands
        }
    }
}
