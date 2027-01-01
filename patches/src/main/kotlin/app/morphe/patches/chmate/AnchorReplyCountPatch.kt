package app.morphe.patches.chmate

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

private data class ReplyCountProfile(
    val owner: String, val row: String, val rebuild: String, val anchors: String, val count: String,
    val number: String, val hidden: String, val matcher: String, val cache: String = "",
)

internal fun BytecodePatchContext.patchAnchorReplyCount(version: String) {
    val modern = version == "0.8.10.242 dev"
    val (owner, row, rebuild, anchors, count, number, hidden, matcher, cache) = when (version) {
        "0.8.10.191 dev" -> ReplyCountProfile("Lo/m9ExternalSyntheticLambda1;", "Lo/processAdDisplayErrorPostbackForUserError;",
            "c", "d", "r", "o", "N", "SE_", "am:Landroid/util/SparseIntArray;")
        "0.8.10.226 dev" -> ReplyCountProfile("Lo/listener;", "Lo/BouncyCastleSocketAdapterCompanion;",
            "b", "a", "p", "l", "K", "d", "z:Lo/getNextExecuteNanoTimeokhttp;")
        "0.8.10.242 dev" -> ReplyCountProfile("Lo/zzaW;", "Lo/KeJ11;",
            "invokeSuspend", "b", "s", "o", "j", "c")
        else -> return
    }
    val type = mutableClassDefBy(owner)
    val renderer = if (modern) mutableClassDefBy(
        "Ljp/syoboi/a2chMate/ui/reslist/ResListFragmentViewModel\$onBackPressedInput_delegatelambda0\$3;")
        else type
    val parameters = if (modern) listOf("Ljava/lang/Object;") else listOf("Z")
    val method = renderer.methods.single { it.name == rebuild && it.parameterTypes == parameters }
    val code = method.implementation!!.instructions.toList()
    fun fieldAt(index: Int) = (code[index] as? ReferenceInstruction)?.reference.toString()
    val counters = code.indices.filter { code[it].opcode == Opcode.IPUT && fieldAt(it) == "$row->$count:I" }
    check(counters.size == 3) { "$version incoming anchor count writes changed" }
    val inputOwner = (0 until counters.first()).last {
        code[it].opcode == Opcode.IGET_OBJECT && fieldAt(it).startsWith("$owner->$hidden:")
    }.let { (code[it] as TwoRegisterInstruction).registerB }
    val reads = (counters.first() + 1 until counters.last()).filter {
        code[it].opcode == Opcode.IGET_OBJECT && fieldAt(it) == "$row->$anchors:[I" &&
            code[it + 1].opcode == Opcode.ARRAY_LENGTH
    }
    check(reads.size == 2) { "$version incoming anchor count loops changed" }

    // Replace only the two incoming-count reads, leaving the native anchor arrays and
    // the rendering of the source response alone. Native NG checks are reused.
    val filter = MutableMethod(ImmutableMethod(owner, "haiagaruCountedAnchors",
        listOf(ImmutableMethodParameter(row, emptySet(), null)), "[I", 0x11, emptySet(), emptySet(),
        ImmutableMethodImplementation(5, emptyList(), emptyList(), emptyList())))
    val testFlags = if (modern) """
        invoke-virtual {p0, p1, v1}, $owner->$matcher(${row}Z)I
        move-result v1
        invoke-static {p1, v1}, Lapp/morphe/extension/chmate/FirstResponseNg;->replyCountModernFlags(Ljava/lang/Object;I)I
        move-result v1
    """ else """
        iget-object v2, p0, $owner->$cache
        invoke-virtual {p0, p1, v1, v2}, $owner->$matcher(${row}Z${cache.substringAfter(':')})I
        move-result v1
    """
    filter.addInstructions(0, """
        iget-object v0, p1, $row->$anchors:[I
        array-length v1, v0
        if-eqz v1, :keep
        const/4 v1, 0x1
        ${testFlags.trimIndent()}
        iget v2, p1, $row->$number:I
        invoke-static {v1, v2}, Lapp/morphe/extension/chmate/FirstResponseNg;->excludeFromReplyCount(II)Z
        move-result v1
        if-eqz v1, :keep
        const/4 v0, 0x0
        new-array v0, v0, [I
        :keep
        return-object v0
    """.trimIndent())
    type.methods.add(filter)
    for (index in reads.asReversed()) {
        val load = code[index] as TwoRegisterInstruction
        method.replaceInstruction(index, "invoke-virtual {v$inputOwner, v${load.registerB}}, $filter")
        method.addInstructions(index + 1, "move-result-object v${load.registerA}")
    }
}
