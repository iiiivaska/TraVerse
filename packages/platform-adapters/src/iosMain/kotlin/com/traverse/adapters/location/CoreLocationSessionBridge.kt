package com.traverse.adapters.location

import platform.CoreLocation.CLAccuracyAuthorization
import platform.CoreLocation.CLAuthorizationStatus
import platform.CoreLocation.CLLocation
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLAuthorizationStatusRestricted
import platform.Foundation.timeIntervalSince1970
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents

object CoreLocationSessionBridge {
    fun mapAuthorization(status: CLAuthorizationStatus): LocationAuthorizationState =
        when (status) {
            kCLAuthorizationStatusAuthorizedAlways -> LocationAuthorizationState.AUTHORIZED_ALWAYS
            kCLAuthorizationStatusAuthorizedWhenInUse -> LocationAuthorizationState.AUTHORIZED_WHEN_IN_USE
            kCLAuthorizationStatusDenied -> LocationAuthorizationState.DENIED
            kCLAuthorizationStatusRestricted -> LocationAuthorizationState.RESTRICTED
            kCLAuthorizationStatusNotDetermined -> LocationAuthorizationState.NOT_DETERMINED
            else -> LocationAuthorizationState.DENIED
        }

    fun mapAccuracy(accuracy: CLAccuracyAuthorization): LocationAccuracyState =
        when (accuracy) {
            CLAccuracyAuthorization.CLAccuracyAuthorizationFullAccuracy -> LocationAccuracyState.FULL
            CLAccuracyAuthorization.CLAccuracyAuthorizationReducedAccuracy -> LocationAccuracyState.REDUCED
        }

    @OptIn(ExperimentalForeignApi::class)
    fun toRawFix(location: CLLocation): RawLocationFix {
        val (lat, lon) = location.coordinate.useContents { latitude to longitude }
        val timestampMs = (location.timestamp.timeIntervalSince1970 * 1_000.0).toLong()
        val horizontalAcc = location.horizontalAccuracy.takeIf { it >= 0.0 }
        val verticalAcc = location.verticalAccuracy
        val altitude = if (verticalAcc >= 0.0) location.altitude else null
        val speed = location.speed.takeIf { it >= 0.0 }
        return RawLocationFix(
            latDeg = lat,
            lonDeg = lon,
            timestampMs = timestampMs,
            altitudeMeters = altitude,
            horizontalAccuracyMeters = horizontalAcc,
            speedMps = speed,
            isMockLocation = false,
        )
    }
}
