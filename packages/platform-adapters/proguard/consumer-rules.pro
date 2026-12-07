# INVARIANT: android-jni-security — retain JNI native method signatures under R8/ProGuard shrinking.
-keepclassmembers class com.traverse.adapters.nativebridge.JvmJniNativeBridge {
    native <methods>;
}
-keepclassmembers class com.traverse.adapters.nativebridge.JvmJniNativeBridge$Companion {
    native <methods>;
}
