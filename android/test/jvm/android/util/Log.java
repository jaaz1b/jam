package android.util;

/** Stand-in for tests without Android. */
public final class Log {
    public static int i(String tag, String text) { System.out.println(tag + ": " + text); return 0; }
    public static int w(String tag, String text) { return i(tag, "! " + text); }
    public static int w(String tag, String text, Throwable error) { error.printStackTrace(System.out); return w(tag, text); }
}
