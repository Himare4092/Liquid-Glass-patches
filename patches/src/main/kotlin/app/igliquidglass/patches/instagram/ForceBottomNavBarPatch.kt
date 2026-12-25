package app.igliquidglass.patches.instagram

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel

@Suppress("unused")
val forceBottomNavBarPatch = patch(
    name = "Force Bottom Navigation Bar",
    description = "Keeps the bottom Liquid Glass navigation bar on tablets and large screens (>= 600dp) instead of switching to the left navigation rail.",
    default = false,
) {
    compatibleWith(Constants.COMPATIBILITY_INSTAGRAM)
    dependsOn(sharedExtensionPatch)

    execute {
        appendConfigStaticInit(
            LiquidGlassConfigClinitFingerprint.method,
            """
                const/4 v0, 0x1
                sput-boolean v0, ${Constants.CONFIG_CLASS}->PATCH_FORCE_BOTTOM_NAV_INSTALLED:Z
            """,
        )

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
