package app.mertalisahin.patches.instagram

import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS = "$EXTENSION_PACKAGE/PrivateAccountIndicator;"

@Suppress("unused")
val privateAccountIndicatorPatch = patch(
    name = "Private account indicator",
    description = "Shows a lock next to the username of private accounts in followers and following lists.",
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    dependsOn(userModelPatch)

    execute {
        // Re-located rather than taken from the match: piko's friendship indicator, applied in the
        // same run, also inserts a call before this return.
        FollowListBindViewFingerprint.method.apply {
            addInstructionsAtControlFlowLabel(
                instructions.indexOfFirst { it.opcode == Opcode.RETURN_VOID },
                "invoke-static/range {p2 .. p3}, $EXTENSION_CLASS->onRowBound(Landroid/view/View;Ljava/lang/Object;)V",
            )
        }
    }
}
