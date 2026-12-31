package com.traverse.app.ui.io

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.traverse.adapters.location.AndroidLocationFgsContract
import com.traverse.adapters.location.AndroidLocationPermissionSnapshot
import com.traverse.adapters.location.LocationAccuracyState
import com.traverse.adapters.location.LocationAuthorizationState
import com.traverse.adapters.location.LocationSessionAdapter
import com.traverse.app.BuildConfig
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.TrackPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class AndroidLocationSignalSample(
    val coordinate: GeoCoordinate?,
    val horizontalAccuracyMeters: Double?,
    val speedMps: Double?,
    val bearingDeg: Double?,
    val timestampMs: Long,
) {
    // INVARIANT: ADR-006 §5.2 — redact raw GPS coordinates and signal telemetry in logs/exceptions.
    override fun toString(): String = "AndroidLocationSignalSample(<redacted>)"
}

enum class AndroidPermissionRequestDecision {
    READY,
    SHOW_RATIONALE,
    REQUEST_SYSTEM,
    DEGRADED_DENIED,
}

object AndroidRuntimePermissionPolicy {
    fun requiredPermissionsForSdk(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> =
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            )
        }

    fun evaluateRideStartDecision(
        hasFineLocation: Boolean,
        hasCoarseLocation: Boolean,
        shouldShowLocationRationale: Boolean,
        hasRequestedBefore: Boolean,
    ): AndroidPermissionRequestDecision = when {
        hasFineLocation || hasCoarseLocation -> AndroidPermissionRequestDecision.READY
        shouldShowLocationRationale -> AndroidPermissionRequestDecision.SHOW_RATIONALE
        hasRequestedBefore -> AndroidPermissionRequestDecision.DEGRADED_DENIED
        else -> AndroidPermissionRequestDecision.REQUEST_SYSTEM
    }

    fun showPermissionRationaleContent(sdkInt: Int = Build.VERSION.SDK_INT): Pair<String, String> {
        val notificationNote = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            " Уведомления нужны только для системного индикатора активной записи без передачи координат."
        } else {
            ""
        }
        return "Доступ к геолокации для записи 1 Гц" to
            "TraVerse записывает трек 1 Гц локально в WAL на устройстве, чтобы открывать гексы Fog of War без сети и аккаунта.$notificationNote"
    }
}

class AndroidStationaryDriftFilter(
    private val driftRadiusMeters: Double = DEFAULT_STATIONARY_DRIFT_RADIUS_METERS,
    private val speedThresholdMps: Double = DEFAULT_STATIONARY_SPEED_THRESHOLD_MPS,
) {
    private var anchorLatDeg: Double? = null
    private var anchorLonDeg: Double? = null

    @Synchronized
    fun reset() {
        anchorLatDeg = null
        anchorLonDeg = null
    }

    @Synchronized
    fun accept(point: TrackPoint): Boolean {
        val prevLat = anchorLatDeg
        val prevLon = anchorLonDeg
        if (prevLat != null && prevLon != null) {
            val displacement = haversineMeters(prevLat, prevLon, point.latDeg, point.lonDeg)
            val lowSpeed = (point.speedMps ?: 0.0) < speedThresholdMps
            if (lowSpeed && displacement < driftRadiusMeters) {
                return false
            }
        }
        anchorLatDeg = point.latDeg
        anchorLonDeg = point.lonDeg
        return true
    }

    companion object {
        const val DEFAULT_STATIONARY_DRIFT_RADIUS_METERS: Double = 15.0
        const val DEFAULT_STATIONARY_SPEED_THRESHOLD_MPS: Double = 0.5

        internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val rLat1 = Math.toRadians(lat1)
            val rLat2 = Math.toRadians(lat2)
            val sinLat = sin(dLat * 0.5)
            val sinLon = sin(dLon * 0.5)
            val a = sinLat * sinLat + cos(rLat1) * cos(rLat2) * sinLon * sinLon
            val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
            return r * c
        }
    }
}

object AndroidLocationFeedMapper {
    fun permissionSnapshot(
        hasFineLocation: Boolean,
        hasCoarseLocation: Boolean,
        hasBackgroundLocation: Boolean = false,
        isAppInForeground: Boolean = true,
    ): AndroidLocationPermissionSnapshot = AndroidLocationPermissionSnapshot(
        hasFineLocation = hasFineLocation,
        hasCoarseLocation = hasCoarseLocation,
        hasBackgroundLocation = hasBackgroundLocation,
        isAppInForeground = isAppInForeground,
    )

    fun mapAuthorization(snapshot: AndroidLocationPermissionSnapshot): LocationAuthorizationState =
        AndroidLocationFgsContract.mapAuthorization(snapshot)

    fun mapAccuracy(snapshot: AndroidLocationPermissionSnapshot): LocationAccuracyState =
        AndroidLocationFgsContract.mapAccuracy(snapshot)

    fun toTrackPoint(
        latDeg: Double,
        lonDeg: Double,
        timestampMs: Long,
        altitudeMeters: Double?,
        horizontalAccuracyMeters: Double?,
        speedMps: Double?,
        isMockLocation: Boolean,
        maxAccuracyMeters: Double = LocationSessionAdapter.DEFAULT_MAX_HORIZONTAL_ACCURACY_METERS,
        allowMockLocations: Boolean = false,
    ): TrackPoint? {
        if (isMockLocation && !allowMockLocations) return null
        if (!latDeg.isFinite() || !lonDeg.isFinite() || latDeg !in -90.0..90.0 || lonDeg !in -180.0..180.0) {
            return null
        }
        if (timestampMs < 0L) return null
        val accuracy = horizontalAccuracyMeters ?: return null
        if (!accuracy.isFinite() || accuracy <= 0.0 || accuracy > maxAccuracyMeters) return null
        val speed = speedMps?.takeIf { it.isFinite() }
        if (speed != null && speed < 0.0) return null
        val altitude = altitudeMeters?.takeIf { it.isFinite() }
        return TrackPoint(
            latDeg = latDeg,
            lonDeg = lonDeg,
            timestampMs = timestampMs,
            altitudeMeters = altitude,
            horizontalAccuracyMeters = accuracy,
            speedMps = speed,
        )
    }

    fun signalFromAndroidLocation(location: Location): AndroidLocationSignalSample {
        val validCoord = if (location.latitude.isFinite() && location.longitude.isFinite() &&
            location.latitude in -90.0..90.0 && location.longitude in -180.0..180.0
        ) {
            GeoCoordinate(location.latitude, location.longitude)
        } else {
            null
        }
        val accuracy = if (location.hasAccuracy() && location.accuracy.isFinite() && location.accuracy > 0f) {
            location.accuracy.toDouble()
        } else {
            null
        }
        val speed = if (location.hasSpeed() && location.speed.isFinite() && location.speed >= 0f) {
            location.speed.toDouble()
        } else {
            null
        }
        val bearing = if (location.hasBearing() && location.bearing.isFinite()) {
            location.bearing.toDouble()
        } else {
            null
        }
        return AndroidLocationSignalSample(
            coordinate = validCoord,
            horizontalAccuracyMeters = accuracy,
            speedMps = speed,
            bearingDeg = bearing,
            timestampMs = location.time.coerceAtLeast(0L).takeIf { it > 0L } ?: System.currentTimeMillis(),
        )
    }

    fun fromAndroidLocation(
        location: Location,
        maxAccuracyMeters: Double = LocationSessionAdapter.DEFAULT_MAX_HORIZONTAL_ACCURACY_METERS,
        allowMockLocations: Boolean = BuildConfig.DEBUG,
    ): TrackPoint? {
        val isMock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            location.isMock
        } else {
            @Suppress("DEPRECATION")
            location.isFromMockProvider
        }
        return toTrackPoint(
            latDeg = location.latitude,
            lonDeg = location.longitude,
            timestampMs = location.time.coerceAtLeast(0L),
            altitudeMeters = if (location.hasAltitude()) location.altitude else null,
            horizontalAccuracyMeters = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
            speedMps = if (location.hasSpeed()) location.speed.toDouble() else null,
            isMockLocation = isMock,
            maxAccuracyMeters = maxAccuracyMeters,
            allowMockLocations = allowMockLocations,
        )
    }
}

class AndroidLocationFeedController(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val driftFilter = AndroidStationaryDriftFilter()
    private var activeListener: LocationListener? = null

    fun readPermissionSnapshot(isAppInForeground: Boolean = true): AndroidLocationPermissionSnapshot {
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return AndroidLocationFeedMapper.permissionSnapshot(
            hasFineLocation = fine,
            hasCoarseLocation = coarse,
            hasBackgroundLocation = false,
            isAppInForeground = isAppInForeground,
        )
    }

    fun hasAnyLocationPermission(): Boolean {
        val snapshot = readPermissionSnapshot()
        return snapshot.hasFineLocation || snapshot.hasCoarseLocation
    }

    fun hasNotificationPermission(sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasForegroundLocationServicePermission(sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        if (sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.FOREGROUND_SERVICE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun shouldShowPermissionRationale(activity: Activity?): Boolean {
        if (activity == null) return false
        return ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) || ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }

    @SuppressLint("MissingPermission")
    fun startListening(
        onFix: (TrackPoint) -> Unit,
        onPermissionRevoked: (() -> Unit)? = null,
    ): Boolean = startListening(
        onFix = onFix,
        onSignal = null,
        onPermissionRevoked = onPermissionRevoked,
    )

    @SuppressLint("MissingPermission")
    fun startListening(
        onFix: (TrackPoint) -> Unit,
        onSignal: ((AndroidLocationSignalSample) -> Unit)?,
        onPermissionRevoked: (() -> Unit)? = null,
        onTimedFix: ((TrackPoint, Long) -> Unit)? = null,
    ): Boolean {
        if (!hasAnyLocationPermission()) {
            onPermissionRevoked?.invoke()
            return false
        }
        val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        stopListening()
        driftFilter.reset()
        val listener = createCompatLocationListener(
            driftFilter = driftFilter,
            onSignal = { signal ->
                if (hasAnyLocationPermission()) {
                    onSignal?.invoke(signal)
                }
            },
            onTimedFix = { point, elapsedMs ->
                if (hasAnyLocationPermission()) onTimedFix?.invoke(point, elapsedMs)
            },
            onFix = { point ->
                if (!hasAnyLocationPermission()) {
                    stopListening()
                    onPermissionRevoked?.invoke()
                    return@createCompatLocationListener
                }
                onFix(point)
            },
        )
        var registeredAny = false
        var permissionRevoked = false
        val availableProviders = runCatching { manager.allProviders }.getOrDefault(emptyList())
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (provider !in availableProviders) continue
            val registered = try {
                manager.requestLocationUpdates(
                    provider,
                    ONE_HZ_INTERVAL_MS,
                    MIN_DISTANCE_METERS,
                    listener,
                    Looper.getMainLooper(),
                )
                true
            } catch (_: SecurityException) {
                permissionRevoked = true
                false
            } catch (_: Throwable) {
                false
            }
            if (registered) {
                registeredAny = true
            }
        }
        if (registeredAny) {
            activeListener = listener
        } else if (permissionRevoked) {
            onPermissionRevoked?.invoke()
        }
        return registeredAny
    }

    fun stopListening() {
        val listener = activeListener ?: return
        activeListener = null
        driftFilter.reset()
        val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching { manager.removeUpdates(listener) }
    }

    companion object {
        const val ONE_HZ_INTERVAL_MS: Long = 1_000L
        const val MIN_DISTANCE_METERS: Float = 0f

        val REQUIRED_PERMISSIONS: Array<String>
            get() = AndroidRuntimePermissionPolicy.requiredPermissionsForSdk()

        // INVARIANT: Android API 28-29 LocationListener declares onProviderEnabled/Disabled/onStatusChanged abstractly; SAM lambda throws AbstractMethodError.
        internal fun createCompatLocationListener(
            driftFilter: AndroidStationaryDriftFilter = AndroidStationaryDriftFilter(),
            onSignal: ((AndroidLocationSignalSample) -> Unit)? = null,
            onTimedFix: ((TrackPoint, Long) -> Unit)? = null,
            onFix: (TrackPoint) -> Unit,
        ): LocationListener =
            object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    onSignal?.invoke(AndroidLocationFeedMapper.signalFromAndroidLocation(location))
                    val point = AndroidLocationFeedMapper.fromAndroidLocation(location) ?: return
                    if (!driftFilter.accept(point)) return
                    onFix(point)
                    val elapsedMs = location.elapsedRealtimeNanos / 1_000_000L
                    if (elapsedMs > 0) onTimedFix?.invoke(point, elapsedMs)
                }

                override fun onProviderEnabled(provider: String) = Unit

                override fun onProviderDisabled(provider: String) = Unit

                @Deprecated("Required on Android API 28-29")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            }
    }
}
