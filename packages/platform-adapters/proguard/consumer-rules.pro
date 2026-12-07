# INVARIANT: android-jni-security — retain JNI native method signatures under R8/ProGuard shrinking.
-keepclassmembers class com.traverse.adapters.nativebridge.JvmJniNativeBridge {
    native <methods>;
}
-keepclassmembers class com.traverse.adapters.nativebridge.JvmJniNativeBridge$Companion {
    native <methods>;
}
-keepclassmembers class com.traverse.adapters.observability.NativeFlightRecorderBridge {
    native <methods>;
}

# INVARIANT: ADR-006 §5.2 — strip android.util.Log.v/d/i calls from release DEX bytecode.
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
