package app.jam.patches.applemusic

import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import java.util.logging.Logger

private val SPEEDS = linkedMapOf("Quick (40 % of the time)" to "40", "Quicker (25 %)" to "25", "Almost none (5 %)" to "5")

@Suppress("unused")
val quickAnimationsPatch = resourcePatch(
    name = "Quicker animations",
    description = "Shortens Apple Music's page, menu and fade animations, so that it answers sooner. Spinners and the " +
        "playing bars keep their pace.",
    default = true,
) {
    compatibleWith(appleMusic)

    val percent by stringOption(
        key = "percent",
        default = "40",
        values = SPEEDS,
        title = "Time kept",
        description = "How much of each animation's time stays, in percent (1 to 100).",
        required = true,
    ) { (it?.toIntOrNull() ?: 0) in 1..100 }

    execute {
        val quicken = Quicken(percent!!.toInt())
        resourceFiles("anim", "animator", "transition").forEach { file ->
            file.rewrite { quicken.animation(file.nameWithoutExtension, it) }
        }
        resourceFiles("values").filter { it.name == "integers.xml" }.forEach { it.rewrite(quicken::integers) }
        Logger.getLogger("").info("Quicker animations: ${quicken.changed()} durations shortened to $percent %")
    }
}
