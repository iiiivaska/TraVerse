# INVARIANT: ADR-006 §5.2 — strip verbose/debug/info Logcat calls from release DEX bytecode.
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
