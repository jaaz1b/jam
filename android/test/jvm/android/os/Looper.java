package android.os;

/** Stand-in for tests without Android. */
public final class Looper {
    public static Looper getMainLooper() { return new Looper(); }
}
