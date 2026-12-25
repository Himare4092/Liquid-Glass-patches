package app.igliquidglass.patches.instagram

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * InstagramAppShell.onCreate() — stable, unobfuscated entrypoint.
 * We inject right before return-void so we never collide with Piko's invoke-super+1 init hook.
 */
internal object InstagramAppShellOnCreateFingerprint : Fingerprint(
    definingClass = "Lcom/instagram/app/InstagramAppShell;",
    name = "onCreate",
    parameters = emptyList(),
    returnType = "V",
)

/**
 * Static initializer of our own LiquidGlassConfig class in the extension DEX.
 */
internal object LiquidGlassConfigClinitFingerprint : Fingerprint(
    definingClass = Constants.CONFIG_CLASS,
    name = "<clinit>",
    parameters = emptyList(),
    returnType = "V",
)

/**
 * Native Floating Tab Bar master feature check (MobileConfig 0x81134f000c6d3f).
 * Resolved dynamically by MobileConfig literal & UserSession signature (no hardcoded obfuscated class names).
 */
internal object FloatingTabBarEnabledFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    parameters = listOf(Constants.USER_SESSION_CLASS),
    returnType = "Z",
    filters = listOf(
        literal(36331502019833151L),
        methodCall(
            definingClass = "Lcom/facebook/mobileconfig/factory/MobileConfigUnsafeContext;",
            parameters = listOf("J"),
            returnType = "Z",
            opcode = Opcode.INVOKE_INTERFACE,
        ),
    ),
)

/**
 * Native Floating Tab Bar capsule Drawable's onBoundsChange(Rect) — uniquely identified by
 * constructing both RadialGradient and LinearGradient inside a Drawable subclass with <init>(IFFI)V.
 */
internal object FloatingTabBarCapsuleBoundsFingerprint : Fingerprint(
    name = "onBoundsChange",
    parameters = listOf("Landroid/graphics/Rect;"),
    returnType = "V",
    filters = listOf(
        newInstance("Landroid/graphics/RadialGradient;"),
        newInstance("Landroid/graphics/LinearGradient;"),
    ),
    custom = { _, classDef ->
        classDef.superclass == "Landroid/graphics/drawable/Drawable;" &&
            classDef.methods.any { m ->
                m.name == "<init>" && m.parameterTypes == listOf("I", "F", "F", "I")
            }
    },
)

/**
 * draw(Canvas) on the native Floating Tab Bar capsule Drawable.
 */
internal object FloatingTabBarCapsuleDrawFingerprint : Fingerprint(
    classFingerprint = FloatingTabBarCapsuleBoundsFingerprint,
    name = "draw",
    parameters = listOf("Landroid/graphics/Canvas;"),
    returnType = "V",
)

/**
 * Constructor (IFFI)V on the native Floating Tab Bar capsule Drawable, used to dynamically
 * locate the integer fill-color field (which stores parameter 1) without hardcoding its R8 name.
 */
internal object FloatingTabBarCapsuleInitFingerprint : Fingerprint(
    classFingerprint = FloatingTabBarCapsuleBoundsFingerprint,
    name = "<init>",
    parameters = listOf("I", "F", "F", "I"),
    returnType = "V",
)

/**
 * Anchor fingerprint for MainTabUtil using its Systrace marker string "MainTabUtil.applyTabBarStyle".
 */
internal object MainTabUtilApplyStyleFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("MainTabUtil.applyTabBarStyle"),
    ),
)

/**
 * Large-screen / tablet rail switch check inside MainTabUtil:
 * static (Context)Z checking Configuration.screenWidthDp.
 */
internal object TabletNavBarCheckFingerprint : Fingerprint(
    classFingerprint = MainTabUtilApplyStyleFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    parameters = listOf("Landroid/content/Context;"),
    returnType = "Z",
    filters = listOf(
        fieldAccess(
            definingClass = "Landroid/content/res/Configuration;",
            name = "screenWidthDp",
            opcode = Opcode.IGET,
        ),
        methodCall(
            parameters = listOf("I"),
            returnType = "Z",
            opcode = Opcode.INVOKE_STATIC,
        ),
    ),
)
