package app.jam.music;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Jam inside Apple Music. Started by {@link JamStart} in each of Apple Music's processes, before Apple's own code. The
 * features run on one thread of their own ({@link #work}); requests go on {@link #net}. Nothing here may stop Apple Music:
 * what fails is logged and left.
 */
public final class Jam {
    static final String TAG = "Jam";
    private static final String CHANGED = "app.jam.music.CHANGED";

    static Context app;
    static Handler work;
    static final Handler main = new Handler(Looper.getMainLooper());
    static final ExecutorService net = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "jam-net");
        thread.setDaemon(true);
        return thread;
    });

    private Jam() {}

    static synchronized void start(Context context) {
        if (app != null) return;
        Context whole = context.getApplicationContext();
        app = whole != null ? whole : context;  // a provider starts before the application object is handed out
        HandlerThread thread = new HandlerThread("jam");
        thread.start();
        work = new Handler(thread.getLooper());
        try {
            Store.open(app);
            Motion.read();
            Look.start(app);
            IntentFilter filter = new IntentFilter(CHANGED);
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(new Changes(), filter, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(new Changes(), filter);  // another app could at most have it read its settings again
        } catch (RuntimeException e) {
            Log.w(TAG, "start", e);
        }
        Log.i(TAG, "Jam is in Apple Music (theme " + Look.chosen() + ", animations " + Motion.percent() + " %)");
    }

    /** Tells every process of Apple Music, this one too, that a setting changed. */
    static void changed() {
        app.sendBroadcast(new Intent(CHANGED).setPackage(app.getPackageName()));
    }

    private static final class Changes extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            Motion.read();
            Look.refresh();
            work.post(() -> {
                Scrobbler.settingsChanged();
                Discord.settingsChanged();
                NowPlaying.again();
            });
        }
    }

    /** A line the person sees, wherever they are. */
    static void say(String text) {
        Log.i(TAG, text);
        main.post(() -> {
            try {
                Toast.makeText(app, text, Toast.LENGTH_LONG).show();
            } catch (RuntimeException e) {
                Log.w(TAG, "toast: " + e);
            }
        });
    }

    /** Opens a page in the browser. False when nothing can. */
    static boolean browse(String page) {
        try {
            app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "browser: " + e);
            return false;
        }
    }

    /** The services' addresses; a test puts its own in their place. */
    static String address(String name, String usual) {
        return Store.text("address." + name, usual);
    }

    static Application application(Context context) {
        return context instanceof Application ? (Application) context : null;
    }

    /** The callbacks nobody needs, left empty. */
    static class Screens implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(Activity activity, Bundle state) {}
        @Override public void onActivityStarted(Activity activity) {}
        @Override public void onActivityResumed(Activity activity) {}
        @Override public void onActivityPaused(Activity activity) {}
        @Override public void onActivityStopped(Activity activity) {}
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
        @Override public void onActivityDestroyed(Activity activity) {}
    }
}
