package app.jam.music;

import android.content.Context;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.Callable;

/** Discord and Last.fm on a plain Java, against services.py: FeaturesTest <port> <its log> <empty folder> */
public final class FeaturesTest {
    private static File log;
    private static int failures;

    private static void check(String what, boolean right) {
        System.out.println((right ? "ok      " : "FAILED  ") + what);
        if (!right) failures++;
    }

    private static List<JSONObject> asked(String what) throws Exception {
        List<JSONObject> found = new ArrayList<>();
        for (String line : Files.readAllLines(log.toPath())) {
            JSONObject one = new JSONObject(line);
            if (one.getString("what").equals(what)) found.add(one);
        }
        return found;
    }

    private static List<JSONObject> lastfm(String method) throws Exception {
        List<JSONObject> found = asked("lastfm");
        found.removeIf(one -> !one.optString("method").equals(method));
        return found;
    }

    private static List<JSONObject> shown() throws Exception {
        List<JSONObject> found = new ArrayList<>();
        for (JSONObject one : asked("gateway")) {
            if (one.getJSONObject("message").getInt("op") == 3) found.add(one.getJSONObject("message").getJSONObject("d"));
        }
        return found;
    }

    private static boolean soon(Callable<Boolean> done) throws Exception {
        for (int i = 0; i < 400; i++) {
            if (done.call()) return true;
            Thread.sleep(25);
        }
        return false;
    }

    private static Song song(String title, String artist, String album, long durationMs, long positionMs, boolean playing) {
        return new Song(title, artist, album, "", "", durationMs, positionMs, playing);
    }

    public static void main(String[] args) throws Exception {
        log = new File(args[1]);
        Jam.app = new Context(new File(args[2]));
        Store.open(Jam.app);
        String base = "http://127.0.0.1:" + args[0];
        Store.set("address.discord", base);
        Store.set("address.gateway", "ws://127.0.0.1:" + args[0]);
        Store.set("address.gapMs", 300);
        Store.set("address.relay", base + "/relay/");
        Store.set("address.itunes", base + "/itunes");
        Store.set("address.deezer", base + "/deezer");

        check("Last.fm's signature", Scrobbler.signature(new TreeMap<>(java.util.Map.of("method", "auth.getSession", "api_key", "xxxxxxxxxx", "token", "yyyyyy")), "ilovecher")
                .equals(md5("api_keyxxxxxxxxxxmethodauth.getSessiontokenyyyyyyilovecher")));
        check("a title's extras go", Covers.plain("Halo (feat. X) - 2011 Remaster").equals("Halo") && Covers.same("Beyonc\u00e9!").equals("beyonce"));

        NowPlaying.play(song("Espresso", "Sabrina Carpenter", "Short n' Sweet", 200_000, 5_000, true));
        Thread.sleep(400);
        check("nothing is asked before a sign-in", log.length() == 0);

        Store.set("discord.app", "123456789012345678");
        List<String> told = new ArrayList<>();
        new Discord.SignIn((text, over) -> told.add(text)).start();
        check("Discord's page opens", soon(() -> Jam.pages.contains("https://discord.com/activate?user_code=ABCD-EFGH")));
        check("the code asked is the user's application's", asked("device").get(0).getString("client_id").equals("123456789012345678")
                && asked("device").get(0).getString("scope").equals("openid sdk.social_layer_presence"));
        check("the song shows after Authorize", soon(() -> shown().size() == 1));
        JSONObject activity = shown().get(0).getJSONArray("activities").getJSONObject(0);
        check("with its cover, link and time", activity.getJSONObject("assets").getString("large_image").equals("mp:external/right")
                && activity.getString("details_url").equals("https://music.apple.com/us/album/espresso/1?i=2")
                && activity.getString("details").equals("Espresso") && activity.getString("state").equals("Sabrina Carpenter") && activity.getInt("type") == 2
                && activity.getJSONObject("timestamps").getLong("end") - activity.getJSONObject("timestamps").getLong("start") == 200_000
                && activity.getJSONObject("metadata").getJSONArray("button_urls").getString(0).endsWith("?i=2"));
        check("the account is named", soon(() -> Store.text("discord.user", "").equals("Zo\u00e9")) && Store.text("discord.state", "").equals("online"));

        NowPlaying.play(song("Espresso", "Sabrina Carpenter", "Short n' Sweet", 200_000, 5_200, true));
        Thread.sleep(700);
        check("the same thing is not sent twice", shown().size() == 1);
        NowPlaying.play(song("Nights", "Frank Ocean", "Blonde", 300_000, 0, true));
        check("the next song, with Deezer's cover", soon(() -> shown().size() == 2)
                && shown().get(1).getJSONArray("activities").getJSONObject(0).getJSONObject("assets").getString("large_image").equals("mp:external/nights"));
        NowPlaying.play(song("Nights", "Frank Ocean", "Blonde", 300_000, 9_000, false));
        check("a pause clears it", soon(() -> shown().size() == 3 && shown().get(2).getJSONArray("activities").length() == 0));
        Thread.sleep(2500);
        check("the line is kept alive, and is still the first", asked("gateway open").size() == 1
                && asked("gateway").stream().anyMatch(one -> one.optJSONObject("message").optInt("op") == 1));
        SystemClock.ahead += 121_000;
        check("and let go after two minutes", soon(() -> asked("gateway goodbye").size() == 1) && soon(() -> Store.text("discord.state", "").equals("off")));

        JSONObject account = Store.object("discord.account").put("access", "stale");
        Store.set("discord.account", account);
        Jam.changed();
        NowPlaying.play(song("Nights", "Frank Ocean", "Blonde", 300_000, 9_000, true));
        check("a refused token is renewed by itself", soon(() -> shown().size() == 4) && Store.object("discord.account").getString("access").equals("fresh"));

        new Scrobbler.SignIn((text, over) -> told.add(text)).start();
        check("Last.fm's page opens", soon(() -> Jam.pages.contains("https://www.last.fm/api/auth/?api_key=relays&token=tok")));
        for (int i = 0; i < 2; i++) {
            Thread.sleep(300);
            SystemClock.ahead += 4_000;
        }
        check("and connects", soon(() -> Scrobbler.signedIn() && Store.object("lastfm.session").getString("name").equals("zoe")));
        check("what plays is announced", soon(() -> lastfm("track.updateNowPlaying").size() == 1));
        long began = System.currentTimeMillis() / 1000;

        Song demo = song("Demo", "Me", "", 100_000, 0, true);
        NowPlaying.play(demo);
        Thread.sleep(200);
        SystemClock.ahead += 40_000;
        Thread.sleep(300);
        check("40 s of 100 do not count", lastfm("track.scrobble").isEmpty());
        NowPlaying.play(song("Demo", "Me", "", 100_000, 40_000, false));
        Thread.sleep(200);
        SystemClock.ahead += 600_000;
        Thread.sleep(300);
        check("nor do ten minutes of pause", lastfm("track.scrobble").isEmpty());
        NowPlaying.play(song("Demo", "Me", "", 100_000, 40_000, true));
        Thread.sleep(200);
        SystemClock.ahead += 11_000;
        check("half of it does", soon(() -> lastfm("track.scrobble").size() == 1));
        JSONObject sent = lastfm("track.scrobble").get(0);
        check("signed by the relay, at the hour it began", sent.getString("track[0]").equals("Demo") && sent.getString("_sign").equals("1")
                && sent.getString("sk").equals("sess") && !sent.has("api_key") && Math.abs(sent.getLong("timestamp[0]") - began) < 5);
        Thread.sleep(300);
        check("without Last.fm's receipt the play waits", Store.array("lastfm.waiting").length() == 1);
        SystemClock.ahead += 301_000;
        check("and goes later", soon(() -> Store.array("lastfm.waiting").length() == 0) && lastfm("track.scrobble").size() == 2);

        NowPlaying.play(song("Demo", "Me", "", 100_000, 700, true));
        Thread.sleep(200);
        SystemClock.ahead += 51_000;
        check("the same song again is another play", soon(() -> lastfm("track.scrobble").size() == 3));
        NowPlaying.play(song("Jingle", "Me", "", 20_000, 0, true));
        Thread.sleep(200);
        SystemClock.ahead += 19_000;
        Thread.sleep(400);
        check("a song under 30 seconds never counts", lastfm("track.scrobble").size() == 3);

        Discord.signOut();
        check("signing out tells Discord and hangs up", soon(() -> asked("revoke").size() == 1) && soon(() -> Store.text("discord.state", "off").equals("off")));
        check("nothing unexpected was asked", asked("unknown").isEmpty());
        System.out.println(failures == 0 ? "features: all passed" : failures + " failed; told: " + told + " said: " + Jam.said);
        System.exit(failures == 0 ? 0 : 1);
    }

    private static String md5(String text) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte part : java.security.MessageDigest.getInstance("MD5").digest(text.getBytes("UTF-8"))) out.append(String.format("%02x", part));
        return out.toString();
    }
}
