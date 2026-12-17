package app.jam.patches.applemusic

import app.jam.music.look.Palette
import app.jam.music.look.Recolour
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import java.util.logging.Logger

@Suppress("unused")
val jamThemePatch = resourcePatch(
    name = "Jam theme",
    description = "Recolours Apple Music with one of Jam's 24 themes: the accent everywhere, the pages and panels in " +
        "Android's dark mode. From Android 11 on, pick another at any time on Jam's page. Screens coloured from a song's cover keep doing so.",
    default = true,
) {
    compatibleWith(appleMusic)
    dependsOn(jamPatch)

    val theme by stringOption(
        key = "theme",
        default = "Jam",
        values = Palette.names().associateWith { it },
        title = "Theme",
        description = "The one Apple Music starts with. Before Android 11 it is the only one.",
        required = true,
    ) { Palette.named(it) != null }

    execute {
        val name = Palette.names().first { it.equals(theme!!.trim(), ignoreCase = true) }
        val recolour = Recolour(Palette.named(name))
        resourceFiles("values").forEach { file -> file.rewrite { recolour.declarations(it, file.parentFile.name) } }
        resourceFiles("drawable", "color", "layout").forEach { file -> file.rewrite(recolour::literals) }
        if (recolour.found().isEmpty()) throw PatchException("None of Apple Music's colours were found in this version.")
        val colours = get("res/values/colors.xml")
        if (!colours.exists()) colours.writeText("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n</resources>\n")
        colours.rewrite { it.replaceFirst("</resources>", recolour.additions() + "</resources>") }

        // What Jam needs to lay another theme over this one while Apple Music runs.
        val noted = recolour.found().distinctBy { it.name + "/" + it.folder }.joinToString(",\n") { one ->
            "[\"${one.name}\",\"${one.folder}\",\"%08x\",${if (one.dark) 1 else 0}]".format(one.argb)
        }
        val note = get("assets/jam/colors.json", false)
        note.parentFile.mkdirs()
        note.writeText("{\"theme\":\"$name\",\"colors\":[\n$noted\n]}\n")
        Logger.getLogger("").info("Jam theme: $name, ${recolour.found().size} colours")
    }
}
