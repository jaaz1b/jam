package app.jam.music.look;

import app.jam.patches.applemusic.Quicken;

/** The colour and duration rules, without Morphe: sh android/test/run.sh */
public final class RulesTest {
    private static int failures;

    private static void same(String what, Object expected, Object actual) {
        if (expected == null ? actual == null : expected.equals(actual)) return;
        failures++;
        System.out.println("FAILED " + what + ": expected " + expected + ", got " + actual);
    }

    private static String recoloured(String literal, boolean dark, Palette palette) {
        return Recolour.format(Recolour.of((int) Recolour.parse(literal), dark, palette));
    }

    public static void main(String[] args) {
        Palette jam = Palette.named("jam");
        for (String accent : new String[] {"#fffa2d48", "#FA233B", "#fffc3c44", "#ff2d55"}) {
            same(accent, "#ff8b5cf6", recoloured(accent, false, jam));
        }
        same("a translucent accent keeps its alpha", "#338b5cf6", recoloured("#33fa2d48", false, jam));
        for (String stays : new String[] {"#ffff0000", "#ffff9500", "#ffffffff", "#ff8e8e93", "#00000000"}) same(stays + " stays", stays, recoloured(stays, true, jam));
        same("dark text of the light theme stays", "#ff1c1c1e", recoloured("#ff1c1c1e", false, jam));
        same("the dark page", "#ff0f0f13", recoloured("#ff000000", true, jam));
        same("the dark panel", "#ff1a1a21", recoloured("#ff1c1c1e", true, jam));
        same("a see-through black keeps its alpha", "#990f0f13", recoloured("#99000000", true, jam));
        same("OLED keeps black", "#ff000000", recoloured("#ff000000", true, Palette.named("OLED Black")));
        same("Apple's own", "#fffa2d48", recoloured("#fffa2d48", true, null));

        Recolour patch = new Recolour(Palette.named("OLED Black"));
        String values = "<resources><color name=\"accent\">#fffa2d48</color><color name=\"error_text\">#fffa2d48</color>"
                + "<color name=\"bg\">#ff000000</color><color name=\"alias\">@color/bg</color>"
                + "<style name=\"App\"><item name=\"colorAccent\">#fffa2d48</item><item name=\"other\">#ff00ff00</item></style></resources>";
        same("declarations", "<resources><color name=\"accent\">#ff8b5cf6</color><color name=\"error_text\">#fffa2d48</color>"
                + "<color name=\"bg\">#ff000000</color><color name=\"alias\">@color/bg</color>"
                + "<style name=\"App\"><item name=\"colorAccent\">@color/jam_fffa2d48</item><item name=\"other\">#ff00ff00</item></style></resources>",
                patch.declarations(values, "values-night"));
        same("literals", "<path android:fillColor=\"@color/jam_fffa2d48\" android:pathData=\"M0 0\"/>",
                patch.literals("<path android:fillColor=\"#fffa2d48\" android:pathData=\"M0 0\"/>"));
        StringBuilder noted = new StringBuilder();
        for (Recolour.Found one : patch.found()) noted.append(one.name).append('/').append(one.folder).append('/').append(Recolour.format(one.argb)).append(' ');
        same("what was found, black though OLED changes nothing", "accent/values-night/#fffa2d48 bg/values-night/#ff000000 jam_fffa2d48/values/#fffa2d48 ", noted.toString());
        same("the colours made for them", "<color name=\"jam_fffa2d48\">#ff8b5cf6</color>\n", patch.additions());

        Quicken quick = new Quicken(40);
        same("duration", "<alpha android:duration=\"120\" android:startOffset=\"40\"/>",
                quick.animation("fade_in", "<alpha android:duration=\"300\" android:startOffset=\"100\"/>"));
        String spinner = "<rotate android:duration=\"1000\" android:repeatCount=\"infinite\"/>";
        same("endless animations stay", spinner, quick.animation("turn", spinner));
        same("integers", "<integer name=\"config_shortAnimTime\">80</integer><integer name=\"grid_columns\">300</integer>"
                + "<integer name=\"skip_duration\">300</integer>",
                quick.integers("<integer name=\"config_shortAnimTime\">200</integer><integer name=\"grid_columns\">300</integer>"
                + "<integer name=\"skip_duration\">300</integer>"));
        same("never under 40 ms", "<a android:duration=\"40\"/>", new Quicken(5).animation("x", "<a android:duration=\"300\"/>"));
        for (String name : Palette.names()) if (Palette.named(name) == null) same(name, "a palette", null);
        System.out.println(failures == 0 ? "rules: all passed" : failures + " failed");
        System.exit(failures == 0 ? 0 : 1);
    }
}
