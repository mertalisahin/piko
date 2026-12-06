package app.mertalisahin.patches.instagram

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstructions
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.util.logging.Logger

private const val EXTENSION_CLASS = "$EXTENSION_PACKAGE/BlockCheck;"
private const val CALLBACK_CLASS = "$EXTENSION_PACKAGE/FollowingPageCallback;"

// Synchronous users/{id}/info/ lookup: builds the request, attaches a result-capturing callback,
// runs it inline and returns the User (null for an API error such as "User not found").
internal object ProfileUserRequestFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf(USER_SESSION_CLASS, "Ljava/lang/String;"),
    returnType = USER_CLASS,
    strings = listOf("users/%s/info/"),
)

// friendships/{id}/following/ request builder: (session, path, query, source, max_id, ..., order, ...).
internal object FollowingRequestFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    parameters = listOf(USER_SESSION_CLASS) + List(6) { "Ljava/lang/String;" } + listOf("I", "Z", "Z", "Z", "Z"),
    strings = listOf("max_id", "filter_dismissed_users"),
)

// Following list page callback; casts the response and reads its items, then its next_max_id.
internal object FollowingResponseFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    strings = listOf("loggedInUserWithFoldingFollowingListModelByUserId"),
    filters = listOf(methodCall(name = "getItems")),
)

internal object UsernameFingerprint : Fingerprint(
    definingClass = USER_CLASS,
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        literal("username".hashCode()),
        methodCall(
            definingClass = "Lcom/instagram/pando/livetree/LiveTreeJNI;",
            returnType = "Ljava/lang/String;",
            location = MatchAfterWithin(1),
        ),
    ),
)

// Writes the user's strong id; the call right after the key is the id getter.
internal object UserIdFingerprint : Fingerprint(
    definingClass = USER_CLASS,
    returnType = "Lcom/facebook/pando/TreeUpdaterJNI;",
    filters = listOf(
        string("strong_id__"),
        methodCall(definingClass = "this", parameters = listOf(), returnType = "Ljava/lang/String;", location = MatchAfterImmediately()),
    ),
)

internal object IsVerifiedGetterFingerprint : Fingerprint(
    definingClass = USER_CLASS,
    returnType = "Ljava/lang/Boolean;",
    parameters = listOf(),
    filters = listOf(literal("is_verified".hashCode())),
)

// Follow list adapter's rebuild: clears its rows, then adds one per user with the follow row binder.
internal object FollowListAdapterRebuildFingerprint : Fingerprint(
    strings = listOf("Invalid type for user groups in FollowListAdapter."),
)

internal object NamesExtensionFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "names",
)

private fun String.javaName() = removePrefix("L").removeSuffix(";").replace('/', '.')

private fun Method.references() = implementation!!.instructions.mapNotNull { (it as? ReferenceInstruction)?.reference }

private fun Method.typeOf(opcode: Opcode) =
    (implementation!!.instructions.first { it.opcode == opcode } as ReferenceInstruction).reference.let { (it as TypeReference).type }

@Suppress("unused")
val followingListToolsPatch = patch(
    name = "Following list tools",
    description = "Adds a Filter button (private, public, verified) to every followers and following list, " +
        "and a Check blocks button to your own Following list. " +
        "The block check also runs on its own at most every 6 hours, and lists accounts that vanished from your " +
        "Following and can no longer be found: they blocked you, or deactivated their account.",
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION_FILE)

    execute {
        val profileRequest = ProfileUserRequestFingerprint.originalMethod
        val callbackBase = classDefBy(profileRequest.typeOf(Opcode.NEW_INSTANCE)).superclass!!
        val methodRefs = profileRequest.references().filterIsInstance<MethodReference>()
        val attach = methodRefs.first { it.parameterTypes.singleOrNull()?.toString() == callbackBase }
        // The inline runner is the static (task)V call that follows attaching the callback.
        val runner = methodRefs.drop(methodRefs.indexOf(attach) + 1).first {
            it.parameterTypes.size == 1 && it.returnType == "V" && it.definingClass != callbackBase
        }

        val responseMethod = FollowingResponseFingerprint.originalMethod
        val responseClass = responseMethod.typeOf(Opcode.CHECK_CAST)
        val nextMaxId = responseMethod.references().filterIsInstance<MethodReference>().first {
            it.definingClass == responseClass && it.parameterTypes.isEmpty() &&
                it.returnType == "Ljava/lang/String;" && it.name != "getItems"
        }

        // Filter: rows are skipped where the adapter adds them, so filtered accounts never become views.
        val rebuild = FollowListAdapterRebuildFingerprint.originalMethod
        val adapterBase = FollowListAdapterRebuildFingerprint.originalClassDef.superclass!!
        val rebuildRefs = rebuild.references().filterIsInstance<MethodReference>().filter { it.definingClass == adapterBase }
        val addRow = rebuildRefs.first { it.parameterTypes.size == 3 && it.returnType == "I" }
        val clearRows = rebuildRefs.first { it.parameterTypes.isEmpty() && it.returnType == "V" }
        val rowBinder = FollowListBindViewFingerprint.originalClassDef.type

        // Every adapter showing follow rows, with the method that clears and re-adds its rows.
        val rebuilders = mutableListOf<String>()
        classDefForEach { adapter ->
            if (adapter.superclass != adapterBase || adapter.fields.none { it.type == rowBinder }) return@classDefForEach
            adapter.methods.firstOrNull { method ->
                method.implementation != null && method.references().any {
                    it is MethodReference && it.definingClass == adapterBase && it.name == clearRows.name && it.parameterTypes.isEmpty()
                }
            }?.let { rebuilders += "${adapter.type.javaName()}|${it.name}|${it.parameterTypes.size}" }
        }

        mutableClassDefBy(adapterBase).methods.first {
            it.name == addRow.name && it.returnType == "I" &&
                it.parameterTypes.map(CharSequence::toString) == addRow.parameterTypes.map(CharSequence::toString)
        }.apply {
            // The row count (the return value) is read first; the store field is then read again to add.
            val returnIndex = instructions.indexOfFirst { it.opcode == Opcode.RETURN }
            val reloadIndex = instructions.subList(0, returnIndex).indexOfLast { it.opcode == Opcode.IGET_OBJECT }
            val count = (getInstruction(returnIndex) as OneRegisterInstruction).registerA
            val free = (getInstruction(reloadIndex) as TwoRegisterInstruction).registerA
            check(free != count) { "Unexpected add-row register layout" }
            addInstructions(
                reloadIndex,
                """
                invoke-static {p1, p2}, $EXTENSION_CLASS->skipRow(Ljava/lang/Object;Ljava/lang/Object;)Z
                move-result v$free
                if-nez v$free, :skip_row
                """,
                ExternalLabel("skip_row", getInstruction(returnIndex)),
            )
        }

        val names = listOf(
            FollowingRequestFingerprint.originalClassDef.type.javaName(),
            FollowingRequestFingerprint.originalMethod.name,
            attach.name,
            runner.definingClass.javaName(),
            runner.name,
            nextMaxId.name,
            UsernameFingerprint.originalMethod.name,
            UserIdFingerprint.instructionMatches.last().methodReference.name,
            profileRequest.definingClass.javaName(),
            profileRequest.name,
            IsPrivateGetterFingerprint.originalMethod.name,
            IsVerifiedGetterFingerprint.originalMethod.name,
            rowBinder.javaName(),
            rebuilders.joinToString(";"),
        )
        Logger.getLogger("FollowingListToolsPatch").info("Resolved $names, callback base $callbackBase")
        NamesExtensionFingerprint.method.apply {
            removeInstructions(0, instructions.size)
            addInstructions(
                0,
                """
                const-string v0, "${names.joinToString("\\n")}"
                return-object v0
                """,
            )
        }

        // Instagram's callback base class has an obfuscated name Java can't extend directly.
        mutableClassDefBy(CALLBACK_CLASS).setSuperClass(callbackBase)

        FollowListBindViewFingerprint.method.apply {
            addInstructionsAtControlFlowLabel(
                instructions.indexOfFirst { it.opcode == Opcode.RETURN_VOID },
                "invoke-static/range {p0 .. p3}, $EXTENSION_CLASS->onRowBound(Ljava/lang/Object;ILandroid/view/View;Ljava/lang/Object;)V",
            )
        }
    }
}
