package app.mertalisahin.patches.instagram

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstructions
import app.morphe.patcher.literal
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.SupportedAbi.ARM64_V8A
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS = "Lapp/mertalisahin/extension/instagram/PrivateAccountIndicator;"
private const val USER_CLASS = "Lcom/instagram/user/model/User;"

private val COMPATIBILITY_INSTAGRAM = Compatibility(
    name = "Instagram",
    packageName = "com.instagram.android",
    apkFileType = ApkFileType.APKM,
    appIconColor = 0xFC483C,
    targets = listOf(
        AppTarget(version = "456.0.0.53.78", minSdk = 28, versionCodes = mapOf(ARM64_V8A to 386214534)),
    ),
)

// User getters read their JSON key by its String.hashCode(); the setter shares the literal but returns V.
internal object IsPrivateGetterFingerprint : Fingerprint(
    definingClass = USER_CLASS,
    returnType = "Ljava/lang/Boolean;",
    parameters = listOf(),
    filters = listOf(literal("is_private".hashCode())),
)

// Followers / following row binder; the third parameter is the row's User.
internal object FollowListBindViewFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I", "Landroid/view/View;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
    strings = listOf("null cannot be cast to non-null type com.instagram.user.userlist.adapter.FollowRowState"),
    filters = listOf(opcode(Opcode.RETURN_VOID)),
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

    extendWith("extensions/mertalisahin/instagram.mpe")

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
