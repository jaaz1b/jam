// Jam's Discord status: the song playing, as "Listening to", on the user's own Discord application. The account is signed
// in once on Discord's page, and Jam talks to Discord itself: the Discord program is not needed. Covers come from Apple
// Music itself when it gives one, else from Apple's public iTunes search, else from Deezer's. Nothing is uploaded.
//
// After Ampify's discord-presence (Copyright (c) 2026 Shirowwww, PolyForm Noncommercial 1.0.0), cut down: no uploads of
// covers to file hosts, no reading of Apple's web player, no animated covers, and a sign-in of its own.

const API = "https://discord.com/api/v10";
const SCOPE = "openid sdk.social_layer_presence";
const DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code";
const LOGO = "https://raw.githubusercontent.com/jaaz1b/jam/main/desktop/build/discord-asset-jam.png";
const DAY_MS = 24 * 3600 * 1000;
const RETRY_MS = 10 * 60 * 1000;
const COVER_WAIT_MS = 2500;  // Discord keeps the first picture it is given: a new song waits this long for its cover
const MAX_REMEMBERED = 300;
const STORE_KEY = "covers.1";

const setting = (key, fallback) => Ampify.config.get(key, fallback);
const ownId = String(setting("app-id", "")).trim();
const clientId = /^\d{17,20}$/.test(ownId) ? ownId : "";
const wantsAccount = setting("connect", false) === true;
const statusDisplay = { Song: "details", Artist: "state", "App name": "name" }[setting("status-line", "Artist")] || "state";
const showProgress = setting("show-progress", true);
const showButtons = setting("show-buttons", true);
const showPaused = setting("show-paused", false);

const https = (url) => {
  const text = String(url || "");
  return text.startsWith("https://") && text.length <= 256 ? text : "";
};

// Lower case, no accents, no punctuation, any script; `simple` also drops "(feat. ...)", "[Remastered]" and "- Remaster".
const plain = (text) =>
  String(text || "").normalize("NFD").replace(/\p{M}/gu, "").toLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim();
const simple = (text) =>
  plain(String(text || "").replace(/\(.*?\)|\[.*?\]/g, " ").replace(/\s-\s.*\b(remaster(ed)?|version|edit|mix)\b.*$/i, ""));
const alike = (a, b) => {
  const x = simple(a);
  const y = simple(b);
  return x !== "" && y !== "" && (x === y || x.startsWith(y + " ") || y.startsWith(x + " "));
};

// The result that is this song: title and artist must match; the exact title, then the same album, come first.
function best(results, track) {
  const score = (r) => (plain(r.title) === plain(track.title) ? 2 : 0) + (alike(r.album, track.album) ? 1 : 0);
  return results
    .filter((r) => alike(r.title, track.title) && alike(r.artist, track.artist))
    .sort((a, b) => score(b) - score(a))[0] || null;
}

const words = (track) => (track.artist + " " + track.title).replace(/[/()[\]]+/g, " ").replace(/\s+/g, " ").trim();

// Each search answers its results, or undefined when it could not be asked.
function ask(url, read) {
  return Ampify.http.get(url).then((answer) => {
    if (answer.status !== 200) return undefined;
    try {
      return read(JSON.parse(answer.text));
    } catch {
      return undefined;
    }
  }, () => undefined);
}

const askApple = (track) =>
  ask("https://itunes.apple.com/search?media=music&entity=song&limit=25&term=" + encodeURIComponent(words(track)),
    (body) => (body.results || []).map((r) => ({
      title: r.trackName, artist: r.artistName, album: r.collectionName,
      cover: String(r.artworkUrl100 || "").replace(/\d+x\d+bb(?=\.\w+$)/, "600x600bb"),
      song: String(r.trackViewUrl || "").replace(/[?&]uo=\d+/, ""), artistPage: String(r.artistViewUrl || "").replace(/\?uo=\d+/, ""),
    })));

const askDeezer = (track) =>
  ask("https://api.deezer.com/search?limit=25&q=" + encodeURIComponent(words(track)),
    (body) => (body.error ? undefined : (body.data || []).map((r) => ({
      title: r.title, artist: (r.artist || {}).name, album: (r.album || {}).title, cover: (r.album || {}).cover_xl, song: "", artistPage: "",
    }))));

// What is known of each song: { cover, song, artistPage, until }. A miss is asked again the next day, a failure sooner.
const found = new Map(Object.entries(Ampify.storage.get(STORE_KEY, {})));
const asking = new Set();

function known(track) {
  const entry = found.get(track.id);
  return entry && (!entry.until || Date.now() < entry.until) ? entry : undefined;
}

function remember(id, entry) {
  found.delete(id);
  found.set(id, entry);
  while (found.size > MAX_REMEMBERED) found.delete(found.keys().next().value);
  Ampify.storage.set(STORE_KEY, Object.fromEntries(found));
}

async function lookUp(track) {
  if (asking.has(track.id) || !track.title) return;
  asking.add(track.id);
  try {
    let failed = false;
    let match = null;
    for (const search of [askApple, askDeezer]) {
      const results = await search(track);
      if (results === undefined) failed = true;
      match = best(results || [], track);
      if (match) break;
    }
    if (match) remember(track.id, { cover: https(match.cover), song: https(match.song), artistPage: https(match.artistPage) });
    else remember(track.id, { until: Date.now() + (failed ? RETRY_MS : DAY_MS) });
  } finally {
    asking.delete(track.id);
  }
  show(Ampify.player.state());
}

// --- The account ------------------------------------------------------------------------------------------------------

const TEXTS = {
  noId: "Type your Discord application ID in Settings > Jam > Sound and extensions first, then turn \"Sign in with Discord\" on.",
  allow: "Press Authorize on the Discord page that just opened. If it asks for a code: {code}",
  connected: "Signed in to Discord. The song playing now shows on your profile.",
  refusedApp: "Discord refused the application ID. Check the number, and that Public Client is on in its OAuth2 page (discord.com/developers).",
  notAllowed: "Discord does not let this application show a status. Turn on the Social SDK for it at discord.com/developers, then turn \"Sign in with Discord\" off and on.",
  late: "Discord was not allowed in time. Turn \"Sign in with Discord\" off and on to try again.",
  denied: "Discord was not allowed. Turn \"Sign in with Discord\" off and on to try again.",
  blocked: "Discord's page could not open. Turn \"Sign in with Discord\" off and on in a few seconds.",
  unreachable: "Discord cannot be reached. Turn \"Sign in with Discord\" off and on to try again.",
  expired: "Discord signed Jam out. Turn \"Sign in with Discord\" off and on to sign in again.",
};
const tell = (key, values = {}) => {
  const text = TEXTS[key].replace(/\{(\w+)\}/g, (whole, name) => values[name] ?? whole);
  Ampify.notify({ title: "Discord", text });
};

let account = null;  // { access, refresh, until }
let renewing = false;
let renewAgainAt = 0;
let stopped = false;

function parsed(answer) {
  try {
    return JSON.parse(answer.text) || {};
  } catch {
    return {};
  }
}

const form = (values) => Object.keys(values).map((name) => encodeURIComponent(name) + "=" + encodeURIComponent(values[name])).join("&");
// Discord's answer to a form; a request that could not be made answers status 0.
const send = (path, values) => Ampify.http.post(API + path, form({ client_id: clientId, ...values })).catch(() => ({ status: 0, text: "" }));

// The tokens are kept unreadable for the other accounts of the PC. When Windows refuses that, they are not kept.
function keep(answer) {
  account = { access: answer.access_token, refresh: answer.refresh_token || "", until: Date.now() + (Number(answer.expires_in) || 604800) * 1000 };
  const sealed = Ampify.discord.protect(JSON.stringify(account));
  if (sealed) Ampify.storage.set("account", { id: clientId, sealed });
  else Ampify.log("Windows would not protect the Discord sign-in: it lasts until Apple Music closes");
}

function kept() {
  const entry = Ampify.storage.get("account", null);
  if (!entry || entry.id !== clientId) return null;
  try {
    const value = JSON.parse(Ampify.discord.unprotect(entry.sealed) || "null");
    return value && value.access ? value : null;
  } catch {
    return null;
  }
}

function forget() {
  account = null;
  Ampify.storage.remove("account");
  hide();
}

// A new access token for the one that ends soon, or that Discord refused.
async function renew() {
  if (renewing || !account || Date.now() < renewAgainAt) return;
  renewing = true;
  try {
    const answer = account.refresh ? await send("/oauth2/token", { grant_type: "refresh_token", refresh_token: account.refresh }) : { status: 400 };
    if (stopped) return;
    if (answer.status === 200 && parsed(answer).access_token) {
      keep(parsed(answer));
      shown = null;
      show(Ampify.player.state());
    } else if (answer.status === 400 || answer.status === 401) {
      forget();
      tell("expired");
    } else {
      renewAgainAt = Date.now() + RETRY_MS;
    }
  } finally {
    renewing = false;
  }
}

// Discord's sign-in for programs: a code, the page where the user allows it, then the tokens that code gives. It needs no
// redirect address on the application, only Public Client.
async function signIn() {
  const answer = await send("/oauth2/device/authorize", { scope: SCOPE });
  if (stopped) return;
  const code = parsed(answer);
  if (answer.status !== 200 || !code.device_code) {
    Ampify.log("Discord gave no sign-in code (code " + answer.status + " " + String(code.error || code.message || "") + ")");
    tell(answer.status >= 400 && answer.status < 500 && answer.status !== 429 ? "refusedApp" : "unreachable");
    return;
  }
  const page = String(code.verification_uri_complete || "");
  const opened = Ampify.http.open(page.startsWith("https://discord.com/")
    ? page : "https://discord.com/activate?user_code=" + encodeURIComponent(code.user_code));
  if (!opened) {
    tell("blocked");
    return;
  }
  Ampify.storage.set("askedAt", Date.now());
  tell("allow", { code: code.user_code });
  waitForTokens(code);
}

function waitForTokens(code) {
  const until = Date.now() + (Number(code.expires_in) || 300) * 1000;
  let every = (Number(code.interval) || 5) * 1000;
  let next = Date.now() + every;
  let asking = false;
  const timer = setInterval(async () => {
    if (asking || Date.now() < next) return;
    if (Date.now() > until) {
      clearInterval(timer);
      tell("late");
      return;
    }
    asking = true;
    const answer = await send("/oauth2/token", { grant_type: DEVICE_GRANT, device_code: code.device_code });
    asking = false;
    if (stopped) return;
    const body = parsed(answer);
    if (answer.status === 200 && body.access_token) {
      clearInterval(timer);
      keep(body);
      tell("connected");
      show(Ampify.player.state());
      return;
    }
    if (body.error === "slow_down") every += 5000;
    next = Date.now() + every;
    if (body.error === "access_denied" || body.error === "expired_token") {
      clearInterval(timer);
      tell(body.error === "access_denied" ? "denied" : "late");
    }
  }, 1000);
}

// Discord shows a picture from the web once it has its own address for it.
const pictures = new Map();  // url -> { path, until }
const fetching = new Set();

function pictureOf(url) {
  const entry = pictures.get(url);
  return entry && Date.now() < entry.until ? entry.path : undefined;
}

async function askPicture(url) {
  if (fetching.has(url)) return;
  fetching.add(url);
  const answer = await Ampify.http.post("https://discord.com/api/v9/applications/" + clientId + "/external-assets", { urls: [url] },
    { headers: { authorization: "Bearer " + account.access } }).catch(() => ({ status: 0, text: "" }));
  fetching.delete(url);
  if (stopped) return;
  const first = [].concat(parsed(answer))[0];
  const path = answer.status === 200 && first && first.external_asset_path ? "mp:" + first.external_asset_path : "";
  if (!path) Ampify.log("Discord did not take the cover (code " + answer.status + ")");
  pictures.set(url, { path, until: Date.now() + (path ? DAY_MS : RETRY_MS) });
  while (pictures.size > MAX_REMEMBERED) pictures.delete(pictures.keys().next().value);
  show(Ampify.player.state());
}

// --- What is shown ----------------------------------------------------------------------------------------------------

function activityFor(state) {
  const track = state.track;
  const entry = known(track) || {};
  const search = "https://music.apple.com/search?term=" + encodeURIComponent(words(track));
  const activity = {
    clientId,
    token: account.access,
    name: "Apple Music",
    type: "listening",
    statusDisplay,
    details: track.title || "Unknown title",
    state: track.artist || "Apple Music",
    largeImage: https(track.artwork) || entry.cover || LOGO,  // its address on Discord is put in by show()
    largeText: track.album || "Apple Music",
    buttons: showButtons && (entry.song || search.length <= 512)
      ? [{ label: "Listen on Apple Music", url: entry.song || search }] : [],
  };
  if (entry.song) activity.detailsUrl = entry.song;
  if (entry.artistPage) activity.stateUrl = entry.artistPage;
  if (state.playing && showProgress && state.durationMs > 0) {
    activity.startMs = Date.now() - state.positionMs;
    activity.endMs = activity.startMs + state.durationMs;
  }
  return activity;
}

let waiting = null;  // { id, over }: the song whose cover is awaited

function mustWait(track) {
  if (https(track.artwork) || known(track) !== undefined) return false;
  if (!waiting || waiting.id !== track.id) {
    const wait = { id: track.id, over: false };
    waiting = wait;
    setTimeout(() => {
      wait.over = true;
      if (waiting === wait) show(Ampify.player.state());
    }, COVER_WAIT_MS);
  }
  return !waiting.over;
}

let shown = null;  // the activity Discord has

function hide() {
  shown = null;
  Ampify.discord.clear();
}

// The same activity, its start moved by less than 2 s: nothing a person would see.
const same = (a, b) => Math.abs((a.startMs || 0) - (b.startMs || 0)) < 2000 &&
  JSON.stringify({ ...a, startMs: 0, endMs: 0 }) === JSON.stringify({ ...b, startMs: 0, endMs: 0 });

function show(state) {
  if (!account) return;
  const track = state && state.track;
  if (!track || (!state.playing && !showPaused)) {
    if (shown) hide();
    return;
  }
  if (known(track) === undefined) lookUp(track);
  if (mustWait(track)) return;
  const activity = activityFor(state);
  const picture = pictureOf(activity.largeImage);
  if (picture === undefined) {
    askPicture(activity.largeImage);
    return;
  }
  if (picture) activity.largeImage = picture;
  else delete activity.largeImage;
  if (shown && same(shown, activity)) return;
  if (Ampify.discord.setActivity(activity)) shown = activity;
}

let toldNotAllowed = false;

// Every minute: the token renewed a day before its end, and what became of the connection.
function watch() {
  if (!account) return;
  if (account.until - Date.now() < DAY_MS) {
    renew();
    return;
  }
  if (!shown) return;
  const { state } = Ampify.discord.status();
  if (state === "token") renew();
  if (state === "app" && !toldNotAllowed) {
    toldNotAllowed = true;
    tell("notAllowed");
  }
}

if (!wantsAccount) {
  const old = kept();
  if (old && clientId) send("/oauth2/token/revoke", { token: old.refresh || old.access, token_type_hint: old.refresh ? "refresh_token" : "access_token" });
  Ampify.storage.remove("account");
  Ampify.storage.remove("askedAt");
} else if (clientId === "") {
  tell("noId");
} else {
  account = kept();
  if (!account && (Ampify.storage.get("account", {}).id || Date.now() - Ampify.storage.get("askedAt", 0) >= DAY_MS)) {
    Ampify.storage.remove("account");
    signIn();
  }
}
Ampify.player.on("trackchange", show);
Ampify.player.on("statechange", show);
watch();
show(Ampify.player.state());
setInterval(watch, 60 * 1000);
Ampify.onStop(() => {
  stopped = true;
  Ampify.discord.clear();
});
