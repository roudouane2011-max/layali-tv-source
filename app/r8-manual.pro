# =====================================================================
# R8 rules for the MANUAL pipeline (build-win.sh / build-vm.sh, retired
# at v1.108) AND, by design, for the Gradle release build too.
#
# IMPORTANT: app/build.gradle lists this file in the release `proguardFiles`
#   proguardFiles getDefaultProguardFile('proguard-android.txt'),
#           'r8-manual.pro', 'proguard-rules.pro'
# so Gradle gets the SAME conservative policy (-dontobfuscate
# -dontoptimize) that was proven on the owner's TV before the v1.107
# equivalence switch. It is NOT manual-only despite the historical name:
# deleting or "cleaning up" this file changes the shipping R8 policy.
# Rename it (and build.gradle in the same commit) if the name misleads.
#
# The manual aapt2 pipeline has no AGP to generate a profile, and it used
# to be the pipeline that actually shipped, so it got a deliberately
# conservative policy:
#
#   -dontobfuscate   keep every class/field name (the app resolves a few
#                    things by name and the guard's stack traces must
#                    stay readable in a support bundle)
#   -dontoptimize    no rewriting: only unused code/resources go away
#   -ignorewarnings  optional dependencies that AARs reference but the
#                    APK never loads must not fail a release build
#
# Net effect: the same classes that were dead weight before (Guava
# internals, unused Kotlin stdlib, ML Kit paths we never call) are
# removed, and nothing that runs today changes behaviour.
# =====================================================================

-dontobfuscate
-dontoptimize
-ignorewarnings

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable,MethodParameters

# R class fields are read as constants by the app.
-keepclassmembers class **.R$* {
    public static <fields>;
}

# BuildConfig.DEBUG is read by Guard to decide whether logcat mirroring
# is allowed; keep it constant-folded but present.
-keep class dev.layali.tv.BuildConfig { *; }

# Optional dependencies referenced by library code but never present on
# a TV box without GMS.
-dontwarn javax.annotation.**
-dontwarn javax.lang.model.**
-dontwarn org.checkerframework.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn com.google.protobuf.**
-dontwarn kotlin.**
-dontwarn kotlinx.**
