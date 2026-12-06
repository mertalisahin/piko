package app.mertalisahin.patches.instagram

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstructions
import app.morphe.patcher.literal
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS = "$EXTENSION_PACKAGE/PrivateAccountIndicator;"

// User getters read their JSON key by its String.hashCode(); the setter shares the literal but returns V.
internal object IsPrivateGetterFingerprint : Fingerprint(
    definingClass = USER_CLASS,
    returnType = "Ljava/lang/Boolean;",
    parameters = listOf(),
    filters = listOf(literal("is_private".hashCode())),
)

internal object IsPrivateExtensionFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "isPrivate",
)

@Suppress("unused")
val privateAccountIndicatorPatch = patch(
    name = "Private account indicator",
    description = "Shows a lock next to the username of private accounts in followers and following lists.",
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION_FILE)

    execute {
        IsPrivateExtensionFingerprint.method.apply {
            removeInstructions(0, instructions.size)
            addInstructions(
                0,
                """
                check-cast p0, $USER_CLASS
                invoke-virtual {p0}, $USER_CLASS->${IsPrivateGetterFingerprint.originalMethod.name}()Ljava/lang/Boolean;
                move-result-object p0
                return-object p0
                """,
            )
        }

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
