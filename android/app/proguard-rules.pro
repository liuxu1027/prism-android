# Prism Android — ProGuard / R8 keep rules.
#
# The release build enables minification (see app/build.gradle.kts), so the
# classes UniFFI/JNA reach through reflection and JNI must be kept.
# Without this file the release build fails outright: build.gradle.kts
# references "proguard-rules.pro" but the file did not exist.

# UniFFI generated Kotlin bindings (package uniffi.prism_ffi): the Rust side
# calls into them via JNI, and they load libprism_ffi.so.
-keep class uniffi.prism_ffi.** { *; }

# JNA, used by the UniFFI Kotlin bindings to call the native library.
-keep class com.sun.jna.** { *; }
-keep class net.java.dev.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    *;
}
-dontwarn com.sun.jna.**
-dontwarn java.awt.**

# Keep annotations / signatures the UniFFI runtime relies on.
-keepattributes *Annotation*, Signature, Exceptions, InnerClasses, EnclosingMethod
