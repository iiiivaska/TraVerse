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

# INVARIANT: ADR-001 §4.2 DAG — retain SmartGarageStorage, MaintenanceScheduleMetaRecord & MaintenanceHistoryRecord
# signatures bridged reflectively by SmartGarageStorageBridge.jvm.kt from L3 presentation-core.
-keep interface com.traverse.storage.SmartGarageStorage {
    public *;
}
-keep class * implements com.traverse.storage.SmartGarageStorage {
    public java.lang.Object upsertMaintenanceScheduleMeta(...);
    public java.lang.Object getMaintenanceScheduleMeta(...);
    public java.lang.Object listAllMaintenanceScheduleMeta(...);
    public java.lang.Object listMaintenanceScheduleMetaForBike(...);
    public java.lang.Object deleteMaintenanceScheduleMeta(...);
    public java.lang.Object stampMaintenanceAlertCycleTokens(...);
    public java.lang.Object recordMaintenanceServiceAndHistory(...);
    public java.lang.Object undoMaintenanceService(...);
    public java.lang.Object listMaintenanceHistoryForBike(...);
    public java.lang.Object listAllMaintenanceHistory(...);
    public java.lang.Object insertMaintenanceHistoryEntry(...);
    public java.lang.Object updateMaintenanceHistoryNotes(...);
    public java.lang.Object deleteMaintenanceHistoryEntry(...);
}
-keep class com.traverse.storage.MaintenanceScheduleMetaRecord {
    public <init>(...);
    public <methods>;
}
-keep class com.traverse.storage.MaintenanceHistoryRecord {
    public <init>(...);
    public <methods>;
}
