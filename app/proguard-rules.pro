# R8 keep rules for the parts of this app that are reached by
# reflection (ML Kit model download/translate, media3 renderers via
# media3-ui, and the app's own guard installer).
#
# Everything else may be shrunk: the app has no reflection of its own,
# no JSON binding library and no plugin system.

# ---- ML Kit translate (models + internal registrars) ----
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-dontwarn com.google.mlkit.**
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.android.gms.**

# ---- ML Kit / Firebase discovery providers declared in the manifest ----
-keep class * extends android.content.ContentProvider { *; }

# ---- media3: renderer + extractor discovery ----
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# ---- App entry points reachable from the framework ----
-keep class dev.layali.tv.ItpvApp { *; }
-keep class dev.layali.tv.guard.GuardInstaller { *; }
-keep class * extends android.app.Activity { *; }
-keep class * extends android.app.Application { *; }
-keep class * extends android.content.BroadcastReceiver { *; }

# ---- Guava / Kotlin stdlib: silence library-internal warnings ----
-dontwarn com.google.common.**
-dontwarn kotlin.**
-dontwarn org.jetbrains.annotations.**

# Keep line numbers so the guard's stack traces stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
