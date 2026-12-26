package app.igliquidglass.patches.instagram

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InstagramLiquidGlassPatchTest {

    private fun extractBaseApkFromApkm(): File? {
        val candidates = listOf(
            File("apk/Instagram 458.0.0.58.163.apkm"),
            File("../apk/Instagram 458.0.0.58.163.apkm"),
        )
        val apkm = candidates.firstOrNull { it.isFile } ?: return null
        val tempDir = Files.createTempDirectory("iglg-test-").toFile()
        tempDir.deleteOnExit()
        val outApk = File(tempDir, "base.apk")
        ZipFile(apkm).use { zip ->
            val entry = zip.getEntry("base.apk")
                ?: error("base.apk not found inside ${apkm.absolutePath}")
            zip.getInputStream(entry).use { input ->
                outApk.outputStream().use { output -> input.copyTo(output) }
            }
        }
        outApk.deleteOnExit()
        return outApk
    }

    @Test
    fun `patch metadata and Piko isolation invariants hold`() {
        val patches = listOf(
            liquidGlassPatch,
            liquidGlassSettingsPatch,
            forceBottomNavBarPatch,
        )
        assertEquals(3, patches.size)
        for (p in patches) {
            assertNotNull(p.name)
            assertFalse(p.name!!.contains("Piko", ignoreCase = true))
            val compat = assertNotNull(p.compatibility)
            assertTrue(compat.any { it.packageName == "com.instagram.android" })
        }
        assertTrue(Constants.RUNTIME_CLASS.startsWith("Lapp/igliquidglass/extension/"))
        assertTrue(Constants.CONFIG_CLASS.startsWith("Lapp/igliquidglass/extension/"))
    }

    @Test
    fun `all Liquid Glass patches apply cleanly to real Instagram 458 APKM without Piko conflicts`() {
        val baseApk = extractBaseApkFromApkm()
        if (baseApk == null) {
            println("Skipping real APKM integration test (no local Instagram APKM under apk/)")
            return
        }

        val tempDir = Files.createTempDirectory("iglg-patcher-").toFile()
        var verifiedInContext = false

        val verificationPatch = patch {
            dependsOn(
                liquidGlassPatch,
                liquidGlassSettingsPatch,
                forceBottomNavBarPatch,
            )

            execute {
                // 1. Verify our isolated extension classes were merged cleanly
                assertNotNull(classDefByOrNull(Constants.RUNTIME_CLASS), "LiquidGlassRuntime must be present")
                assertNotNull(classDefByOrNull(Constants.CONFIG_CLASS), "LiquidGlassConfig must be present")
                assertNotNull(
                    classDefByOrNull("Lapp/igliquidglass/extension/LiquidGlassShaderEngine;"),
                    "LiquidGlassShaderEngine must be present",
                )
                assertNotNull(
                    classDefByOrNull("Lapp/igliquidglass/extension/LiquidGlassBackdropDrawable;"),
                    "LiquidGlassBackdropDrawable must be present",
                )
                assertNotNull(
                    classDefByOrNull("Lapp/igliquidglass/extension/LiquidGlassSettingsDialog;"),
                    "LiquidGlassSettingsDialog must be present",
                )

                // 2. Verify InstagramAppShell.onCreate invokes LiquidGlassRuntime.init at the end (far from Piko's invoke-super+1)
                val appShell = classDefBy("Lcom/instagram/app/InstagramAppShell;")
                val onCreate = appShell.methods.first { it.name == "onCreate" && it.parameterTypes.isEmpty() }
                val onCreateInsns = onCreate.implementation!!.instructions.toList()
                val superIdx = onCreateInsns.indexOfFirst { it.opcode == Opcode.INVOKE_SUPER }
                val initIdx = onCreateInsns.indexOfFirst {
                    (it as? ReferenceInstruction)?.reference?.toString()
                        ?.contains("${Constants.RUNTIME_CLASS}->init(Landroid/app/Application;)V") == true
                }
                assertTrue(initIdx >= 0, "InstagramAppShell.onCreate must invoke LiquidGlassRuntime.init")
                assertTrue(
                    initIdx > superIdx + 10,
                    "LiquidGlassRuntime.init must be at end of onCreate (idx=$initIdx, superIdx=$superIdx) to avoid Piko collision",
                )

                // 3. Verify all patch config flags were written into LiquidGlassConfig.<clinit>
                val configClass = classDefBy(Constants.CONFIG_CLASS)
                val clinit = configClass.methods.first { it.name == "<clinit>" }
                val clinitRefs = clinit.implementation!!.instructions
                    .mapNotNull { (it as? ReferenceInstruction)?.reference?.toString() }
                for (field in listOf(
                    "PATCH_LIQUID_GLASS_ENABLED:Z",
                    "PATCH_FLOATING_TAB_BAR_DEFAULT:Z",
                    "PATCH_DEFAULT_NAV_ALPHA:F",
                    "PATCH_SETTINGS_UI_INSTALLED:Z",
                    "PATCH_FORCE_BOTTOM_NAV_INSTALLED:Z",
                    "PATCH_DEFAULT_BOTTOM_NAV_WIDTH_PORTRAIT:I",
                    "PATCH_DEFAULT_BOTTOM_NAV_WIDTH_LANDSCAPE:I",
                )) {
                    assertTrue(
                        clinitRefs.any { it.contains(field) },
                        "LiquidGlassConfig.<clinit> must write $field",
                    )
                }

                // 4. Verify all Instagram hook sites were modified and none of Piko's classes were touched
                val modifiedNames = mutableSetOf<String>()
                classDefForEach { cls ->
                    if (cls is MutableClass) {
                        modifiedNames += cls.type
                    }
                }

                assertFalse(
                    modifiedNames.any { it.contains("ModalActivity") },
                    "Must not touch ModalActivity (Piko SettingsPatch target)",
                )
                assertFalse(
                    modifiedNames.any { it.contains("InstagramMainActivity") },
                    "Must not touch InstagramMainActivity (Piko NavigationBarPatch target)",
                )
                assertFalse(
                    modifiedNames.any { it.contains("BasePrismColors") },
                    "Must not touch BasePrismColors (Piko ThemePatch target)",
                )
                assertFalse(
                    modifiedNames.any { it.startsWith("Lapp/morphe/extension/") },
                    "Must not emit classes into Piko's app.morphe.extension namespace",
                )

                val igModified = modifiedNames.filterNot { it.startsWith("Lapp/igliquidglass/") }
                assertTrue(
                    igModified.size >= 5,
                    "Expected >= 5 Instagram classes hooked (AppShell, FloatingTabBarFlag, CapsuleDraw, MainTabUtil, LargeScreenWidthCheck), got: $igModified",
                )

                // Verify the shared (I)Z large-screen width breakpoint was actually hooked
                var hookedWidthCheckCount = 0
                classDefForEach { cls ->
                    if (cls is MutableClass && !cls.type.startsWith("Lapp/igliquidglass/")) {
                        for (m in cls.methods) {
                            if (m.parameterTypes == listOf("I") && m.returnType == "Z") {
                                val callsForceBottom = m.implementation?.instructions?.any { insn ->
                                    (insn as? ReferenceInstruction)?.reference?.toString()
                                        ?.contains("${Constants.RUNTIME_CLASS}->shouldForceBottomNavBar()Z") == true
                                } == true
                                if (callsForceBottom) hookedWidthCheckCount++
                            }
                        }
                    }
                }
                assertEquals(
                    1,
                    hookedWidthCheckCount,
                    "Expected exactly 1 shared (I)Z large-screen width breakpoint method hooked by ForceBottomNavBarPatch",
                )

                verifiedInContext = true
            }
        }

        try {
            Patcher(
                PatcherConfig(
                    apkFile = baseApk,
                    temporaryFilesPath = tempDir,
                ),
            ).use { patcher ->
                patcher += setOf(
                    liquidGlassPatch,
                    liquidGlassSettingsPatch,
                    forceBottomNavBarPatch,
                    verificationPatch,
                )
                val results = runBlocking { patcher().toList() }

                val failures = results.filter { it.exception != null }
                assertTrue(
                    failures.isEmpty(),
                    "Expected zero patch failures, got: ${failures.map { "${it.patch.name}: ${it.exception}" }}",
                )
                assertTrue(verifiedInContext, "In-context verification patch must have executed")

                // 5. Recompile patched DEX files to ensure zero register/encoding errors
                val patcherResult = patcher.get()
                assertTrue(
                    patcherResult.dexFiles.isNotEmpty(),
                    "Patched DEX files must be emitted cleanly",
                )
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
