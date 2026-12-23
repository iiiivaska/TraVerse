# INVARIANT: ADR-001 §4.2 DAG — retain SavedRouteStorage & SavedRouteRecord signatures
# bridged reflectively by SavedRouteLibraryBridge.jvm.kt from L3 presentation-core.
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
