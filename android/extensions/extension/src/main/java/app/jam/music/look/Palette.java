package app.jam.music.look;

import java.util.LinkedHashMap;
import java.util.Map;

/** Jam's colours: the page, a raised surface and the accent. The same palettes as Jam on Windows. */
public final class Palette {
    private static final Map<String, Palette> ALL = new LinkedHashMap<>();

    static {
        add("Jam", "0F0F13", "1A1A21", "8B5CF6");
        add("OLED Black", "000000", "111114", "8B5CF6");
        add("Midnight", "0A0F1E", "161D33", "6EA8FE");
        add("Nord", "2E3440", "3B4252", "88C0D0");
        add("Dracula", "282A36", "343746", "BD93F9");
        add("Catppuccin Mocha", "1E1E2E", "313244", "CBA6F7");
        add("Rose Pine", "191724", "26233A", "EBBCBA");
        add("Tokyo Night", "1A1B26", "24283B", "7AA2F7");
        add("Gruvbox", "282828", "3C3836", "FABD2F");
        add("Forest", "0E1712", "1A2920", "5CD08D");
        add("Ember", "170D0C", "2A1714", "FF7A4D");
        add("Ocean", "061418", "0F252B", "2ED3C6");
        add("Strawberry Jam", "1A0B12", "2C1520", "FF4F7B");
        add("Monochrome", "101010", "1E1E1E", "E8E8E8");
        add("Aurora", "0A1416", "132328", "7CF5C4");
        add("Sakura", "1A1116", "2A1B23", "FF9EC6");
        add("Lavender Haze", "15121F", "221D32", "B9A6FF");
        add("Synthwave", "140A1F", "231035", "FF4FD8");
        add("Coffee", "16110D", "241B15", "D4A373");
        add("Arctic", "0C141B", "16212B", "9AD7FF");
        add("Matcha", "10150F", "1B2319", "A8D672");
        add("Crimson", "160A0C", "261114", "FF4D5E");
        add("Solar", "16130A", "262011", "FFC53D");
        add("Graphite", "141414", "1F1F1F", "9EA7B3");
    }

    public final int page;
    public final int surface;
    public final int accent;

    private Palette(int page, int surface, int accent) {
        this.page = page;
        this.surface = surface;
        this.accent = accent;
    }

    private static void add(String name, String page, String surface, String accent) {
        ALL.put(name, new Palette(Integer.parseInt(page, 16), Integer.parseInt(surface, 16), Integer.parseInt(accent, 16)));
    }

    /** The palettes' names, in the order the patch offers them. */
    public static String[] names() {
        return ALL.keySet().toArray(new String[0]);
    }

    /** The palette of that name, whatever its case; null when there is none. */
    public static Palette named(String name) {
        for (Map.Entry<String, Palette> entry : ALL.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name == null ? "" : name.trim())) return entry.getValue();
        }
        return null;
    }
}
