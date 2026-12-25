package app.igliquidglass.patches.instagram

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.intOption
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

@Suppress("unused")
val liquidGlassPatch = patch(
    name = "Liquid Glass",
    description = "Applies iOS 26-style AGSL Liquid Glass (real-time blur, liquid refraction, specular rim, Fresnel glow, 7-color chromatic aberration) across all eligible Instagram surfaces (nav bar, top headers, DM header & composer, comment/story reply bar, search bar, bottom sheets, floating pills). 100% compatible with Piko.",
    default = true,
) {
    compatibleWith(Constants.COMPATIBILITY_INSTAGRAM)
    dependsOn(sharedExtensionPatch)

    val enableFloatingTabBar by booleanOption(
        key = "enableFloatingTabBar",
        default = true,
        title = "Enable Floating Tab Bar",
        description = "Enables Instagram's native floating capsule bottom tab bar for the full iOS 26 Liquid Glass dock look.",
    )

    val defaultNavBarAlphaPercent by intOption(
        key = "defaultNavBarAlphaPercent",
        default = 20,
        title = "Default Nav Bar Opacity (%)",
        description = "Initial tint opacity percentage (5-80) for the bottom navigation bar glass surface.",
    )

    execute {
        // 1. Write patch-time defaults into LiquidGlassConfig.<clinit>
        val floatingFlag = if (enableFloatingTabBar != false) 1 else 0
        val alphaClamped = (defaultNavBarAlphaPercent ?: 20).coerceIn(5, 80) / 100.0f
        val alphaBits = java.lang.Float.floatToRawIntBits(alphaClamped)
        appendConfigStaticInit(
            LiquidGlassConfigClinitFingerprint.method,
            """
                const/4 v0, 0x1
                sput-boolean v0, ${Constants.CONFIG_CLASS}->PATCH_LIQUID_GLASS_ENABLED:Z
                const/4 v0, 0x$floatingFlag
                sput-boolean v0, ${Constants.CONFIG_CLASS}->PATCH_FLOATING_TAB_BAR_DEFAULT:Z
                const v0, 0x${Integer.toHexString(alphaBits)}
                sput v0, ${Constants.CONFIG_CLASS}->PATCH_DEFAULT_NAV_ALPHA:F
            """,
        )

        // 2. Hook native Floating Tab Bar flag check using a 0-arg static check (zero register pressure)
        FloatingTabBarEnabledFingerprint.method.apply {
            addInstructions(
                0,
                """
                    invoke-static {}, ${Constants.RUNTIME_CLASS}->isFloatingTabBarEnabled()Z
                    move-result v0
                    if-eqz v0, :original_floating_check
                    const/4 v0, 0x1
                    return v0
                """.trimIndent(),
                ExternalLabel("original_floating_check", getInstruction(0)),
            )
        }

        // 3. Dynamically resolve the fill-color int field on Instagram's Floating Tab Bar capsule Drawable
        val initMethod = FloatingTabBarCapsuleInitFingerprint.method
        val p1Reg = initMethod.implementation!!.registerCount - 4 // (this, I color, F shadow, F offset, I shadowColor)
        val colorFieldRef = initMethod.instructions
            .filter { it.opcode == Opcode.IPUT }
            .firstNotNullOfOrNull { insn ->
                val twoReg = insn as? TwoRegisterInstruction
                val ref = (insn as? ReferenceInstruction)?.reference as? FieldReference
                if (twoReg != null && ref != null && ref.type == "I" && twoReg.registerA == p1Reg) {
                    ref
                } else {
                    null
                }
            }
            ?: throw PatchException("Could not dynamically resolve fill-color field in FloatingTabBar capsule Drawable")

        // 4. Hook capsule Drawable.draw(Canvas) to render real-time AGSL Liquid Glass inside exact pill bounds.
        // Copy high registers via move-object/from16 so the hook stays valid even if future builds exceed 16 registers.
        FloatingTabBarCapsuleDrawFingerprint.method.apply {
            val regCount = implementation!!.registerCount
            val thisReg = regCount - 2
            val canvasReg = regCount - 1
            addInstructions(
                0,
                """
                    move-object/from16 v1, v$thisReg
                    move-object/from16 v2, v$canvasReg
                    iget v0, v1, ${colorFieldRef.definingClass}->${colorFieldRef.name}:I
                    invoke-static { v1, v2, v0 }, ${Constants.RUNTIME_CLASS}->drawFloatingTabBarCapsule(Landroid/graphics/drawable/Drawable;Landroid/graphics/Canvas;I)Z
                    move-result v0
                    if-eqz v0, :original_capsule_draw
                    return-void
                """.trimIndent(),
                ExternalLabel("original_capsule_draw", getInstruction(0)),
            )
        }
    }
}
