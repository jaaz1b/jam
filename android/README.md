# Jam patches for Apple Music on Android

Patches for use with [Morphe](https://morphe.software/), after the way
[Spicetify's Android patches](https://github.com/spicetify/morphe-patches) are built. They change your own copy of
Apple Music on your phone. Apple Music is not published here.

| Patch | What it does |
|---|---|
| Jam | Jam's page, with an icon of its own: Discord, Last.fm, themes, speed |
| Jam theme | The theme Apple Music starts with, of Jam's 24: the accent everywhere, pages and panels in Android's dark mode. From Android 11 on, pick another on Jam's page without patching again |
| Quicker animations | Page, menu and fade animations take 40 % of their time (or 25 %, or almost none); those started in code can be changed later on Jam's page |

Spicetify's patches name the internals of one Spotify version. These go by what Apple's builds keep: Android's own calls
(the media session, the animators) and the values in the resources (Apple's pink-red, its dark greys). So they are not
tied to one version. Colours written in its code stay Apple's.

## Use it

1. Install [Morphe Manager](https://morphe.software/) and get your own Apple Music APK or split APK.
2. In Manager: Sources > Add > Remote, then
   `https://raw.githubusercontent.com/jaaz1b/jam/refs/heads/jam-apple-music/android/patches-bundle.json`
3. Pick Apple Music, choose the theme in the options of **Jam theme**, patch, install.
4. Open **Jam** (its icon is beside Apple Music's).
   - **Discord:** type your application ID and press *Sign in with Discord*. Public Client and the Social SDK have to be
     on for the application; no redirect is needed, and neither is the Discord app.
   - **Last.fm:** press *Connect to Last.fm*. No key is needed: the calls go through the relay of
     [dagkan's Last.fm Scrobbler](https://github.com/dagkan/lastfm-scrobbler) (MIT), unless you type a key of your own.

A patched app is signed with your key, not Apple's: the original has to be uninstalled first, which removes its downloads.
Apple Music may refuse to sign in or play when its signature changes. That is not tried yet.

If you use [Jam Presence](https://github.com/jaaz1b/jam/releases) too, turn Apple Music off in it, or Discord gets the
same song twice.

Nothing here touches the subscription, downloads, or copy protection.

Build: `./gradlew buildAndroid` with `GITHUB_ACTOR` and `GITHUB_TOKEN` set (Morphe's plugin comes from GitHub Packages).
The rules, Discord and Last.fm on a plain Java, against
stand-ins of their services (`test/services.py`): `bash test/run.sh`. On an emulator, inside a stand-in of Apple Music:
`test/make-sample.sh`, then `test/emulator.py`, as `.github/workflows/jam-apple-music-android.yml` does.

Jam's code in Apple Music is `extensions/extension`. Its cover search follows Jam Presence's (GPL-3.0).

GPL-3.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE). The build files come from
[MorpheApp/morphe-patches-template](https://github.com/MorpheApp/morphe-patches-template) by way of Spicetify's patches.
This folder is a separate work from the Windows program beside it, which has a licence of its own.
