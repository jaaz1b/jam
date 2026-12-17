package app.jam.music;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Jam.java's part in the tests without Android: the same threads, no screens, pages noted in place of opened. */
public final class Jam {
    static final String TAG = "Jam";
    static Context app;
    static final Handler work = new Handler(Looper.getMainLooper());
    static final Handler main = new Handler(Looper.getMainLooper());
    static final ExecutorService net = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        return thread;
    });
    static final List<String> pages = new ArrayList<>();
    static final List<String> said = new ArrayList<>();

    static void changed() {
        work.post(() -> {
            Scrobbler.settingsChanged();
            Discord.settingsChanged();
            NowPlaying.again();
        });
    }

    static void say(String text) { said.add(text); }
    static boolean browse(String page) { return pages.add(page); }
    static String address(String name, String usual) { return Store.text("address." + name, usual); }
}
