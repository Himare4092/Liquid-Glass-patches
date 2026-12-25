package app.igliquidglass.patches.instagram

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.Opcode

/**
 * Internal shared patch that bundles our completely isolated extension DEX
 * (app.igliquidglass.extension.*) and initializes LiquidGlassRuntime at the very end
 * of InstagramAppShell.onCreate() so it never collides with Piko's invoke-super+1 hook.
 */
internal val sharedExtensionPatch = patch {
    extendWith(Constants.EXTENSION_MPE)

    execute {
        val onCreate = InstagramAppShellOnCreateFingerprint.method
        val returnIndices = onCreate.instructions
            .withIndex()
            .filter { it.value.opcode == Opcode.RETURN_VOID }
            .map { it.index }
            .reversed()

        if (returnIndices.isEmpty()) {
            throw PatchException("Could not find return-void in InstagramAppShell.onCreate()")
        }

        val thisReg = onCreate.implementation!!.registerCount - 1
        for (retIdx in returnIndices) {
            onCreate.addInstructions(
                retIdx,
                """
                    invoke-static/range { v$thisReg .. v$thisReg }, ${Constants.RUNTIME_CLASS}->init(Landroid/app/Application;)V
                """.trimIndent(),
            )
        }
    }
}

internal fun appendConfigStaticInit(
    configClinit: app.morphe.patcher.util.proxy.mutableTypes.MutableMethod,
    smaliSnippet: String,
) {
    val retIdx = configClinit.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
    if (retIdx < 0) {
        throw PatchException("Could not find return-void in LiquidGlassConfig.<clinit>()")
    }
    configClinit.addInstructions(retIdx, smaliSnippet.trimIndent())
}
