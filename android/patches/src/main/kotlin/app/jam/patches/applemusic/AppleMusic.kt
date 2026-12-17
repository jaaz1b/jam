package app.jam.patches.applemusic

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.ResourcePatchContext
import java.io.File

/** Any version: the patches go by what the resources hold, not by one version's names. */
internal val appleMusic = Compatibility(
    name = "Apple Music",
    packageName = "com.apple.android.music",
    apkFileType = ApkFileType.APKM,
    appIconColor = 0xFA2D48,
    targets = listOf(AppTarget(version = null, isExperimental = true)),
)

/** The decoded XML files of the res folders whose name is one of [kinds], with or without qualifiers (values-night). */
internal fun ResourcePatchContext.resourceFiles(vararg kinds: String): List<File> =
    get("res").listFiles().orEmpty()
        .filter { it.isDirectory && it.name.substringBefore('-') in kinds }
        .flatMap { it.listFiles().orEmpty().toList() }
        .filter { it.extension == "xml" }

/** Rewrites the file only when [change] changes its text. */
internal fun File.rewrite(change: (String) -> String) {
    val before = readText()
    val after = change(before)
    if (after != before) writeText(after)
}
