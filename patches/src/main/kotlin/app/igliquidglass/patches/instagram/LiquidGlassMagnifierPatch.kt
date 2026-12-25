package app.igliquidglass.patches.instagram

import app.morphe.patcher.patch.patch

@Suppress("unused")
val liquidGlassMagnifierPatch = patch(
    name = "Liquid Glass Magnifier Lens",
    description = "Adds an iOS 26-style floating magnifying glass lens when touching or sliding across the bottom navigation bar.",
    default = true,
) {
    compatibleWith(Constants.COMPATIBILITY_INSTAGRAM)
    dependsOn(liquidGlassPatch)

    execute {
        appendConfigStaticInit(
            LiquidGlassConfigClinitFingerprint.method,
            """
                const/4 v0, 0x1
                sput-boolean v0, ${Constants.CONFIG_CLASS}->PATCH_MAGNIFIER_LENS_INSTALLED:Z
            """,
        )
    }
}
