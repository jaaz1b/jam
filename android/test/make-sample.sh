#!/bin/bash
# A stand-in for Apple Music: an empty app with its package name, Apple's colours and a few animations. Needs the
# Android SDK (ANDROID_HOME). Usage: make-sample.sh <out.apk>
set -euo pipefail
out=$(realpath -m "$1")
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
platform=$(ls -d "$ANDROID_HOME"/platforms/android-* | sort -V | tail -1)/android.jar
work=$(mktemp -d); cd "$work"
mkdir -p res/values res/values-night res/anim res/drawable src
cat > AndroidManifest.xml <<'X'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.apple.android.music" android:versionCode="9999" android:versionName="9.9.9">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="34"/>
  <application android:label="Sample"><activity android:name=".Main" android:exported="true"/></application>
</manifest>
X
cat > res/values/colors.xml <<'X'
<resources><color name="system_pink">#FA2D48</color><color name="background_color">#FFFFFF</color><color name="error_color">#FA2D48</color></resources>
X
cat > res/values-night/colors.xml <<'X'
<resources><color name="background_color">#000000</color><color name="error_color">#FA2D48</color><color name="system_pink">#FA2D48</color></resources>
X
echo '<resources><integer name="config_mediumAnimTime">400</integer><integer name="columns">300</integer></resources>' > res/values/integers.xml
echo '<alpha xmlns:android="http://schemas.android.com/apk/res/android" android:fromAlpha="0" android:toAlpha="1" android:duration="300"/>' > res/anim/fade_in.xml
echo '<shape xmlns:android="http://schemas.android.com/apk/res/android"><solid android:color="#FA2D48"/></shape>' > res/drawable/pill.xml
echo 'package com.apple.android.music; public class Main extends android.app.Activity {}' > src/Main.java
"$tools/aapt2" compile --dir res -o res.zip
"$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml -o base.apk res.zip
javac --release 11 -cp "$platform" -d classes src/Main.java
"$tools/d8" --lib "$platform" --output . classes/com/apple/android/music/Main.class
zip -q base.apk classes.dex
"$tools/zipalign" -f 4 base.apk "$out"
keytool -genkeypair -keystore k.jks -storepass android -keypass android -alias k -keyalg RSA -dname CN=sample -validity 99 2>/dev/null
"$tools/apksigner" sign --ks k.jks --ks-pass pass:android "$out"
