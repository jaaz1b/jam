"""Jam inside the patched stand-in of Apple Music, on an emulator, used as a person does. Discord, Last.fm and the catalogs
are services.py on this machine: nothing leaves it.

    python3 emulator.py <patched.apk> <folder for pictures and logs>
"""
import base64
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APK, OUT = sys.argv[1], sys.argv[2]
APP = "com.apple.android.music"
PORT = 18080
os.makedirs(OUT, exist_ok=True)
ASKED = os.path.join(OUT, "asked.jsonl")
failures = []


def adb(*args, check=False):
    return subprocess.run(["adb", *args], capture_output=True, text=True, check=check, errors="replace").stdout


def log():
    return adb("logcat", "-d", "-s", "Jam:V", "Sample:V", "AndroidRuntime:E")


def check(what, right, detail=""):
    print(("ok      " if right else "FAILED  ") + what + (f"  [{detail}]" if detail else ""), flush=True)
    if not right:
        failures.append(what)
    return right


def soon(done, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        found = done()
        if found:
            return found
        time.sleep(0.5)
    return done()


def asked(what):
    with open(ASKED, encoding="utf-8") as lines:
        return [one for one in map(json.loads, lines) if one["what"] == what]


def shown():
    return [one["message"]["d"]["activities"] for one in asked("gateway") if one["message"]["op"] == 3]


def lastfm(method):
    return [one for one in asked("lastfm") if one.get("method") == method]


def picture(name):
    with open(os.path.join(OUT, name + ".png"), "wb") as file:
        file.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)


def nodes():
    said = adb("shell", "uiautomator", "dump", "/sdcard/ui.xml", "2>&1")
    try:
        return list(ET.fromstring(adb("shell", "cat", "/sdcard/ui.xml")).iter("node"))
    except ET.ParseError as error:
        print("        no view of the screen:", said.strip()[:200], error, flush=True)
        return []


def see(pattern):
    """What says it, or the field that is named so."""
    return next((n for n in nodes() if re.search(pattern, n.get("text") or "") or re.search(pattern, n.get("content-desc") or "")), None)


def press(pattern):
    """Scrolls to it if it has to."""
    size = list(map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1]))
    for swipe in [None] + [(0.75, 0.35)] * 8 + [(0.35, 0.75)] * 16:
        if swipe:
            adb("shell", "input", "swipe", *(str(int(v)) for v in (size[0] / 2, size[1] * swipe[0], size[0] / 2, size[1] * swipe[1])), "400")
            time.sleep(0.8)
        node = see(pattern)
        if node is not None:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
            if y2 - y1 > 10 and y2 < size[1] * 0.95:
                adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                time.sleep(0.8)
                return True
    return check("finds " + pattern, False)


def open_jam():
    adb("shell", "am", "start", "-W", "-n", f"{APP}/app.jam.music.JamSettings")
    time.sleep(2)
    if "app.jam.music.JamSettings" not in adb("shell", "dumpsys", "activity", "activities").split("topResumedActivity", 1)[-1][:300]:
        print("        Jam's page is not in front:", re.findall(r"topResumedActivity.*", adb("shell", "dumpsys", "activity", "activities"))[:1], flush=True)


def open_music(*extras):
    before = log().count("SEES")
    said = adb("shell", "am", "start", "-W", "-n", f"{APP}/.Main", *extras, "2>&1")
    if "Error" in said or "Exception" in said:
        print("        am start:", said.strip()[:400], flush=True)
    soon(lambda: log().count("SEES") > before, 6)  # it says what it sees each time it comes in front
    time.sleep(1.5)


def play(title, artist, album, duration, position=0, playing=True):
    quoted = lambda text: "'" + text.replace("'", "'\\''") + "'"
    open_music("--es", "title", quoted(title), "--es", "artist", quoted(artist), "--es", "album", quoted(album),
               "--ei", "duration", str(duration), "--ei", "position", str(position), "--ez", "playing", str(playing).lower())


def sees():
    found = re.findall(r"SEES (.*)", log())
    return dict(part.split("=") for part in found[-1].split()) if found else {}


def main():
    open(ASKED, "w").close()
    services = subprocess.Popen([sys.executable, os.path.join(os.path.dirname(__file__), "services.py"), str(PORT), ASKED])
    try:
        adb("wait-for-device")
        adb("shell", "cmd", "uimode", "night", "yes")
        adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
        for browser in ("com.android.chrome", "org.chromium.webview_shell", "com.android.browser"):
            adb("shell", "pm", "disable-user", "--user", "0", browser)
        print(adb("install", "-r", "-g", APK))
        adb("logcat", "-c")

        host = f"http://10.0.2.2:{PORT}"
        setup = {"address.discord": host, "address.gateway": f"ws://10.0.2.2:{PORT}", "address.gapMs": 300, "address.relay": host + "/relay/",
                 "address.itunes": host + "/itunes", "address.deezer": host + "/deezer"}
        open_music("--es", "setup", base64.b64encode(json.dumps(setup).encode()).decode())
        check("Jam starts with Apple Music", soon(lambda: "Jam is in Apple Music (theme Nord, animations 40 %)" in log()))
        seen = sees()
        check("the patch's theme is on", (seen.get("pink"), seen.get("ground"), seen.get("style"), seen.get("pill")) == ("ff88c0d0", "ff2e3440", "ff88c0d0", "ff88c0d0"), str(seen))
        check("a warning stays red", seen.get("error") == "fffa2d48")
        check("animations are quicker, long ones are not", (seen.get("fade"), seen.get("spinner")) == ("160", "5000") and seen.get("scale") in ("0.40", "0.00"), str(seen))
        check("Add to Playlist asks its question on a fresh install", set(re.findall(r"PLAYLIST (\w+)", log())) == {"question"}, str(re.findall(r"PLAYLIST (\w+)", log())))
        picture("1-nord")

        check("Jam has an icon of its own", "app.jam.music.JamSettings" in adb("shell", "cmd", "package", "query-activities", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER"))
        open_jam()
        picture("2-jam")
        press("^Sakura")
        check("the theme picked is on Jam's page", soon(lambda: see("^Sakura, on$") is not None))
        picture("3-jam-sakura")
        open_music()
        seen = sees()
        check("and in Apple Music, without patching again", (seen.get("pink"), seen.get("ground"), seen.get("style"), seen.get("pill")) == ("ffff9ec6", "ff1a1116", "ffff9ec6", "ffff9ec6"), str(seen))
        picture("4-sakura")
        open_jam()
        press("^Apple Music")
        open_music()
        seen = sees()
        check("Apple's own colours come back", (seen.get("pink"), seen.get("ground"), seen.get("pill")) == ("fffa2d48", "ff000000", "fffa2d48"), str(seen))

        open_jam()
        press("^Animations$")
        press("^Almost none$")
        open_music()
        check("the speed picked is on", sees().get("fade") == "20", str(sees()))

        play("Espresso", "Sabrina Carpenter", "Short n' Sweet", 40_000)
        check("Jam follows the player, in its own process", soon(lambda: "following Apple Music's player" in log()))
        check("nothing is asked before a sign-in", os.path.getsize(ASKED) == 0)

        open_jam()
        press("^Discord application ID$")
        adb("shell", "input", "text", "123456789012345678")
        adb("shell", "input", "keyevent", "111")  # the keyboard goes
        check("the application ID is typed", see("^123456789012345678$") is not None)
        press("^Sign in with Discord$")
        check("Discord's page opens", soon(lambda: "PAGE https://discord.com/activate?user_code=ABCD-EFGH" in log()))
        open_jam()
        check("the account shows on Jam's page", soon(lambda: see("Showing on your profile as Zoé") is not None, 40))
        picture("5-discord")
        activity = (shown() or [[{}]])[0]
        activity = activity[0] if activity else {}
        check("the song is on Discord", activity.get("details") == "Espresso" and activity.get("state") == "Sabrina Carpenter" and activity.get("assets", {}).get("large_image") == "mp:external/right", json.dumps(activity))

        press("^Connect to Last.fm$")
        check("Last.fm's page opens", soon(lambda: "PAGE https://www.last.fm/api/auth/?api_key=relays&token=tok" in log()))
        open_jam()
        check("Last.fm is connected", soon(lambda: see("Connected as zoe") is not None, 30))
        picture("6-lastfm")
        play("Nights", "Frank Ocean", "Blonde", 40_000)
        check("what plays is announced", soon(lambda: lastfm("track.updateNowPlaying") and lastfm("track.updateNowPlaying")[-1]["track"] == "Nights"))
        check("the next song is on Discord", soon(lambda: shown() and shown()[-1] and shown()[-1][0]["details"] == "Nights"))
        check("half of it heard, it is scrobbled", soon(lambda: lastfm("track.scrobble"), 40) and lastfm("track.scrobble")[0].get("track[0]") == "Nights")
        play("Nights", "Frank Ocean", "Blonde", 40_000, 30_000, False)
        check("a pause clears Discord", soon(lambda: shown() and shown()[-1] == []))

        open_jam()
        press("^Sign out of Discord$")
        check("signing out reaches Discord", soon(lambda: asked("revoke")))
        time.sleep(3)
        check("the play that had to wait went once more, by one process only", len(lastfm("track.scrobble")) == 2, str(len(lastfm("track.scrobble"))))
        check("nothing unexpected was asked", not asked("unknown"), str(asked("unknown")))
        crash = re.search(r"FATAL EXCEPTION[\s\S]{0,600}", log())
        check("nothing crashed", crash is None, crash.group(0) if crash else "")
    finally:
        services.kill()
        with open(os.path.join(OUT, "logcat.txt"), "w", encoding="utf-8") as file:
            file.write(adb("logcat", "-d"))
    print("emulator: all passed" if not failures else f"{len(failures)} failed: {failures}")
    sys.exit(1 if failures else 0)


main()
