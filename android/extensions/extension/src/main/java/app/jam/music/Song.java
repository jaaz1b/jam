package app.jam.music;

/** What Apple Music plays at one moment. */
final class Song {
    final String title;
    final String artist;
    final String album;
    /** Apple's catalog number, or "" (the user's own files have none). */
    final String appleId;
    /** An https address of the cover, or "". */
    final String cover;
    final long durationMs;
    final long positionMs;
    final boolean playing;

    Song(String title, String artist, String album, String appleId, String cover, long durationMs, long positionMs, boolean playing) {
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.appleId = appleId;
        this.cover = cover;
        this.durationMs = durationMs;
        this.positionMs = positionMs;
        this.playing = playing;
    }

    String id() {
        return title + "\n" + artist + "\n" + album;
    }
}
