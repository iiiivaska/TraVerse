package com.traverse.presentation.atlas

import com.traverse.domain.model.SavedRoute
import com.traverse.domain.model.SavedRouteSource
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import java.lang.reflect.Constructor
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

// INVARIANT: ADR-001 §4.2 DAG — L3 presentation-core cannot depend on L2 packages:storage at compile time;
// bridge com.traverse.storage.SavedRouteStorage reflectively on JVM/Android so TraVerseAppGraph automatically
// persists saved_routes in main.sqlite without changing app-layer signatures.
internal actual fun resolvePlatformSavedRouteLibrary(storagePort: StoragePort): SavedRouteLibraryPort? {
    val loader = storagePort.javaClass.classLoader ?: return null
    val storageInterface = runCatching {
        Class.forName(SAVED_ROUTE_STORAGE_CLASS, false, loader)
    }.getOrNull() ?: return null
    if (!storageInterface.isInstance(storagePort)) return null

    val recordClass = runCatching {
        Class.forName(SAVED_ROUTE_RECORD_CLASS, false, loader)
    }.getOrNull() ?: return null

    val binding = runCatching {
        val recordCtor = recordClass.getConstructor(
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            java.lang.Double.TYPE,
            java.lang.Double.TYPE,
            java.lang.Integer.TYPE,
            String::class.java,
            String::class.java,
            String::class.java,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            String::class.java,
            java.lang.Long.TYPE,
            java.lang.Long.TYPE,
        )
        StorageReflectionBinding(
            recordCtor = recordCtor,
            saveSavedRoute = storageInterface.getMethod(
                "saveSavedRoute",
                recordClass,
                String::class.java,
                Continuation::class.java,
            ),
            listSavedRoutes = storageInterface.getMethod(
                "listSavedRoutes",
                String::class.java,
                Continuation::class.java,
            ),
            getSavedRoute = storageInterface.getMethod(
                "getSavedRoute",
                String::class.java,
                Continuation::class.java,
            ),
            setSavedRouteFavorite = storageInterface.getMethod(
                "setSavedRouteFavorite",
                String::class.java,
                java.lang.Boolean.TYPE,
                Continuation::class.java,
            ),
            touchSavedRouteUsed = storageInterface.getMethod(
                "touchSavedRouteUsed",
                String::class.java,
                java.lang.Long.TYPE,
                Continuation::class.java,
            ),
            deleteSavedRoute = storageInterface.getMethod(
                "deleteSavedRoute",
                String::class.java,
                Continuation::class.java,
            ),
            getId = recordClass.getMethod("getId"),
            getTitle = recordClass.getMethod("getTitle"),
            getRegionPackId = recordClass.getMethod("getRegionPackId"),
            getEncodedPolyline6 = recordClass.getMethod("getEncodedPolyline6"),
            getWaypointsJson = recordClass.getMethod("getWaypointsJson"),
            getDistanceMeters = recordClass.getMethod("getDistanceMeters"),
            getElevationGainMeters = recordClass.getMethod("getElevationGainMeters"),
            getEstimatedMinutes = recordClass.getMethod("getEstimatedMinutes"),
            getBikeProfile = recordClass.getMethod("getBikeProfile"),
            getRoadPreference = recordClass.getMethod("getRoadPreference"),
            getRouteOptimization = recordClass.getMethod("getRouteOptimization"),
            isLoop = recordClass.getMethod("isLoop"),
            isFavorite = recordClass.getMethod("isFavorite"),
            getSourceKind = recordClass.getMethod("getSourceKind"),
            getCreatedAtMs = recordClass.getMethod("getCreatedAtMs"),
            getLastUsedAtMs = recordClass.getMethod("getLastUsedAtMs"),
        )
    }.getOrNull() ?: return null

    return JvmStorageSavedRouteLibraryAdapter(target = storagePort, binding = binding)
}

private const val SAVED_ROUTE_STORAGE_CLASS: String = "com.traverse.storage.SavedRouteStorage"
private const val SAVED_ROUTE_RECORD_CLASS: String = "com.traverse.storage.SavedRouteRecord"

private class StorageReflectionBinding(
    val recordCtor: Constructor<*>,
    val saveSavedRoute: Method,
    val listSavedRoutes: Method,
    val getSavedRoute: Method,
    val setSavedRouteFavorite: Method,
    val touchSavedRouteUsed: Method,
    val deleteSavedRoute: Method,
    val getId: Method,
    val getTitle: Method,
    val getRegionPackId: Method,
    val getEncodedPolyline6: Method,
    val getWaypointsJson: Method,
    val getDistanceMeters: Method,
    val getElevationGainMeters: Method,
    val getEstimatedMinutes: Method,
    val getBikeProfile: Method,
    val getRoadPreference: Method,
    val getRouteOptimization: Method,
    val isLoop: Method,
    val isFavorite: Method,
    val getSourceKind: Method,
    val getCreatedAtMs: Method,
    val getLastUsedAtMs: Method,
)

private class JvmStorageSavedRouteLibraryAdapter(
    private val target: Any,
    private val binding: StorageReflectionBinding,
) : SavedRouteLibraryPort {

    override suspend fun saveRoute(route: SavedRoute, originSource: SourceProvider) {
        // INVARIANT: Apple 5.1.3 — APPLE_HEALTHKIT data must never enter saved_routes / main.sqlite.
        require(!originSource.isHealthKit) {
            "Apple 5.1.3 violation: APPLE_HEALTHKIT ride cannot be saved into saved_routes"
        }
        val record = toStorageRecord(route)
        invokeSuspend(binding.saveSavedRoute, record, originSource.name)
    }

    override suspend fun listRoutes(regionPackId: String?): List<SavedRoute> {
        val rawList = invokeSuspend(binding.listSavedRoutes, regionPackId) as? List<*> ?: return emptyList()
        return rawList.mapNotNull { item -> item?.let(::toDomainRoute) }
    }

    override suspend fun getRoute(routeId: String): SavedRoute? {
        val raw = invokeSuspend(binding.getSavedRoute, routeId) ?: return null
        return toDomainRoute(raw)
    }

    override suspend fun setFavorite(routeId: String, isFavorite: Boolean): Boolean =
        invokeSuspend(binding.setSavedRouteFavorite, routeId, isFavorite) as? Boolean ?: false

    override suspend fun touchUsed(routeId: String, usedAtMs: Long): Boolean =
        invokeSuspend(binding.touchSavedRouteUsed, routeId, usedAtMs) as? Boolean ?: false

    override suspend fun deleteRoute(routeId: String): Boolean =
        invokeSuspend(binding.deleteSavedRoute, routeId) as? Boolean ?: false

    override fun toString(): String = "JvmStorageSavedRouteLibraryAdapter(<redacted>)"

    private fun toStorageRecord(route: SavedRoute): Any {
        return try {
            binding.recordCtor.newInstance(
                route.id.value,
                route.title,
                route.regionPackId,
                route.encodedPolyline6,
                encodeSavedRouteWaypointsJson(route.waypoints),
                route.distanceMeters,
                route.elevationGainMeters,
                route.estimatedMinutes,
                route.bikeProfile.storageCode,
                route.roadPreference.storageCode,
                route.routeOptimization.storageCode,
                route.isLoop,
                route.isFavorite,
                route.source.storageCode,
                route.createdAtMs,
                route.lastUsedAtMs,
            )
        } catch (e: InvocationTargetException) {
            throw (e.targetException ?: e)
        }
    }

    private fun toDomainRoute(record: Any): SavedRoute? {
        val idRaw = binding.getId.invoke(record) as? String ?: return null
        val parsedId = UuidV7.parseOrNull(idRaw) ?: return null
        val title = binding.getTitle.invoke(record) as? String ?: return null
        val regionPackId = binding.getRegionPackId.invoke(record) as? String ?: return null
        val encodedPolyline6 = binding.getEncodedPolyline6.invoke(record) as? String ?: return null
        val waypointsJson = binding.getWaypointsJson.invoke(record) as? String ?: "[]"
        val distanceMeters = (binding.getDistanceMeters.invoke(record) as? Number)?.toDouble() ?: 0.0
        val elevationGainMeters = (binding.getElevationGainMeters.invoke(record) as? Number)?.toDouble() ?: 0.0
        val estimatedMinutes = (binding.getEstimatedMinutes.invoke(record) as? Number)?.toInt() ?: 0
        val bikeProfileRaw = binding.getBikeProfile.invoke(record) as? String
        val roadPrefRaw = binding.getRoadPreference.invoke(record) as? String
        val routeOptRaw = binding.getRouteOptimization.invoke(record) as? String
        val isLoop = binding.isLoop.invoke(record) as? Boolean ?: false
        val isFavorite = binding.isFavorite.invoke(record) as? Boolean ?: false
        val sourceKindRaw = binding.getSourceKind.invoke(record) as? String
        val createdAtMs = (binding.getCreatedAtMs.invoke(record) as? Number)?.toLong() ?: 0L
        val lastUsedAtMs = (binding.getLastUsedAtMs.invoke(record) as? Number)?.toLong() ?: createdAtMs

        val bikeProfile = if (bikeProfileRaw?.trim()?.uppercase() == "GRAVEL") {
            BikeValhallaProfile.LIGHT_GRAVEL
        } else {
            BikeValhallaProfile.fromBikeBrand(bikeProfileRaw)
        }
        return runCatching {
            SavedRoute(
                id = parsedId,
                title = title,
                regionPackId = regionPackId,
                encodedPolyline6 = encodedPolyline6,
                waypoints = decodeSavedRouteWaypointsJson(waypointsJson),
                distanceMeters = distanceMeters,
                elevationGainMeters = elevationGainMeters,
                estimatedMinutes = estimatedMinutes,
                bikeProfile = bikeProfile,
                roadPreference = RoadPreference.fromStorageCode(roadPrefRaw),
                routeOptimization = RouteOptimization.fromStorageCode(routeOptRaw),
                isLoop = isLoop,
                isFavorite = isFavorite,
                source = SavedRouteSource.fromStorageCode(sourceKindRaw),
                createdAtMs = createdAtMs,
                lastUsedAtMs = lastUsedAtMs,
            )
        }.getOrNull()
    }

    private suspend fun invokeSuspend(method: Method, vararg args: Any?): Any? =
        suspendCoroutineUninterceptedOrReturn { cont ->
            try {
                val fullArgs = arrayOfNulls<Any?>(args.size + 1)
                for (i in args.indices) {
                    fullArgs[i] = args[i]
                }
                fullArgs[args.size] = cont
                method.invoke(target, *fullArgs)
            } catch (e: InvocationTargetException) {
                throw (e.targetException ?: e)
            }
        }
}
