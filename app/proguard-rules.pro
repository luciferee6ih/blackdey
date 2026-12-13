# ============================================================================
# Blackdey release hardening (branch: harden)
#
# GOAL: ship a release APK that is as hard as possible to read, copy, reuse, or
# re-run if lifted. Everything that does NOT need its original name is renamed,
# repackaged into a single flat namespace, and stripped of debug strings. What
# survives below is only what the runtime genuinely resolves by name:
#   - JNI native bridges (the .so libraries find Java methods by class+method name)
#   - enums persisted to disk by name (valueOf / values)
#   - Parcelable / Serializable contracts
#   - Compose / AndroidX reflection points
#
# The old blanket rule `-keep class com.uacspoofer.mobile.** { *; }` kept EVERY
# app class readable and blocked all renaming. It is deliberately gone.
# ============================================================================

# --- Aggressive renaming / repackaging ------------------------------------
# Flatten every kept-but-renamable class into one opaque package and allow R8
# to change access modifiers so more classes can be merged / inlined / renamed.
-repackageclasses ''
-allowaccessmodification
-overloadaggressively
# Dictionaries make the output even harder for a human or an AI to follow.
-obfuscationdictionary       proguard-dict.txt
-classobfuscationdictionary  proguard-dict.txt
-packageobfuscationdictionary proguard-dict.txt

# --- Strip debug logging from the shipped binary --------------------------
# Removes the call sites AND lets R8 drop any string/const only used to build
# them. NOTE: only the debug/verbose levels are removed. Log.i/Log.w/Log.e and
# Log.println stay, because the in-app log viewer (AppLogRepository) forwards
# through Log.println and users rely on it to see why a connection failed.
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
    public static boolean isLoggable(...);
}

# --- Keep attributes R8 would otherwise drop ------------------------------
# Signature + the enclosing/inner info are needed for generics & Kotlin
# metadata on kept types; annotations for Compose/Parcelable creators.
# (Deliberately NOT keeping SourceFile/LineNumberTable -> stack traces lose
#  original names, which is part of the point.)
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod
# Hide the real source file name in any remaining traces.
-renamesourcefileattribute SourceFile

# ============================================================================
# JNI native bridges — resolved by name mangling (Java_<pkg>_<Class>_<method>).
# The native .so libraries will NOT find these if the class or method is
# renamed, so each bridge is kept whole. They are tiny; the engines die
# without them. (Audited 2026-12-13: all args/returns cross as primitives,
# String, VpnService or ParcelFileDescriptor; native never constructs Java
# objects by name, so nothing else needs keeping for JNI.)
# ============================================================================
-keep class com.uacspoofer.mobile.engine.direct.DirectNative { *; }
-keep class com.uacspoofer.mobile.engine.pow.AetherNative { *; }
-keep class com.uacspoofer.mobile.engine.softether.SoftEtherNative { *; }
-keep class com.uacspoofer.mobile.vpn.SocksTunRelay { *; }
# Called BY NAME from native code (GetMethodID on the VpnService object handed to nativeAttach):
# app/src/main/cpp/aether_jni.cpp (WARP / aether core) and core/direct/android/jni.cpp (DIRECT
# UAC WireGuard lane). Nothing in Kotlin calls them, so without this R8 removes them and
# nativeAttach throws NoSuchMethodError the moment WARP or DIRECT's WireGuard lane connects.
-keepclassmembers class * extends android.net.VpnService {
    public boolean protectSocket(int);
    public void onEvent(java.lang.String);
}
# Belt-and-braces: any other native method anywhere keeps its class+method name.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
# Anything explicitly annotated @Keep (e.g. callbacks handed to native/WebView).
-keep,allowobfuscation @interface androidx.annotation.Keep
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# --- Bundled native cores / Go runtime surfaces ---------------------------
-keep class go.** { *; }
-keep class libv2ray.** { *; }
-keep class tun2socks.** { *; }
-dontwarn go.**
-dontwarn libv2ray.**
-dontwarn tun2socks.**

# ============================================================================
# Android framework contracts
# ============================================================================
# Services declared in the manifest are kept by AGP automatically; this keeps
# the VpnService/Service subclasses' framework entry points intact after any
# base-class renaming.
-keepclassmembers class * extends android.net.VpnService {
    public <init>(...);
}
-keepclassmembers class * extends android.app.Service {
    public <init>(...);
}

# Parcelable creators and Serializable plumbing must keep their exact shape.
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}
-keepnames class * implements java.io.Serializable
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# ============================================================================
# Enums persisted to disk / prefs by name.
# ~100 enums in the app are written and later read back with valueOf(name)
# (settings, routing mode, speed-test state, config sort, DPI type ...).
# Renaming the constants would corrupt saved settings on upgrade, so keep the
# synthetic values()/valueOf() for every enum. The enum CLASS name is still
# obfuscated; only the constant names survive.
# ============================================================================
-keepclassmembers,allowobfuscation enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ============================================================================
# Third-party libraries (most ship consumer rules; these are safety nets).
# ============================================================================
-dontwarn org.bouncycastle.**
-dontwarn com.google.zxing.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn com.facebook.**
# Fresco uses some native image pipelines & soloader.
-keep class com.facebook.imagepipeline.nativecode.** { *; }
-keep class com.facebook.animated.** { *; }
-dontwarn javax.annotation.**

# Tor / hev-socks native bridges (resolved by name like the others).
-keep class org.torproject.jni.TorService { *; }
-keep class com.uacspoofer.mobile.engine.tor.HevSocks5Tunnel { *; }
