package app.igliquidglass.patches.instagram

import app.morphe.patcher.patch.patch

@Suppress("unused")
val liquidGlassSettingsPatch = patch(
    name = "Liquid Glass Settings",
    description = "Adds a live in-app settings panel (open via 3-finger tap anywhere or long-pressing the bottom navigation bar) with independent per-surface 8-parameter optical controls and magnifier lens controls. Does not touch ModalActivity or Piko settings.",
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
