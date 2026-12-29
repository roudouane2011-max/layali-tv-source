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

# ---- Generated identity/config constants ----
# AUDIT-1: the Gradle release build is the ONLY shipping route, so this
# file (not app/r8-manual.pro, which is labelled manual-only) must be
# self-sufficient. BuildConfig is read as a compile-time constant by
# Distribution/Guard, so keeping it is belt-and-braces: it survives any
# future code that reads it by name, and it keeps versionName/versionCode
# in the APK for Settings -> About and the update channel.
-keep class dev.layali.tv.BuildConfig { *; }

# ---- Guava / Kotlin stdlib: silence library-internal warnings ----
-dontwarn com.google.common.**
-dontwarn kotlin.**
-dontwarn org.jetbrains.annotations.**

# Keep line numbers so the guard's stack traces stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ---- Stage-4 additions (arena review blockers) ----
# Services declared in merged AAR manifests (manual R8 has no AGP
# manifest-generated keeps).
-keep class * extends android.app.Service { *; }
# Custom views inflated by name / programmatic UI classes.
-keep class dev.layali.tv.** extends android.view.View { *; }
-keep class * extends android.view.View {
    <init>(android.content.Context);
    <init>(android.content.Context, android.util.AttributeSet);
    <init>(android.content.Context, android.util.AttributeSet, int);
}
# Framework-reflective contracts.
-keepclassmembers enum * { public static **[] values(); public static ** valueOf(java.lang.String); }
-keep class * implements android.os.Parcelable { public static final android.os.Parcelable$Creator CREATOR; }
-keepclassmembers class * implements java.io.Serializable { static final long serialVersionUID; }
-keepclasseswithmembernames class * { native <methods>; }
