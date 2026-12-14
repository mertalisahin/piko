package app.mertalisahin.patches.instagram

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstructions
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.SupportedAbi.ARM64_V8A
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

internal const val EXTENSION_PACKAGE = "Lapp/mertalisahin/extension/instagram"
internal const val EXTENSION_FILE = "extensions/mertalisahin/instagram.mpe"
internal const val USER_SESSION_CLASS = "Lcom/instagram/common/session/UserSession;"
private const val MODEL_EXTENSION_CLASS = "$EXTENSION_PACKAGE/Model;"

internal val COMPATIBILITY_INSTAGRAM = Compatibility(
    name = "Instagram",
    packageName = "com.instagram.android",
    apkFileType = ApkFileType.APKM,
    appIconColor = 0xFC483C,
    targets = listOf(
        AppTarget(version = "458.0.0.58.163", minSdk = 28, versionCodes = mapOf(ARM64_V8A to 386421780)),
    ),
)

// Followers / following row binder: (this, position, row View, row User, row state).
internal object FollowListBindViewFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I", "Landroid/view/View;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
    strings = listOf("null cannot be cast to non-null type com.instagram.user.userlist.adapter.FollowRowState"),
    filters = listOf(opcode(Opcode.RETURN_VOID)),
)

/** Instagram's (obfuscated) User model: the first cast in the row binder is its model parameter. */
internal val userClass: String
    get() = FollowListBindViewFingerprint.originalMethod.implementation!!.instructions
        .first { it.opcode == Opcode.CHECK_CAST }
        .let { ((it as ReferenceInstruction).reference as TypeReference).type }

internal object ModelValueExtensionFingerprint : Fingerprint(
    definingClass = MODEL_EXTENSION_CLASS,
    name = "value",
)

/** Points Model.value(user, keyHash) at the User model's generated field accessor. */
internal val userModelPatch = patch {
    extendWith(EXTENSION_FILE)

    execute {
        // The generated model reads any field by its name's hash: (int) -> Object, a switch on hash bits.
        val accessor = classDefBy(userClass).methods.single { method ->
            method.parameterTypes.map(CharSequence::toString) == listOf("I") &&
                method.returnType == "Ljava/lang/Object;" &&
                !AccessFlags.STATIC.isSet(method.accessFlags) &&
                method.implementation?.instructions?.any { it.opcode == Opcode.PACKED_SWITCH } == true &&
                method.implementation?.instructions?.any { it.opcode == Opcode.SHR_INT_LIT8 } == true
        }
        ModelValueExtensionFingerprint.method.apply {
            removeInstructions(0, instructions.size)
            addInstructions(
                0,
                """
                check-cast p0, $userClass
                invoke-virtual {p0, p1}, $userClass->${accessor.name}(I)Ljava/lang/Object;
                move-result-object p0
                return-object p0
                """,
            )
        }
    }
}
