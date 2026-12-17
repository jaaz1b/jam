package app.jam.patches.applemusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.logging.Logger

private const val ANDROID = "http://schemas.android.com/apk/res/android"
private const val JAM = "Lapp/jam/music/"

/** A call of one of Android's own methods, which keep their names whatever Apple's build does to the rest. */
internal class Call(val owner: String, instruction: Instruction) {
    /** "{v1, v2}" or "{v16 .. v18}", as the call has them. */
    val registers: String
    val range: String
    /** The register of the object it is called on. */
    val on: Int

    init {
        if (instruction is RegisterRangeInstruction) {
            on = instruction.startRegister
            registers = "{v$on .. v${on + instruction.registerCount - 1}}"
            range = "/range"
        } else {
            val five = instruction as FiveRegisterInstruction
            on = five.registerC
            registers = listOf(five.registerC, five.registerD, five.registerE, five.registerF, five.registerG)
                .take(five.registerCount).joinToString(", ", "{", "}") { "v$it" }
            range = ""
        }
    }
}

/** The method an instruction calls; null for a call of super, which would come back to itself if it were changed. */
private fun called(instruction: Instruction): MethodReference? =
    if (instruction.opcode == Opcode.INVOKE_SUPER || instruction.opcode == Opcode.INVOKE_SUPER_RANGE) null
    else (instruction as? ReferenceInstruction)?.reference as? MethodReference

/** Every call that [wanted] takes, in all of the app but Jam's own code. Gives how many there were. */
internal fun BytecodePatchContext.eachCall(wanted: (MethodReference) -> Boolean, change: (Call) -> Pair<Boolean, String>): Int {
    var count = 0
    val types = mutableListOf<String>()
    classDefForEach { definition ->
        if (!definition.type.startsWith(JAM) && definition.methods.any { method ->
                method.implementation?.instructions?.any { called(it)?.let(wanted) == true } == true
            }) types += definition.type
    }
    types.forEach { type ->
        mutableClassDefBy(type).methods.forEach methods@{ method ->
            val instructions = method.implementation?.instructions?.toList() ?: return@methods
            instructions.indices.reversed().forEach { index ->
                val reference = called(instructions[index]) ?: return@forEach
                if (!wanted(reference)) return@forEach
                val (replaces, code) = change(Call(reference.definingClass, instructions[index]))
                if (replaces) method.replaceInstruction(index, code) else method.addInstruction(index, code)
                count++
            }
        }
    }
    return count
}

/** Jam's page, its icon beside Apple Music's, and what starts Jam in each of Apple Music's processes. */
private val jamManifestPatch = resourcePatch {
    execute {
        listOf("drawable/jam_icon_front.xml", "drawable/jam_icon_back.xml", "drawable-anydpi-v26/jam_icon.xml", "drawable/jam_icon.xml").forEach { name ->
            val file = get("res/$name", false)
            file.parentFile.mkdirs()
            val bundled = object {}.javaClass.getResourceAsStream("/jam/res/$name") ?: throw PatchException("Jam's icon is missing: $name")
            bundled.use { from -> file.outputStream().use(from::copyTo) }
        }
        document("AndroidManifest.xml").use { manifest ->
            val application = manifest.getElementsByTagName("application").item(0)
            val packageName = manifest.documentElement.getAttribute("package")
            fun element(tag: String, vararg attributes: Pair<String, String>) = manifest.createElement(tag).apply {
                attributes.forEach { (name, value) -> setAttributeNS(ANDROID, "android:$name", value) }
            }
            application.appendChild(element("provider", "name" to "app.jam.music.JamStart", "authorities" to "$packageName.jam",
                "exported" to "false", "multiprocess" to "true", "initOrder" to "1000"))
            val page = element("activity", "name" to "app.jam.music.JamSettings", "exported" to "true", "label" to "Jam",
                "icon" to "@drawable/jam_icon", "theme" to "@android:style/Theme.DeviceDefault.NoActionBar", "taskAffinity" to "$packageName.jam",
                "configChanges" to "orientation|screenSize|smallestScreenSize|screenLayout|keyboardHidden|uiMode", "windowSoftInputMode" to "adjustResize")
            val opens = manifest.createElement("intent-filter")
            opens.appendChild(element("action", "name" to "android.intent.action.MAIN"))
            opens.appendChild(element("category", "name" to "android.intent.category.LAUNCHER"))
            page.appendChild(opens)
            application.appendChild(page)
        }
    }
}

@Suppress("unused")
val jamPatch = bytecodePatch(
    name = "Jam",
    description = "Adds Jam's page, with an icon of its own: Discord status with your own application ID and no Discord app, " +
        "Last.fm scrobbling, themes and animation speed.",
    default = true,
) {
    compatibleWith(appleMusic)
    dependsOn(jamManifestPatch)
    extendWith("extensions/jam.mpe")

    execute {
        // Where Apple Music's code (its media library, whatever its name in this version) switches its session on or
        // says what plays, Jam is handed the session.
        val calls = eachCall({
            it.definingClass == "Landroid/media/session/MediaSession;" && it.name in setOf("setActive", "setPlaybackState", "setMetadata")
        }) { call -> false to "invoke-static/range {v${call.on} .. v${call.on}}, ${JAM}NowPlaying;->session(Landroid/media/session/MediaSession;)V" }
        if (calls == 0) throw PatchException("Apple Music's media session was not found in this version: Discord and Last.fm would have nothing to show.")
        Logger.getLogger("").info("Jam: follows Apple Music's player from $calls places")
    }
}
