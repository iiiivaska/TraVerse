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

# INVARIANT: ADR-001 §4.2 DAG — retain SavedRouteStorage & SavedRouteRecord signatures bridged from L3 presentation-core.
-keep interface com.traverse.storage.SavedRouteStorage {
    public *;
}
-keep class * implements com.traverse.storage.SavedRouteStorage {
    public java.lang.Object saveSavedRoute(...);
    public java.lang.Object listSavedRoutes(...);
    public java.lang.Object getSavedRoute(...);
    public java.lang.Object setSavedRouteFavorite(...);
    public java.lang.Object touchSavedRouteUsed(...);
    public java.lang.Object deleteSavedRoute(...);
}
-keep class com.traverse.storage.SavedRouteRecord {
    public <init>(...);
    public <methods>;
}
