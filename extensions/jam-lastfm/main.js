// Jam's Last.fm scrobbler, with Last.fm's rules: a song longer than 30 seconds counts once half of it, or 4 minutes, was
// played. Plays that could not be sent wait in storage, in order, and go out later with the time they were played.
//
// After Ampify's scrobbler (Copyright (c) 2026 Shirowwww, PolyForm Noncommercial 1.0.0), with Jam's own Last.fm
// application, a song repeated counted again, refused plays dropped and an ended session noticed.

const API = "https://ws.audioscrobbler.com/2.0/";
const AUTH_PAGE = "https://www.last.fm/api/auth/";
// Without a key here, the calls go through the relay of dagkan's Last.fm Scrobbler (github.com/dagkan/lastfm-scrobbler,
// MIT): it adds its application's key and signature, and passes them on to Last.fm.
const RELAY = "https://proxy.lastfm.spacechild.dev/";
// Jam's own Last.fm application, filled in when a release is packaged (scripts/lastfm-keys.py); empty in the source, and
// then the key and the secret come from the settings, if any.
const JAM_KEY = "";
const JAM_SECRET = "";
const MAX_PENDING = 200;
const ASK_EVERY_MS = 24 * 3600 * 1000;  // the page opens by itself once a day at most
const POLL_MS = 5000;
const POLL_FOR_MS = 10 * 60 * 1000;

const TEXTS = {
  allow: "Allow Jam on the Last.fm page that just opened.",
  connected: "Connected to Last.fm as {name}.",
  late: "Last.fm was not allowed in time. Turn \"Use my Last.fm account\" off and on in Settings > Jam to try again.",
  blocked: "Last.fm's page could not open. Turn \"Use my Last.fm account\" off and on in a few seconds.",
  waiting: "Last.fm is not connected yet. Turn \"Use my Last.fm account\" off and on to open its page again.",
  unreachable: "Last.fm's sign-in could not be reached. Turn \"Use my Last.fm account\" off and on in Settings > Jam to try again.",
  expired: "Last.fm signed Jam out. Turn \"Use my Last.fm account\" off and on in Settings > Jam to connect again.",
  signedOut: "Signed out of Last.fm.",
};
const t = (key, values = {}) => TEXTS[key].replace(/\{(\w+)\}/g, (whole, name) => values[name] ?? whole);

const apiKey = String(Ampify.config.get("api-key", "") || JAM_KEY).trim();
const apiSecret = String(Ampify.config.get("api-secret", "") || JAM_SECRET).trim();
const wantsAccount = Ampify.config.get("connect", true) !== false;
const relayed = apiKey === "" || apiSecret === "";
// A session belongs to the application it was given to: the relay's does not work with a key of one's own.
const via = relayed ? "relay" : "key";
const saved = Ampify.storage.get("session", {});
let sessionKey = wantsAccount && (saved.via || "key") === via ? String(saved.key || "").trim() : "";
const showsNowPlaying = Ampify.config.get("now-playing", true) !== false;
const ready = () => sessionKey !== "";

// Last.fm's api_sig: the parameters sorted by name, joined as "namevalue", followed by the secret, then MD5.
// "format" is not part of it.
function signature(params) {
  const names = Object.keys(params).filter((name) => name !== "format").sort();
  return Ampify.crypto.md5(names.map((name) => name + params[name]).join("") + apiSecret);
}

// Signs and sends a Last.fm call, or has the relay do it. The sign-in calls go without the session.
function call(method, values, withSession = true) {
  const params = relayed ? { method } : { method, api_key: apiKey };
  if (withSession) params.sk = sessionKey;
  for (const name of Object.keys(values)) {
    if (values[name] !== "" && values[name] !== undefined) params[name] = String(values[name]);
  }
  if (relayed) {
    if (method !== "auth.getToken") params._sign = "1";
  } else {
    params.api_sig = signature(params);
    params.format = "json";
  }
  const body = Object.keys(params)
    .map((name) => encodeURIComponent(name) + "=" + encodeURIComponent(params[name]))
    .join("&");
  return Ampify.http.post(relayed ? RELAY : API, body);
}

function parsed(answer) {
  try {
    return JSON.parse(answer.text) || {};
  } catch {
    return {};
  }
}

// Last.fm's desktop sign-in: a token, the page where the user allows it, then the session that token gives.
function connect() {
  if (typeof Ampify.http.open !== "function") {
    Ampify.log("this version cannot open Last.fm's page");
    return;
  }
  call("auth.getToken", {}, false)
    .then((answer) => {
      const { token, _authUrl: relayPage } = parsed(answer);
      const page = relayed ? String(relayPage || "")
        : AUTH_PAGE + "?api_key=" + encodeURIComponent(apiKey) + "&token=" + encodeURIComponent(token);
      if (!token || !page.startsWith(AUTH_PAGE)) {
        Ampify.log("no sign-in token for Last.fm (code " + answer.status + (relayed ? ", through the relay)" : ")"));
        Ampify.notify({ title: "Last.fm", text: t("unreachable") });
        return;
      }
      // open() answers false when a page was opened less than 10 s ago.
      if (!Ampify.http.open(page)) {
        Ampify.notify({ title: "Last.fm", text: t("blocked") });
        return;
      }
      Ampify.storage.set("askedAt", Date.now());
      Ampify.notify({ title: "Last.fm", text: t("allow") });
      waitForSession(token);
    })
    .catch((error) => Ampify.log("Last.fm sign-in failed: " + error));
}

function waitForSession(token) {
  const until = Date.now() + POLL_FOR_MS;
  let asking = false;
  const timer = setInterval(() => {
    if (asking) return;
    if (Date.now() > until) {
      clearInterval(timer);
      Ampify.notify({ title: "Last.fm", text: t("late") });
      return;
    }
    asking = true;
    call("auth.getSession", { token }, false)
      .then((answer) => {
        const session = parsed(answer).session;
        if (!session || !session.key) return;  // not allowed yet
        clearInterval(timer);
        sessionKey = session.key;
        Ampify.storage.set("session", { name: session.name, key: session.key, via });
        Ampify.notify({ title: "Last.fm", text: t("connected", { name: session.name }) });
        flush();
      })
      .catch(() => {})  // asked again at the next tick
      .finally(() => { asking = false; });
  }, POLL_MS);
}

let current = null;  // the song playing: its tags, its length, how long it was heard, where it stood
let sending = false;

function start(state, now) {
  const track = state.track;
  current = {
    id: track.id,
    title: track.title,
    artist: track.artist,
    album: track.album,
    durationMs: state.durationMs || 0,
    positionMs: state.positionMs || 0,
    startedAt: now,
    playedMs: 0,
    since: state.playing ? now : null,
    done: false,
    announced: false,
  };
}

function listenedMs(now) {
  return current.playedMs + (current.since === null ? 0 : now - current.since);
}

// Tells Last.fm what is playing now. Not kept: a miss is made up for by the next song.
function announce(state) {
  if (!ready() || !showsNowPlaying || !state.playing || current.announced || !current.artist || !current.title) return;
  current.announced = true;
  call("track.updateNowPlaying", { artist: current.artist, track: current.title, album: current.album })
    .catch(() => {});
}

// Counts the play once half of the song, or 4 minutes, was heard.
function check(now) {
  if (!current || current.done || current.durationMs <= 30000) return;
  if (listenedMs(now) < Math.min(current.durationMs / 2, 240000)) return;
  current.done = true;
  // Last.fm refuses a play without artist or title for good (a file with no tags).
  if (!current.artist || !current.title) return;
  const pending = Ampify.storage.get("pending", []);
  pending.push({
    artist: current.artist,
    track: current.title,
    album: current.album,
    timestamp: Math.floor(current.startedAt / 1000),
    duration: Math.round(current.durationMs / 1000),
  });
  while (pending.length > MAX_PENDING) pending.shift();
  Ampify.storage.set("pending", pending);
  flush();
}

// What Last.fm's answer means for the play sent: "sent", "refused" (never accepted: dropped), "signedOut", or "later".
// Its errors: 4, 9, 14 and 17 are about the session; 8, 11, 16 and 29 pass; 10, 13 and 26 are about the application.
function outcome(answer) {
  const body = parsed(answer);
  const error = body.error;
  // The relay answers 200 whatever Last.fm said, and so would any page put in its place: only Last.fm's receipt counts.
  if (answer.status === 200 && !error) return relayed && !body.scrobbles ? "later" : "sent";
  if ([4, 9, 14, 17].includes(error)) return "signedOut";
  if ([6, 7].includes(error)) return "refused";
  return "later";
}

// Sends the waiting plays one by one, in order.
function flush() {
  if (!ready() || sending) return;
  const pending = Ampify.storage.get("pending", []);
  if (pending.length === 0) return;
  sending = true;
  call("track.scrobble", pending[0]).then(
    (answer) => {
      sending = false;
      const result = outcome(answer);
      if (result === "signedOut") {
        sessionKey = "";
        Ampify.storage.remove("session");
        Ampify.notify({ title: "Last.fm", text: t("expired") });
        return;
      }
      if (result === "later") {
        Ampify.log("Last.fm did not take the play (code " + answer.status + "), trying again in 5 minutes");
        return;
      }
      if (result === "refused") Ampify.log("Last.fm refused a play for good: dropped");
      const rest = Ampify.storage.get("pending", []);
      rest.shift();
      Ampify.storage.set("pending", rest);
      if (result === "sent") Ampify.storage.set("total", Ampify.storage.get("total", 0) + 1);
      flush();
    },
    // A request that was refused (too many at once) must not stop the later ones.
    (error) => {
      sending = false;
      Ampify.log("the play was not sent (" + error.message + "), trying again in 5 minutes");
    },
  );
}

// Every news of the player, and every 15 s: the clock, the length (often given a moment after the song), a new start.
function follow(state) {
  const now = Date.now();
  const track = state && state.track;
  if (!track) {
    check(now);
    current = null;
    return;
  }
  if (!current || current.id !== track.id) {
    check(now);
    start(state, now);
    announce(state);
    return;
  }
  const position = state.positionMs || 0;
  if (state.durationMs > 0) current.durationMs = state.durationMs;
  if (state.playing && current.since === null) current.since = now;
  if (!state.playing && current.since !== null) {
    current.playedMs += now - current.since;
    current.since = null;
  }
  check(now);
  // Counted, and back at its start: the same song played again (repeat) is a play of its own.
  if (current.done && position < 10000 && current.positionMs > current.durationMs / 2) start(state, now);
  current.positionMs = position;
  announce(state);
}

if (!wantsAccount) {
  Ampify.storage.remove("session");
  Ampify.storage.remove("askedAt");
  Ampify.log(t("signedOut"));
} else if (sessionKey === "") {
  if (Date.now() - Ampify.storage.get("askedAt", 0) >= ASK_EVERY_MS) connect();
  else Ampify.log(t("waiting"));
}
Ampify.player.on("trackchange", follow);
Ampify.player.on("statechange", follow);
follow(Ampify.player.state());
setInterval(() => follow(Ampify.player.state()), 15000);
setInterval(flush, 5 * 60 * 1000);
flush();
