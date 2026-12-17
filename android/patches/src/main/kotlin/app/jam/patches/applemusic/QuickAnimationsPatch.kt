package app.jam.patches.applemusic

import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import java.util.logging.Logger

private const val MOTION = "Lapp/jam/music/Motion;"
private val SPEEDS = linkedMapOf("Quick (40 % of the time)" to "40", "Quicker (25 %)" to "25", "Almost none (5 %)" to "5")

/** Android's animations that code starts, with what their setDuration gives back. */
private val ANIMATIONS = mapOf(
    "Landroid/animation/ValueAnimator;" to "Landroid/animation/ValueAnimator;",
    "Landroid/animation/ObjectAnimator;" to "Landroid/animation/ObjectAnimator;",
    "Landroid/animation/AnimatorSet;" to "Landroid/animation/AnimatorSet;",
    "Landroid/animation/Animator;" to "Landroid/animation/Animator;",
    "Landroid/view/ViewPropertyAnimator;" to "Landroid/view/ViewPropertyAnimator;",
    "Landroid/view/animation/Animation;" to "V",
    "Landroid/view/animation/AlphaAnimation;" to "V",
    "Landroid/view/animation/TranslateAnimation;" to "V",
    "Landroid/view/animation/ScaleAnimation;" to "V",
    "Landroid/view/animation/AnimationSet;" to "V",
)

/** The ones started in code: their time is decided while Apple Music runs, on Jam's page. */
private val codeAnimationsPatch = bytecodePatch {
    dependsOn(jamPatch)

    execute {
        val calls = eachCall({ it.name == "setDuration" && it.parameterTypes.map(CharSequence::toString) == listOf("J") && ANIMATIONS[it.definingClass] == it.returnType }) { call ->
            true to "invoke-static${call.range} ${call.registers}, $MOTION->setDuration(${if (ANIMATIONS[call.owner] == "V") "Landroid/view/animation/Animation;" else call.owner}J)${ANIMATIONS[call.owner]}"
        }
        val scales = eachCall({
            it.definingClass == "Landroid/provider/Settings\$Global;" && it.name == "getFloat" && it.parameterTypes.size == 3
        }) { call ->
            true to "invoke-static${call.range} ${call.registers}, $MOTION->getFloat(Landroid/content/ContentResolver;Ljava/lang/String;F)F"
        }
        Logger.getLogger("").info("Quicker animations: $calls started in code, $scales readings of the phone's own speed")
    }
}

@Suppress("unused")
val quickAnimationsPatch = resourcePatch(
    name = "Quicker animations",
    description = "Shortens Apple Music's page, menu and fade animations, so that it answers sooner. Spinners and the " +
        "playing bars keep their pace. The ones started in code can be changed later on Jam's page.",
    default = true,
) {
    compatibleWith(appleMusic)
    dependsOn(codeAnimationsPatch)

    val percent by stringOption(
        key = "percent",
        default = "40",
        values = SPEEDS,
        title = "Time kept",
        description = "How much of the time of the animations in Apple Music's files stays, in percent (1 to 100).",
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
