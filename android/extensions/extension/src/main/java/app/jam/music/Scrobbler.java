package app.jam.music;

import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Sends what is played to Last.fm, by the rules of its documentation ("Scrobbling 2.0"): a song longer than 30 seconds
 * counts once half of it, or four minutes, was heard. Plays wait in {@link Store} until Last.fm has them, with the time
 * they began. Without an API key of the user's own, the calls go through the relay of dagkan's Last.fm Scrobbler
 * (github.com/dagkan/lastfm-scrobbler, MIT), which adds its application's key and signature.
 */
final class Scrobbler {
    private static final long RETRY_MS = 5 * 60_000;
    private static final int MOST_WAITING = 500;
    private static final int BATCH = 50;  // Last.fm's limit

    /** One hearing of a song. */
    private static final class Play {
        final Song song;
        long beganAt;  // the hour of its first sound
        long durationMs;
        long heardMs;
        long since = -1;  // when it began to sound, on the clock that only goes forward; -1 while paused
        long position;     // where it stood at {@link #seenAt}
        long seenAt;
        boolean counted;
        boolean announced;

        Play(Song song) {
            this.song = song;
        }

        long heard(long now) {
            return heardMs + (since < 0 ? 0 : now - since);
        }

        /** Where it stands now, if nobody moved it. */
        long expected(long now) {
            return position + (since < 0 ? 0 : now - seenAt);
        }

        /** What has to be heard; -1 when the song is too short to count. */
        long needed() {
            if (durationMs == 0) return 240_000;  // not known yet
            return durationMs <= 30_000 ? -1 : Math.min(durationMs / 2, 240_000);
        }
    }

    private static Play play;
    private static boolean sending;
    private static int batch = BATCH;
    private static final Runnable look = () -> count(SystemClock.elapsedRealtime());
    private static final Runnable send = Scrobbler::send;

    private Scrobbler() {}

    static boolean signedIn() {
        JSONObject session = Store.object("lastfm.session");
        return session != null && !session.optString("key").isEmpty() && session.optString("via").equals(via());
    }

    /** A session belongs to the application it was given to. */
    private static String via() {
        return ownKey().isEmpty() ? "relay" : ownKey();
    }

    private static String ownKey() {
        String key = Store.text("lastfm.key", "").trim();
        return key.isEmpty() || Store.text("lastfm.secret", "").trim().isEmpty() ? "" : key;
    }

    static void settingsChanged() {
        Jam.work.removeCallbacks(send);
        Jam.work.post(send);
    }

    // --- What is heard ----------------------------------------------------------------------------------------------

    static void follow(Song song) {
        long now = SystemClock.elapsedRealtime();
        if (song == null) {
            count(now);
            play = null;
            return;
        }
        boolean again = play != null && play.counted && song.positionMs < 10_000 && play.expected(now) > Math.max(30_000, play.durationMs / 2);
        if (play == null || !play.song.id().equals(song.id()) || again) {
            count(now);
            play = new Play(song);
        }
        if (song.durationMs > 0) play.durationMs = song.durationMs;
        if (song.playing && play.since < 0) {
            play.since = now;
            if (play.beganAt == 0) play.beganAt = System.currentTimeMillis();
        }
        if (!song.playing && play.since >= 0) {
            play.heardMs += now - play.since;
            play.since = -1;
        }
        play.position = song.positionMs;
        play.seenAt = now;
        count(now);
        announce(song);
    }

    private static void count(long now) {
        Jam.work.removeCallbacks(look);
        if (play == null || play.counted) return;
        long needed = play.needed();
        if (needed < 0) return;
        long left = needed - play.heard(now);
        if (left > 0) {
            if (play.since >= 0) Jam.work.postDelayed(look, left + 50);
            return;
        }
        play.counted = true;
        if (!Store.flag("lastfm.on", true) || !signedIn() || play.song.artist.isEmpty()) return;
        try {
            JSONArray waiting = Store.array("lastfm.waiting");
            waiting.put(new JSONObject().put("artist", play.song.artist).put("track", play.song.title).put("album", play.song.album)
                    .put("timestamp", play.beganAt / 1000).put("duration", play.durationMs / 1000));
            while (waiting.length() > MOST_WAITING) waiting.remove(0);
            Store.set("lastfm.waiting", waiting);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        Log.i(Jam.TAG, "Last.fm: counted " + play.song.title);
        send();
    }

    private static void announce(Song song) {
        if (play.announced || !song.playing || song.artist.isEmpty()) return;
        if (!Store.flag("lastfm.on", true) || !Store.flag("lastfm.nowPlaying", true) || !signedIn()) return;
        play.announced = true;
        Map<String, String> values = new LinkedHashMap<>();
        values.put("artist", song.artist);
        values.put("track", song.title);
        if (!song.album.isEmpty()) values.put("album", song.album);
        if (play.durationMs > 0) values.put("duration", String.valueOf(play.durationMs / 1000));
        Jam.net.execute(() -> call("track.updateNowPlaying", values, true));
    }

    // --- What is sent -----------------------------------------------------------------------------------------------

    private static void send() {
        Jam.work.removeCallbacks(send);
        JSONArray waiting = Store.array("lastfm.waiting");
        if (sending || !NowPlaying.here() || waiting.length() == 0 || !Store.flag("lastfm.on", true) || !signedIn()) return;
        int count = Math.min(batch, waiting.length());
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            JSONObject one = waiting.optJSONObject(i);
            for (String name : new String[] {"artist", "track", "album", "timestamp", "duration"}) {
                String value = one == null ? "" : one.optString(name);
                if (!value.isEmpty() && !value.equals("0")) values.put(name + "[" + i + "]", value);
            }
        }
        sending = true;
        Jam.net.execute(() -> {
            Http.Answer answer = call("track.scrobble", values, true);
            Jam.work.post(() -> sent(count, answer));
        });
    }

    private static void sent(int count, Http.Answer answer) {
        sending = false;
        JSONObject body = answer.json();
        int error = body.optInt("error");
        // The relay answers 200 whatever Last.fm said: only Last.fm's receipt counts.
        boolean taken = answer.status == 200 && body.has("scrobbles");
        if (error == 4 || error == 9 || error == 14 || error == 17) {
            Store.set("lastfm.session", null);
            Jam.say("Last.fm signed Jam out. Connect again in Jam's settings; your plays wait.");
            return;
        }
        boolean refused = error == 6 || error == 7;
        if (refused && count > 1) {  // one of them is bad: one by one, to find which
            batch = 1;
            send();
            return;
        }
        if (!taken && !refused) {
            Log.i(Jam.TAG, "Last.fm did not take the plays (" + answer.status + ", error " + error + "): again in 5 minutes");
            Jam.work.postDelayed(send, RETRY_MS);
            return;
        }
        JSONArray rest = Store.array("lastfm.waiting");
        for (int i = 0; i < count && rest.length() > 0; i++) rest.remove(0);
        Store.set("lastfm.waiting", rest);
        if (taken) {
            Store.set("lastfm.total", Store.number("lastfm.total", 0) + count);
            Log.i(Jam.TAG, "Last.fm: " + count + " sent");
        }
        if (rest.length() == 0) batch = BATCH;
        else send();
    }

    /** Off the work thread. With the user's own key Jam signs and talks to Last.fm; without, the relay does both. */
    private static Http.Answer call(String method, Map<String, String> values, boolean withSession) {
        Map<String, String> all = new TreeMap<>(values);
        all.put("method", method);
        if (withSession) {
            JSONObject session = Store.object("lastfm.session");
            if (session == null) return new Http.Answer(0, "signed out");
            all.put("sk", session.optString("key"));
        }
        String key = ownKey();
        if (key.isEmpty()) {
            if (!method.equals("auth.getToken")) all.put("_sign", "1");
            return Http.form(Jam.address("relay", "https://proxy.lastfm.spacechild.dev/"), all);
        }
        all.put("api_key", key);
        all.put("api_sig", signature(all, Store.text("lastfm.secret", "").trim()));
        all.put("format", "json");
        return Http.form(Jam.address("lastfm", "https://ws.audioscrobbler.com/2.0/"), all);
    }

    /** Last.fm's signature: names and values in the names' order, then the secret, in MD5. */
    static String signature(Map<String, String> sorted, String secret) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> entry : new TreeMap<>(sorted).entrySet()) text.append(entry.getKey()).append(entry.getValue());
        try {
            StringBuilder out = new StringBuilder();
            for (byte part : MessageDigest.getInstance("MD5").digest(text.append(secret).toString().getBytes("UTF-8"))) {
                out.append(String.format("%02x", part));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException | java.io.UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    // --- The account ------------------------------------------------------------------------------------------------

    static void signOut() {
        Store.set("lastfm.session", null);
        Jam.changed();
    }

    /** One sign-in: a token, Last.fm's page in the browser, then the session once the user allowed it. */
    static final class SignIn {
        private static final String PAGE = "https://www.last.fm/api/auth/";
        private static final long EVERY_MS = 4000;
        private static final long FOR_MS = 10 * 60_000;

        private final Discord.SignIn.Teller teller;
        private String token;
        private long until;
        private boolean stopped;
        private final Runnable ask = this::ask;

        SignIn(Discord.SignIn.Teller teller) {
            this.teller = teller;
        }

        void start() {
            tell("Asking Last.fm\u2026", false);
            Jam.net.execute(() -> {
                JSONObject body = call("auth.getToken", new LinkedHashMap<>(), false).json();
                token = body.optString("token");
                String page = ownKey().isEmpty() ? body.optString("_authUrl") : PAGE + "?api_key=" + Http.encode(ownKey()) + "&token=" + Http.encode(token);
                if (token.isEmpty() || !page.startsWith(PAGE)) {
                    Log.w(Jam.TAG, "Last.fm gave no token: error " + body.optInt("error"));
                    tell("Last.fm's sign-in could not be reached. Try again in a moment.", true);
                    token = "";
                    return;
                }
                if (!Jam.browse(page)) {
                    tell("No browser could open Last.fm's page.", true);
                    return;
                }
                until = System.currentTimeMillis() + FOR_MS;
                tell("Press \"Yes, allow access\" on Last.fm's page, then come back.", false);
                Jam.work.postDelayed(ask, EVERY_MS);
            });
        }

        void hurry() {
            if (token == null || token.isEmpty() || stopped) return;
            Jam.work.removeCallbacks(ask);
            Jam.work.post(ask);
        }

        void stop() {
            stopped = true;
            Jam.work.removeCallbacks(ask);
        }

        private void ask() {
            if (stopped) return;
            Jam.net.execute(() -> {
                if (stopped) return;
                Map<String, String> values = new LinkedHashMap<>();
                values.put("token", token);
                JSONObject session = call("auth.getSession", values, false).json().optJSONObject("session");
                if (session != null && !session.optString("key").isEmpty()) {
                    stopped = true;
                    try {
                        Store.set("lastfm.session", new JSONObject().put("name", session.optString("name"))
                                .put("key", session.optString("key")).put("via", via()));
                    } catch (JSONException e) {
                        throw new IllegalStateException(e);
                    }
                    Jam.changed();
                    tell("Connected to Last.fm as " + session.optString("name") + ".", true);
                } else if (System.currentTimeMillis() > until) {
                    stopped = true;
                    tell("Last.fm was not allowed in time. Connect again.", true);
                } else {
                    Jam.work.removeCallbacks(ask);
                    Jam.work.postDelayed(ask, EVERY_MS);
                }
            });
        }

        private void tell(String text, boolean over) {
            Jam.main.post(() -> teller.tell(text, over));
        }
    }
}
