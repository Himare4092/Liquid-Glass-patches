package app.igliquidglass.patches.instagram

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.SupportedAbi

object Constants {
    const val EXTENSION_MPE = "extensions/instagram-liquid-glass.mpe"
    const val RUNTIME_CLASS = "Lapp/igliquidglass/extension/LiquidGlassRuntime;"
    const val CONFIG_CLASS = "Lapp/igliquidglass/extension/LiquidGlassConfig;"
    const val USER_SESSION_CLASS = "Lcom/instagram/common/session/UserSession;"

    val COMPATIBILITY_INSTAGRAM = Compatibility(
        name = "Instagram",
        packageName = "com.instagram.android",
        apkFileType = ApkFileType.APKM,
        appIconColor = 0xFC483C,
        targets = listOf(
            AppTarget(
                version = "458.0.0.58.163",
                minSdk = 28,
                versionCodes = mapOf(
                    SupportedAbi.ARM64_V8A to 386421780,
                ),
            ),
            AppTarget(
                version = null,
                minSdk = 28,
                isExperimental = true,
            ),
        ),
    )
}
