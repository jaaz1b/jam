package app.jam.patches.applemusic;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shortens the animations Apple Music and its interface libraries declare in their resources: page changes, panes,
 * menus, fades. Animations that never end (a spinner, the playing bars) keep their pace. Works on the text of decoded
 * resource files.
 */
public final class Quicken {
    private static final Pattern DURATION = Pattern.compile("(\\bandroid:(duration|startOffset|startDelay)=\")(\\d+)(\")");
    private static final Pattern INTEGER = Pattern.compile("(<integer\\b[^>]*\\bname=\"([^\"]+)\"[^>]*>)(\\d+)(</integer>)");
    private static final Pattern ABOUT_MOTION = Pattern.compile("(?i)(anim|duration|transition|fade|motion_|activityshortdur)");
    private static final Pattern KEPT = Pattern.compile("(?i)(progress|loading|spinner|indeterminate|marquee|equali[sz]er|shimmer|skip|seek|snooze|crossfade|toast|snackbar|tooltip|count|angle|scale)");
    private static final int SHORTEST_MS = 40;

    private final double keep;
    private int changed;

    /** {@code percent}: how much of each duration stays, 1 to 100. */
    public Quicken(int percent) {
        this.keep = Math.max(1, Math.min(100, percent)) / 100.0;
    }

    public int changed() {
        return changed;
    }

    /** A file of res/anim, res/animator or res/transition. */
    public String animation(String fileName, String xml) {
        if (KEPT.matcher(fileName).find() || xml.contains("repeatCount=\"infinite\"") || xml.contains("repeatCount=\"-1\"")) {
            return xml;
        }
        Matcher matcher = DURATION.matcher(xml);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            boolean wait = !matcher.group(2).equals("duration");
            matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(1) + shorter(matcher.group(3), wait) + matcher.group(4)));
        }
        return matcher.appendTail(out).toString();
    }

    /** res/values*&#47;integers.xml: the durations the code and the styles read by name. */
    public String integers(String xml) {
        Matcher matcher = INTEGER.matcher(xml);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String name = matcher.group(2);
            String value = matcher.group(3);
            long ms = value.length() > 6 ? Long.MAX_VALUE : Long.parseLong(value);
            boolean motion = ABOUT_MOTION.matcher(name).find() && !KEPT.matcher(name).find() && ms >= 50 && ms <= 1500;
            matcher.appendReplacement(out, Matcher.quoteReplacement(
                    matcher.group(1) + (motion ? shorter(value, false) : value) + matcher.group(4)));
        }
        return matcher.appendTail(out).toString();
    }

    private String shorter(String value, boolean wait) {
        if (value.length() > 6) return value;
        int ms = Integer.parseInt(value);
        int shortened = (int) Math.round(ms * keep);
        if (!wait && ms > SHORTEST_MS) shortened = Math.max(shortened, SHORTEST_MS);  // never a flicker
        if (shortened >= ms) return value;
        changed++;
        return Integer.toString(shortened);
    }
}
