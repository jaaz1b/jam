"""Writes Jam's themes (themes/jam*, one folder each) from the palettes below: python3 tools/make_jam_themes.py

They are Jam for Windows' palettes (a page, a raised surface, an accent). Each theme is colours and a few shapes only:
plain fills in place of Apple's acrylic layers, no layout change, no transition, so a page has little to restyle."""

import colorsys
import json
import os

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "themes")

# id, name, page, raised surface, accent, words
THEMES = [
    ("jam", "Jam", "0F0F13", "1A1A21", "8B5CF6", "Jam's own: deep violet-grey with a violet accent"),
    ("jam-oled", "OLED Black", "000000", "111114", "8B5CF6", "True black, for OLED screens at night"),
    ("jam-midnight", "Midnight", "0A0F1E", "161D33", "6EA8FE", "Navy night sky, cool blue accent"),
    ("jam-nord", "Nord", "2E3440", "3B4252", "88C0D0", "Arctic, frosty blue-greys"),
    ("jam-dracula", "Dracula", "282A36", "343746", "BD93F9", "The classic dark purple"),
    ("jam-mocha", "Catppuccin Mocha", "1E1E2E", "313244", "CBA6F7", "Soft pastels on warm dark"),
    ("jam-rosepine", "Rose Pine", "191724", "26233A", "EBBCBA", "Pine, faux fur and a bit of soho"),
    ("jam-tokyo", "Tokyo Night", "1A1B26", "24283B", "7AA2F7", "Neon lights of downtown Tokyo"),
    ("jam-gruvbox", "Gruvbox", "282828", "3C3836", "FABD2F", "Retro groove, warm and earthy"),
    ("jam-forest", "Forest", "0E1712", "1A2920", "5CD08D", "Moss, pine and evening light"),
    ("jam-ember", "Ember", "170D0C", "2A1714", "FF7A4D", "Glowing coals"),
    ("jam-ocean", "Ocean", "061418", "0F252B", "2ED3C6", "Deep sea teal"),
    ("jam-berry", "Strawberry Jam", "1A0B12", "2C1520", "FF4F7B", "Jam's jar, in colour"),
    ("jam-mono", "Monochrome", "101010", "1E1E1E", "E8E8E8", "Black, white and greys only"),
    ("jam-aurora", "Aurora", "0A1416", "132328", "7CF5C4", "Northern lights over a polar night"),
    ("jam-sakura", "Sakura", "1A1116", "2A1B23", "FF9EC6", "Cherry blossoms at dusk"),
    ("jam-lavender", "Lavender Haze", "15121F", "221D32", "B9A6FF", "Soft violet, half asleep"),
    ("jam-synthwave", "Synthwave", "140A1F", "231035", "FF4FD8", "Neon pink on an 80s night drive"),
    ("jam-coffee", "Coffee", "16110D", "241B15", "D4A373", "Dark roast with a little cream"),
    ("jam-arctic", "Arctic", "0C141B", "16212B", "9AD7FF", "Cold air, clear ice"),
    ("jam-matcha", "Matcha", "10150F", "1B2319", "A8D672", "Green tea, calm and bright"),
    ("jam-crimson", "Crimson", "160A0C", "261114", "FF4D5E", "Deep red velvet"),
    ("jam-solar", "Solar", "16130A", "262011", "FFC53D", "Golden hour"),
    ("jam-graphite", "Graphite", "141414", "1F1F1F", "9EA7B3", "Quiet grey steel"),
]

CSS = """/* Made by tools/make_jam_themes.py: change it there. Plain colours in place of Apple's acrylic layers, which the
   graphics card blurs again at every frame of a scroll. */

.window,
.sidebar,
.sidebar-column,
.playbar {
    background: $SolidBackgroundFillColorBaseBrush;
}

.navigation,
.main-column,
.content-background {
    background: transparent;
}

.main-column,
.playbar {
    border-width: 0;
}

.playbar-controls,
.now-playing,
.playbar-extras {
    background: transparent;
}

.frost {
    visibility: collapsed;
}

.content,
.page,
.settings-page,
.lyrics-panel,
.search-header,
.list-header,
.sticky-header-background {
    background: $ApplicationPageBackgroundThemeBrush;
}

.lcd,
.settings-card,
.menu,
.flyout,
.tooltip {
    background: $CardBackgroundFillColorDefaultBrush;
}

.lcd {
    corner-radius: 8px;
}

.volume-slider,
.scrubber {
    color: $AccentFillColorDefaultBrush;
    background: $ControlFillColorDefaultBrush;
}

.volume-slider Thumb,
.scrubber Thumb {
    background: $TextFillColorPrimaryBrush;
}

.album-artist {
    color: $AccentTextFillColorPrimaryBrush;
}

.now-playing-indicator {
    color: $AccentFillColorDefaultBrush;
}
"""


def channels(colour):
    return [int(colour[i:i + 2], 16) for i in (0, 2, 4)]


def mix(a, b, part):
    return "".join(f"{round(x + (y - x) * part):02X}" for x, y in zip(channels(a), channels(b)))


def luminance(colour):
    linear = [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in (v / 255 for v in channels(colour))]
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]


def contrast(a, b):
    high, low = sorted((luminance(a), luminance(b)), reverse=True)
    return (high + 0.05) / (low + 0.05)


def readable(colour, grounds, wanted):
    """The colour, made lighter until it reads at `wanted` on every ground."""
    part = 0.0
    while min(contrast(mix(colour, "FFFFFF", part), ground) for ground in grounds) < wanted and part < 1:
        part += 0.05
    return mix(colour, "FFFFFF", min(part, 1))


def colours(page, card, accent):
    hue, _, saturation = colorsys.rgb_to_hls(*(c / 255 for c in channels(page)))
    tint = "".join(f"{round(c * 255):02X}" for c in colorsys.hls_to_rgb(hue, 0.5, min(saturation, 0.35)))
    text = mix("FFFFFF", tint, 0.06)
    on_accent = "0B0B0E" if contrast(accent, "0B0B0E") >= contrast(accent, "FFFFFF") else "FFFFFF"
    keys = {
        "SolidBackgroundFillColorBaseBrush": mix(page, "000000", 0.22),
        "ApplicationPageBackgroundThemeBrush": page,
        "LayerFillColorDefaultBrush": page,
        "CardBackgroundFillColorDefaultBrush": card,
        "ControlFillColorDefaultBrush": mix(card, "FFFFFF", 0.09),
        "SubtleFillColorSecondaryBrush": "1A" + text,
        "SubtleFillColorTertiaryBrush": "0F" + text,
        "AccentFillColorDefaultBrush": accent,
        "AccentTextFillColorPrimaryBrush": readable(accent, (page, card), 4.5),
        "TextFillColorPrimaryBrush": text,
        "TextFillColorSecondaryBrush": readable(mix(text, page, 0.34), (page, card), 4.5),
        "TextFillColorTertiaryBrush": mix(text, page, 0.5),
        "TextFillColorDisabledBrush": "66" + text,
        "TextOnAccentFillColorPrimaryBrush": on_accent,
        "TextOnAccentFillColorSecondaryBrush": "CC" + on_accent,
    }
    for item in ("ListViewItem", "GridViewItem"):
        keys[f"{item}BackgroundSelected"] = "33" + accent
        keys[f"{item}BackgroundSelectedPointerOver"] = "44" + accent
        keys[f"{item}BackgroundSelectedPressed"] = "55" + accent
    return keys


def write(path, text):
    with open(path, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(text)


def main():
    for theme, name, page, card, accent, words in THEMES:
        folder = os.path.join(ROOT, theme)
        os.makedirs(folder, exist_ok=True)
        manifest = {
            "$schema": "../../schemas/manifest.schema.json", "id": theme, "name": name, "version": "1.0.0",
            "kind": "theme", "author": "Jam", "description": words + ".", "kitApi": "1.0", "colors": "colors.ini",
            "defaultScheme": "Dark", "tags": ["dark", "light-weight"],
        }
        write(os.path.join(folder, "manifest.json"), json.dumps(manifest, indent=2) + "\n")
        lines = [f"; {name}: made by tools/make_jam_themes.py.", "[Dark]"]
        lines += [f"{key} = {value}" for key, value in colours(page, card, accent).items()]
        write(os.path.join(folder, "colors.ini"), "\n".join(lines) + "\n")
        write(os.path.join(folder, "user.css"), CSS)
    print(f"{len(THEMES)} themes written")


if __name__ == "__main__":
    main()
