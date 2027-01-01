package app.morphe.patches.chmate

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction

internal fun BytecodePatchContext.patchShortToasts() {
    val show = "Landroid/widget/Toast;->show()V"
    val receiver = "Lapp/morphe/extension/chmate/ShortToasts;->show(Landroid/widget/Toast;)V"
    classDefForEach { owner ->
        if (!owner.type.startsWith("Lo/") && !owner.type.startsWith("Ljp/syoboi/") &&
            !owner.type.startsWith("Lapp/morphe/extension/chmate/")) return@classDefForEach
        if (owner.type.startsWith("Lapp/morphe/extension/chmate/ShortToasts")) return@classDefForEach
        fun matches(instruction: com.android.tools.smali.dexlib2.iface.instruction.Instruction) =
            instruction.opcode in setOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE) &&
                (instruction as? ReferenceInstruction)?.reference.toString() == show
        if (owner.methods.none { m -> m.implementation?.instructions?.any(::matches) == true })
            return@classDefForEach
        mutableClassDefBy(owner.type).methods.forEach { method ->
            method.implementation?.instructions?.toList()?.forEachIndexed { index, call ->
                if (matches(call)) {
                    val register = when (call) {
                        is FiveRegisterInstruction -> call.registerC
                        is RegisterRangeInstruction -> call.startRegister
                        else -> error("Unexpected toast receiver")
                    }
                    method.replaceInstruction(index, "invoke-static/range {v$register .. v$register}, $receiver")
                }
            }
        }
    }
}
