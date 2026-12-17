package app.jam.music.look;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds Apple Music's colours by their value, not their name, so that the theme holds from one version to the next:
 * its pink-red accent everywhere, and, in the dark theme's files only, the near-black greys of its pages and panels.
 * Texts and dividers are lighter greys and stay. The patch runs it on the text of the decoded resources and notes what it
 * found ({@link #found}); Jam inside Apple Music runs {@link #of} again on those for the theme picked there.
 */
public final class Recolour {
    private static final Pattern DECLARED = Pattern.compile("(<(color|item)\\b[^>]*\\bname=\"([^\"]+)\"[^>]*>)\\s*(#[0-9a-fA-F]{3,8})\\s*(</)");
    private static final Pattern LITERAL = Pattern.compile("\"(#[0-9a-fA-F]{3,8})\"");
    /** Colours that say something is wrong, or that name themselves: never recoloured. */
    private static final Pattern KEPT = Pattern.compile("(?i)(error|destructive|warning|delete|alert|^black$|^white$|facebook|google|shazam)");

    /** The greys taken for pages and panels: up to #3A, as Apple's dark greys go (#000, #1C1C1E, #2C2C2E, #3A3A3C). */
    private static final double DARKEST_TEXT = 0x3D / 255.0;
    private static final double PANEL = 0x1E / 255.0;

    /** A colour of Apple Music's that themes change: its name, its values folder and what Apple gave it. */
    public static final class Found {
        public final String name;
        public final String folder;
        public final int argb;
        public final boolean dark;

        public Found(String name, String folder, int argb, boolean dark) {
            this.name = name;
            this.folder = folder;
            this.argb = argb;
            this.dark = dark;
        }
    }

    private final Palette palette;
    private final List<Found> found = new ArrayList<>();
    private final Map<String, Integer> added = new LinkedHashMap<>();

    public Recolour(Palette palette) {
        this.palette = palette;
    }

    /** The colours changed so far, with Apple's values. */
    public List<Found> found() {
        return found;
    }

    /**
     * A values file of {@code folder} (values, values-night...). Colours written inside a style become a colour of their
     * own ({@link #additions}), which can be changed later, as a declared one can.
     */
    public String declarations(String xml, String folder) {
        boolean dark = folder.contains("-night");
        Matcher matcher = DECLARED.matcher(xml);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String value = matcher.group(4);
            String name = matcher.group(3);
            boolean colour = matcher.group(2).equals("color") || matcher.group(1).contains("type=\"color\"");
            long argb = KEPT.matcher(name).find() ? -1 : parse(value);
            if (argb >= 0 && themed((int) argb, dark)) {
                if (colour) {
                    found.add(new Found(name, folder, (int) argb, dark));
                    value = format(of((int) argb, dark, palette));
                } else {
                    value = reference((int) argb, dark);
                }
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(1) + value + matcher.group(5)));
        }
        return matcher.appendTail(out).toString();
    }

    /** A drawable, a colour list or a layout: only the accent, written in full in it. */
    public String literals(String xml) {
        Matcher matcher = LITERAL.matcher(xml);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            long argb = parse(matcher.group(1));
            String value = argb >= 0 && themed((int) argb, false) ? reference((int) argb, false) : matcher.group(1);
            matcher.appendReplacement(out, Matcher.quoteReplacement('"' + value + '"'));
        }
        return matcher.appendTail(out).toString();
    }

    private String reference(int argb, boolean inDark) {
        boolean dark = inDark && !isAccent(argb);  // the accent is one colour, light or dark
        String name = String.format("jam_%s%08x", dark ? "dark_" : "", argb);
        if (added.put(name, of(argb, dark, palette)) == null) found.add(new Found(name, "values", argb, dark));
        return "@color/" + name;
    }

    /** The colours made for what was written in full, as lines of a values file. */
    public String additions() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Integer> entry : added.entrySet()) {
            out.append("<color name=\"").append(entry.getKey()).append("\">").append(format(entry.getValue())).append("</color>\n");
        }
        return out.toString();
    }

    /** Whether a theme changes this colour. */
    public static boolean themed(int argb, boolean dark) {
        return isAccent(argb) || dark && isGround(argb);
    }

    /** The colour that takes this one's place, its alpha kept; itself when it stays, or when {@code palette} is null. */
    public static int of(int argb, boolean dark, Palette palette) {
        if (palette == null) return argb;
        int alpha = argb & 0xFF000000;
        if (isAccent(argb)) return alpha | accentLike(palette, highest(argb));
        if (dark && isGround(argb)) return alpha | groundLike(palette, highest(argb));
        return argb;
    }

    private static double highest(int argb) {
        return Math.max(argb >> 16 & 0xFF, Math.max(argb >> 8 & 0xFF, argb & 0xFF)) / 255.0;
    }

    private static double lowest(int argb) {
        return Math.min(argb >> 16 & 0xFF, Math.min(argb >> 8 & 0xFF, argb & 0xFF)) / 255.0;
    }

    private static boolean isGround(int argb) {
        return argb >>> 24 != 0 && highest(argb) <= DARKEST_TEXT && highest(argb) - lowest(argb) <= 0.04;
    }

    /** Apple Music's pink-reds: #FA2D48, #FA233B, #FC3C44, #FF2D55, #D60017 and their neighbours. */
    private static boolean isAccent(int argb) {
        double r = (argb >> 16 & 0xFF) / 255.0;
        double g = (argb >> 8 & 0xFF) / 255.0;
        double b = (argb & 0xFF) / 255.0;
        double high = highest(argb);
        double low = lowest(argb);
        if (r != high || high < 0.75 || (high - low) / high < 0.7) return false;
        double hue = 60 * ((g - b) / (high - low));  // red is the highest: from -60 (pink) to 60 (yellow)
        return hue >= -20 && hue <= 2 && !(g == 0 && b == 0);  // a plain #FF0000 is a warning, not Apple's accent
    }

    /** A darker shade of Apple's accent (a pressed button) stays a darker shade of the theme's. */
    private static int accentLike(Palette palette, double value) {
        return value >= 0.93 ? palette.accent : mix(palette.accent, 0x000000, (0.93 - value) * 0.9);
    }

    /** Black gives the page, Apple's #1C1C1E the raised surface, the lighter panels a step above it. */
    private static int groundLike(Palette palette, double value) {
        if (value <= PANEL) return mix(palette.page, palette.surface, value / PANEL);
        return mix(palette.surface, 0xFFFFFF, (value - PANEL) * 0.8);
    }

    static int mix(int a, int b, double part) {
        int out = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int x = a >> shift & 0xFF;
            int y = b >> shift & 0xFF;
            out |= (int) Math.round(x + (y - x) * part) << shift;
        }
        return out;
    }

    /** #RGB, #ARGB, #RRGGBB or #AARRGGBB as ARGB; -1 for anything else. */
    static long parse(String literal) {
        String digits = literal.substring(1);
        if (digits.length() == 3 || digits.length() == 4) {
            StringBuilder twice = new StringBuilder();
            for (char digit : digits.toCharArray()) twice.append(digit).append(digit);
            digits = twice.toString();
        }
        if (digits.length() == 6) digits = "ff" + digits;
        return digits.length() == 8 ? Long.parseLong(digits, 16) : -1;
    }

    static String format(int argb) {
        return String.format("#%08x", argb);
    }
}
