package app.jam.patches.applemusic

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import java.util.logging.Logger

@Suppress("unused")
val jamThemePatch = resourcePatch(
    name = "Jam theme",
    description = "Recolours Apple Music with one of Jam's themes: the accent everywhere, the pages and panels in " +
        "Android's dark mode. Choose the theme in the patch's options. Screens coloured from a song's cover keep doing so.",
    default = true,
) {
    compatibleWith(appleMusic)

    val theme by stringOption(
        key = "theme",
        default = "Jam",
        values = Palette.names().associateWith { it },
        title = "Theme",
        description = "Jam, OLED Black, Midnight, Nord, Dracula and the others of Jam for Windows.",
        required = true,
    ) { Palette.named(it) != null }

    execute {
        val palette = Palette.named(theme) ?: throw PatchException("Unknown theme: $theme")
        val recolour = Recolour(palette)
        resourceFiles("values").forEach { file ->
            file.rewrite { recolour.declarations(it, file.parentFile.name.contains("-night")) }
        }
        resourceFiles("drawable", "color", "layout").forEach { file -> file.rewrite(recolour::literals) }
        if (recolour.changed() == 0) throw PatchException("None of Apple Music's colours were found in this version.")
        Logger.getLogger("").info("Jam theme: $theme, ${recolour.changed()} colours changed")
    }
}
