package app.jam.music;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * One conversation with Discord's gateway: what is said and when, nothing about how it travels. After Discord's own
 * documentation ("Gateway"). Times are milliseconds on a clock that only goes forward.
 */
final class Gateway {
    static final long GAP_MS = 4000;  // Discord takes 5 updates in 20 s
    private static final long HELLO_WITHIN_MS = 15_000;

    private final String token;
    private final long gapMs;
    private final long helloBy;
    private long beatMs;
    private long nextBeat;
    private boolean unanswered;
    private Object sequence = JSONObject.NULL;
    private boolean ready;
    private boolean over;
    private String user = "";
    private String waiting;
    private long shownAt = Long.MIN_VALUE / 2;

    Gateway(String token, long now, long gapMs) {
        this.token = token;
        this.gapMs = gapMs;
        this.helloBy = now + HELLO_WITHIN_MS;
    }

    /** To show from now on; only the latest goes out, once Discord is ready. */
    void show(String presence) {
        waiting = presence;
    }

    boolean ready() {
        return ready;
    }

    /** Discord asked for a new connection, or went silent. */
    boolean over() {
        return over;
    }

    String user() {
        return user;
    }

    /** A message from Discord; what there is to answer goes in {@code out}. */
    void receive(String text, long now, List<String> out) {
        try {
            JSONObject message = new JSONObject(text);
            if (!message.isNull("s")) sequence = message.get("s");
            JSONObject data = message.optJSONObject("d");
            switch (message.optInt("op", -1)) {
                case 10:  // hello
                    beatMs = Math.max(1000, data == null ? 41_250 : data.optLong("heartbeat_interval", 41_250));
                    nextBeat = now + beatMs / 2;
                    out.add(new JSONObject().put("op", 2).put("d", new JSONObject()
                            .put("token", "Bearer " + token)
                            .put("intents", 0)
                            .put("compress", false)
                            .put("properties", new JSONObject().put("os", "android").put("browser", "Jam").put("device", "Jam"))).toString());
                    break;
                case 1:
                    out.add(heartbeat());
                    break;
                case 11:
                    unanswered = false;
                    break;
                case 7:  // reconnect
                case 9:  // invalid session
                    over = true;
                    return;
                case 0:
                    if ("READY".equals(message.optString("t"))) {
                        JSONObject who = data == null ? null : data.optJSONObject("user");
                        if (who != null) user = who.isNull("global_name") ? who.optString("username") : who.optString("global_name");
                        ready = true;
                    }
                    break;
                default:
                    break;
            }
        } catch (JSONException e) {
            return;  // not for us
        }
        tick(now, out);
    }

    /** What is due now. */
    void tick(long now, List<String> out) {
        if (over) return;
        if (beatMs == 0) {
            over = now >= helloBy;
            return;
        }
        if (now >= nextBeat) {
            if (unanswered) {
                over = true;
                return;
            }
            out.add(heartbeat());
            unanswered = true;
            nextBeat = now + beatMs;
        }
        if (ready && waiting != null && now >= shownAt + gapMs) {
            out.add(waiting);
            waiting = null;
            shownAt = now;
        }
    }

    /** When {@link #tick} has something to do, if nothing comes before. */
    long nextTick() {
        if (beatMs == 0) return helloBy;
        return ready && waiting != null ? Math.min(nextBeat, shownAt + gapMs) : nextBeat;
    }

    private String heartbeat() {
        try {
            return new JSONObject().put("op", 1).put("d", sequence).toString();
        } catch (JSONException e) {
            throw new AssertionError(e);
        }
    }
}
