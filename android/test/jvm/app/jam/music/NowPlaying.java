package app.jam.music;

/** NowPlaying.java's part in the tests without Android: the test says what plays. */
public final class NowPlaying {
    static volatile Song song;
    static void play(Song next) {
        song = next;
        Jam.work.post(NowPlaying::again);
    }
    static boolean here() { return true; }
    static void again() {
        Scrobbler.follow(song);
        Discord.show(song);
    }
}
