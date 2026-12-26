package app.igliquidglass.patches.instagram

import app.morphe.patcher.patch.patch

@Suppress("unused")
val liquidGlassSettingsPatch = patch(
    name = "Liquid Glass Settings",
    description = "Adds a live in-app settings panel accessible from a dedicated Liquid Glass icon button in the Profile screen's top-right action bar, with independent per-surface 8-parameter optical controls. Does not touch ModalActivity or Piko settings.",
    default = true,
) {
    compatibleWith(Constants.COMPATIBILITY_INSTAGRAM)
    dependsOn(liquidGlassPatch)

    execute {
        appendConfigStaticInit(
            LiquidGlassConfigClinitFingerprint.method,
            """
                const/4 v0, 0x1
                sput-boolean v0, ${Constants.CONFIG_CLASS}->PATCH_SETTINGS_UI_INSTALLED:Z
            """,
        )
    }
}
