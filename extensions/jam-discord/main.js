// Jam's Discord status: the song playing, as "Listening to". Covers come from Apple Music itself when it gives one,
// else from Apple's public iTunes search, else from Deezer's. Nothing is uploaded anywhere.
//
// After Ampify's discord-presence (Copyright (c) 2026 Shirowwww, PolyForm Noncommercial 1.0.0), cut down: no uploads of
// covers to file hosts, no reading of Apple's web player, no animated covers.

// Without an application ID of your own, Ampify's public Discord application names the status "Apple Music".
const SHARED_APP_ID = "1566762712413904957";
const LOGO = "https://raw.githubusercontent.com/jaaz1b/jam/main/desktop/build/discord-asset-jam.png";
const DAY_MS = 24 * 3600 * 1000;
const RETRY_MS = 10 * 60 * 1000;
const COVER_WAIT_MS = 2500;  // Discord keeps the first picture it is given: a new song waits this long for its cover
const MAX_REMEMBERED = 300;
const STORE_KEY = "covers.1";

const setting = (key, fallback) => Ampify.config.get(key, fallback);
const ownId = String(setting("app-id", "")).trim();
const clientId = /^\d{17,20}$/.test(ownId) ? ownId : SHARED_APP_ID;
if (ownId !== "" && clientId !== ownId) Ampify.log("the Discord application ID is not a number of 17 to 20 digits: not used");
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

function activityFor(state) {
  const track = state.track;
  const entry = known(track) || {};
  const search = "https://music.apple.com/search?term=" + encodeURIComponent(words(track));
  const activity = {
    clientId,
    type: "listening",
    statusDisplay,
    details: track.title || "Unknown title",
    state: track.artist || "Apple Music",
    largeImage: https(track.artwork) || entry.cover || LOGO,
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

function show(state) {
  const track = state && state.track;
  if (!track || (!state.playing && !showPaused)) {
    Ampify.discord.clear();
    return;
  }
  if (known(track) === undefined) lookUp(track);
  if (mustWait(track)) return;
  Ampify.discord.setActivity(activityFor(state));
}

Ampify.player.on("trackchange", show);
Ampify.player.on("statechange", show);
show(Ampify.player.state());
Ampify.onStop(() => Ampify.discord.clear());
