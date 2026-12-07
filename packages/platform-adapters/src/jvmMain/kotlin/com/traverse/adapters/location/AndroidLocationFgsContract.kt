package com.traverse.adapters.location

enum class AndroidFgsStartEligibility {
    ELIGIBLE,
    MISSING_FINE_LOCATION,
    BACKGROUND_START_BLOCKED_ANDROID14,
}

data class AndroidLocationPermissionSnapshot(
    val hasFineLocation: Boolean,
    val hasCoarseLocation: Boolean,
    val hasBackgroundLocation: Boolean,
    val isAppInForeground: Boolean,
)

object AndroidLocationFgsContract {
    const val FOREGROUND_SERVICE_TYPE_LOCATION: Int = 8

    fun mapAuthorization(snapshot: AndroidLocationPermissionSnapshot): LocationAuthorizationState =
        when {
            snapshot.hasFineLocation && snapshot.hasBackgroundLocation -> LocationAuthorizationState.AUTHORIZED_ALWAYS
            snapshot.hasFineLocation || snapshot.hasCoarseLocation -> LocationAuthorizationState.AUTHORIZED_WHEN_IN_USE
            else -> LocationAuthorizationState.DENIED
        }

    fun mapAccuracy(snapshot: AndroidLocationPermissionSnapshot): LocationAccuracyState =
        if (snapshot.hasFineLocation) LocationAccuracyState.FULL else LocationAccuracyState.REDUCED

    // INVARIANT: ADR-003 §2.3 — Android 14/15 prohibits starting FOREGROUND_SERVICE_TYPE_LOCATION from background.
    fun checkFgsStartEligibility(snapshot: AndroidLocationPermissionSnapshot): AndroidFgsStartEligibility =
        when {
            !snapshot.hasFineLocation && !snapshot.hasCoarseLocation -> AndroidFgsStartEligibility.MISSING_FINE_LOCATION
            !snapshot.isAppInForeground -> AndroidFgsStartEligibility.BACKGROUND_START_BLOCKED_ANDROID14
            else -> AndroidFgsStartEligibility.ELIGIBLE
        }
}
