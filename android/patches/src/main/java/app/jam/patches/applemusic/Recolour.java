package app.jam.patches.applemusic;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds Apple Music's colours by their value, not their name, so that the theme holds from one version to the next:
 * its pink-red accent everywhere, and, in the dark theme's files only, the near-black greys of its pages and panels.
 * Texts and dividers are lighter greys and stay. Works on the text of decoded resource files.
 */
public final class Recolour {
    private static final Pattern DECLARED = Pattern.compile("(<(?:color|item)\\b[^>]*\\bname=\"([^\"]+)\"[^>]*>)(#[0-9a-fA-F]{3,8})(</)");
    private static final Pattern LITERAL = Pattern.compile("\"(#[0-9a-fA-F]{3,8})\"");
    /** Colours that say something is wrong, or that name themselves: never recoloured. */
    private static final Pattern KEPT = Pattern.compile("(?i)(error|destructive|warning|delete|alert|^black$|^white$|facebook|google|shazam)");

    /** The greys taken for pages and panels: up to #3A, as Apple's dark greys go (#000, #1C1C1E, #2C2C2E, #3A3A3C). */
    private static final double DARKEST_TEXT = 0x3D / 255.0;
    private static final double PANEL = 0x1E / 255.0;

    private final Palette palette;
    private int changed;

    public Recolour(Palette palette) {
        this.palette = palette;
    }

    /** How many colours were changed so far. */
    public int changed() {
        return changed;
    }

    /** A res/values* file. {@code dark}: one of the dark theme's (values-night*). */
    public String declarations(String xml, boolean dark) {
        Matcher matcher = DECLARED.matcher(xml);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String value = KEPT.matcher(matcher.group(2)).find() ? null : recolour(matcher.group(3), dark);
            if (value == null) value = matcher.group(3);
            else changed++;
            matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(1) + value + matcher.group(4)));
        }
        return matcher.appendTail(out).toString();
    }

    /** A drawable, a colour list or a layout: only the accent, written in full in it. */
    public String literals(String xml) {
        Matcher matcher = LITERAL.matcher(xml);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String value = recolour(matcher.group(1), false);
            if (value == null) value = matcher.group(1);
            else changed++;
            matcher.appendReplacement(out, Matcher.quoteReplacement('"' + value + '"'));
        }
        return matcher.appendTail(out).toString();
    }

    /** The colour that takes this one's place, its alpha kept; null when it stays. */
    String recolour(String literal, boolean dark) {
        long argb = parse(literal);
        if (argb < 0) return null;
        int alpha = (int) (argb >>> 24);
        int rgb = (int) (argb & 0xFFFFFF);
        double r = (rgb >> 16 & 0xFF) / 255.0;
        double g = (rgb >> 8 & 0xFF) / 255.0;
        double b = (rgb & 0xFF) / 255.0;
        double high = Math.max(r, Math.max(g, b));
        double low = Math.min(r, Math.min(g, b));
        if (isAccent(r, g, b, high, low)) return format(alpha, accentLike(high));
        if (dark && alpha > 0 && high <= DARKEST_TEXT && high - low <= 0.04) return format(alpha, groundLike(high));
        return null;
    }

    /** Apple Music's pink-reds: #FA2D48, #FA233B, #FC3C44, #FF2D55, #D60017 and their neighbours. */
    private static boolean isAccent(double r, double g, double b, double high, double low) {
        if (r != high || high < 0.75 || (high - low) / high < 0.7) return false;
        double hue = 60 * ((g - b) / (high - low));  // red is the highest: from -60 (pink) to 60 (yellow)
        return hue >= -20 && hue <= 2 && !(g == 0 && b == 0);  // a plain #FF0000 is a warning, not Apple's accent
    }

    /** A darker shade of Apple's accent (a pressed button) stays a darker shade of the theme's. */
    private int accentLike(double value) {
        return value >= 0.93 ? palette.accent : mix(palette.accent, 0x000000, (0.93 - value) * 0.9);
    }

    /** Black gives the page, Apple's #1C1C1E the raised surface, the lighter panels a step above it. */
    private int groundLike(double value) {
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

    private static String format(int alpha, int rgb) {
        return String.format("#%02x%06x", alpha, rgb);
    }
}
