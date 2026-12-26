# R8 rules shared by all extensions (applied in settings.gradle.kts).

-dontobfuscate
-dontoptimize
-keepattributes *

-keep class !kotlin.**,!kotlinx.**,** {
    *;
}
