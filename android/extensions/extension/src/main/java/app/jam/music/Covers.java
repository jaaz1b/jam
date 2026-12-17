package app.jam.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A cover on the web and an Apple Music link for a song, as Jam Presence finds them: Apple's number for the song when the
 * player gives one, else Apple's public search, else Deezer's, else the album. Only the title, the artist and the album go
 * out. Every answer is kept, so a song is looked up once. Runs on {@link Jam#net}.
 */
final class Covers {
    private static final int MOST_KEPT = 400;
    private static final long MISS_MS = 14L * 24 * 3600 * 1000;
    private static final long QUIET_MS = 3 * 60_000;
    private static final int I = Pattern.CASE_INSENSITIVE;

    static final class Found {
        static final Found NOTHING = new Found("", "");
        final String cover;
        final String link;

        Found(String cover, String link) {
            this.cover = cover;
            this.link = link;
        }
    }

    private static JSONObject kept;
    private static File file;
    private static long appleQuietUntil;
    private static long deezerQuietUntil;

    private Covers() {}

    /** What is known already; null when the song has to be looked up. */
    static synchronized Found known(Song song) {
        JSONObject one = kept().optJSONObject(key(song));
        if (one == null) return null;
        Found found = new Found(one.optString("c"), one.optString("l"));
        return found.cover.isEmpty() && System.currentTimeMillis() - one.optLong("t") > MISS_MS ? null : found;
    }

    private static JSONObject kept() {
        if (kept != null) return kept;
        kept = new JSONObject();
        file = new File(Jam.app.getCacheDir(), "jam-covers.json");
        if (!file.exists()) return kept;
        try (InputStream in = new FileInputStream(file)) {
            kept = new JSONObject(new String(Http.all(in, 4 << 20), "UTF-8"));
        } catch (IOException | JSONException e) {
            Log.i(Jam.TAG, "covers asked again: " + e);
        }
        return kept;
    }

    private static synchronized void keep(Song song, Found found) {
        JSONObject kept = kept();
        try {
            kept.put(key(song), new JSONObject().put("c", found.cover).put("l", found.link).put("t", System.currentTimeMillis()));
        } catch (JSONException e) {
            return;
        }
        if (kept.length() > MOST_KEPT) {  // the oldest fifth goes
            List<Long> times = new ArrayList<>();
            for (Iterator<String> keys = kept.keys(); keys.hasNext(); ) times.add(kept.optJSONObject(keys.next()).optLong("t"));
            Collections.sort(times);
            long limit = times.get(MOST_KEPT / 5);
            for (Iterator<String> keys = kept.keys(); keys.hasNext(); ) {
                if (kept.optJSONObject(keys.next()).optLong("t") <= limit) keys.remove();
            }
        }
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(kept.toString().getBytes("UTF-8"));
        } catch (IOException e) {
            Log.i(Jam.TAG, "covers not kept: " + e);
        }
    }

    /** Looks the song up; null when the catalogs could not be asked. */
    static Found find(Song song) {
        Wanted wanted = new Wanted(song);
        String link = "";
        boolean failed = false;
        for (int step = 0; step < 6; step++) {
            Found found;
            switch (step) {
                case 0: found = song.appleId.isEmpty() ? Found.NOTHING : appleById(song.appleId); break;
                case 1: found = appleSong(wanted, wanted.mainArtist + " " + wanted.plainTitle); break;
                case 2: found = deezerSong(wanted); break;
                case 3: found = wanted.plainTitle.length() < 3 ? Found.NOTHING : appleSong(wanted, wanted.plainTitle); break;
                case 4: found = wanted.plainAlbum.isEmpty() ? Found.NOTHING : appleAlbum(wanted); break;
                default: found = wanted.plainAlbum.isEmpty() ? Found.NOTHING : deezerAlbum(wanted); break;
            }
            if (found == null) {
                failed = true;
                continue;
            }
            if (link.isEmpty()) link = found.link;
            if (!found.cover.isEmpty()) {
                Found whole = new Found(found.cover, link);
                keep(song, whole);
                return whole;
            }
        }
        if (failed) return null;
        Found miss = new Found("", link);
        keep(song, miss);
        return miss;
    }

    // --- The catalogs ------------------------------------------------------------------------------------------------

    private static JSONObject apple(String path, String query) {
        long now = System.currentTimeMillis();
        if (now < appleQuietUntil) return null;
        String country = Locale.getDefault().getCountry();
        Http.Answer answer = Http.get(Jam.address("itunes", "https://itunes.apple.com") + path + "?country="
                + (country.matches("[A-Za-z]{2}") ? country.toLowerCase(Locale.ROOT) : "us") + query);
        if (answer.status == 403 || answer.status == 429 || answer.status >= 500) appleQuietUntil = now + QUIET_MS;
        return answer.status == 200 ? answer.json() : null;
    }

    private static JSONObject deezer(String path, String query) {
        long now = System.currentTimeMillis();
        if (now < deezerQuietUntil) return null;
        Http.Answer answer = Http.get(Jam.address("deezer", "https://api.deezer.com") + path + "?limit=15&q=" + Http.encode(query));
        JSONObject body = answer.json();
        if (answer.status != 200 || body.has("error")) {  // Deezer says "too many" in a 200
            deezerQuietUntil = now + QUIET_MS / 3;
            return null;
        }
        return body;
    }

    private static String appleCover(JSONObject item) {
        String art = item.optString("artworkUrl100").replaceFirst("/\\d+x\\d+(bb|cc|-\\d+)?\\.(jpg|png|webp)$", "/600x600bb.jpg");
        return art.startsWith("https://") && art.length() <= 256 ? art : "";
    }

    private static String appleLink(JSONObject item, String field) {
        String link = item.optString(field).replaceAll("([?&])uo=\\d+&?", "$1").replaceFirst("[?&]$", "");
        return link.startsWith("https://") && link.length() <= 256 ? link : "";
    }

    private static Found appleById(String id) {
        JSONObject body = apple("/lookup", "&id=" + id);
        if (body == null) return null;
        JSONArray results = body.optJSONArray("results");
        JSONObject item = results == null ? null : results.optJSONObject(0);
        return item == null ? Found.NOTHING : new Found(appleCover(item), appleLink(item, "trackViewUrl"));
    }

    private static Found appleSong(Wanted wanted, String words) {
        JSONObject body = apple("/search", "&media=music&entity=song&limit=25&term=" + Http.encode(words.trim()));
        if (body == null) return null;
        JSONObject best = null;
        int bestScore = 0;
        JSONArray results = body.optJSONArray("results");
        for (int i = 0; results != null && i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            int score = item == null ? 0 : wanted.song(item.optString("trackName"), item.optString("artistName"), item.optString("collectionName"));
            if (score > bestScore) {
                best = item;
                bestScore = score;
            }
        }
        return best == null ? Found.NOTHING : new Found(appleCover(best), appleLink(best, "trackViewUrl"));
    }

    private static Found appleAlbum(Wanted wanted) {
        JSONObject body = apple("/search", "&media=music&entity=album&limit=15&term=" + Http.encode(wanted.mainArtist + " " + wanted.plainAlbum));
        if (body == null) return null;
        JSONArray results = body.optJSONArray("results");
        for (int i = 0; results != null && i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item != null && wanted.album(item.optString("collectionName"), item.optString("artistName"))) {
                return new Found(appleCover(item), appleLink(item, "collectionViewUrl"));
            }
        }
        return Found.NOTHING;
    }

    private static Found deezerSong(Wanted wanted) {
        String exact = "artist:\"" + wanted.mainArtist + "\" track:\"" + wanted.plainTitle + "\"";
        for (String words : new String[] {exact, wanted.mainArtist + " " + wanted.plainTitle}) {
            JSONObject body = deezer("/search", words);
            if (body == null) return null;
            JSONArray results = body.optJSONArray("data");
            String best = "";
            int bestScore = 0;
            for (int i = 0; results != null && i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                JSONObject album = item == null ? null : item.optJSONObject("album");
                JSONObject artist = item == null ? null : item.optJSONObject("artist");
                if (album == null || artist == null) continue;
                int score = wanted.song(item.optString("title"), artist.optString("name"), album.optString("title"));
                if (score > bestScore && album.optString("cover_xl").startsWith("https://")) {
                    best = album.optString("cover_xl");
                    bestScore = score;
                }
            }
            if (!best.isEmpty()) return new Found(best, "");
        }
        return Found.NOTHING;
    }

    private static Found deezerAlbum(Wanted wanted) {
        JSONObject body = deezer("/search/album", "artist:\"" + wanted.mainArtist + "\" album:\"" + wanted.plainAlbum + "\"");
        if (body == null) return null;
        JSONArray results = body.optJSONArray("data");
        for (int i = 0; results != null && i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            JSONObject artist = item == null ? null : item.optJSONObject("artist");
            if (artist != null && item.optString("cover_xl").startsWith("https://") && wanted.album(item.optString("title"), artist.optString("name"))) {
                return new Found(item.optString("cover_xl"), "");
            }
        }
        return Found.NOTHING;
    }

    // --- Is it the same song? ----------------------------------------------------------------------------------------

    private static String key(Song song) {
        return same(song.title) + "|" + same(song.artist) + "|" + same(song.album);
    }

    /** Without "(feat. ...)", "[Explicit]", "- 2011 Remaster", "- Single"... */
    static String plain(String text) {
        return Pattern.compile("\\s+(?:feat\\.?|ft\\.?|featuring)\\s+.*$", I).matcher(text
                .replaceAll("\\s*[(\\[][^)\\]]*[)\\]]", "")
                .replaceFirst("\\s+[-\u2013\u2014]\\s+.*$", "")).replaceAll("").trim();
    }

    /** Letters and digits of any script, without accents or case. */
    static String same(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD).replaceAll("\\p{M}+", "")
                .replace("&", "and").replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    private static final Pattern AND = Pattern.compile(
            "\\s*(?:,|&|\\+|;|/|\\s[x\u00d7]\\s|\\sand\\s|\\sfeat\\.?\\s|\\sft\\.?\\s|\\sfeaturing\\s|\\swith\\s)\\s*", I);
    private static final Pattern GUEST = Pattern.compile("[(\\[](?:feat\\.?|ft\\.?|featuring|with)\\s+([^)\\]]+)[)\\]]", I);

    private static Set<String> people(String text) {
        Set<String> names = new LinkedHashSet<>();
        for (String name : AND.split(text)) if (!same(name).isEmpty()) names.add(name.trim());
        return names;
    }

    private static final class Wanted {
        final String title;
        final String plainTitle;
        final String album;
        final String plainAlbum;
        final String mainArtist;
        final Set<String> artists;

        Wanted(Song song) {
            title = song.title;
            plainTitle = plain(title);
            album = song.album;
            plainAlbum = plain(album);
            artists = people(song.artist);
            mainArtist = artists.isEmpty() ? song.artist : artists.iterator().next();
            Matcher guest = GUEST.matcher(title);
            if (guest.find()) artists.addAll(people(guest.group(1)));
        }

        private boolean isTitle(String other) {
            String a = same(plain(other));
            String b = same(plainTitle);
            if (a.isEmpty() || b.isEmpty()) return same(other).equals(same(title));
            if (a.equals(b)) return true;
            String shorter = a.length() < b.length() ? a : b;
            String longer = a.length() < b.length() ? b : a;
            return shorter.length() >= 4 && longer.startsWith(shorter) && shorter.length() * 10 >= longer.length() * 6;
        }

        private boolean isArtist(String other) {
            String whole = same(other);
            if (whole.isEmpty()) return false;
            for (String artist : artists) {
                String name = same(artist);
                if (whole.contains(name) || name.contains(whole)) return true;
            }
            return false;
        }

        private boolean isAlbum(String other) {
            return !plainAlbum.isEmpty() && (same(plain(other)).equals(same(plainAlbum)) || same(other).equals(same(album)));
        }

        /** 0: another song; the higher, the surer. The album alone will do when the artist is written another way. */
        int song(String otherTitle, String otherArtist, String otherAlbum) {
            if (!isTitle(otherTitle)) return 0;
            boolean exact = same(otherTitle).equals(same(title));
            int score = (isArtist(otherArtist) ? 4 : 0) + (isAlbum(otherAlbum) ? 2 : 0);
            return score == 0 ? 0 : score + (exact ? 1 : 0);
        }

        boolean album(String otherAlbum, String otherArtist) {
            return isAlbum(otherAlbum) && isArtist(otherArtist);
        }
    }
}
