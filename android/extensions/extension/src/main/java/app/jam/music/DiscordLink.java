package app.jam.music;

import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * Keeps a connection to Discord while there is something to show, and two minutes more, so that a pause does not sign the
 * account off and on. Everything but the waiting for messages happens on Jam's work thread.
 */
final class DiscordLink {
    static final String OFF = "off";
    static final String CONNECTING = "connecting";
    static final String ONLINE = "online";
    static final String NETWORK = "network";
    /** Discord refuses the token: a new one is needed. */
    static final String TOKEN = "token";
    /** The application may not show a status: Public Client or the Social SDK is off. */
    static final String APP = "app";

    private static final String NOTHING = "{\"op\":3,\"d\":{\"since\":0,\"activities\":[],\"status\":\"online\",\"afk\":false}}";
    private static final long IDLE_MS = 120_000;
    private static final long FIRST_RETRY_MS = 5_000;
    private static final long LONGEST_RETRY_MS = 120_000;

    /** Told of each change, on the work thread. */
    interface Listener {
        void changed(String state, String user);
    }

    private final Listener listener;
    private final Runnable tick = this::tick;
    private String token = "";
    private String refused = "";
    private String shown;  // null: nothing
    private String state = OFF;
    private long idleSince;
    private long retryMs = FIRST_RETRY_MS;
    private long retryAt;
    private long connectedAt;
    private Line line;

    DiscordLink(Listener listener) {
        this.listener = listener;
    }

    /** One connection: its reader thread, and what is said on it. */
    private final class Line extends Thread {
        private final Gateway talk;
        private volatile WebSocket socket;
        private volatile boolean left;

        Line(String token) {
            super("jam-discord");
            setDaemon(true);
            talk = new Gateway(token, SystemClock.elapsedRealtime(), Store.number("address.gapMs", Gateway.GAP_MS));
        }

        @Override
        public void run() {
            int code = 0;
            try {
                WebSocket opened = new WebSocket(URI.create(Jam.address("gateway", "wss://gateway.discord.gg") + "/?v=10&encoding=json"));
                socket = opened;
                if (left) opened.close();
                for (String text = opened.receive(); text != null; text = opened.receive()) {
                    String message = text;
                    Jam.work.post(() -> heard(this, message));
                }
                code = opened.closeCode();
            } catch (IOException | RuntimeException e) {
                if (!left) Log.i(Jam.TAG, "Discord's line: " + e);
            }
            int reason = code;
            Jam.work.post(() -> ended(this, reason));
        }

        void leave() {
            left = true;
            WebSocket open = socket;
            if (open != null) Jam.net.execute(open::close);
        }
    }

    void show(String withToken, String presence) {
        if (!withToken.equals(token) && line != null) drop();
        token = withToken;
        shown = presence;
        idleSince = 0;
        if (line != null) line.talk.show(presence);
        tick();
    }

    void clear() {
        if (shown == null) return;
        shown = null;
        idleSince = SystemClock.elapsedRealtime();
        if (line != null) line.talk.show(NOTHING);
        tick();
    }

    /** Hangs up now, as after signing out. */
    void stop() {
        shown = null;
        drop();
        Jam.work.removeCallbacks(tick);
        become(OFF, "");
    }

    private void drop() {
        Line old = line;
        line = null;
        if (old != null) old.leave();
    }

    private void tick() {
        Jam.work.removeCallbacks(tick);
        long now = SystemClock.elapsedRealtime();
        if (line == null) {
            if (shown == null || token.isEmpty() || token.equals(refused)) return;
            if (now < retryAt) {
                Jam.work.postDelayed(tick, retryAt - now);
                return;
            }
            become(CONNECTING, "");
            line = new Line(token);
            line.talk.show(shown);
            connectedAt = now;
            line.start();
        }
        if (shown == null && now >= idleSince + IDLE_MS) {
            drop();
            become(OFF, "");
            return;
        }
        List<String> out = new ArrayList<>();
        line.talk.tick(now, out);
        say(out);
        if (line == null) return;
        if (line.talk.over()) {
            Line old = line;
            old.leave();
            ended(old, 0);
            return;
        }
        long next = line.talk.nextTick();
        if (shown == null) next = Math.min(next, idleSince + IDLE_MS);
        Jam.work.postDelayed(tick, Math.max(10, next - now));
    }

    private void heard(Line from, String message) {
        if (from != line) return;
        List<String> out = new ArrayList<>();
        boolean before = line.talk.ready();
        line.talk.receive(message, SystemClock.elapsedRealtime(), out);
        if (!before && line.talk.ready()) {
            Log.i(Jam.TAG, "Discord: the status is on the account");
            become(ONLINE, line.talk.user());
        }
        say(out);
        tick();
    }

    private void say(List<String> messages) {
        Line to = line;
        for (String message : messages) {
            WebSocket socket = to.socket;
            try {
                if (socket != null) socket.send(message);
            } catch (IOException e) {
                return;  // the reader notices too, and has the reason
            }
        }
    }

    private void ended(Line which, int code) {
        if (which != line) return;
        line = null;
        if (code == 4004 || code == 4013 || code == 4014) {
            refused = token;
            become(code == 4004 ? TOKEN : APP, "");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - connectedAt > 60_000) retryMs = FIRST_RETRY_MS;
        retryAt = now + retryMs;
        retryMs = Math.min(retryMs * 2, LONGEST_RETRY_MS);
        become(shown == null ? OFF : NETWORK, "");
        tick();
    }

    private void become(String next, String user) {
        if (next.equals(state)) return;
        state = next;
        listener.changed(next, user);
    }
}
