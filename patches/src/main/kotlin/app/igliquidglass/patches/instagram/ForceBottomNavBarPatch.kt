package app.igliquidglass.patches.instagram

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.intOption
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

@Suppress("unused")
val forceBottomNavBarPatch = patch(
    name = "Force Bottom Navigation Bar",
    description = "Keeps the bottom Liquid Glass navigation bar on tablets and large screens (>= 600dp) instead of switching to the left navigation rail, with independent portrait and landscape width settings.",
    default = false,
) {
    compatibleWith(Constants.COMPATIBILITY_INSTAGRAM)
    dependsOn(sharedExtensionPatch)

    val portraitNavBarWidthPercent by intOption(
        key = "portraitNavBarWidthPercent",
        default = 100,
        title = "Portrait Bottom Nav Width (%)",
        description = "Default horizontal width percentage (35-100) of the bottom navigation bar in portrait orientation.",
    )

    val landscapeNavBarWidthPercent by intOption(
        key = "landscapeNavBarWidthPercent",
        default = 100,
        title = "Landscape Bottom Nav Width (%)",
        description = "Default horizontal width percentage (35-100) of the bottom navigation bar in landscape orientation.",
    )

    execute {
        val portraitWidth = (portraitNavBarWidthPercent ?: 100).coerceIn(35, 100)
        val landscapeWidth = (landscapeNavBarWidthPercent ?: 100).coerceIn(35, 100)
        appendConfigStaticInit(
            LiquidGlassConfigClinitFingerprint.method,
            """
                const/4 v0, 0x1
                sput-boolean v0, ${Constants.CONFIG_CLASS}->PATCH_FORCE_BOTTOM_NAV_INSTALLED:Z
                const/16 v0, 0x${Integer.toHexString(portraitWidth)}
                sput v0, ${Constants.CONFIG_CLASS}->PATCH_DEFAULT_BOTTOM_NAV_WIDTH_PORTRAIT:I
                const/16 v0, 0x${Integer.toHexString(landscapeWidth)}
                sput v0, ${Constants.CONFIG_CLASS}->PATCH_DEFAULT_BOTTOM_NAV_WIDTH_LANDSCAPE:I
            """,
        )

        // 1. Dynamically resolve the shared large-screen width breakpoint helper (e.g. isLargeScreenWidth(I)Z)
        //    invoked by MainTabUtil (TabletNavBarCheckFingerprint), InstagramMainActivity (Ddf/A15/A29/Hde),
        //    and large-screen layout helpers (left nav bar stub width & bottom insets).
        //    Hooking this single (I)Z helper moves the nav bar to the bottom on all tablets (>= 600dp)
        //    with zero leftover left-rail gap and zero edits to InstagramMainActivity (100% Piko-safe).
        val widthCheckRef = TabletNavBarCheckFingerprint.method.implementation!!.instructions
            .filter { it.opcode == Opcode.INVOKE_STATIC }
            .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
            .firstOrNull { it.parameterTypes == listOf("I") && it.returnType == "Z" }
            ?: throw PatchException("Could not resolve large-screen width (I)Z check invoked by MainTabUtil")

        val widthCheckMethod = mutableClassDefBy(widthCheckRef.definingClass).methods.firstOrNull {
            it.name == widthCheckRef.name &&
                it.parameterTypes == widthCheckRef.parameterTypes &&
                it.returnType == widthCheckRef.returnType
        } ?: throw PatchException("Could not find mutable method for $widthCheckRef")

        widthCheckMethod.apply {
            addInstructions(
                0,
                """
                    invoke-static {}, ${Constants.RUNTIME_CLASS}->shouldForceBottomNavBar()Z
                    move-result v0
                    if-eqz v0, :original_width_check
                    const/4 v0, 0x0
                    return v0
                """.trimIndent(),
                ExternalLabel("original_width_check", getInstruction(0)),
            )
        }

        // 2. Also guard MainTabUtil's (Context)Z wrapper directly as defense-in-depth.
        TabletNavBarCheckFingerprint.method.apply {
            addInstructions(
                0,
                """
                    invoke-static {}, ${Constants.RUNTIME_CLASS}->shouldForceBottomNavBar()Z
                    move-result v0
                    if-eqz v0, :original_tablet_check
                    const/4 v0, 0x0
                    return v0
                """.trimIndent(),
                ExternalLabel("original_tablet_check", getInstruction(0)),
            )
        }
    }
}
