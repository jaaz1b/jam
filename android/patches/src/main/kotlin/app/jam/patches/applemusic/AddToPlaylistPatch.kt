package app.jam.patches.applemusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import java.util.logging.Logger

/** Where Apple Music keeps whether it asked "Add to Library?", the question before the first song goes to a playlist. */
private const val ASKED = "atpwatl_dialog"

private val Instruction.reference get() = (this as? ReferenceInstruction)?.reference

private fun Instruction.field() = (reference as? FieldReference)?.let { "${it.definingClass}->${it.name}" }

/** The place where [asked] was read and a second answer, "has the library been updated once", was just put in a register. */
private fun secondAnswer(code: List<Instruction>, asked: String): Int? {
    code.indices.filter { code[it].opcode == Opcode.SGET_OBJECT && code[it].field() == asked }.forEach { read ->
        for (index in read + 2..minOf(read + 16, code.size - 3)) {
            val call = code[index - 1].takeIf { it.opcode == Opcode.INVOKE_STATIC }?.reference as? MethodReference ?: continue
            if (code[index].opcode != Opcode.MOVE_RESULT || call.returnType != "Z" || call.parameterTypes.isNotEmpty()) continue
            val answer = (code[index] as OneRegisterInstruction).registerA
            // The two answers are then looked at, with nothing between but constants the compiler moved up.
            val looks = code.drop(index + 1).filterNot { it.opcode.name.startsWith("const", ignoreCase = true) }.take(2)
            if (looks.map { it.opcode } == listOf(Opcode.IF_NEZ, Opcode.IF_EQZ) && (looks[1] as OneRegisterInstruction).registerA == answer) return index
        }
    }
    return null
}

/**
 * Add to Playlist, on an Apple Music that never asked "Add to Library?": it asks only if it noted that the library was
 * updated once, and without that note the button does nothing at all, with no message. A fresh install, which a patched
 * one always is, starts without either. The menu has already made sure that the library is ready, so it may always ask.
 * A version of Apple Music where this is not found keeps its button as it is.
 */
internal val addToPlaylistPatch = bytecodePatch {
    execute {
        var asked: String? = null
        val types = mutableListOf<String>()
        classDefForEach { definition ->
            val code = definition.methods.firstOrNull { it.name == "<clinit>" }?.implementation?.instructions?.toList() ?: return@classDefForEach
            val name = code.indexOfFirst { (it.reference as? StringReference)?.string == ASKED }
            if (name >= 0) asked = code.drop(name).take(6).firstOrNull { it.opcode == Opcode.SPUT_OBJECT }?.field()
        }
        asked?.let { field ->
            classDefForEach { definition ->
                if (definition.methods.any { method -> method.implementation?.instructions?.let { secondAnswer(it.toList(), field) } != null }) types += definition.type
            }
            types.forEach { type ->
                mutableClassDefBy(type).methods.forEach methods@{ method ->
                    val code = method.implementation?.instructions?.toList() ?: return@methods
                    val index = secondAnswer(code, field) ?: return@methods
                    method.addInstruction(index + 1, "const/16 v${(code[index] as OneRegisterInstruction).registerA}, 0x1")
                }
            }
        }
        Logger.getLogger("").info("Add to Playlist: " + if (types.isEmpty()) "left as it is, its question was not found" else "asks its question on a fresh install too")
    }
}
