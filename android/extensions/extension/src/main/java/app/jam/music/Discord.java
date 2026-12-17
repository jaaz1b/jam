package app.jam.music;

import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The song on the user's Discord profile, as "Listening to", with their own Discord application and no Discord app. The
 * account is signed in once on Discord's page with its sign-in for devices, which needs no redirect address. On Jam's
 * work thread, in the process that plays.
 */
final class Discord {
    private static final String SCOPE = "openid sdk.social_layer_presence";
    private static final String LOGO = "https://raw.githubusercontent.com/jaaz1b/jam/main/desktop/build/discord-asset-jam.png";
    private static final long DAY_MS = 24L * 3600 * 1000;
    private static final long RETRY_MS = 10 * 60_000;
    private static final long COVER_WAIT_MS = 2500;  // Discord keeps the first picture it is given

    private static final DiscordLink link = new DiscordLink(Discord::became);
    private static final Map<String, String> pictures = new HashMap<>();  // address -> Discord's own address for it
    private static final Map<String, Long> later = new HashMap<>();       // what failed, and when to ask again
    private static final Map<String, Boolean> asking = new HashMap<>();
    private static JSONObject account;
    private static String shown = "";
    private static long shownStart;
    private static String awaited = "";
    private static long awaitedUntil;
    private static long renewAt;

    private Discord() {}

    static String appId() {
        String id = Store.text("discord.app", "").trim();
        return id.matches("\\d{17,20}") ? id : "";
    }

    static boolean signedIn() {
        JSONObject kept = Store.object("discord.account");
        return kept != null && !appId().isEmpty() && kept.optString("id").equals(appId());
    }

    static void settingsChanged() {
        shown = "";
        account = null;
        if (!signedIn()) link.stop();
    }

    // --- What is shown ----------------------------------------------------------------------------------------------

    static void show(Song song) {
        if (account == null && signedIn()) account = Store.object("discord.account");
        if (account == null) return;
        if (song == null || !song.playing && !Store.flag("discord.paused", false)) {
            shown = "";
            link.clear();
            return;
        }
        if (account.optLong("until") - System.currentTimeMillis() < DAY_MS) renew();

        Covers.Found found = Covers.known(song);
        if (found == null) {
            once("cover " + song.id(), () -> Covers.find(song) != null);
            found = Covers.Found.NOTHING;
            if (song.cover.isEmpty() && !waited(song)) return;
        }
        String picture = !song.cover.isEmpty() ? song.cover : !found.cover.isEmpty() ? found.cover : LOGO;
        String onDiscord = pictures.get(picture);
        if (onDiscord == null) {
            String token = account.optString("access");
            once("picture " + picture, () -> {
                String path = askPicture(picture, token);
                if (path != null) Jam.work.post(() -> {
                    if (pictures.size() > 500) pictures.clear();
                    pictures.put(picture, path);
                });
                return path != null;
            });
            if (asking.containsKey("picture " + picture)) return;
        }
        try {
            long start = System.currentTimeMillis() - song.positionMs;
            JSONObject activity = activity(song, found.link, onDiscord == null ? "" : onDiscord);
            String same = activity.toString();
            boolean timed = song.playing && Store.flag("discord.progress", true) && song.durationMs > 0;
            if (same.equals(shown) && (!timed || Math.abs(start - shownStart) < 2000)) return;
            shown = same;
            shownStart = start;
            if (timed) activity.put("timestamps", new JSONObject().put("start", start).put("end", start + song.durationMs));
            link.show(account.optString("access"), new JSONObject().put("op", 3).put("d", new JSONObject()
                    .put("since", 0).put("afk", false).put("status", "online")
                    .put("activities", new JSONArray().put(activity))).toString());
            Log.i(Jam.TAG, "Discord: " + song.title + " by " + song.artist);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JSONObject activity(Song song, String songLink, String picture) throws JSONException {
        String line = Store.text("discord.line", "state");
        JSONObject activity = new JSONObject().put("name", "Apple Music").put("type", 2)
                .put("status_display_type", line.equals("details") ? 2 : line.equals("name") ? 0 : 1)
                .put("details", fit(song.title))
                .put("state", fit(song.artist.isEmpty() ? "Apple Music" : song.artist));
        if (!songLink.isEmpty()) activity.put("details_url", songLink);
        JSONObject assets = new JSONObject().put("large_text", fit(song.album.isEmpty() ? "Apple Music" : song.album));
        if (!picture.isEmpty()) assets.put("large_image", picture);
        activity.put("assets", assets);
        if (Store.flag("discord.button", true)) {
            String to = !songLink.isEmpty() ? songLink : "https://music.apple.com/search?term=" + Uri.encode(song.artist + " " + song.title);
            if (to.length() <= 512) {
                activity.put("buttons", new JSONArray().put("Listen on Apple Music"));
                activity.put("metadata", new JSONObject().put("button_urls", new JSONArray().put(to)));
            }
        }
        return activity;
    }

    /** Discord takes 2 to 128 characters. */
    private static String fit(String text) {
        if (text.length() < 2) return text + "\u200b\u200b";
        if (text.length() <= 120) return text;
        int end = Character.isHighSurrogate(text.charAt(118)) ? 118 : 119;
        return text.substring(0, end) + "\u2026";
    }

    /** False while a song's cover is worth a moment's wait. */
    private static boolean waited(Song song) {
        long now = System.currentTimeMillis();
        if (!awaited.equals(song.id())) {
            awaited = song.id();
            awaitedUntil = now + COVER_WAIT_MS;
            Jam.work.postDelayed(NowPlaying::again, COVER_WAIT_MS + 50);
        }
        return now >= awaitedUntil;
    }

    private interface Try {
        /** Off the work thread; false to ask again in ten minutes. */
        boolean go();
    }

    private static void once(String what, Try task) {
        Long when = later.get(what);
        if (asking.containsKey(what) || when != null && System.currentTimeMillis() < when) return;
        asking.put(what, true);
        Jam.net.execute(() -> {
            boolean done = task.go();
            Jam.work.post(() -> {
                asking.remove(what);
                if (later.size() > 500) later.clear();
                if (!done) later.put(what, System.currentTimeMillis() + RETRY_MS);
                NowPlaying.again();
            });
        });
    }

    /** Discord shows a picture from the web through an address of its own; null when it gave none. */
    private static String askPicture(String picture, String token) {
        try {
            Http.Answer answer = Http.json(Jam.address("discord", "https://discord.com") + "/api/v9/applications/" + appId() + "/external-assets",
                    new JSONObject().put("urls", new JSONArray().put(picture)), token);
            JSONObject first = answer.status == 200 ? answer.list().optJSONObject(0) : null;
            String path = first == null ? "" : first.optString("external_asset_path");
            if (path.isEmpty()) Log.i(Jam.TAG, "Discord did not take the cover (" + answer.status + ")");
            return path.isEmpty() ? null : "mp:" + path;
        } catch (JSONException e) {
            return null;
        }
    }

    // --- The account ------------------------------------------------------------------------------------------------

    private static void became(String state, String user) {
        Store.set("discord.state", state);
        if (!user.isEmpty()) Store.set("discord.user", user);
        if (state.equals(DiscordLink.TOKEN)) renew();
        if (state.equals(DiscordLink.APP)) Jam.say("Discord does not let this application show a status. Turn on the Social SDK for it at discord.com/developers, then sign in again.");
    }

    private static Http.Answer token(String path, String... values) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", appId());
        for (int i = 0; i < values.length; i += 2) form.put(values[i], values[i + 1]);
        return Http.form(Jam.address("discord", "https://discord.com") + "/api/v10/oauth2/" + path, form);
    }

    private static void keep(JSONObject answer) {
        try {
            Store.set("discord.account", new JSONObject().put("id", appId())
                    .put("access", answer.getString("access_token"))
                    .put("refresh", answer.optString("refresh_token"))
                    .put("until", System.currentTimeMillis() + answer.optLong("expires_in", 604_800) * 1000));
        } catch (JSONException e) {
            Log.w(Jam.TAG, "Discord's tokens: " + e);
        }
    }

    private static void renew() {
        if (asking.containsKey("renew") || account == null || System.currentTimeMillis() < renewAt) return;
        String refresh = account.optString("refresh");
        asking.put("renew", true);
        Jam.net.execute(() -> {
            Http.Answer answer = token("token", "grant_type", "refresh_token", "refresh_token", refresh);
            JSONObject body = answer.json();
            boolean renewed = answer.status == 200 && body.has("access_token");
            if (renewed) keep(body);
            Jam.work.post(() -> {
                asking.remove("renew");
                if (renewed) {
                    settingsChanged();
                    NowPlaying.again();
                } else if (answer.status == 400 || answer.status == 401) {
                    Store.set("discord.account", null);
                    settingsChanged();
                    Jam.say("Discord signed Jam out. Sign in again in Jam's settings.");
                } else {
                    renewAt = System.currentTimeMillis() + RETRY_MS;
                }
            });
        });
    }

    static void signOut() {
        JSONObject old = Store.object("discord.account");
        Store.set("discord.account", null);
        Store.set("discord.state", null);
        Store.set("discord.user", null);
        if (old != null) Jam.net.execute(() -> token("token/revoke", "token", old.optString("refresh", old.optString("access"))));
        Jam.changed();
    }

    /** One sign-in: a code from Discord, its page in the browser, then the tokens once the user pressed Authorize. */
    static final class SignIn {
        interface Teller {
            /** On the main thread; {@code over}: nothing more comes. */
            void tell(String text, boolean over);
        }

        private final Teller teller;
        private String device;
        private long until;
        private long everyMs;
        private boolean stopped;
        private final Runnable ask = this::ask;

        SignIn(Teller teller) {
            this.teller = teller;
        }

        void start() {
            tell("Asking Discord\u2026", false);
            Jam.net.execute(() -> {
                Http.Answer answer = token("device/authorize", "scope", SCOPE);
                JSONObject code = answer.json();
                device = code.optString("device_code");
                if (answer.status != 200 || device.isEmpty()) {
                    Log.w(Jam.TAG, "Discord gave no code: " + answer.status + " " + code.optString("error"));
                    tell(answer.status >= 400 && answer.status < 500 && answer.status != 429
                            ? "Discord refused the application ID. Check the number, and that Public Client is on in its OAuth2 page at discord.com/developers."
                            : "Discord cannot be reached. Try again in a moment.", true);
                    return;
                }
                until = System.currentTimeMillis() + code.optLong("expires_in", 300) * 1000;
                everyMs = Math.max(1, code.optLong("interval", 5)) * 1000;
                String page = code.optString("verification_uri_complete");
                if (!page.startsWith("https://discord.com/")) page = "https://discord.com/activate?user_code=" + Uri.encode(code.optString("user_code"));
                if (!Jam.browse(page)) {
                    tell("No browser could open Discord's page.", true);
                    return;
                }
                tell("Press Authorize on Discord's page, then come back. If it asks for a code: " + code.optString("user_code"), false);
                Jam.work.postDelayed(ask, everyMs);
            });
        }

        /** Asks now rather than at the next turn, as when the user comes back from the browser. */
        void hurry() {
            if (device == null || device.isEmpty() || stopped) return;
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
                Http.Answer answer = token("token", "grant_type", "urn:ietf:params:oauth:grant-type:device_code", "device_code", device);
                JSONObject body = answer.json();
                String error = body.optString("error");
                if (answer.status == 200 && body.has("access_token")) {
                    stopped = true;
                    keep(body);
                    Jam.changed();
                    tell("Signed in. The song playing shows on your profile.", true);
                } else if (error.equals("access_denied")) {
                    stopped = true;
                    tell("Discord was not allowed.", true);
                } else if (error.equals("expired_token") || System.currentTimeMillis() > until) {
                    stopped = true;
                    tell("Discord was not allowed in time. Sign in again.", true);
                } else {
                    if (error.equals("slow_down")) everyMs += 5000;
                    Jam.work.removeCallbacks(ask);
                    Jam.work.postDelayed(ask, everyMs);
                }
            });
        }

        private void tell(String text, boolean over) {
            Jam.main.post(() -> teller.tell(text, over));
        }
    }
}
