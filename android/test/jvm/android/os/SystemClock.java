package android.os;

/** Stand-in for tests without Android: a clock that can be moved on. */
public final class SystemClock {
    public static volatile long ahead;
    public static long elapsedRealtime() { return System.nanoTime() / 1_000_000 + ahead; }
}
