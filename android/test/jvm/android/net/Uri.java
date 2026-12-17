package android.net;

/** Stand-in for tests without Android. */
public final class Uri {
    public static String encode(String text) {
        try {
            return java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }
}
