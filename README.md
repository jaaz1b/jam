# Jam for Apple Music

Apple's own Apple Music app for Windows, made quicker, with Jam's themes, a Discord status and Last.fm scrobbling.
Lossless and Dolby Atmos keep working: it is still Apple's app that plays.

**Install:** download `jam-apple-music-…-windows-x64.zip` from the [releases](https://github.com/jaaz1b/jam/releases)
(tags `jam-apple-music-v…`), unzip the whole folder, run `jam_setup.exe`, then open Apple Music as usual. **Jam** at the
bottom of the sidebar opens the themes and settings. You need Apple Music from the Microsoft Store, on Windows 10 or 11.
The files are not code-signed, so SmartScreen warns about them.

**Uninstall:** Windows Settings > Apps > Jam for Apple Music. Apple Music's own files are never changed.

**Android:** the same features as patches for your own copy of Apple Music, see [android/](android).

## What makes it quicker

| Setting (Jam > Speed) | What it does |
|---|---|
| Apple Music's animations: skip | Apple Music and WinUI are told that Windows' animation effects are off, for this app only. Pages, menus and panes change at once, and endless animations stop asking for frames |
| Closing the window: keep playing in the notification area | Opening it again is immediate |
| Ready Apple Music at sign-in | Its files are read once in the background after you sign in, so the first start finds them in memory |
| Open Apple Music at sign-in, out of sight (off) | It is already open when you want it, for 300 to 500 MB of memory |
| Power saving: always full speed | Windows may not slow it down to save power |
| Network | No wait for a proxy search, and IPv4 first, for songs stuck at 0:00 |
| Themes | Plain colours in place of acrylic layers |

What it cannot change: how fast Apple's servers answer.

## Discord

The status goes to your profile from your own Discord application, over Jam's own sign-in: the Discord app does not have
to be installed. In **Jam > Sound and extensions > Discord status**:

1. Type your **application ID** (discord.com/developers > your application; name it "Apple Music", since Discord shows
   that name). In its OAuth2 page **Public Client** must be on, and the **Social SDK** enabled. No redirect is needed.
   The application made for Jam Presence works as it is.
2. Turn **Sign in with Discord** on and press Authorize on the page that opens, once. Turning it off signs out.

While a song plays, Discord shows you online. The sign-in is kept encrypted for your Windows account.

## Last.fm

Nothing to set up: Last.fm's page opens once, press *Yes, allow access*. The calls go through the relay of
[dagkan's Last.fm Scrobbler](https://github.com/dagkan/lastfm-scrobbler) (MIT), which adds its own application key, so
the scrobbles read as sent by that application, and stop if its author closes it. With a Last.fm key of your own
(last.fm/api/account/create) typed in **Jam > Sound and extensions > Last.fm scrobbler**, Jam talks to Last.fm directly.

## The screen's brightness flickers with Apple Music open

That is G-Sync or FreeSync following the window, on the monitor where it is on; Apple Music does it without Jam too.
NVIDIA Control Panel > Set up G-SYNC > *Enable for full screen mode*. AMD Software > Gaming > Apple Music > AMD FreeSync
off.

## Licence

Based on [Ampify](https://github.com/Shirowwww/ampify) 1.7.3 by Shirowwww, under the PolyForm Noncommercial License
1.0.0, and so is this: free, for noncommercial use, see [LICENSE](LICENSE).

Required Notice: Copyright (c) 2026 Shirowwww (https://github.com/Shirowwww/ampify)

The Windows program stands alone: none of Jam's GPL code is in it. [android/](android) is a separate work, under GPL-3.0. The internal names (`ampify_kernel.dll`, the `Ampify` object of
the extensions) stay Ampify's. Not affiliated with Apple or Ampify.

Taken out of what ships: the Marketplace, the self-update, AutoMix, Sing, AirPlay and the other extensions. Added:
`src/win/speed.*`, `src/launcher/warm_up.*`, `extensions/jam-*`, `apps/jam-menu`, `themes/jam*`
(`tools/make_jam_themes.py`), `bench/windows/cases/70-speed.ps1`, `.github/workflows/jam-apple-music.yml`.
