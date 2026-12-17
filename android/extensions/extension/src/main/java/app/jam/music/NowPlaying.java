package app.jam.music;

import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.util.Log;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What plays, from the media session Apple Music keeps for the lock screen. The patch has Apple Music's code hand over
 * its session each time it switches one on; the rest is Android's public interface, the same in every version.
 */
public final class NowPlaying {
    private static final long BURST_MS = 400;  // the player reports changes in bursts
    private static final Pattern DASH = Pattern.compile("\\s+[\u2014\u2013]\\s+");

    private static MediaSession.Token token;
    private static MediaController controller;

    private NowPlaying() {}

    /** Called by Apple Music's own code, patched. */
    public static void session(MediaSession session) {
        try {
            Jam.startHere();
            if (session == null || Jam.work == null) return;
            MediaSession.Token given = session.getSessionToken();
            Jam.work.post(() -> follow(given));
        } catch (RuntimeException e) {
            Log.w(Jam.TAG, "session: " + e);
        }
    }

    private static void follow(MediaSession.Token given) {
        if (given == null || given.equals(token)) return;
        if (controller != null) controller.unregisterCallback(events);
        token = given;
        controller = new MediaController(Jam.app, given);
        controller.registerCallback(events, Jam.work);
        Log.i(Jam.TAG, "following Apple Music's player");
        Scrobbler.settingsChanged();  // the plays that wait
        soon();
    }

    /** Whether this is the process that plays: the one that talks to Discord and Last.fm. On the work thread. */
    static boolean here() {
        return controller != null;
    }

    private static final MediaController.Callback events = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata metadata) { soon(); }
        @Override public void onPlaybackStateChanged(PlaybackState state) { soon(); }
        @Override public void onSessionDestroyed() {
            controller = null;
            token = null;
            soon();
        }
    };

    private static final Runnable tell = NowPlaying::again;

    private static void soon() {
        Jam.work.removeCallbacks(tell);
        Jam.work.postDelayed(tell, BURST_MS);
    }

    /** Tells the features once more, as after a change of settings. On the work thread. */
    static void again() {
        Jam.work.removeCallbacks(tell);
        Song song = current();
        try {
            Scrobbler.follow(song);
        } catch (RuntimeException e) {
            Log.w(Jam.TAG, "Last.fm", e);
        }
        try {
            Discord.show(song);
        } catch (RuntimeException e) {
            Log.w(Jam.TAG, "Discord", e);
        }
    }

    /** The song now, playing or paused; null when there is none. On the work thread. */
    static Song current() {
        MediaMetadata about = controller == null ? null : controller.getMetadata();
        if (about == null) return null;
        String title = first(about, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        if (title.isEmpty()) return null;
        String artist = first(about, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        String album = first(about, MediaMetadata.METADATA_KEY_ALBUM);
        // "Artist \u2014 Album" in the artist's line.
        Matcher dash = DASH.matcher(artist);
        if (dash.find()) {
            String rest = artist.substring(dash.end()).trim();
            if (album.isEmpty()) album = rest;
            if (rest.equalsIgnoreCase(album)) artist = artist.substring(0, dash.start()).trim();
        }
        String id = first(about, MediaMetadata.METADATA_KEY_MEDIA_ID);
        String cover = "";
        for (String key : new String[] {MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI}) {
            String value = first(about, key);
            if (cover.isEmpty() && value.startsWith("https://") && value.length() <= 512) cover = value;
        }
        PlaybackState state = controller.getPlaybackState();
        return new Song(title, artist, album, id.matches("\\d{5,}") ? id : "", cover,
                Math.max(0, about.getLong(MediaMetadata.METADATA_KEY_DURATION)), position(state), isPlaying(state));
    }

    private static String first(MediaMetadata about, String... keys) {
        for (String key : keys) {
            CharSequence value = about.getText(key);
            if (value != null && !value.toString().trim().isEmpty()) return value.toString().trim();
        }
        return "";
    }

    /** Loading the next song counts as playing, so that nothing blinks between two. */
    private static boolean isPlaying(PlaybackState state) {
        if (state == null) return false;
        switch (state.getState()) {
            case PlaybackState.STATE_PLAYING:
            case PlaybackState.STATE_BUFFERING:
            case PlaybackState.STATE_SKIPPING_TO_NEXT:
            case PlaybackState.STATE_SKIPPING_TO_PREVIOUS:
                return true;
            default:
                return false;
        }
    }

    private static long position(PlaybackState state) {
        if (state == null || state.getPosition() < 0) return 0;
        long position = state.getPosition();
        if (state.getState() == PlaybackState.STATE_PLAYING && state.getLastPositionUpdateTime() > 0) {
            float speed = state.getPlaybackSpeed() > 0 ? state.getPlaybackSpeed() : 1;
            position += (long) ((SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime()) * speed);
        }
        return position;
    }
}
