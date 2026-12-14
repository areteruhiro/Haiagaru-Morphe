package app.morphe.patches.chmate

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal fun BytecodePatchContext.patchEdgeBoardMenu(version: String) {
    val bridge = "Lapp/morphe/extension/chmate/EdgeBoardMenu;"
    if (version == "0.8.10.191 dev") {
        val method = mutableClassDefBy("Lo/ooExternalSyntheticLambda0;").methods.single {
            it.name == "onViewCreated" && it.parameterTypes == listOf("Landroid/view/View;", "Landroid/os/Bundle;")
        }
        check(method.implementation!!.instructions.first().opcode == Opcode.INVOKE_SUPER)
        method.addInstructions(1, "invoke-static {p0, p1}, $bridge->appendLegacy(Ljava/lang/Object;Landroid/view/View;)V")
        return
    }
    val middle = version == "0.8.10.226 dev"
    if (!middle && version != "0.8.10.242 dev") return
    val owner = if (middle) "Lo/removeAllViews;" else "Lo/getClientKey;"
    val method = mutableClassDefBy(owner).methods.single {
        if (middle) it.name == "a" && it.parameterTypes.firstOrNull() == "Lo/jni_YGNodeInsertChildJNI;"
        else it.name == "d" && it.parameterTypes.firstOrNull() == "Ljp/syoboi/a2chMate/ui/boardproperty/BoardPropertyDialogViewModel;"
    }
    val code = method.implementation!!.instructions.toList()
    fun reference(index: Int) = (code[index] as? ReferenceInstruction)?.reference as? MethodReference
    val listRegister = if (middle) 10 else 8
    val modelRegister = if (middle) 9 else 1
    val target = if (middle) {
        val listConsumer = code.indices.single {
            val candidate = reference(it)
            candidate?.definingClass == "Lo/jni_YGConfigSetErrataJNI;" && candidate.name == "<init>" &&
                candidate.parameterTypes.lastOrNull() == "Ljava/util/List;"
        }
        (0 until listConsumer).last {
            code[it].opcode == Opcode.MOVE_RESULT_OBJECT &&
                (code[it] as OneRegisterInstruction).registerA == listRegister
        } + 1
    } else code.indices.first {
        reference(it)?.toString() == "Lo/zzbyy;->b()V"
    }
    val callback = "$bridge->appendRows(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;"
    method.addInstructions(target, """
        invoke-static {v$listRegister, v$modelRegister}, $callback
        move-result-object v$listRegister
        ${if (middle) "" else "check-cast v$listRegister, Lo/zzbyy;"}
    """.trimIndent())
}
