# Jam patches for Apple Music on Android

Patches for use with [Morphe](https://morphe.software/), after the way
[Spicetify's Android patches](https://github.com/spicetify/morphe-patches) are built. They change your own copy of
Apple Music on your phone. Apple Music is not published here.

| Patch | What it does |
|---|---|
| Jam theme | One of Jam's 24 themes, chosen in the patch's options: the accent everywhere, pages and panels in Android's dark mode |
| Quicker animations | Page, menu and fade animations take 40 % of their time (or 25 %, or almost none) |

Spicetify's patches name the internals of one Spotify version. These go by the values in Apple Music's resources (its
pink-red, its dark greys, its durations), so they are not tied to one version. Colours written in its code stay Apple's.

## Use it

1. Install [Morphe Manager](https://morphe.software/) and get your own Apple Music APK or split APK.
2. In Manager: Sources > Add > Remote, then
   `https://raw.githubusercontent.com/jaaz1b/jam/refs/heads/jam-apple-music/android/patches-bundle.json`
3. Pick Apple Music, choose the theme in the options of **Jam theme**, patch, install.

A patched app is signed with your key, not Apple's: the original has to be uninstalled first, which removes its downloads.
Apple Music may refuse to sign in or play when its signature changes. That is not tried yet.

Nothing here touches the subscription, downloads, or copy protection.

**Discord:** [Jam Presence](https://github.com/jaaz1b/jam/releases) does it without changing Apple Music.

Build: `./gradlew buildAndroid` with `GITHUB_ACTOR` and `GITHUB_TOKEN` set (Morphe's plugin comes from GitHub Packages).
Rules alone: `sh test/run.sh`.

GPL-3.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE). The build files come from
[MorpheApp/morphe-patches-template](https://github.com/MorpheApp/morphe-patches-template) by way of Spicetify's patches.
This folder is a separate work from the Windows program beside it, which has a licence of its own.
