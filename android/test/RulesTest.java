package app.jam.patches.applemusic;

/** The colour and duration rules, without Morphe: sh android/test/run.sh */
public final class RulesTest {
    private static int failures;

    private static void same(String what, Object expected, Object actual) {
        if (expected == null ? actual == null : expected.equals(actual)) return;
        failures++;
        System.out.println("FAILED " + what + ": expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) {
        Recolour jam = new Recolour(Palette.named("jam"));
        for (String accent : new String[] {"#fffa2d48", "#FA233B", "#fffc3c44", "#ff2d55"}) {
            same(accent, "#ff8b5cf6", jam.recolour(accent, false));
        }
        same("a translucent accent keeps its alpha", "#338b5cf6", jam.recolour("#33fa2d48", false));
        same("a warning red stays", null, jam.recolour("#ffff0000", false));
        same("orange stays", null, jam.recolour("#ffff9500", false));
        same("white stays", null, jam.recolour("#ffffffff", true));
        same("a secondary text grey stays", null, jam.recolour("#ff8e8e93", true));
        same("dark text of the light theme stays", null, jam.recolour("#ff1c1c1e", false));
        same("the dark page", "#ff0f0f13", jam.recolour("#ff000000", true));
        same("the dark panel", "#ff1a1a21", jam.recolour("#ff1c1c1e", true));
        same("a see-through black keeps its alpha", "#990f0f13", jam.recolour("#99000000", true));
        same("nothing invisible is touched", null, jam.recolour("#00000000", true));
        same("OLED keeps black", "#ff000000", new Recolour(Palette.named("OLED Black")).recolour("#ff000000", true));

        String values = "<resources><color name=\"accent\">#fffa2d48</color><color name=\"error_text\">#fffa2d48</color>"
                + "<color name=\"bg\">#ff000000</color><color name=\"alias\">@color/bg</color></resources>";
        same("declarations", "<resources><color name=\"accent\">#ff8b5cf6</color><color name=\"error_text\">#fffa2d48</color>"
                + "<color name=\"bg\">#ff0f0f13</color><color name=\"alias\">@color/bg</color></resources>",
                jam.declarations(values, true));
        same("literals", "<path android:fillColor=\"#ff8b5cf6\" android:pathData=\"M0 0\"/>",
                jam.literals("<path android:fillColor=\"#fffa2d48\" android:pathData=\"M0 0\"/>"));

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
