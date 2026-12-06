package app.mertalisahin.patches.instagram

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.SupportedAbi.ARM64_V8A
import com.android.tools.smali.dexlib2.Opcode

internal const val EXTENSION_PACKAGE = "Lapp/mertalisahin/extension/instagram"
internal const val EXTENSION_FILE = "extensions/mertalisahin/instagram.mpe"
internal const val USER_CLASS = "Lcom/instagram/user/model/User;"
internal const val USER_SESSION_CLASS = "Lcom/instagram/common/session/UserSession;"

internal val COMPATIBILITY_INSTAGRAM = Compatibility(
    name = "Instagram",
    packageName = "com.instagram.android",
    apkFileType = ApkFileType.APKM,
    appIconColor = 0xFC483C,
    targets = listOf(
        AppTarget(version = "456.0.0.53.78", minSdk = 28, versionCodes = mapOf(ARM64_V8A to 386214534)),
    ),
)

// Followers / following row binder: (this, position, row View, row User, row state).
internal object FollowListBindViewFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I", "Landroid/view/View;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
    strings = listOf("null cannot be cast to non-null type com.instagram.user.userlist.adapter.FollowRowState"),
    filters = listOf(opcode(Opcode.RETURN_VOID)),
)
