package com.traverse.app.ui.io

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.traverse.adapters.location.AndroidLocationFgsContract
import com.traverse.adapters.location.AndroidLocationPermissionSnapshot
import com.traverse.adapters.location.LocationAccuracyState
import com.traverse.adapters.location.LocationAuthorizationState
import com.traverse.adapters.location.LocationSessionAdapter
import com.traverse.domain.model.TrackPoint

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
    ): TrackPoint? {
        if (isMockLocation) return null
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

    fun fromAndroidLocation(
        location: Location,
        maxAccuracyMeters: Double = LocationSessionAdapter.DEFAULT_MAX_HORIZONTAL_ACCURACY_METERS,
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
        )
    }
}

class AndroidLocationFeedController(
    context: Context,
) {
    private val appContext = context.applicationContext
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

    @SuppressLint("MissingPermission")
    fun startListening(onFix: (TrackPoint) -> Unit): Boolean {
        if (!hasAnyLocationPermission()) return false
        val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        stopListening()
        val listener = createCompatLocationListener(onFix)
        var registeredAny = false
        val availableProviders = runCatching { manager.allProviders }.getOrDefault(emptyList())
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (provider !in availableProviders) continue
            val registered = runCatching {
                manager.requestLocationUpdates(
                    provider,
                    ONE_HZ_INTERVAL_MS,
                    MIN_DISTANCE_METERS,
                    listener,
                    Looper.getMainLooper(),
                )
                true
            }.getOrDefault(false)
            if (registered) {
                registeredAny = true
            }
        }
        if (registeredAny) {
            activeListener = listener
        }
        return registeredAny
    }

    fun stopListening() {
        val listener = activeListener ?: return
        activeListener = null
        val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching { manager.removeUpdates(listener) }
    }

    companion object {
        const val ONE_HZ_INTERVAL_MS: Long = 1_000L
        const val MIN_DISTANCE_METERS: Float = 0f

        val REQUIRED_PERMISSIONS: Array<String> = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )

        // INVARIANT: Android API 28-29 LocationListener declares onProviderEnabled/Disabled/onStatusChanged abstractly; SAM lambda throws AbstractMethodError.
        internal fun createCompatLocationListener(onFix: (TrackPoint) -> Unit): LocationListener =
            object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    val point = AndroidLocationFeedMapper.fromAndroidLocation(location) ?: return
                    onFix(point)
                }

                override fun onProviderEnabled(provider: String) = Unit

                override fun onProviderDisabled(provider: String) = Unit

                @Deprecated("Required on Android API 28-29")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            }
    }
}
