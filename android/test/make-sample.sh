#!/bin/bash
# A stand-in for Apple Music: an app with its package name, Apple's colours, a few animations, and a player in a process
# of its own with a media session. It says in the log what it sees, and takes the web pages Jam opens. Needs the Android
# SDK (ANDROID_HOME). Usage: make-sample.sh <out.apk>
set -euo pipefail
out=$(realpath -m "$1")
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
platform=$(ls -d "$ANDROID_HOME"/platforms/android-* | sort -V | tail -1)/android.jar
work=$(mktemp -d); cd "$work"
mkdir -p res/values res/values-night res/anim res/drawable src classes
cat > AndroidManifest.xml <<'X'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.apple.android.music" android:versionCode="9999" android:versionName="9.9.9">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>
  <uses-permission android:name="android.permission.INTERNET"/>
  <application android:label="Sample" android:usesCleartextTraffic="true" android:theme="@style/App">
    <activity android:name=".Main" android:exported="true" android:launchMode="singleTask">
      <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
    </activity>
    <activity android:name=".Browser" android:exported="true" android:theme="@android:style/Theme.NoDisplay">
      <intent-filter><action android:name="android.intent.action.VIEW"/><category android:name="android.intent.category.DEFAULT"/>
        <category android:name="android.intent.category.BROWSABLE"/><data android:scheme="https"/><data android:scheme="http"/></intent-filter>
    </activity>
    <service android:name=".Player" android:exported="false" android:process=":player"/>
  </application>
</manifest>
X
cat > res/values/colors.xml <<'X'
<resources><color name="system_pink">#FA2D48</color><color name="background_color">#FFFFFF</color><color name="error_color">#FA2D48</color></resources>
X
cat > res/values-night/colors.xml <<'X'
<resources><color name="background_color">#000000</color><color name="error_color">#FA2D48</color><color name="system_pink">#FA2D48</color></resources>
X
cat > res/values/styles.xml <<'X'
<resources><style name="App" parent="@android:style/Theme.DeviceDefault.DayNight"><item name="android:colorAccent">#FA2D48</item></style></resources>
X
echo '<resources><integer name="config_mediumAnimTime">400</integer><integer name="columns">300</integer></resources>' > res/values/integers.xml
echo '<alpha xmlns:android="http://schemas.android.com/apk/res/android" android:fromAlpha="0" android:toAlpha="1" android:duration="300"/>' > res/anim/fade_in.xml
echo '<shape xmlns:android="http://schemas.android.com/apk/res/android"><solid android:color="#FA2D48"/></shape>' > res/drawable/pill.xml
cat > src/Main.java <<'X'
package com.apple.android.music;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;

public class Main extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String setup = getIntent().getStringExtra("setup");
        File settings = new File(getNoBackupFilesDir(), "jam.json");
        if (setup != null && !settings.exists()) {  // the first time only: a change of theme comes by here again
            try (FileOutputStream out = new FileOutputStream(settings)) {
                out.write(Base64.decode(setup, Base64.DEFAULT));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setBackgroundColor(getColor(R.color.background_color));
        TextView pill = new TextView(this);
        pill.setText("Play");
        pill.setTextSize(32);
        pill.setPadding(80, 40, 80, 40);
        pill.setBackgroundResource(R.drawable.pill);
        page.addView(pill, new LinearLayout.LayoutParams(-2, -2));
        setContentView(page);
        onNewIntent(getIntent());
    }

    @Override protected void onResume() {
        super.onResume();
        TypedValue accent = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.colorAccent, accent, true);
        Drawable pill = getDrawable(R.drawable.pill);
        Bitmap dot = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        pill.setBounds(0, 0, 1, 1);
        pill.draw(new Canvas(dot));
        ValueAnimator value = ValueAnimator.ofFloat(0, 1).setDuration(400);
        ObjectAnimator object = ObjectAnimator.ofFloat(new android.view.View(this), "alpha", 1).setDuration(5000);
        float scale = Settings.Global.getFloat(getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        Log.i("Sample", String.format("SEES pink=%08x ground=%08x error=%08x style=%08x pill=%08x fade=%d spinner=%d scale=%.2f",
                getColor(R.color.system_pink), getColor(R.color.background_color), getColor(R.color.error_color), accent.data, dot.getPixel(0, 0),
                value.getDuration(), object.getDuration(), scale));
        addToPlaylist();
    }

    /** As in Apple Music 7.0.3: neither asked before nor a library that was updated once, so the button does nothing. */
    private static void addToPlaylist() {
        boolean asked = ((Boolean) Notes.read(Notes.ASKED, Boolean.FALSE)).booleanValue();
        boolean updated = Notes.libraryUpdatedOnce();
        if (!asked && updated) {
            Log.i("Sample", "PLAYLIST question");
        } else if (asked) {
            Log.i("Sample", "PLAYLIST list");
        } else {
            Log.i("Sample", "PLAYLIST nothing");
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.hasExtra("title")) startService(new Intent(intent).setClass(this, Player.class));
    }
}
X
cat > src/Notes.java <<'X'
package com.apple.android.music;

final class Notes {
    static final Object ASKED = key("atpwatl_dialog");
    static final Object UPDATED = key("library_updated_once");

    private static Object key(String name) { return name; }
    static Object read(Object key, Object fallback) { return fallback; }
    static boolean libraryUpdatedOnce() { return ((Boolean) read(UPDATED, Boolean.FALSE)).booleanValue(); }
}
X
cat > src/Player.java <<'X'
package com.apple.android.music;

import android.app.Service;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;

public class Player extends Service {
    private MediaSession session;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (session == null) session = new MediaSession(this, "sample");
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, intent.getStringExtra("title"))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, intent.getStringExtra("artist"))
                .putString(MediaMetadata.METADATA_KEY_ALBUM, intent.getStringExtra("album"))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, intent.getIntExtra("duration", 0)).build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setState(intent.getBooleanExtra("playing", true) ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, intent.getIntExtra("position", 0), 1f).build());
        session.setActive(true);
        return START_NOT_STICKY;
    }
}
X
cat > src/Browser.java <<'X'
package com.apple.android.music;

public class Browser extends android.app.Activity {
    @Override protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        android.util.Log.i("Sample", "PAGE " + getIntent().getData());
        finish();
    }
}
X
"$tools/aapt2" compile --dir res -o res.zip
"$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml --java gen -o base.apk res.zip
javac --release 11 -cp "$platform" -d classes $(find src gen -name '*.java')
"$tools/d8" --min-api 26 --lib "$platform" --output . $(find classes -name '*.class')
zip -q base.apk classes.dex
"$tools/zipalign" -f 4 base.apk "$out"
keytool -genkeypair -keystore k.jks -storepass android -keypass android -alias k -keyalg RSA -dname CN=sample -validity 99 2>/dev/null
"$tools/apksigner" sign --ks k.jks --ks-pass pass:android "$out"
